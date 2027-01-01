#ifndef PC_LOCAL_H
#define PC_LOCAL_H
#include <stdio.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#ifdef _WIN32
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>
#include <io.h>
#define pc_tell _ftelli64
#define pc_seek _fseeki64
#else
#include <sys/stat.h>
#define pc_seek fseeko
#define pc_tell ftello
#endif

static FILE *pc_local_file(const char *path) {
    if (!path || !*path) return NULL;
#ifdef _WIN32
    int len = MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, path, -1, NULL, 0);
    if (!len || len > 32768) return NULL;
    wchar_t *wide = malloc(len * sizeof *wide);
    if (!wide) return NULL;
    FILE *f = NULL;
    if (MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, path, -1, wide, len))
        f = _wfopen(wide, L"rb");
    free(wide);
    if (f && GetFileType((HANDLE)_get_osfhandle(_fileno(f))) != FILE_TYPE_DISK) {
        fclose(f);
        return NULL;
    }
    return f;
#else
    struct stat s;
    if (stat(path, &s) || !S_ISREG(s.st_mode)) return NULL;
    return fopen(path, "rb");
#endif
}
#endif
