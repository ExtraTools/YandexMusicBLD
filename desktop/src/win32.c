/* Windows 10/11 native host for the Blood UI. All coordinates are physical. */
#define WIN32_LEAN_AND_MEAN
#define COBJMACROS
#define _WIN32_WINNT 0x0A00
#ifndef UNICODE
#define UNICODE
#define _UNICODE
#endif
#include "os.h"
#include <windows.h>
#include <windowsx.h>
#include <shlobj.h>
#include <shobjidl.h>
#include <shellapi.h>
#include <dwmapi.h>
#include <shlobj_core.h>
#include <stdlib.h>
#include <stdio.h>
#include <string.h>
#include <wchar.h>

#define PRODUCT L"Яндекс Музыка BLD"
#define CLASS_NAME L"ExtraTools.YandexMusicBLD.Window"
#define MUTEX_NAME L"Local\\ExtraTools.YandexMusicBLD"
#define TRAY_MSG (WM_APP + 51)
#define RESTORE_MSG (WM_APP + 52)
enum Mode { NORMAL, FULL, MINI };
static HWND win;
static HANDLE instance;
static HANDLE volatile wake;
static HICON icon;
static HCURSOR cursor;
static UINT dpi=96, taskbar;
static int com_ready, over, wheel, tray, in_folder;
static enum Mode mode;
static WINDOWPLACEMENT saved={.length=sizeof saved};
static WCHAR high;

static WCHAR *wide(const char *s) {
    if (!s) return NULL;
    int n=MultiByteToWideChar(CP_UTF8,MB_ERR_INVALID_CHARS,s,-1,NULL,0);
    WCHAR *p=n?malloc((size_t)n*sizeof *p):NULL;
    if (p && !MultiByteToWideChar(CP_UTF8,MB_ERR_INVALID_CHARS,s,-1,p,n)) { free(p); p=NULL; }
    return p;
}
static int utf8(const WCHAR *w,char *out,size_t cap) {
    return w && cap<=(size_t)INT_MAX && WideCharToMultiByte(CP_UTF8,WC_ERR_INVALID_CHARS,w,-1,out,(int)cap,NULL,NULL)>0;
}
static void emit(const char *kind,const WCHAR *s) {
    int n=WideCharToMultiByte(CP_UTF8,WC_ERR_INVALID_CHARS,s,-1,NULL,0,NULL,NULL);
    char *p=n?malloc((size_t)n):NULL;
    if (p && utf8(s,p,n)) host_event(kind,p);
    free(p);
}
static int known(REFKNOWNFOLDERID id,char *out,size_t cap) {
    PWSTR s=NULL;
    HRESULT hr=SHGetKnownFolderPath(id,KF_FLAG_DONT_VERIFY,NULL,&s);
    int ok=SUCCEEDED(hr) && utf8(s,out,cap);
    CoTaskMemFree(s);
    return ok;
}
static int subdir(char *out,size_t cap,const char *base,const char *leaf) {
    int n=snprintf(out,cap,"%s\\%s",base,leaf);
    if (n<0 || (size_t)n>=cap) return 0;
    WCHAR *s=wide(out);
    if (!s) return 0;
    DWORD attrs=GetFileAttributesW(s);
    int ok=attrs!=INVALID_FILE_ATTRIBUTES ? (attrs&FILE_ATTRIBUTE_DIRECTORY)!=0 : CreateDirectoryW(s,NULL)!=0;
    free(s);
    return ok;
}
int os_dirs(char *exe,char *data,char *cache,char *music,size_t cap) {
    WCHAR path[32768];
    DWORD n=GetModuleFileNameW(NULL,path,32768);
    if (!n || n>=32768) return 0;
    WCHAR *slash=wcsrchr(path,L'\\');
    if (!slash) return 0;
    *slash=0;
    if (!utf8(path,exe,cap) || !known(&FOLDERID_LocalAppData,cache,cap)) return 0;
    if (!subdir(data,cap,cache,"YandexMusicBLD") || !subdir(cache,cap,data,"Cache")) return 0;
    return known(&FOLDERID_Music,music,cap);
}
uint64_t os_ticks(void) { return GetTickCount64(); }
static int px(int logical) { return MulDiv(logical,(int)dpi,96); }
static void resize(HWND h) {
    RECT r;
    if (GetClientRect(h,&r) && !IsIconic(h) && r.right>0 && r.bottom>0)
        host_size(r.right,r.bottom,dpi);
}
static void restore(void) {
    if (!IsWindowVisible(win)) ShowWindow(win,SW_SHOW);
    if (IsIconic(win)) ShowWindow(win,SW_RESTORE);
    SetForegroundWindow(win);
    host_hidden(0);
}
static void show_tray(int add) {
    NOTIFYICONDATAW ni={0};
    ni.cbSize=sizeof ni; ni.hWnd=win; ni.uID=1;
    ni.uFlags=NIF_ICON|NIF_TIP|NIF_MESSAGE;
    ni.uCallbackMessage=TRAY_MSG; ni.hIcon=icon;
    wcscpy_s(ni.szTip,ARRAYSIZE(ni.szTip),PRODUCT);
    if (add) tray=(int)Shell_NotifyIconW(NIM_ADD,&ni);
    else if (tray) { Shell_NotifyIconW(NIM_DELETE,&ni); tray=0; }
}
static void tray_menu(void) {
    HMENU m=CreatePopupMenu();
    if (!m) return;
    AppendMenuW(m,MF_STRING,1,L"Открыть " PRODUCT);
    SetMenuDefaultItem(m,1,FALSE);
    AppendMenuW(m,MF_SEPARATOR,0,NULL);
    AppendMenuW(m,MF_STRING,2,L"Предыдущий трек");
    AppendMenuW(m,MF_STRING,3,host_playing()?L"Пауза":L"Воспроизвести");
    AppendMenuW(m,MF_STRING,4,L"Следующий трек");
    AppendMenuW(m,MF_SEPARATOR,0,NULL);
    AppendMenuW(m,MF_STRING,5,L"Выйти");
    POINT pt; GetCursorPos(&pt); SetForegroundWindow(win);
    int cmd=TrackPopupMenu(m,TPM_RETURNCMD|TPM_RIGHTBUTTON,pt.x,pt.y,0,win,NULL);
    PostMessageW(win,WM_NULL,0,0);
    DestroyMenu(m);
    if (cmd==1) restore();
    if (cmd>=2 && cmd<=5) host_event((const char*[]){"prev","toggle","next","quit"}[cmd-2],NULL);
}
static void folder(void) {
    if (in_folder) return;
    in_folder=1;
    IFileOpenDialog *dialog=NULL;
    if (SUCCEEDED(CoCreateInstance(&CLSID_FileOpenDialog,NULL,CLSCTX_INPROC_SERVER,&IID_IFileOpenDialog,(void**)&dialog))) {
        DWORD flags=0;
        IFileOpenDialog_GetOptions(dialog,&flags);
        IFileOpenDialog_SetOptions(dialog,flags|FOS_PICKFOLDERS|FOS_FORCEFILESYSTEM|FOS_PATHMUSTEXIST|FOS_DONTADDTORECENT);
        IFileOpenDialog_SetTitle(dialog,L"Папка с музыкой");
        IShellItem *item=NULL;
        if (SUCCEEDED(IFileOpenDialog_Show(dialog,win)) && SUCCEEDED(IFileOpenDialog_GetResult(dialog,&item))) {
            PWSTR path=NULL;
            if (SUCCEEDED(IShellItem_GetDisplayName(item,SIGDN_FILESYSPATH,&path))) {
                emit("folder",path);
                CoTaskMemFree(path);
            }
            IShellItem_Release(item);
        }
        IFileOpenDialog_Release(dialog);
    }
    in_folder=0;
}
static void clipboard(const WCHAR *text) {
    if (!OpenClipboard(win)) return;
    if (text) {
        size_t bytes=(wcslen(text)+1)*sizeof(WCHAR);
        HGLOBAL data=GlobalAlloc(GMEM_MOVEABLE,bytes);
        WCHAR *p=data?GlobalLock(data):NULL;
        if (p) {
            memcpy(p,text,bytes); GlobalUnlock(data);
            if (EmptyClipboard() && SetClipboardData(CF_UNICODETEXT,data)) data=NULL;
        }
        if (data) GlobalFree(data);
    } else {
        HGLOBAL data=GetClipboardData(CF_UNICODETEXT);
        SIZE_T n=data?GlobalSize(data)/sizeof(WCHAR):0;
        WCHAR *p=n && n<=1024*1024?GlobalLock(data):NULL;
        if (p) {
            if (wmemchr(p,0,n)) emit("paste",p);
            GlobalUnlock(data);
        }
    }
    CloseClipboard();
}
static void set_mode(enum Mode next) {
    if (mode==next) return;
    if (mode==NORMAL) GetWindowPlacement(win,&saved);
    MONITORINFO mi={.cbSize=sizeof mi};
    GetMonitorInfoW(MonitorFromWindow(win,MONITOR_DEFAULTTONEAREST),&mi);
    if (IsZoomed(win) || IsIconic(win)) ShowWindow(win,SW_RESTORE);
    mode=next;
    LONG_PTR style=GetWindowLongPtrW(win,GWL_STYLE);
    style &= ~(WS_OVERLAPPEDWINDOW|WS_POPUP);
    style |= (next==NORMAL ? WS_OVERLAPPEDWINDOW : WS_POPUP|WS_MINIMIZEBOX);
    SetWindowLongPtrW(win,GWL_STYLE,style);
    RECT r=mi.rcMonitor;
    if (next==MINI) {
        r.right=mi.rcWork.right-px(16); r.bottom=mi.rcWork.bottom-px(16);
        r.left=r.right-px(420); r.top=r.bottom-px(120);
    }
    UINT flags=SWP_FRAMECHANGED|SWP_SHOWWINDOW;
    if (next==NORMAL) flags|=SWP_NOMOVE|SWP_NOSIZE;
    SetWindowPos(win,next==MINI?HWND_TOPMOST:HWND_NOTOPMOST,r.left,r.top,r.right-r.left,r.bottom-r.top,flags);
    if (next==NORMAL) SetWindowPlacement(win,&saved);
    resize(win);
}
int os_command(const char *cmd,const char *value) {
    if (!cmd || !win) return 0;
    if (!strcmp(cmd,"folder")) folder();
    else if (!strcmp(cmd,"minimize")) ShowWindow(win,SW_MINIMIZE);
    else if (!strcmp(cmd,"maximize")) {
        if (mode!=NORMAL) set_mode(NORMAL);
        else ShowWindow(win,IsZoomed(win)?SW_RESTORE:SW_MAXIMIZE);
    } else if (!strcmp(cmd,"restore")) restore();
    else if (!strcmp(cmd,"tray")) {
        if (!tray) show_tray(1);
        if (tray) { ShowWindow(win,SW_HIDE); host_hidden(1); }
        else ShowWindow(win,SW_MINIMIZE);
    } else if (!strcmp(cmd,"fullscreen")) set_mode(FULL);
    else if (!strcmp(cmd,"mini")) set_mode(MINI);
    else if (!strcmp(cmd,"normal")) set_mode(NORMAL);
    else if (!strcmp(cmd,"paste")) clipboard(NULL);
    else {
        WCHAR *s=wide(value);
        int handled=1;
        if (!s) return 0;
        if (!strcmp(cmd,"copy")) clipboard(s);
        else if (!strcmp(cmd,"title")) SetWindowTextW(win,s);
        else if ((!strcmp(cmd,"open") && !_wcsnicmp(s,L"https://",8)) ||
                 (!strcmp(cmd,"reveal") && GetFileAttributesW(s)!=INVALID_FILE_ATTRIBUTES && (GetFileAttributesW(s)&FILE_ATTRIBUTE_DIRECTORY))) {
            handled=(INT_PTR)ShellExecuteW(win,L"open",s,NULL,NULL,SW_SHOWNORMAL)>32;
        } else handled=0;
        free(s);
        return handled;
    }
    return 1;
}
static const char *key_name(WPARAM vk) {
    int alt=GetKeyState(VK_MENU)<0, ctrl=GetKeyState(VK_CONTROL)<0;
    if (alt) return vk==VK_LEFT?"alt+left":vk==VK_RIGHT?"alt+right":NULL;
    if (ctrl) {
        switch (vk) {
        case 'L':return "ctrl+l"; case 'F':return "ctrl+f"; case VK_OEM_COMMA:return "ctrl+,";
        case 'M':return "ctrl+m"; case 'O':return "ctrl+o"; case 'A':return "ctrl+a";
        case 'V':return "ctrl+v"; case 'C':return "ctrl+c"; case 'Q':return "ctrl+q";
        case VK_RIGHT:return "ctrl+right"; case VK_LEFT:return "ctrl+left";
        default:return NULL;
        }
    }
    switch (vk) {
    case VK_ESCAPE:return "esc"; case VK_RETURN:return "return";
    case VK_SPACE:return "space"; case VK_BACK:return "backspace";
    case VK_LEFT:return "left"; case VK_RIGHT:return "right";
    case VK_UP:return "up"; case VK_DOWN:return "down";
    case VK_HOME:return "home"; case VK_END:return "end"; case VK_DELETE:return "delete";
    case VK_TAB:return GetKeyState(VK_SHIFT)<0?"shift-tab":"tab";
    case VK_PRIOR:return "pageup"; case VK_NEXT:return "pagedown"; case VK_F11:return "f11";
    default:return NULL;
    }
}
static LRESULT hit(HWND h,LPARAM lp) {
    POINT pt={GET_X_LPARAM(lp),GET_Y_LPARAM(lp)};
    ScreenToClient(h,&pt);
    RECT r; GetClientRect(h,&r);
    int x=pt.x,y=pt.y;
    if (mode==NORMAL && !IsZoomed(h)) {
        int b=px(6);
        if (y<b) return x<b?HTTOPLEFT:x>=r.right-b?HTTOPRIGHT:HTTOP;
        if (y>=r.bottom-b) return x<b?HTBOTTOMLEFT:x>=r.right-b?HTBOTTOMRIGHT:HTBOTTOM;
        if (x<b) return HTLEFT;
        if (x>=r.right-b) return HTRIGHT;
    }
    if (mode!=FULL && y<px(42) && x<r.right-px(140) && host_drag(x,y)) return HTCAPTION;
    return HTCLIENT;
}
static LRESULT CALLBACK window_proc(HWND h,UINT m,WPARAM wp,LPARAM lp) {
    int x=GET_X_LPARAM(lp), y=GET_Y_LPARAM(lp);
    if (m && m==taskbar && win) {
        show_tray(1);
        if (!tray && !IsWindowVisible(win)) restore();
        return 0;
    }
    switch (m) {
    case WM_NCCALCSIZE:
        if (wp && mode==NORMAL && IsZoomed(h)) {
            NCCALCSIZE_PARAMS *p=(NCCALCSIZE_PARAMS*)lp;
            MONITORINFO mi={.cbSize=sizeof mi};
            if (GetMonitorInfoW(MonitorFromRect(&p->rgrc[0],MONITOR_DEFAULTTONEAREST),&mi))
                p->rgrc[0]=mi.rcWork;
        }
        return 0;
    case WM_GETMINMAXINFO:
        if (mode==NORMAL) ((MINMAXINFO*)lp)->ptMinTrackSize=(POINT){px(900),px(600)};
        return 0;
    case WM_DPICHANGED: {
        dpi=HIWORD(wp);
        RECT *r=(RECT*)lp;
        SetWindowPos(h,NULL,r->left,r->top,r->right-r->left,r->bottom-r->top,SWP_NOACTIVATE|SWP_NOZORDER);
        if (win) resize(h);
        return 0;
    }
    case WM_NCHITTEST:return hit(h,lp);
    case WM_SIZE:
        if (win) {
            host_hidden(wp==SIZE_MINIMIZED || !IsWindowVisible(h));
            resize(h);
        }
        return 0;
    case WM_CLOSE: host_event("close",NULL); return 0;
    case WM_ENDSESSION: if (wp) host_event("quit",NULL); return 0;
    case WM_ERASEBKGND:return 1;
    case WM_PAINT: {
        PAINTSTRUCT p;
        BeginPaint(h,&p);
        if (win) host_paint();
        EndPaint(h,&p);
        return 0;
    }
    case WM_SETCURSOR:
        if (LOWORD(lp)==HTCLIENT) { SetCursor(cursor); return TRUE; }
        break;
    case WM_MOUSEMOVE:
        if (!over) {
            TRACKMOUSEEVENT t={sizeof t,TME_LEAVE,h,0};
            over=TrackMouseEvent(&t);
        }
        host_pointer(M_MOVE,x,y,0);
        return 0;
    case WM_MOUSELEAVE: over=0; host_pointer(M_LEAVE,-1,-1,0); return 0;
    case WM_LBUTTONDOWN: case WM_LBUTTONDBLCLK:
        SetFocus(h); SetCapture(h); host_pointer(M_DOWN,x,y,0); return 0;
    case WM_LBUTTONUP:
        if (GetCapture()==h) ReleaseCapture();
        host_pointer(M_UP,x,y,0); return 0;
    case WM_RBUTTONUP: host_pointer(M_RIGHT,x,y,0); return 0;
    case WM_MOUSEWHEEL: {
        POINT p={x,y}; ScreenToClient(h,&p);
        wheel-=GET_WHEEL_DELTA_WPARAM(wp);
        int dy=wheel/WHEEL_DELTA; wheel%=WHEEL_DELTA;
        if (dy) host_pointer(M_SCROLL,p.x,p.y,dy);
        return 0;
    }
    case WM_XBUTTONUP:
        host_event("key",GET_XBUTTON_WPARAM(wp)==XBUTTON1?"alt+left":"alt+right"); return TRUE;
    case WM_DROPFILES: {
        HDROP drop=(HDROP)wp;
        UINT count=DragQueryFileW(drop,0xffffffff,NULL,0);
        WCHAR path[32768];
        for (UINT i=0;i<count && i<1024;i++) {
            UINT len=DragQueryFileW(drop,i,NULL,0);
            if (len && len<32768 && DragQueryFileW(drop,i,path,32768)==len) emit("drop",path);
        }
        DragFinish(drop); return 0;
    }
    case WM_CHAR: {
        WCHAR c=(WCHAR)wp, text[3]={0};
        if (IS_HIGH_SURROGATE(c)) { high=c; return 0; }
        if (high && IS_LOW_SURROGATE(c)) { text[0]=high; text[1]=c; }
        else if (c>32 && c!=127 && !IS_LOW_SURROGATE(c)) text[0]=c;
        high=0;
        if (text[0]) emit("text",text);
        return 0;
    }
    case WM_KILLFOCUS:high=0;break;
    case WM_SYSKEYDOWN: case WM_KEYDOWN: {
        const char *key=key_name(wp);
        if (key) {
            if (!(lp&(1L<<30)) || (wp!=VK_SPACE && wp!=VK_F11 && wp!=VK_RETURN)) host_event("key",key);
            return 0;
        }
        break;
    }
    case WM_APPCOMMAND:
        switch (GET_APPCOMMAND_LPARAM(lp)) {
        case APPCOMMAND_MEDIA_PLAY_PAUSE:host_event("toggle",NULL);return TRUE;
        case APPCOMMAND_MEDIA_PLAY: host_event("play",NULL);return TRUE;
        case APPCOMMAND_MEDIA_PAUSE: host_event("pause",NULL);return TRUE;
        case APPCOMMAND_MEDIA_NEXTTRACK:host_event("next",NULL);return TRUE;
        case APPCOMMAND_MEDIA_PREVIOUSTRACK:host_event("prev",NULL);return TRUE;
        case APPCOMMAND_MEDIA_STOP:host_event("stop",NULL);return TRUE;
        case APPCOMMAND_MEDIA_FAST_FORWARD:host_event("seekStep","forward");return TRUE;
        case APPCOMMAND_MEDIA_REWIND:host_event("seekStep","back");return TRUE;
        default:break;
        }
        break;
    case TRAY_MSG:
        if (lp==WM_LBUTTONUP) restore();
        if (lp==WM_RBUTTONUP) tray_menu();
        if (lp==WM_MBUTTONUP) host_event("toggle",NULL);
        return 0;
    case RESTORE_MSG:restore();return 0;
    }
    return DefWindowProcW(h,m,wp,lp);
}
static SRWLOCK wake_lock=SRWLOCK_INIT;
void os_wake(void) {
    AcquireSRWLockShared(&wake_lock);
    if (wake) SetEvent(wake);
    ReleaseSRWLockShared(&wake_lock);
}
void os_pump(unsigned wait_ms) {
    HANDLE event=wake;
    if (event) MsgWaitForMultipleObjectsEx(1,&event,wait_ms,QS_ALLINPUT,MWMO_INPUTAVAILABLE);
    MSG msg;
    for (unsigned n=0;n<128 && PeekMessageW(&msg,NULL,0,0,PM_REMOVE);n++) {
        if (msg.message==WM_QUIT) { host_event("quit",NULL); break; }
        TranslateMessage(&msg);
        DispatchMessageW(&msg);
    }
}
void os_present(const uint32_t *bgra,int width,int height,int x,int y,int w,int h) {
    if (!win || !bgra || width<1 || height<1 || w<1 || h<1 || IsIconic(win) || !IsWindowVisible(win)) return;
    BITMAPINFO info={0};
    info.bmiHeader=(BITMAPINFOHEADER){.biSize=sizeof(BITMAPINFOHEADER),.biWidth=width,.biHeight=-height,
        .biPlanes=1,.biBitCount=32,.biCompression=BI_RGB};
    HDC dc=GetDC(win);
    if (!dc) return;
    if (w!=width || h!=height) IntersectClipRect(dc,x,y,x+w,y+h);
    SetDIBitsToDevice(dc,0,0,width,height,0,0,0,height,bgra,&info,DIB_RGB_COLORS);
    ReleaseDC(win,dc);
}
void os_cursor(int type) {
    cursor=LoadCursorW(NULL,type==1?IDC_HAND:type==2?IDC_IBEAM:IDC_ARROW);
    if (over) SetCursor(cursor);
}
void os_destroy(void) {
    if (win) {
        show_tray(0);
        HWND h=win; win=NULL;
        DestroyWindow(h);
    }
    UnregisterClassW(CLASS_NAME,GetModuleHandleW(NULL));
    AcquireSRWLockExclusive(&wake_lock);
    if (wake) { CloseHandle(wake); wake=NULL; }
    ReleaseSRWLockExclusive(&wake_lock);
    if (com_ready) { CoUninitialize(); com_ready=0; }
    if (instance) { CloseHandle(instance); instance=NULL; }
}
int os_create(void) {
    instance=CreateMutexW(NULL,FALSE,MUTEX_NAME);
    if (!instance) return -1;
    if (GetLastError()==ERROR_ALREADY_EXISTS) {
        HWND other=FindWindowW(CLASS_NAME,NULL);
        if (other) {
            DWORD pid=0; GetWindowThreadProcessId(other,&pid);
            if (pid) AllowSetForegroundWindow(pid);
            PostMessageW(other,RESTORE_MSG,0,0);
        }
        CloseHandle(instance); instance=NULL; return 0;
    }
    com_ready=SUCCEEDED(CoInitializeEx(NULL,COINIT_APARTMENTTHREADED|COINIT_DISABLE_OLE1DDE));
    SetCurrentProcessExplicitAppUserModelID(L"ExtraTools.YandexMusicBLD");
    HINSTANCE app=GetModuleHandleW(NULL);
    icon=LoadIconW(app,MAKEINTRESOURCEW(1));
    if (!icon) icon=LoadIconW(NULL,IDI_APPLICATION);
    os_cursor(0);
    WNDCLASSEXW wc={.cbSize=sizeof wc,.style=CS_DBLCLKS,.lpfnWndProc=window_proc,
        .hInstance=app,.hIcon=icon,.hCursor=cursor,.hbrBackground=GetStockObject(BLACK_BRUSH),
        .lpszClassName=CLASS_NAME,.hIconSm=icon};
    AcquireSRWLockExclusive(&wake_lock);
    wake=CreateEventW(NULL,FALSE,FALSE,NULL);
    ReleaseSRWLockExclusive(&wake_lock);
    if (!wake || !RegisterClassExW(&wc)) { os_destroy(); return -1; }
    taskbar=RegisterWindowMessageW(L"TaskbarCreated");
    HDC dc=GetDC(NULL);
    if (dc) { dpi=(UINT)GetDeviceCaps(dc,LOGPIXELSX); ReleaseDC(NULL,dc); }
    RECT r={0};
    SystemParametersInfoW(SPI_GETWORKAREA,0,&r,0);
    int w=min(px(1280),r.right-r.left), h=min(px(800),r.bottom-r.top);
    win=CreateWindowExW(WS_EX_APPWINDOW,CLASS_NAME,PRODUCT,WS_OVERLAPPEDWINDOW,
        r.left+(r.right-r.left-w)/2,r.top+(r.bottom-r.top-h)/2,w,h,NULL,NULL,app,NULL);
    if (!win) { os_destroy(); return -1; }
    /* Older Windows 10 builds predate GetDpiForWindow. */
    UINT (WINAPI *getdpi)(HWND)=(void*)GetProcAddress(GetModuleHandleW(L"user32.dll"),"GetDpiForWindow");
    if (getdpi && getdpi(win)) dpi=getdpi(win);
    MARGINS edges={1,1,1,1};
    DwmExtendFrameIntoClientArea(win,&edges);
    BOOL dark=TRUE;
    DwmSetWindowAttribute(win,20,&dark,sizeof dark);
    DragAcceptFiles(win,TRUE);
    show_tray(1);
    resize(win);
    ShowWindow(win,SW_SHOW);
    UpdateWindow(win);
    return 1;
}
