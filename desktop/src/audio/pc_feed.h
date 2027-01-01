/* Included only by pc_audio.c. The writer owns its original FILE. The
 * decoder gets an independent, read-only view of that same inode/file ID.
 * No writable path, extra media copy, or network activity on the UI. */
#include <fcntl.h>
#ifndef _WIN32
#include <pthread.h>
#include <unistd.h>
#endif

#define FEED_LIMIT (256u * 1024u * 1024u)
struct PcAudioFeed {
    FILE *writer, *reader;
    _Atomic int refs, state, claimed, ready;
    uint64_t visible; /* protected by lock */
    uint64_t written, header, threshold; /* writer only */
    int blocks, kind;
#ifdef _WIN32
    SRWLOCK lock;
    CONDITION_VARIABLE changed;
#else
    pthread_mutex_t lock;
    pthread_cond_t changed;
#endif
};

#ifdef _WIN32
static void feed_lock(PcAudioFeed *f) { AcquireSRWLockExclusive(&f->lock); }
static void feed_unlock(PcAudioFeed *f) { ReleaseSRWLockExclusive(&f->lock); }
static void feed_signal(PcAudioFeed *f) { WakeAllConditionVariable(&f->changed); }
static int feed_wait(PcAudioFeed *f) {
    return SleepConditionVariableSRW(&f->changed, &f->lock, INFINITE, 0) != 0;
}
static FILE *feed_reader(FILE *writer) {
    HANDLE source = (HANDLE)_get_osfhandle(_fileno(writer));
    if (source == INVALID_HANDLE_VALUE || GetFileType(source) != FILE_TYPE_DISK) return NULL;
    HANDLE h = ReOpenFile(source, GENERIC_READ, FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, 0);
    if (h == INVALID_HANDLE_VALUE) return NULL;
    int fd = _open_osfhandle((intptr_t)h, _O_BINARY | _O_RDONLY | _O_NOINHERIT);
    if (fd < 0) { CloseHandle(h); return NULL; }
    FILE *r = _fdopen(fd, "rb");
    if (!r) _close(fd);
    return r;
}
static int64_t feed_length(FILE *r) {
    LARGE_INTEGER size;
    return GetFileSizeEx((HANDLE)_get_osfhandle(_fileno(r)), &size) ? size.QuadPart : -1;
}
#else
static void feed_lock(PcAudioFeed *f) { pthread_mutex_lock(&f->lock); }
static void feed_unlock(PcAudioFeed *f) { pthread_mutex_unlock(&f->lock); }
static void feed_signal(PcAudioFeed *f) { pthread_cond_broadcast(&f->changed); }
static int feed_wait(PcAudioFeed *f) { return !pthread_cond_wait(&f->changed, &f->lock); }
static FILE *feed_reader(FILE *writer) {
    struct stat w, r;
    int fd = fileno(writer);
    if (fd < 0 || fstat(fd, &w) || !S_ISREG(w.st_mode) || w.st_uid != geteuid() || (w.st_mode & 077))
        return NULL;
    char path[64];
    snprintf(path, sizeof path, "/proc/self/fd/%d", fd);
    int readfd = open(path, O_RDONLY | O_CLOEXEC);
    if (readfd < 0) return NULL;
    FILE *file = NULL;
    if (!fstat(readfd, &r) && r.st_dev == w.st_dev && r.st_ino == w.st_ino)
        file = fdopen(readfd, "rb");
    if (!file) close(readfd);
    return file;
}
static int64_t feed_length(FILE *r) {
    struct stat st;
    return fstat(fileno(r), &st) ? -1 : st.st_size;
}
#endif

PcAudioFeed *pc_audio_feed_new(FILE *writer) {
    if (!writer) return NULL;
    PcAudioFeed *f = calloc(1, sizeof *f);
    if (!f) return NULL;
    f->reader = feed_reader(writer);
    if (!f->reader) { free(f); return NULL; }
    f->writer = writer;
#ifdef _WIN32
    InitializeSRWLock(&f->lock);
    InitializeConditionVariable(&f->changed);
#else
    if (pthread_mutex_init(&f->lock, NULL)) { fclose(f->reader); free(f); return NULL; }
    if (pthread_cond_init(&f->changed, NULL)) {
        pthread_mutex_destroy(&f->lock);
        fclose(f->reader);
        free(f);
        return NULL;
    }
#endif
    atomic_init(&f->refs, 1);
    atomic_init(&f->state, 0);
    atomic_init(&f->claimed, 0);
    atomic_init(&f->ready, 0);
    return f;
}
void pc_audio_feed_retain(PcAudioFeed *f) {
    if (f) atomic_fetch_add_explicit(&f->refs, 1, memory_order_relaxed);
}
void pc_audio_feed_release(PcAudioFeed *f) {
    if (!f || atomic_fetch_sub(&f->refs, 1) != 1) return;
#ifndef _WIN32
    pthread_cond_destroy(&f->changed);
    pthread_mutex_destroy(&f->lock);
#endif
    fclose(f->reader);
    free(f);
}

/* Scan headers once, on the writer and only before hand-off. A large ID3
 * cover or FLAC picture must not masquerade as an initial buffer of music.
 * Exotic metadata or another format just uses the normal completed file. */
static int feed_prefix(PcAudioFeed *f, uint64_t bytes) {
    unsigned char b[10];
    if (!f->kind) {
        if (bytes < 10) return 0;
        if (fread(b, 1, 10, f->reader) != 10) return -1;
        if (!memcmp(b, "fLaC", 4)) {
            f->kind = 2;
            f->header = 4;
        } else {
            f->kind = 1;
            if (!memcmp(b, "ID3", 3)) {
                if ((b[6] | b[7] | b[8] | b[9]) & 128) return -1;
                f->header = 10 + (b[6]<<21) + (b[7]<<14) + (b[8]<<7) + b[9];
            } else if (b[0] != 255 || (b[1] & 0xe6) != 0xe2) return -1;
            f->threshold = f->header + 48*1024;
        }
    }
    while (!f->threshold && f->header + 4 <= bytes) {
        if (++f->blocks > 128 || pc_seek(f->reader, f->header, SEEK_SET) ||
            fread(b, 1, 4, f->reader) != 4) return -1;
        unsigned length = (b[1]<<16) + (b[2]<<8) + b[3];
        if (f->blocks == 1 && ((b[0] & 127) != 0 || length != 34)) return -1;
        f->header += 4 + length;
        if (b[0] & 128) f->threshold = f->header + 128*1024;
    }
    if (f->header > 4*1024*1024) return -1;
    return f->threshold && bytes >= f->threshold;
}
int pc_audio_feed_publish(PcAudioFeed *f, uint64_t bytes) {
    if (!f || atomic_load(&f->state) || f->kind < 0) return 0;
    if (bytes > FEED_LIMIT || bytes < f->written) return -1;
    if (bytes == f->written) return 0;
    if (fflush(f->writer)) return -1;
    f->written = bytes;
    int first = !atomic_load(&f->ready);
    if (first) {
        int ok = feed_prefix(f, bytes);
        if (!ok) return 0;
        if (ok < 0 || pc_seek(f->reader, 0, SEEK_SET)) { f->kind = -1; return 0; }
    }
    feed_lock(f);
    f->visible = bytes;
    if (first) atomic_store(&f->ready, 1);
    feed_signal(f);
    feed_unlock(f);
    return first;
}
void pc_audio_feed_finish(PcAudioFeed *f, int ok) {
    if (!f) return;
    int64_t n = ok ? feed_length(f->reader) : -1;
    feed_lock(f);
    ok = n > 0 && n <= FEED_LIMIT && (uint64_t)n >= f->written;
    if (ok) f->visible = (uint64_t)n;
    atomic_store(&f->state, ok ? 1 : -1);
    feed_signal(f);
    feed_unlock(f);
}
static void feed_wake(PcAudioFeed *f) {
    if (!f) return;
    feed_lock(f);
    feed_signal(f);
    feed_unlock(f);
}
