/* Run from a fresh private directory with generated 32 s MP3/FLAC fixtures.
 * No accounts, network, or service library. Test owns only newly created files. */
#include "../pc_audio.h"
#include <stdlib.h>
#include <string.h>
#include <fcntl.h>
#include <sys/stat.h>
#ifdef _WIN32
#include <windows.h>
#include <io.h>
static void nap(int ms) { Sleep(ms); }
static uint64_t now(void) { return GetTickCount64(); }
static FILE *create(void) {
    int fd = _wopen(L"feed.part", _O_WRONLY|_O_BINARY|_O_CREAT|_O_EXCL|_O_NOINHERIT, _S_IREAD|_S_IWRITE);
    return fd < 0 ? NULL : _fdopen(fd, "wb");
}
#else
#include <unistd.h>
#include <time.h>
static void nap(int ms) { usleep(ms * 1000); }
static uint64_t now(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (uint64_t)t.tv_sec * 1000 + t.tv_nsec / 1000000;
}
static FILE *create(void) {
    int fd = open("feed.part", O_WRONLY|O_CREAT|O_EXCL|O_CLOEXEC, 0600);
    return fd < 0 ? NULL : fdopen(fd, "wb");
}
#endif
#define CHECK(v) do { if (!(v)) { fprintf(stderr, "line %d: %s failed; state %d at %lld ms\n", \
    __LINE__, #v, pc_audio_state(), (long long)pc_audio_position()); exit(1); } } while (0)
static FILE *src, *writer;
static PcAudioFeed *feed;
static size_t available, length;
static int announcements;
static uint64_t start;
static int tick(void) { return pc_audio_tick(now()); }
static void wait_for(int state) {
    uint64_t end = now() + 3000;
    while (now() < end && tick() != state) nap(10);
    CHECK(tick() == state);
}
static void append(size_t bytes, int publish) {
    unsigned char buf[16384];
    while (bytes) {
        size_t n = bytes < sizeof buf ? bytes : sizeof buf;
        CHECK(fread(buf,1,n,src) == n);
        CHECK(fwrite(buf,1,n,writer) == n);
        available += n;
        bytes -= n;
        if (publish) {
            int r = pc_audio_feed_publish(feed, available);
            CHECK(r >= 0);
            announcements += r;
            CHECK(announcements <= 1);
        }
    }
}
static void prefix(const char *file) {
    printf("begin %s\n",file);
    src = fopen(file,"rb");
    CHECK(src && !fseek(src,0,SEEK_END));
    length = ftell(src);
    CHECK(length > 400000 && length < 16000000);
    rewind(src);
    writer = create();
    CHECK(writer);
    feed = pc_audio_feed_new(writer);
    CHECK(feed);
    available = announcements = 0;
    start = now();
    while (!announcements && available+16384 < length) append(16384,1);
    CHECK(announcements == 1 && available < length / 3);
}
static void begin(const char *file) {
    prefix(file);
    pc_audio_feed_retain(feed); /* UI message */
    CHECK(pc_audio_open_feed(feed,32000));
    CHECK(pc_audio_signal(3)==(strstr(file,".flac")?PC_SOURCE_FLAC:PC_SOURCE_MP3));
    CHECK(pc_audio_signal(4)==48000 && pc_audio_signal(6)==2 && !pc_audio_signal(7));
    pc_audio_feed_release(feed);
    CHECK(!pc_audio_open_feed(feed,32000)); /* a stale duplicate */
    CHECK(pc_audio_play());
    wait_for(PC_PLAYING);
    printf("started %zu/%zu bytes in %llu ms, duration %lld\n", available, length,
        (unsigned long long)(now()-start), (long long)pc_audio_duration());
    CHECK(pc_audio_duration() >= 31000 && pc_audio_duration() <= 33000);
}
static void finish(int ok) {
    if (ok) append(length-available,0);
    CHECK(!fclose(writer)); CHECK(!fclose(src));
#ifdef _WIN32
    if (ok) CHECK(MoveFileExW(L"feed.part",L"committed.audio",MOVEFILE_WRITE_THROUGH));
#else
    if (ok) CHECK(!rename("feed.part","committed.audio"));
#endif
    else CHECK(!remove("feed.part"));
    pc_audio_feed_finish(feed,ok);
    pc_audio_feed_release(feed);
    feed = NULL;
}
static void play(const char *file) {
    begin(file);
    nap(360);
    CHECK(tick()==PC_PLAYING && pc_audio_position() > 0);
    CHECK(pc_audio_pause());
    int64_t at = pc_audio_position();
    nap(100);
    CHECK(tick()==PC_PAUSED && pc_audio_position()==at);
    CHECK(pc_audio_play());
    CHECK(pc_audio_seek(22000));
    nap(140);
    CHECK(tick()==PC_LOADING && pc_audio_position()==22000);
    /* A seek that waits for bytes must be cancellable before they arrive. */
    start = now();
    CHECK(pc_audio_seek(120));
    printf("seek back returned in %llu ms\n",(unsigned long long)(now()-start));
    CHECK(now()-start < 1000);
    wait_for(PC_PLAYING);
    CHECK(pc_audio_position() < 1500);
    CHECK(pc_audio_pause());
    CHECK(pc_audio_seek(5100));
    append(length/3,1);
    nap(120);
    CHECK(tick()==PC_PAUSED && pc_audio_position()==5100);
    CHECK(pc_audio_play());
    wait_for(PC_PLAYING);
    nap(300);
    CHECK(pc_audio_position()>5100 && pc_audio_position()<7000);
    CHECK(pc_audio_seek(20500));
    nap(90);
    CHECK(tick()==PC_LOADING);
    finish(1);
    CHECK(pc_audio_signal(7)>0);
    wait_for(PC_PLAYING);
    nap(300);
    CHECK(pc_audio_position()>20500);
    CHECK(pc_audio_seek(31500));
    wait_for(PC_ENDED);
    pc_audio_close();
    CHECK(!remove("committed.audio"));
}
static void stalls(const char *file) {
    begin(file);
    /* Ignore brief decoder underruns on a busy machine. A stalled transport
     * must leave a stable position while waiting for the next chunk. */
    uint64_t deadline = now() + 6000;
    int64_t at = 0;
    do {
        nap(20);
        CHECK(now() < deadline);
        if (tick() != PC_LOADING) continue;
        at = pc_audio_position();
        nap(150);
    } while (tick() != PC_LOADING || at != pc_audio_position() || at < 1000);
    printf("stalled until publish at %lld ms\n",(long long)at);
    CHECK(at > 300);
    append(147456, 1);
    wait_for(PC_PLAYING);
    nap(160);
    CHECK(pc_audio_position() > at);
    CHECK(pc_audio_pause());
    finish(0);
    wait_for(PC_ERROR);
    pc_audio_close();
}
static void aborts(const char *file) {
    begin(file);
    CHECK(pc_audio_seek(27000));
    nap(100);
    finish(0);
    wait_for(PC_ERROR);
    pc_audio_close();
    begin(file);
    CHECK(pc_audio_seek(23000));
    nap(100);
    start=now();
    pc_audio_close();
    CHECK(now()-start < 1000);
    CHECK(pc_audio_open(file) && pc_audio_play());
    finish(0); /* late cancellation of an earlier request */
    wait_for(PC_PLAYING);
    pc_audio_close();
}
int main(int argc, char **argv) {
    setvbuf(stdout,NULL,_IONBF,0);
    CHECK(argc==3);
    CHECK(!pc_audio_feed_new(NULL));
    if (!strcmp(argv[1],"--file")) {
        /* File sharing and the hand-off race without requiring audio hardware. */
        for (int i=0;i<4;i++) {
            prefix(argv[2]);
            pc_audio_feed_retain(feed);
            PcAudioFeed *event=feed;
            finish(i%2);
            pc_audio_feed_release(event);
            if (i%2) CHECK(!remove("committed.audio"));
        }
        puts("PASS progressive file handles");
        return 0;
    }
    for (int i=1;i<argc;i++) {
        play(argv[i]);
        stalls(argv[i]);
        aborts(argv[i]);
    }
    puts("PASS progressive audio");
    return 0;
}
