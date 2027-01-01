#include "pc_audio.h"
#include "pc_local.h"
#include <math.h>
#include <stdatomic.h>
#include "pc_feed.h"

#define MA_NO_ENCODING
#define MA_NO_GENERATION
#define MA_NO_ENGINE
#define MA_NO_NODE_GRAPH
#define MA_NO_RESOURCE_MANAGER
#define MA_ENABLE_ONLY_SPECIFIC_BACKENDS
#ifdef _WIN32
#define MA_ENABLE_WASAPI
#define MA_ENABLE_WINMM
#else
#define MA_ENABLE_PULSEAUDIO
#define MA_ENABLE_ALSA
#include <semaphore.h>
#include <errno.h>
#endif
#define MINIAUDIO_IMPLEMENTATION
#include "third_party/miniaudio.h"

/* Use the seekable Ogg pull API, including for Unicode paths on Windows. */
#define STB_VORBIS_NO_PUSHDATA_API
#include "third_party/stb_vorbis.c"

enum { BLOCKS = 4, FRAMES = 2048, BANDS = 10 };
typedef struct {
    _Atomic int ready;
    int count; /* 0 = EOF, -1 = error */
    float pcm[FRAMES * 2];
} Block;
typedef struct { float b0, b1, b2, a1, a2; } Peak;
typedef struct { int n; float gain; Peak band[BANDS]; } Curve;
typedef struct {
    float bass[2], upper[2], sum[3], previous, attack;
    float low_alpha, high_alpha;
    unsigned count, length;
} Meter;
typedef struct {
    FILE *file;
    PcAudioFeed *feed;
    int probing;
    ma_decoder decoder;
    int decoded, mp3, seeking;
    uint64_t target;
    stb_vorbis *ogg;
    unsigned rate;
    uint64_t frames;
    ma_device device;
    int initialized, running;
    uint64_t retire_at;
#ifdef __linux__
    int flush_on_start;
    _Atomic uint32_t heartbeat;
    uint32_t seen;
    uint64_t last_poll, last_active;
#endif
    ma_thread thread;
#ifdef _WIN32
    ma_semaphore slots;
#else
    sem_t slots;
#endif
    int worker;
    _Atomic int stopping;
    Block blocks[BLOCKS];
    unsigned index, offset;
    uint64_t cursor;
    Meter meter;
    /* Producer and consumer each own a curve. The spare is exchanged atomically. */
    Curve curves[3];
    int producer, consumer;
    _Atomic int mailbox;
    float delay[BANDS][2][2];
} Audio;
static Audio a;
static _Atomic int status, volume = 100;
static _Atomic int64_t pos_ms, len_ms;
static _Atomic uint32_t levels;
static int preset[BANDS], preamp = 100;
static const unsigned hz[BANDS] = {60,170,310,600,1000,3000,6000,12000,14000,16000};

int pc_audio_state(void) { return atomic_load(&status); }
int64_t pc_audio_position(void) { return atomic_load(&pos_ms); }
int64_t pc_audio_duration(void) { return atomic_load(&len_ms); }
void pc_audio_volume(int percent) {
    atomic_store(&volume, percent < 0 ? 0 : percent > 100 ? 100 : percent);
}
void pc_audio_levels(float out[4]) {
    if (!out) return;
    uint32_t packed = atomic_load(&levels);
    if (pc_audio_state() != PC_PLAYING || !atomic_load(&volume)) packed = 0;
    for (int i = 0; i < 4; ++i) out[i] = ((packed >> (8*i)) & 255) / 255.0f;
}

static void publish_curve(void) {
    if (!a.rate) return;
    Curve *c = &a.curves[a.producer];
    c->gain = preamp / 100.f;
    c->n = 0;
    for (int i = 0; i < BANDS; ++i) {
        if (!preset[i] || 2*hz[i] >= a.rate) continue;
        /* RBJ peaking EQ. Trigonometry runs on the control thread. */
        const double w = 6.283185307179586 * hz[i] / a.rate;
        const double g = pow(10., preset[i] / 80.);
        const double alpha = sin(w) / (2 * (i < 7 ? 1.4 : 3.8));
        const double d = 1. / (1. + alpha/g);
        Peak *p = &c->band[c->n++];
        p->b0 = (float)((1. + alpha*g)*d);
        p->a1 = p->b1 = (float)(-2.*cos(w)*d);
        p->b2 = (float)((1. - alpha*g)*d);
        p->a2 = (float)((1. - alpha/g)*d);
    }
    a.producer = atomic_exchange(&a.mailbox, a.producer | 4) & 3;
}
void pc_audio_eq(const char *curve, int amp_percent) {
    int gains[BANDS] = {0};
    if (curve && *curve) {
        for (int i = 0; i < BANDS; ++i) {
            char *end;
            long v = strtol(curve, &end, 10);
            if (curve == end || v < -24 || v > 24 || *end != (i == BANDS-1 ? 0 : ',')) return;
            gains[i] = (int)v;
            curve = end + 1;
        }
    } else amp_percent = 100;
    preamp = amp_percent < 50 ? 50 : amp_percent > 150 ? 150 : amp_percent;
    memcpy(preset, gains, sizeof gains);
    publish_curve();
}

static void equalize(float *samples, int frames, const Curve *c) {
    for (int k = 0; k < c->n; ++k) {
        const Peak p = c->band[k];
        float (*z)[2] = a.delay[k];
        for (int j = 0; j < frames*2; j += 2)
            for (int ch = 0; ch < 2; ++ch) {
                float x = samples[j+ch], y = p.b0*x + z[ch][0];
                z[ch][0] = p.b1*x - p.a1*y + z[ch][1];
                z[ch][1] = p.b2*x - p.a2*y;
                samples[j+ch] = y;
            }
        for (int ch = 0; ch < 2; ++ch)
            for (int i = 0; i < 2; ++i)
                if (fabsf(z[ch][i]) < 1e-18f) z[ch][i] = 0;
    }
}
static uint32_t meter_byte(float x) { return x >= 1 ? 255 : (uint32_t)(x*255 + .5f); }
static void meter_frame(Meter *m, float *s) {
    /* Integrate stereo energies separately so antiphase channels don't cancel. */
    for (int ch = 0; ch < 2; ++ch) {
        m->bass[ch] += m->low_alpha * (s[ch]-m->bass[ch]);
        m->upper[ch] += m->high_alpha * (s[ch]-m->upper[ch]);
        float low = m->bass[ch], mid = m->upper[ch]-low, high = s[ch]-m->upper[ch];
        m->sum[0] += low*low;
        m->sum[1] += mid*mid;
        m->sum[2] += high*high;
    }
    if (++m->count < m->length) return;
    uint32_t packed = 0;
    float rms = 0;
    for (int i = 0; i < 3; ++i) {
        float energy = sqrtf(m->sum[i] / (2*m->count));
        packed |= meter_byte(energy*4) << (8*i);
        rms += energy;
        m->sum[i] = 0;
    }
    for (int i = 0; i < 2; ++i) {
        if (fabsf(m->bass[i]) < 1e-18f) m->bass[i] = 0;
        if (fabsf(m->upper[i]) < 1e-18f) m->upper[i] = 0;
    }
    m->attack = fmaxf(m->attack*.8f, (rms-m->previous)*6);
    m->previous = rms;
    m->count = 0;
    atomic_store(&levels, packed | (meter_byte(m->attack) << 24));
}

/* Only the producer waits. Decoder initialization on the UI is a bounded
 * probe. A request past the received prefix there falls back to local open
 * after download. A seek or close wakes even a decoder blocked mid-frame. */
static int feed_available(uint64_t target, uint64_t *visible) {
    PcAudioFeed *f = a.feed;
    feed_lock(f);
    int ok = 1;
    while (target > f->visible && !atomic_load(&f->state) && !atomic_load(&a.stopping)) {
        if (a.probing) { a.probing = -1; ok = 0; break; }
        if (!feed_wait(f)) { ok = 0; break; }
    }
    *visible = f->visible;
    ok = ok && atomic_load(&f->state) >= 0 && !atomic_load(&a.stopping);
    feed_unlock(f);
    return ok;
}
static ma_result audio_read(ma_decoder *d, void *p, size_t n, size_t *got) {
    FILE *f = d->pUserData;
    if (atomic_load(&a.stopping)) { if (got) *got = 0; return MA_AT_END; }
    if (a.feed) {
        /* dr_mp3 accepts short refills of its 64 KiB cache. Wait for 16 KiB
         * or EOF and use all published bytes, including unaligned ID3 tails. */
        size_t need = a.mp3 && n > 16384 ? 16384 : n;
        int64_t pos = pc_tell(f);
        uint64_t visible;
        if (got) *got = 0;
        if (pos < 0 || pos > FEED_LIMIT || n > FEED_LIMIT ||
            !feed_available((uint64_t)pos + need, &visible)) return MA_IO_ERROR;
        if ((uint64_t)pos >= visible) return MA_AT_END;
        if (n > visible - pos) n = (size_t)(visible - pos);
    }
    size_t r = fread(p, 1, n, f);
    if (got) *got = r;
    return r ? MA_SUCCESS : ferror(f) ? MA_IO_ERROR : MA_AT_END;
}
static ma_result audio_seek(ma_decoder *d, ma_int64 n, ma_seek_origin from) {
    if (a.feed) {
        if (atomic_load(&a.stopping) || n < -(int64_t)FEED_LIMIT || n > FEED_LIMIT)
            return MA_BAD_SEEK;
        int64_t base = 0;
        if (from == ma_seek_origin_current) base = pc_tell(a.file);
        if (from == ma_seek_origin_end) {
            /* The MP3 reader probes for ID3v1 and APE tags. The temporary
             * end is not a real EOF. Never wait for the tail to start. */
            if (atomic_load(&a.feed->state) != 1) return MA_BAD_SEEK;
            base = feed_length(a.file);
        }
        if (base < 0 || base > FEED_LIMIT || base+n < 0 || base+n > FEED_LIMIT)
            return MA_BAD_SEEK;
    }
    return pc_seek((FILE *)d->pUserData, n, from == ma_seek_origin_start ? SEEK_SET :
                   from == ma_seek_origin_current ? SEEK_CUR : SEEK_END) ? MA_BAD_SEEK : MA_SUCCESS;
}
static int read_frames(float *dst) {
    if (a.ogg) return stb_vorbis_get_samples_float_interleaved(a.ogg, 2, dst, FRAMES*2);
    ma_uint64 n = 0;
    ma_result r = ma_decoder_read_pcm_frames(&a.decoder, dst, FRAMES, &n);
    if (a.feed && !n) {
        /* FLAC knows the frame count in advance. Do not advance to the next
         * song until the transport has also confirmed the completed file. */
        uint64_t ignored;
        if (!feed_available(FEED_LIMIT + 1u, &ignored)) return -1;
    }
    return r == MA_SUCCESS || r == MA_AT_END ? (int)n : -1;
}
static void release_slot(void) {
#ifdef _WIN32
    ma_semaphore_release(&a.slots);
#else
    sem_post(&a.slots);
#endif
}
static int seek_worker(void) {
    if (!a.target) return 1;
    if (a.feed && !a.mp3 && !atomic_load(&a.feed->state)) {
        /* dr_flac's binary search can read beyond the target and wait for
         * the tail of a partial file. Walk the prefix on the worker instead.
         * The producer owns the entire ring until the first block is ready. */
        uint64_t remaining = a.target;
        while (remaining) {
            if (atomic_load(&a.stopping)) return 0;
            ma_uint64 n = 0, want = remaining > FRAMES ? FRAMES : remaining;
            ma_result r = ma_decoder_read_pcm_frames(&a.decoder, a.blocks[0].pcm, want, &n);
            if (r != MA_SUCCESS || !n) return 0;
            remaining -= n;
        }
        return 1;
    }
    return ma_decoder_seek_to_pcm_frame(&a.decoder, a.target) == MA_SUCCESS;
}
static ma_thread_result MA_THREADCALL produce(void *unused) {
    (void)unused;
    unsigned i = 0;
    /* MP3 seeking may require decoding the preceding frames. Do that here so
     * scrubbing a long file cannot stall the window. Closing cancels reads. */
    if (a.seeking) {
        /* Aborting an in-flight dr_mp3 seek can leave it at end-of-input.
         * Recreate only that decoder, retaining the already opened file. */
        if (a.decoded) ma_decoder_uninit(&a.decoder);
        rewind(a.file);
        ma_decoder_config cfg = ma_decoder_config_init(ma_format_f32, 2, a.rate);
        cfg.encodingFormat = a.mp3 ? ma_encoding_format_mp3 : ma_encoding_format_flac;
        a.decoded = ma_decoder_init(audio_read, audio_seek, a.file, &cfg, &a.decoder) == MA_SUCCESS;
        if (!a.decoded || !seek_worker()) {
            a.blocks[0].count = -1;
            atomic_store(&a.blocks[0].ready, 1);
            return 0;
        }
    }
    for (;;) {
#ifdef _WIN32
        if (ma_semaphore_wait(&a.slots) != MA_SUCCESS) break;
#else
        int r;
        do r = sem_wait(&a.slots); while (r && errno == EINTR);
        if (r) break;
#endif
        if (atomic_load(&a.stopping)) return 0;
        Block *b = &a.blocks[i];
        int n = read_frames(b->pcm);
        b->count = n;
        atomic_store(&b->ready, 1);
        if (n <= 0) return 0;
        i = (i+1) % BLOCKS;
    }
    atomic_store(&status, PC_ERROR);
    return 0;
}
static void stop_worker(void) {
    if (a.worker) {
        atomic_store(&a.stopping, 1);
        feed_wake(a.feed);
        release_slot();
        ma_thread_wait(&a.thread);
        a.worker = 0;
    }
}
static int start_worker(void) {
    atomic_store(&a.stopping, 0);
#ifdef _WIN32
    if (ma_semaphore_init(BLOCKS, &a.slots) != MA_SUCCESS) return 0;
#else
    if (sem_init(&a.slots, 0, BLOCKS)) return 0;
#endif
    a.worker = ma_thread_create(&a.thread, ma_thread_priority_normal, 0, produce, NULL, NULL) == MA_SUCCESS;
    return a.worker ? 1 : -1;
}
static void free_slots(void) {
#ifdef _WIN32
    ma_semaphore_uninit(&a.slots);
#else
    sem_destroy(&a.slots);
#endif
}
static void reset_worker(void) {
    if (a.worker) {
        stop_worker();
        free_slots();
    }
    a.index = a.offset = 0;
    for (int i = 0; i < BLOCKS; ++i) atomic_store(&a.blocks[i].ready, 0);
    memset(&a.meter, 0, sizeof a.meter);
    memset(a.delay, 0, sizeof a.delay);
    atomic_store(&levels, 0);
}
static int prime(void) {
    a.meter.low_alpha = 1 - expf(-6.2831853f*170/a.rate);
    a.meter.high_alpha = 1 - expf(-6.2831853f*3000/a.rate);
    a.meter.length = a.rate / 50;
    int started = start_worker();
    if (started < 0) free_slots();
    return started > 0;
}
static int active(int state) { return state == PC_LOADING || state == PC_PLAYING; }
static void finish(int state) {
    int old = atomic_load(&status);
    if (active(old)) atomic_compare_exchange_strong(&status, &old, state);
}
static void notify_device(const ma_device_notification *n) {
    if (n->type == ma_device_notification_type_stopped) finish(PC_ERROR);
}
static void output(ma_device *d, void *out, const void *input, ma_uint32 frames) {
    (void)d;
    (void)input;
#ifdef __linux__
    /* Count even silent callbacks so a slow decoder never looks disconnected. */
    atomic_fetch_add_explicit(&a.heartbeat, 1, memory_order_relaxed);
#endif
    /* miniaudio pre-silences the output. An empty ring never advances time. */
    if (!active(atomic_load(&status))) return;
    if (atomic_load(&a.mailbox) & 4) {
        a.consumer = atomic_exchange(&a.mailbox, a.consumer) & 3;
        memset(a.delay, 0, sizeof a.delay);
    }
    const Curve *c = &a.curves[a.consumer];
    float gain = c->gain * (atomic_load(&volume)*.01f);
    unsigned used = 0;
    while (used < frames) {
        Block *b = &a.blocks[a.index];
        if (!atomic_load(&b->ready)) {
            if (!used) {
                atomic_store(&levels, 0);
                finish(PC_LOADING);
            }
            break;
        }
        if (b->count <= 0) {
            if (!used) {
                int bad = b->count < 0 || !a.cursor ||
                          (a.frames && a.cursor + a.rate/20 < a.frames);
                finish(bad ? PC_ERROR : PC_ENDED);
            }
            break;
        }
        unsigned n = (unsigned)b->count - a.offset;
        if (n > frames-used) n = frames-used;
        float *samples = b->pcm + a.offset*2;
        if (c->n) equalize(samples, (int)n, c);
        float *dst = (float *)out + used*2;
        for (unsigned j = 0; j < n*2; j += 2) {
            for (int ch = 0; ch < 2; ++ch) {
                float x = samples[j+ch] * gain;
                dst[j+ch] = !isfinite(x) ? 0 : x > 1 ? 1 : x < -1 ? -1 : x;
            }
            meter_frame(&a.meter, dst+j);
        }
        used += n;
        a.offset += n;
        if (a.offset == (unsigned)b->count) {
            atomic_store(&b->ready, 0);
            a.offset = 0;
            a.index = (a.index+1) % BLOCKS;
            release_slot();
        }
    }
    if (used) {
        a.cursor += used;
        atomic_store(&pos_ms, (int64_t)(1000*a.cursor / a.rate));
        if (atomic_load(&status) == PC_LOADING) finish(PC_PLAYING);
    }
}
static void stop_device(void) {
    if (a.running) {
        ma_device_stop(&a.device);
        a.running = 0;
    }
}
void pc_audio_close(void) {
    atomic_store(&status, PC_CLOSED);
    stop_device();
    if (a.initialized) ma_device_uninit(&a.device);
    reset_worker();
    if (a.decoded) ma_decoder_uninit(&a.decoder);
    if (a.ogg) stb_vorbis_close(a.ogg);
    if (a.feed) pc_audio_feed_release(a.feed);
    else if (a.file) fclose(a.file);
    memset(&a, 0, sizeof a);
    atomic_store(&pos_ms, 0);
    atomic_store(&len_ms, 0);
}
static int fail(void) {
    pc_audio_close();
    atomic_store(&status, PC_ERROR);
    return 0;
}
int pc_audio_tick(uint64_t now) {
    int state = atomic_load(&status);
    if (a.feed && atomic_load(&a.feed->state) < 0) {
        fail();
        return PC_ERROR;
    }
    if (!a.running) return state;
    if (state == PC_ENDED || state == PC_ERROR) {
        /* Leave time for the backend to play the last frames. Keep PC_ENDED
         * visible for replay and skip, with no silent output loop afterwards. */
        if (!a.retire_at) a.retire_at = now + 160;
        else if (now >= a.retire_at) stop_device();
        return state;
    }
#ifdef __linux__
    /* A lost PulseAudio connection can stop callbacks without a device
     * notification. The host polls a monotonic clock. After a long gap (e.g.
     * resume or debugger stop), give the output a fresh grace period. */
    uint32_t count = atomic_load_explicit(&a.heartbeat, memory_order_relaxed);
    if (!a.last_poll || now - a.last_poll > 1500 || count != a.seen) {
        a.last_active = now;
        a.seen = count;
    } else if (active(state) && now - a.last_active >= 4000) {
        fail();
        return PC_ERROR;
    }
    a.last_poll = now;
#endif
    return state;
}
static int open_audio(const char *utf8, PcAudioFeed *feed, int64_t hint) {
    pc_audio_close();
    if (feed) {
        pc_audio_feed_retain(feed);
        a.feed = feed;
        a.file = feed->reader;
        a.probing = 1;
    } else a.file = pc_local_file(utf8);
    unsigned char magic[4];
    if (!a.file || fread(magic, 1, 4, a.file) != 4) return fail();
    rewind(a.file);
    int64_t duration = hint;
    if (memcmp(magic, "OggS", 4) == 0) {
        a.ogg = stb_vorbis_open_file(a.file, 0, NULL, NULL);
        if (!a.ogg) return fail();
        a.rate = stb_vorbis_get_info(a.ogg).sample_rate;
        a.frames = stb_vorbis_stream_length_in_samples(a.ogg);
    } else {
        ma_decoder_config cfg = ma_decoder_config_init(ma_format_f32, 2, 0);
        int flac = !memcmp(magic, "fLaC", 4);
        int wav = !memcmp(magic, "RIFF", 4) || !memcmp(magic, "RF64", 4);
        if (flac || wav) cfg.encodingFormat = flac ? ma_encoding_format_flac : ma_encoding_format_wav;
        else {
            /* ma_decoder_get_length_in_pcm_frames scans an entire MP3. */
            if (!feed) duration = pc_audio_probe(utf8, NULL, 0, NULL, 0, NULL, 0, NULL);
            if (duration < 0) return fail();
            cfg.encodingFormat = ma_encoding_format_mp3;
            a.mp3 = 1;
        }
        if (ma_decoder_init(audio_read, audio_seek, a.file, &cfg, &a.decoder) != MA_SUCCESS) return fail();
        a.decoded = 1;
        a.rate = a.decoder.outputSampleRate;
        if (flac || wav) {
            ma_uint64 n = 0;
            ma_decoder_get_length_in_pcm_frames(&a.decoder, &n);
            a.frames = n;
        }
    }
    if (a.probing < 0 || (feed && atomic_load(&feed->state) < 0)) return fail();
    a.probing = 0;
    if (a.rate < 4000 || a.rate > 384000) return fail();
    if (a.frames) duration = (int64_t)(1000*a.frames / a.rate);
    atomic_store(&len_ms, duration);
    a.producer = 1;
    atomic_store(&a.mailbox, 2);
    publish_curve();
    if (!prime()) return fail();
    ma_device_config device = ma_device_config_init(ma_device_type_playback);
    device.playback.format = ma_format_f32;
    device.playback.channels = 2;
    device.sampleRate = a.rate;
    device.periodSizeInMilliseconds = 10;
    device.dataCallback = output;
    device.notificationCallback = notify_device;
#ifdef __linux__
    /* PulseAudio treats one period as its entire target queue. A 10 ms
     * target leaves only a few ms to refill while the compositor is busy. */
    const ma_backend pulse = ma_backend_pulseaudio, alsa = ma_backend_alsa;
    device.periodSizeInMilliseconds = 48;
    device.noFixedSizedCallback = MA_TRUE;
    if (ma_device_init_ex(&pulse, 1, NULL, &device, &a.device) != MA_SUCCESS) {
        device.periodSizeInMilliseconds = 10;
        device.noFixedSizedCallback = MA_FALSE;
        if (ma_device_init_ex(&alsa, 1, NULL, &device, &a.device) != MA_SUCCESS) return fail();
    }
#else
    if (ma_device_init(NULL, &device, &a.device) != MA_SUCCESS) return fail();
#endif
    a.initialized = 1;
    atomic_store(&status, PC_PAUSED);
    return 1;
}
int pc_audio_open(const char *utf8) { return open_audio(utf8, NULL, 0); }
int pc_audio_open_feed(PcAudioFeed *feed, int64_t duration_ms) {
    if (!feed || !atomic_load(&feed->ready) || atomic_load(&feed->state) < 0 ||
        atomic_exchange(&feed->claimed, 1)) return 0;
    return open_audio(NULL, feed, duration_ms > 0 ? duration_ms : 0);
}
#ifdef __linux__
static void flush_seek(void) {
    /* miniaudio 0.11.23 corks PulseAudio on stop. Discard its old queue only
     * on seek, never on pause. The device loop is quiescent here and the next
     * start sends new writes and uncorks on this same ordered connection.
     * No additional wait for the sound server or writes from the callback. */
    ma_context *ctx = ma_device_get_context(&a.device);
    if (ctx && ctx->backend == ma_backend_pulseaudio &&
        ma_device_get_state(&a.device) == ma_device_state_stopped &&
        ctx->pulse.pa_stream_flush && ctx->pulse.pa_operation_unref) {
        ma_pa_operation *op = ((ma_pa_stream_flush_proc)ctx->pulse.pa_stream_flush)(
            (ma_pa_stream *)a.device.pulse.pStreamPlayback, NULL, NULL);
        if (op) ((ma_pa_operation_unref_proc)ctx->pulse.pa_operation_unref)(op);
    }
}
#endif
int pc_audio_play(void) {
    int state = atomic_load(&status);
    if (!a.initialized || state == PC_ERROR) return 0;
    if (active(state)) return 1;
    if (state == PC_ENDED && !pc_audio_seek(0)) return 0;
    atomic_store(&status, PC_LOADING);
#ifdef __linux__
    /* Coalesce arbitrarily many paused seeks into a single discard. */
    if (a.flush_on_start) {
        a.flush_on_start = 0;
        flush_seek();
    }
#endif
    if (ma_device_start(&a.device) != MA_SUCCESS) return fail();
    a.retire_at = 0;
#ifdef __linux__
    a.last_poll = 0;
#endif
    a.running = 1;
    return 1;
}
int pc_audio_pause(void) {
    if (!a.initialized) return 0;
    int state = atomic_load(&status);
    while (active(state) && !atomic_compare_exchange_weak(&status, &state, PC_PAUSED)) {}

    stop_device();
    return atomic_load(&status) == PC_PAUSED;
}
int pc_audio_seek(int64_t ms) {
    int state = atomic_load(&status);
    if (!a.initialized || state == PC_ERROR) return 0;
    if (ms < 0) ms = 0;
    int64_t duration = atomic_load(&len_ms);
    if (duration && ms > duration) ms = duration;
    if (ms > INT64_MAX/a.rate) return 0;
    uint64_t frame = (uint64_t)ms * a.rate / 1000;
    if (a.frames && frame >= a.frames) frame = a.frames-1;
    atomic_store(&status, PC_PAUSED);
    stop_device();
#ifdef __linux__
    a.flush_on_start = 1;
#endif
    reset_worker();
    if (a.mp3 || a.feed) {
        a.seeking = 1;
        a.target = frame;
    } else {
        atomic_store(&a.stopping, 0);
        int ok = a.ogg ? (frame ? stb_vorbis_seek(a.ogg, (unsigned)frame) : stb_vorbis_seek_start(a.ogg))
                       : ma_decoder_seek_to_pcm_frame(&a.decoder, frame) == MA_SUCCESS;
        if (!ok) return fail();
    }
    a.cursor = frame;
    atomic_store(&pos_ms, ms);
    if (!prime()) return fail();
    return active(state) ? pc_audio_play() : 1;
}
