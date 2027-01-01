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
    unsigned rate, source_codec, source_channels, source_bits;
    uint64_t source_bytes;
    uint64_t frames;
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
    int64_t duration;
} Voice;

/* Only the audio callback uses rendering. Only the UI uses control. The
 * callback exclusively borrows the queued voice for one block at a time.
 * Neither decoder ever touches the other's FILE, worker or ring. */
enum { NO_NEXT, STAGED, MIXING, TRANSFERRED };
typedef struct {
    Voice voices[2];
    unsigned control, rendering, rate;
    _Atomic int next;
    uint64_t overlap, next_id, current_id;
    ma_device device;
    int initialized, running;
    uint64_t retire_at;
#ifdef __linux__
    int flush_on_start;
    _Atomic uint32_t heartbeat;
    uint32_t seen;
    uint64_t last_poll, last_active;
#endif
    Meter meter;
    float level,goal,step;
    unsigned ramp;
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
uint64_t pc_audio_signal(unsigned field) {
    Voice *v = &a.voices[a.control];
    if (field == 8) return a.current_id;
    if (field == 3) return v->source_codec;
    if (field == 4) return v->rate;
    if (field == 5) return v->source_bits;
    if (field == 6) return v->source_channels;
    if (field != 7) return 0;
    int64_t ms = pc_audio_duration();
    if (ms <= 0) return 0;
    uint64_t bytes = v->source_bytes;
    if (v->feed) {
        /* visible is final only after the writer publishes successful EOF.
         * A partial file divided by the full duration is not a bitrate. */
        if (atomic_load(&v->feed->state) != 1) return 0;
        bytes = v->feed->visible;
    }
    if (!bytes || bytes > UINT64_MAX / 16) return 0;
    uint64_t kbps = (bytes * 8 + (uint64_t)ms / 2) / (uint64_t)ms;
    return kbps <= 50000 ? kbps : 0;
}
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
static int feed_available(Voice *v, uint64_t target, uint64_t *visible) {
    PcAudioFeed *f = v->feed;
    feed_lock(f);
    int ok = 1;
    while (target > f->visible && !atomic_load(&f->state) && !atomic_load(&v->stopping)) {
        if (v->probing) { v->probing = -1; ok = 0; break; }
        if (!feed_wait(f)) { ok = 0; break; }
    }
    *visible = f->visible;
    ok = ok && atomic_load(&f->state) >= 0 && !atomic_load(&v->stopping);
    feed_unlock(f);
    return ok;
}
static ma_result audio_read(ma_decoder *d, void *p, size_t n, size_t *got) {
    Voice *v = d->pUserData;
    FILE *f = v->file;
    if (atomic_load(&v->stopping)) { if (got) *got = 0; return MA_AT_END; }
    if (v->feed) {
        /* dr_mp3 accepts short refills of its 64 KiB cache. Wait for 16 KiB
         * or EOF and use all published bytes, including unaligned ID3 tails. */
        size_t need = v->mp3 && n > 16384 ? 16384 : n;
        int64_t pos = pc_tell(f);
        uint64_t visible;
        if (got) *got = 0;
        if (pos < 0 || pos > FEED_LIMIT || n > FEED_LIMIT ||
            !feed_available(v, (uint64_t)pos + need, &visible)) return MA_IO_ERROR;
        if ((uint64_t)pos >= visible) return MA_AT_END;
        if (n > visible - pos) n = (size_t)(visible - pos);
    }
    size_t r = fread(p, 1, n, f);
    if (got) *got = r;
    return r ? MA_SUCCESS : ferror(f) ? MA_IO_ERROR : MA_AT_END;
}
static ma_result audio_seek(ma_decoder *d, ma_int64 n, ma_seek_origin from) {
    Voice *v = d->pUserData;
    if (v->feed) {
        if (atomic_load(&v->stopping) || n < -(int64_t)FEED_LIMIT || n > FEED_LIMIT)
            return MA_BAD_SEEK;
        int64_t base = 0;
        if (from == ma_seek_origin_current) base = pc_tell(v->file);
        if (from == ma_seek_origin_end) {
            /* The MP3 reader probes for ID3v1 and APE tags. The temporary
             * end is not a real EOF. Never wait for the tail to start. */
            if (atomic_load(&v->feed->state) != 1) return MA_BAD_SEEK;
            base = feed_length(v->file);
        }
        if (base < 0 || base > FEED_LIMIT || base+n < 0 || base+n > FEED_LIMIT)
            return MA_BAD_SEEK;
    }
    return pc_seek(v->file, n, from == ma_seek_origin_start ? SEEK_SET :
                   from == ma_seek_origin_current ? SEEK_CUR : SEEK_END) ? MA_BAD_SEEK : MA_SUCCESS;
}
static int read_frames(Voice *v, float *dst) {
    if (v->ogg) return stb_vorbis_get_samples_float_interleaved(v->ogg, 2, dst, FRAMES*2);
    ma_uint64 n = 0;
    ma_result r = ma_decoder_read_pcm_frames(&v->decoder, dst, FRAMES, &n);
    if (v->feed && !n) {
        /* FLAC knows the frame count in advance. Do not advance to the next
         * song until the transport has also confirmed the completed file. */
        uint64_t ignored;
        if (!feed_available(v, FEED_LIMIT + 1u, &ignored)) return -1;
    }
    return r == MA_SUCCESS || r == MA_AT_END ? (int)n : -1;
}
static void release_slot(Voice *v) {
#ifdef _WIN32
    ma_semaphore_release(&v->slots);
#else
    sem_post(&v->slots);
#endif
}
static int seek_worker(Voice *v) {
    if (!v->target) return 1;
    if (v->feed && !v->mp3 && !atomic_load(&v->feed->state)) {
        /* dr_flac's binary search can read beyond the target and wait for
         * the tail of a partial file. Walk the prefix on the worker instead.
         * The producer owns the entire ring until the first block is ready. */
        uint64_t remaining = v->target;
        while (remaining) {
            if (atomic_load(&v->stopping)) return 0;
            ma_uint64 n = 0, want = remaining > FRAMES ? FRAMES : remaining;
            ma_result r = ma_decoder_read_pcm_frames(&v->decoder, v->blocks[0].pcm, want, &n);
            if (r != MA_SUCCESS || !n) return 0;
            remaining -= n;
        }
        return 1;
    }
    return ma_decoder_seek_to_pcm_frame(&v->decoder, v->target) == MA_SUCCESS;
}
static ma_thread_result MA_THREADCALL produce(void *arg) {
    Voice *v = arg;
    unsigned i = 0;
    /* MP3 seeking may require decoding the preceding frames. Do that here so
     * scrubbing a long file cannot stall the window. Closing cancels reads. */
    if (v->seeking) {
        /* Aborting an in-flight dr_mp3 seek can leave it at end-of-input.
         * Recreate only that decoder, retaining the already opened file. */
        if (v->decoded) ma_decoder_uninit(&v->decoder);
        rewind(v->file);
        ma_decoder_config cfg = ma_decoder_config_init(ma_format_f32, 2, v->rate);
        cfg.encodingFormat = v->mp3 ? ma_encoding_format_mp3 : ma_encoding_format_flac;
        v->decoded = ma_decoder_init(audio_read, audio_seek, v, &cfg, &v->decoder) == MA_SUCCESS;
        if (!v->decoded || !seek_worker(v)) {
            v->blocks[0].count = -1;
            atomic_store(&v->blocks[0].ready, 1);
            return 0;
        }
    }
    for (;;) {
#ifdef _WIN32
        if (ma_semaphore_wait(&v->slots) != MA_SUCCESS) break;
#else
        int r;
        do r = sem_wait(&v->slots); while (r && errno == EINTR);
        if (r) break;
#endif
        if (atomic_load(&v->stopping)) return 0;
        Block *b = &v->blocks[i];
        int n = read_frames(v, b->pcm);
        b->count = n;
        atomic_store(&b->ready, 1);
        if (n <= 0) return 0;
        i = (i+1) % BLOCKS;
    }
    v->blocks[i].count = -1;
    atomic_store(&v->blocks[i].ready, 1);
    return 0;
}
static void stop_worker(Voice *v) {
    if (v->worker) {
        atomic_store(&v->stopping, 1);
        feed_wake(v->feed);
        release_slot(v);
        ma_thread_wait(&v->thread);
        v->worker = 0;
    }
}
static int start_worker(Voice *v) {
    atomic_store(&v->stopping, 0);
#ifdef _WIN32
    if (ma_semaphore_init(BLOCKS, &v->slots) != MA_SUCCESS) return 0;
#else
    if (sem_init(&v->slots, 0, BLOCKS)) return 0;
#endif
    v->worker = ma_thread_create(&v->thread, ma_thread_priority_normal, 0, produce, v, NULL) == MA_SUCCESS;
    return v->worker ? 1 : -1;
}
static void free_slots(Voice *v) {
#ifdef _WIN32
    ma_semaphore_uninit(&v->slots);
#else
    sem_destroy(&v->slots);
#endif
}
static void reset_worker(Voice *v) {
    if (v->worker) {
        stop_worker(v);
        free_slots(v);
    }
    v->index = v->offset = 0;
    for (int i = 0; i < BLOCKS; ++i) atomic_store(&v->blocks[i].ready, 0);
}
static void reset_meter(void) {
    memset(&a.meter, 0, sizeof a.meter);
    memset(a.delay, 0, sizeof a.delay);
    atomic_store(&levels, 0);
    a.meter.low_alpha = 1 - expf(-6.2831853f*170/a.rate);
    a.meter.high_alpha = 1 - expf(-6.2831853f*3000/a.rate);
    a.meter.length = a.rate / 50;
}
static int prime(Voice *v) {
    int started = start_worker(v);
    if (started < 0) free_slots(v);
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
static void consumed(Voice *v, unsigned n, unsigned count) {
    v->cursor += n;
    v->offset += n;
    if (v->offset == count) {
        atomic_store(&v->blocks[v->index].ready, 0);
        v->offset = 0;
        v->index = (v->index + 1) % BLOCKS;
        release_slot(v);
    }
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
    /* One gain envelope for both channels. Change level over eight ms,
     * even if device callbacks are shorter. No locks in the audio path. */
    float goal = atomic_load(&volume)*.01f;
    if (goal != a.goal) {
        a.goal = goal;
        a.ramp = a.rate/125 + 1;
        a.step = (goal - a.level)/a.ramp;
    }
    int expected = STAGED;
    int staged = atomic_compare_exchange_strong(&a.next, &expected, MIXING);
    Voice *v = &a.voices[a.rendering];
    Voice *next = staged ? &a.voices[1-a.rendering] : NULL;
    unsigned used = 0;
    while (used < frames) {
        Block *b = &v->blocks[v->index];
        if (!atomic_load(&b->ready)) {
            if (!used) {
                atomic_store(&levels, 0);
                finish(PC_LOADING);
            }
            break;
        }
        Block *incoming = next ? &next->blocks[next->index] : NULL;
        int available = incoming && atomic_load(&incoming->ready) && incoming->count > 0;
        if (b->count <= 0) {
            int bad = b->count < 0 || !v->cursor ||
                      (v->frames && v->cursor + a.rate/20 < v->frames);
            if (!bad && available) {
                /* The very next output frame comes from the prepared ring,
                 * including an EOF in the middle of a hardware callback. */
                a.rendering = 1-a.rendering;
                v = next;
                next = NULL;
                atomic_store(&len_ms, v->duration);
                continue;
            }
            if (!used) finish(bad ? PC_ERROR : PC_ENDED);
            break;
        }
        unsigned n = (unsigned)b->count - v->offset;
        if (n > frames-used) n = frames-used;
        float *samples = b->pcm + v->offset*2;
        if (available && a.overlap && v->frames && v->cursor < v->frames &&
            v->frames-v->cursor < a.overlap+n) {
            uint64_t left = v->frames-v->cursor;
            unsigned begin = left > a.overlap ? (unsigned)(left-a.overlap) : 0;
            unsigned room = (unsigned)incoming->count - next->offset;
            if (n > begin+room) n = begin+room;
            /* A late decoder shortens the fade instead of jumping to an
             * unrelated position or mixing silence. Bound the sum of gains. */
            float *in = incoming->pcm + next->offset*2;
            uint64_t span = next->cursor + left - begin;
            for (unsigned j = begin; j < n; ++j) {
                float gain = (float)(next->cursor+j-begin+1) / (float)span;
                if (gain > 1) gain = 1;
                for (unsigned k = 0; k < 2; ++k)
                    samples[2*j+k] += (in[2*(j-begin)+k] - samples[2*j+k]) * gain;
            }
            consumed(next, n-begin, (unsigned)incoming->count);
        }
        if (c->n) equalize(samples, (int)n, c);
        float *dst = (float *)out + used*2;
        for (unsigned j = 0; j < n*2; j += 2) {
            if (a.ramp) a.level = --a.ramp ? a.level+a.step : a.goal;
            float gain = c->gain * a.level;
            for (int ch = 0; ch < 2; ++ch) {
                float x = samples[j+ch] * gain;
                dst[j+ch] = !isfinite(x) ? 0 : x > 1 ? 1 : x < -1 ? -1 : x;
            }
            meter_frame(&a.meter, dst+j);
        }
        used += n;
        consumed(v, n, (unsigned)b->count);
    }
    if (used) {
        atomic_store(&pos_ms, (int64_t)(1000*v->cursor / a.rate));
        if (atomic_load(&status) == PC_LOADING) finish(PC_PLAYING);
    }
    if (staged) atomic_store(&a.next, next ? STAGED : TRANSFERRED);
}
static void stop_device(void) {
    if (a.running) {
        ma_device_stop(&a.device);
        a.running = 0;
    }
}
static void clear_voice(Voice *v) {
    reset_worker(v);
    if (v->decoded) ma_decoder_uninit(&v->decoder);
    if (v->ogg) stb_vorbis_close(v->ogg);
    if (v->feed) pc_audio_feed_release(v->feed);
    else if (v->file) fclose(v->file);
    memset(v, 0, sizeof *v);
}
void pc_audio_close(void) {
    atomic_store(&status, PC_CLOSED);
    stop_device();
    if (a.initialized) ma_device_uninit(&a.device);
    clear_voice(&a.voices[0]);
    clear_voice(&a.voices[1]);
    memset(&a, 0, sizeof a);
    atomic_store(&pos_ms, 0);
    atomic_store(&len_ms, 0);
    atomic_store(&levels, 0);
}
/* Release the old decoder only after the callback has relinquished it.
 * No disk I/O, allocation, mutex, wait or decoder teardown in output(). */
static void collect_transition(void) {
    if (atomic_load(&a.next) != TRANSFERRED) return;
    clear_voice(&a.voices[a.control]);
    a.control = 1-a.control;
    a.current_id = a.next_id;
    atomic_store(&a.next, NO_NEXT);
}
void pc_audio_cancel_next(void) {
    for (;;) {
        int state = atomic_load(&a.next);
        if (state == NO_NEXT) return;
        if (state == TRANSFERRED) { collect_transition(); return; }
        if (state == STAGED && atomic_compare_exchange_strong(&a.next, &state, NO_NEXT)) {
            clear_voice(&a.voices[1-a.control]);
            return;
        }
        /* Only the control thread can wait for an in-progress callback. */
        ma_sleep(1);
    }
}
static int fail(void) {
    pc_audio_close();
    atomic_store(&status, PC_ERROR);
    return 0;
}
int pc_audio_tick(uint64_t now) {
    int state = atomic_load(&status);
    collect_transition();
    Voice *v = &a.voices[a.control];
    if (v->feed && atomic_load(&v->feed->state) < 0) {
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
static int open_voice(Voice *v, const char *utf8, PcAudioFeed *feed, int64_t hint) {
    if (feed) {
        pc_audio_feed_retain(feed);
        v->feed = feed;
        v->file = feed->reader;
        v->probing = 1;
    } else v->file = pc_local_file(utf8);
    unsigned char magic[22];
    if (!v->file || fread(magic, 1, sizeof magic, v->file) != sizeof magic) return 0;
    if (!feed) {
        int64_t size = feed_length(v->file);
        if (size > 0) v->source_bytes = (uint64_t)size;
    }
    rewind(v->file);
    int64_t duration = hint;
    if (memcmp(magic, "OggS", 4) == 0) {
        v->ogg = stb_vorbis_open_file(v->file, 0, NULL, NULL);
        if (!v->ogg) return 0;
        v->source_codec = PC_SOURCE_OGG;
        v->source_channels = (unsigned)stb_vorbis_get_info(v->ogg).channels;
        v->rate = stb_vorbis_get_info(v->ogg).sample_rate;
        v->frames = stb_vorbis_stream_length_in_samples(v->ogg);
    } else {
        ma_decoder_config cfg = ma_decoder_config_init(ma_format_f32, 2, 0);
        int flac = !memcmp(magic, "fLaC", 4);
        int wav = !memcmp(magic, "RIFF", 4) || !memcmp(magic, "RF64", 4);
        if (flac || wav) cfg.encodingFormat = flac ? ma_encoding_format_flac : ma_encoding_format_wav;
        else {
            /* ma_decoder_get_length_in_pcm_frames scans an entire MP3. */
            if (!feed) duration = pc_audio_probe(utf8, NULL, 0, NULL, 0, NULL, 0, NULL);
            if (duration < 0) return 0;
            cfg.encodingFormat = ma_encoding_format_mp3;
            v->mp3 = 1;
        }
        if (ma_decoder_init(audio_read, audio_seek, v, &cfg, &v->decoder) != MA_SUCCESS) return 0;
        v->decoded = 1;
        v->rate = v->decoder.outputSampleRate;
        v->source_codec = flac ? PC_SOURCE_FLAC : wav ? PC_SOURCE_WAV : PC_SOURCE_MP3;
        ma_uint32 channels = 0;
        if (v->decoder.pBackend && ma_data_source_get_data_format(v->decoder.pBackend, NULL, &channels, NULL, NULL, 0) == MA_SUCCESS)
            v->source_channels = channels;
        /* Never call the output float32 format the source bit depth. */
        if (flac && (magic[4] & 127) == 0 && !magic[5] && !magic[6] && magic[7] == 34) {
            v->source_bits = ((magic[20] & 1u) << 4) + (magic[21] >> 4) + 1;
            v->source_channels = ((magic[20] >> 1) & 7u) + 1;
        }
        if (flac || wav) {
            ma_uint64 n = 0;
            ma_decoder_get_length_in_pcm_frames(&v->decoder, &n);
            v->frames = n;
        }
    }
    if (v->probing < 0 || (feed && atomic_load(&feed->state) < 0)) return 0;
    v->probing = 0;
    if (v->rate < 4000 || v->rate > 384000) return 0;
    if (v->frames) duration = (int64_t)(1000*v->frames / v->rate);
    v->duration = duration;
    return prime(v);
}
int pc_audio_prepare_next(const char *path, uint64_t id, unsigned fade_ms) {
    if (!id || !path || !*path || !a.initialized || atomic_load(&a.next) != NO_NEXT ||
        !active(pc_audio_state()) || fade_ms > 5000) return 0;
    Voice *v = &a.voices[1-a.control];
    Voice *front = &a.voices[a.control];
    if (!open_voice(v, path, NULL, 0) || v->rate != a.rate) {
        clear_voice(v);
        return 0;
    }
    a.next_id = id;
    /* Use sample-exact spans only. MP3 duration may be a catalog estimate.
     * Unknown lengths retain the gapless EOF path. */
    a.overlap = (uint64_t)fade_ms*a.rate/1000;
    if (a.overlap > front->frames/3) a.overlap = front->frames/3;
    if (a.overlap > v->frames/3) a.overlap = v->frames/3;
    atomic_store(&a.next, STAGED);
    return 1;
}
/* Control thread only. Snapshot native IDs, not user-supplied strings or
 * array positions in an OS list that might change when a headset is unplugged.
 * Do not persist these device IDs across user sessions. */
typedef struct { ma_device_id id; ma_backend backend; int explicit_id; } OutputId;
static OutputId choices[32],chosen;
static unsigned choice_count;

int pc_audio_outputs(char *list, size_t capacity) {
    if (!list || capacity < 2) return -1;
    list[0]=0;
    choice_count=0;
    int selected=chosen.explicit_id ? -1 : 0;
    ma_context context;
    if (ma_context_init(NULL, 0, NULL, &context) != MA_SUCCESS) return selected;
    ma_device_info *devices=NULL;
    ma_uint32 count=0;
    size_t written=0;
    if (ma_context_get_devices(&context,&devices,&count,NULL,NULL)==MA_SUCCESS) {
        for (ma_uint32 i=0; i<count && choice_count<32; ++i) {
            const char *name=devices[i].name;
            size_t len=strlen(name);
            if (!len || len>=capacity-written-1) continue;
            OutputId *item=&choices[choice_count++];
            item->backend=context.backend;
            item->explicit_id=1;
            item->id=devices[i].id;
            if (chosen.explicit_id && chosen.backend==item->backend && ma_device_id_equal(&chosen.id,&item->id))
                selected=(int)choice_count;
            for (size_t j=0; j<len; ++j) list[written++]=(unsigned char)name[j]<32?' ':name[j];
            list[written++]='\n';
            list[written]=0;
        }
    }
    ma_context_uninit(&context);
    return selected;
}
static int open_output(void) {
    ma_device_config device = ma_device_config_init(ma_device_type_playback);
    device.playback.format = ma_format_f32;
    device.playback.channels = 2;
    device.sampleRate = a.rate;
    device.periodSizeInMilliseconds = 10;
    device.dataCallback = output;
    device.notificationCallback = notify_device;
    if (chosen.explicit_id) {
        device.playback.pDeviceID = &chosen.id;
#ifdef __linux__
        if (chosen.backend == ma_backend_pulseaudio) {
            device.periodSizeInMilliseconds = 48;
            device.noFixedSizedCallback = MA_TRUE;
        }
#endif
        if (ma_device_init_ex(&chosen.backend, 1, NULL, &device, &a.device) != MA_SUCCESS) return 0;
        a.initialized = 1;
        return 1;
    }
#ifdef __linux__
    /* PulseAudio treats one period as its entire target queue. A 10 ms
     * target leaves only a few ms to refill while the compositor is busy. */
    const ma_backend pulse = ma_backend_pulseaudio, alsa = ma_backend_alsa;
    device.periodSizeInMilliseconds = 48;
    device.noFixedSizedCallback = MA_TRUE;
    if (ma_device_init_ex(&pulse, 1, NULL, &device, &a.device) != MA_SUCCESS) {
        device.periodSizeInMilliseconds = 10;
        device.noFixedSizedCallback = MA_FALSE;
        if (ma_device_init_ex(&alsa, 1, NULL, &device, &a.device) != MA_SUCCESS) return 0;
    }
#else
    if (ma_device_init(NULL, &device, &a.device) != MA_SUCCESS) return 0;
#endif
    a.initialized = 1;
    return 1;
}
int pc_audio_choose(unsigned index) {
    if (index>choice_count) return 0;
    OutputId previous=chosen;
    chosen=index ? choices[index-1] : (OutputId){0};
    if (!a.initialized) return 1;
    int play=active(atomic_load(&status));
    pc_audio_pause();
    ma_device_uninit(&a.device);
    a.initialized=0;
    /* The decoder, seekable source, EQ, queued successor, sample cursor and
     * gain all stay alive while replacing just the output device. */
    if (!open_output()) {
        chosen=previous;
        if (!open_output()) return fail();
        if (play && pc_audio_state()==PC_PAUSED) pc_audio_play();
        return 0;
    }
    if (play && pc_audio_state()==PC_PAUSED && !pc_audio_play()) {
        chosen=previous;
        return 0;
    }
    return 1;
}
static int open_audio(const char *utf8, PcAudioFeed *feed, int64_t hint) {
    pc_audio_close();
    Voice *v = &a.voices[0];
    if (!open_voice(v, utf8, feed, hint)) return fail();
    a.rate = v->rate;
    atomic_store(&len_ms, v->duration);
    reset_meter();
    a.producer = 1;
    atomic_store(&a.mailbox, 2);
    publish_curve();
    if (!open_output()) return fail();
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
    pc_audio_cancel_next();
    Voice *v = &a.voices[a.control];
    if (ms < 0) ms = 0;
    int64_t duration = atomic_load(&len_ms);
    if (duration && ms > duration) ms = duration;
    if (ms > INT64_MAX/v->rate) return 0;
    uint64_t frame = (uint64_t)ms * v->rate / 1000;
    if (v->frames && frame >= v->frames) frame = v->frames-1;
    atomic_store(&status, PC_PAUSED);
    stop_device();
#ifdef __linux__
    a.flush_on_start = 1;
#endif
    reset_worker(v);
    reset_meter();
    if (v->mp3 || v->feed) {
        v->seeking = 1;
        v->target = frame;
    } else {
        atomic_store(&v->stopping, 0);
        int ok = v->ogg ? (frame ? stb_vorbis_seek(v->ogg, (unsigned)frame) : stb_vorbis_seek_start(v->ogg))
                       : ma_decoder_seek_to_pcm_frame(&v->decoder, frame) == MA_SUCCESS;
        if (!ok) return fail();
    }
    v->cursor = frame;
    atomic_store(&pos_ms, ms);
    if (!prime(v)) return fail();
    return active(state) ? pc_audio_play() : 1;
}
