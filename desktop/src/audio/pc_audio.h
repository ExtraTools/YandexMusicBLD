#ifndef PC_AUDIO_H
#define PC_AUDIO_H
#include <stdint.h>
#include <stdio.h>
#ifdef __cplusplus
extern "C" {
#endif
/* One local player. Serialize control calls on a single thread. All paths UTF-8.
 * Opening a file replaces the old track and leaves it paused. 1 = success. */
enum { PC_CLOSED, PC_PLAYING, PC_PAUSED, PC_ENDED, PC_ERROR, PC_LOADING };
int pc_audio_open(const char *utf8);
/* Single writer, single playback. Keep writing the private cache file as
 * usual. A NULL return simply disables progressive playback for this file. */
typedef struct PcAudioFeed PcAudioFeed;
PcAudioFeed *pc_audio_feed_new(FILE *writer);
void pc_audio_feed_retain(PcAudioFeed *feed);
void pc_audio_feed_release(PcAudioFeed *feed);
/* Writer thread only, after successful appends. Cumulative size, before
 * fclose(writer). Returns 1 once when ready, 0 otherwise, -1 on flush error.
 * Retain a reference for the queued UI event before sending it. */
int pc_audio_feed_publish(PcAudioFeed *feed, uint64_t bytes);
/* Call once after writer close and commit (ok=1) or abort (ok=0), then drop
 * the writer's reference. An interrupted download must never be reported OK. */
void pc_audio_feed_finish(PcAudioFeed *feed, int ok);
/* UI thread only. Borrows a reference, holds its own until close on success.
 * Release the event reference either way. On failure wait for the full file. */
int pc_audio_open_feed(PcAudioFeed *feed, int64_t duration_ms);
/* Arm a fully available same-rate file for a sample-boundary handoff. */
int pc_audio_prepare_next(const char *path, uint64_t id, unsigned fade_ms);
void pc_audio_cancel_next(void);
/* Enumerate on demand. Index 0 is the OS default, -1 means the selected
 * output no longer exists. Subsequent choices refer to this snapshot. */
int pc_audio_outputs(char *list, size_t capacity);
int pc_audio_choose(unsigned index);
int pc_audio_play(void);
int pc_audio_pause(void);
int pc_audio_seek(int64_t ms);
void pc_audio_close(void);
/* Control thread only. Retire silent outputs and report a lost device. */
int pc_audio_tick(uint64_t monotonic_ms);
void pc_audio_volume(int percent); /* 0..100, persists across opens */
/* CSV from bld.presets() (ten half-dB values, -24..24). NULL/empty bypasses. */
void pc_audio_eq(const char *curve, int amp_percent);
/* Thread-safe snapshot getters. Time in ms. */
int64_t pc_audio_position(void);
int64_t pc_audio_duration(void);
int pc_audio_state(void);
/* UI thread only. Actual source codec, Hz, FLAC depth, channels, average kb/s. */
enum { PC_SOURCE_MP3=1, PC_SOURCE_FLAC, PC_SOURCE_WAV, PC_SOURCE_OGG };
uint64_t pc_audio_signal(unsigned field);
void pc_audio_levels(float out[4]); /* bass, mid, treble, attack, 0..1 */
/* Independent, safe on a catalog thread. Duration in ms, 0 unknown, -1 invalid.
 * Buffers optional. Capacities in bytes. Strings include a terminating NUL.
 * cover_size = bytes copied (JPEG/PNG), zero if missing or too large. */
int64_t pc_audio_probe(const char *utf8, char *title, int title_cap, char *artist, int artist_cap,
                       unsigned char *cover, int cover_cap, int *cover_size);
#ifdef __cplusplus
}
#endif
#endif
