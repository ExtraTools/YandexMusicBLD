/* Native window / Blood desktop host contract. UI thread unless noted. */
#ifndef BLD_PC_OS_H
#define BLD_PC_OS_H
#include <stdint.h>
#include <stddef.h>
enum Pointer { M_MOVE, M_DOWN, M_UP, M_SCROLL, M_LEAVE, M_RIGHT };
/* Implemented by the common host. Input is copied before return. */
void host_event(const char *action, const char *utf8); /* "" or NULL for no payload */
void host_pointer(enum Pointer kind, int physical_x, int physical_y, int dy); /* wheel: +1 down */
void host_size(int width_px, int height_px, int dpi); /* dpi 96 for scale=1 */
#ifdef __linux__
uint32_t *os_canvas(int width,int height,uint32_t *prev);
void os_reuse(void);
#endif
void host_paint(void); /* expose last buffer. No reentry into Blood. */
int host_drag(int physical_x, int physical_y); /* 1 = unused titlebar, drag */
void host_hidden(int hidden); /* minimized / tray / restored */
int host_playing(void);
const char *host_base(void); /* UTF-8 executable directory, no trailing slash */
/* Implemented by win32.c or x11.c. */
int os_create(void); /* 1 success, 0 clean exit (e.g. existing instance), -1 failure.
   Logical 1280x800, min 900x600. Top 42 logical px have a free area for dragging.
   Win32 reserves the rightmost 140px of that row for custom control box, painted by Blood.
   Use native decorations on Linux. Call host_size before returning. */
void os_pump(unsigned wait_ms); /* pump pending events, wait for up to wait_ms when empty */
void os_wake(void); /* wake os_pump from a worker thread */
void os_present(const uint32_t *bgra,int width,int height,int x,int y,int w,int h); /* opaque, top-down */
void os_cursor(int type); /* 0 arrow 1 hand 2 text */
int os_command(const char *command, const char *value);
  /* commands: folder (return path via host_event("folder",path)), open (validated https URL),
   reveal (show directory), paste (text via host_event("paste",...)), copy, title,
   minimize, maximize, tray, restore, fullscreen, mini, normal. 1 handled. */
void os_destroy(void);
uint64_t os_ticks(void); /* monotonic ms, also safe in worker */
int os_dirs(char *exe,char *data,char *cache,char *music,size_t cap); /* 1 success.
   Absolute UTF-8. Create app-specific data and cache directories, music = default Music path.
   No trailing slash. Linux XDG separately, Windows LocalAppData\YandexMusicBLD. */
 /* host_event action names: "close" window close, "quit" explicit tray quit,
    "toggle" "prev" "next" "stop" media keys/tray, "drop" with absolute UTF-8 path,
    "text" with entered UTF-8 text (printable), "key" with one of:
    esc return space backspace left right up down home end delete tab shift-tab
    pageup pagedown ctrl+l ctrl+f ctrl+, ctrl+m ctrl+o ctrl+a ctrl+v ctrl+c
    ctrl+q ctrl+right ctrl+left f11 alt+left alt+right. Space sends KEY only.
    Use alternate shortcuts on Russian layout too. */
#endif
