"""Private, write-only Linux WSGI endpoint for YandexMusicBLD diagnostics."""
import argparse
import codecs
import fcntl
import os
import re
import secrets
import stat
import time
import zlib
from contextlib import contextmanager
from http import HTTPStatus
from pathlib import Path

PATH = "/v1/diagnostics"
HEADER = "# YandexMusicBLD · Журнал событий · МСК (UTC+03:00)\n".encode("utf-8")
LIMIT = 100_000_000
# Legacy UTC timestamps can grow by 9 bytes per 60-byte or longer row.
# Leave room for that conversion, the header, pinned crash and summary.
INFLATED_LIMIT = 116_000_000
CHUNK = 64 * 1024
RECEIPT = re.compile(r"[0-9a-f]{16}\.txt\.gz")
PENDING = re.compile(r"\.incoming-[0-9a-f]{16}")
VERSION = re.compile(r"[0-9][0-9A-Za-z.+_-]{0,63}")


class Refused(Exception):
    def __init__(self, status):
        self.status = status


def _copy_verified(source, output, size, limit):
    """Keep the original gzip bytes. Decode bounded chunks to verify CRC and text."""
    stream = zlib.decompressobj(16 + zlib.MAX_WBITS)
    utf8 = codecs.getincrementaldecoder("utf-8")()
    expanded = 0
    while size:
        wanted = min(size, CHUNK)
        try:
            chunk = source.read(wanted)
        except (OSError, EOFError, ValueError):
            raise Refused(400) from None
        if not chunk or len(chunk) > wanted:
            raise Refused(400)
        size -= len(chunk)
        output.write(chunk)
        while chunk:
            text = stream.decompress(chunk, min(CHUNK, limit - expanded + 1))
            if stream.unused_data or (stream.eof and size):
                raise Refused(400)  # No padding, trailing bytes or extra members.
            if expanded + len(text) > limit:
                raise Refused(413)
            if expanded < len(HEADER):
                expected = HEADER[expanded:expanded + len(text)]
                if not text.startswith(expected):
                    raise Refused(400)
            utf8.decode(text)
            expanded += len(text)
            chunk = stream.unconsumed_tail
    if not stream.eof or expanded < len(HEADER):
        raise Refused(400)
    utf8.decode(b"", final=True)


class Receiver:
    def __init__(self, directory, *, max_files=512, max_bytes=1_000_000_000,
                 reserve_bytes=256_000_000, keep_seconds=7 * 86400,
                 compressed_limit=LIMIT, inflated_limit=INFLATED_LIMIT):
        if not (0 < compressed_limit <= LIMIT and 0 < inflated_limit <= INFLATED_LIMIT
                and min(max_files, max_bytes, keep_seconds) > 0 and reserve_bytes >= 0):
            raise ValueError("Invalid diagnostics storage limits")
        self.directory = Path(directory).absolute()
        self.directory.mkdir(mode=0o700, parents=True, exist_ok=True)
        self.max_files = max_files
        self.max_bytes = max_bytes
        self.reserve = reserve_bytes
        self.keep = keep_seconds
        self.compressed = compressed_limit
        self.inflated = inflated_limit
        with self._directory():
            pass

    @contextmanager
    def _directory(self):
        fd = os.open(self.directory, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
        try:
            info = os.fstat(fd)
            if info.st_uid != os.geteuid() or stat.S_IMODE(info.st_mode) != 0o700:
                raise PermissionError("Use a private storage directory owned by the service (0700)")
            yield fd
        finally:
            os.close(fd)

    @contextmanager
    def _exclusive(self):
        # A separate open file description per request makes flock work across
        # processes and threads. Closing it releases the lock, even on failure.
        with self._directory() as fd:
            try:
                fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
            except BlockingIOError:
                raise Refused(429) from None
            yield fd

    def _inventory(self, fd):
        cutoff = time.time() - self.keep
        count = total = 0
        removed = False
        with os.scandir(fd) as entries:
            for entry in entries:
                name = entry.name
                orphan = PENDING.fullmatch(name)
                if not orphan and not RECEIPT.fullmatch(name):
                    continue
                info = entry.stat(follow_symlinks=False)
                if not stat.S_ISREG(info.st_mode):
                    continue
                if orphan or info.st_mtime <= cutoff:
                    os.unlink(name, dir_fd=fd)
                    removed = True
                else:
                    count += 1
                    total += info.st_size
        if removed:
            os.fsync(fd)
        return count, total

    def cleanup(self):
        with self._exclusive() as fd:
            self._inventory(fd)

    def _store(self, source, size):
        with self._exclusive() as fd:
            count, total = self._inventory(fd)
            fs = os.fstatvfs(fd)
            blocks = (size + fs.f_frsize - 1) // fs.f_frsize
            if (count >= self.max_files or total + size > self.max_bytes
                    or (fs.f_bavail - blocks) * fs.f_frsize < self.reserve):
                raise Refused(507)

            temp = ".incoming-" + secrets.token_hex(8)
            flags = os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW
            upload = os.open(temp, flags, 0o600, dir_fd=fd)
            saved = None
            try:
                with os.fdopen(upload, "wb") as target:
                    _copy_verified(source, target, size, self.inflated)
                    target.flush()
                    os.fsync(target.fileno())
                # link() atomically publishes only a verified file and cannot
                # overwrite a previous receipt, even on a random ID collision.
                for _ in range(8):
                    receipt = secrets.token_hex(8)
                    try:
                        os.link(temp, receipt + ".txt.gz", src_dir_fd=fd, dst_dir_fd=fd,
                                follow_symlinks=False)
                    except FileExistsError:
                        continue
                    saved = receipt + ".txt.gz"
                    break
                else:
                    raise Refused(507)
                os.unlink(temp, dir_fd=fd)
                temp = None
                os.fsync(fd)
            except OSError:
                # Never leave an unacknowledged receipt on a failed commit.
                if saved is not None:
                    os.unlink(saved, dir_fd=fd)
                    os.fsync(fd)
                raise
            finally:
                if temp is not None:
                    os.unlink(temp, dir_fd=fd)
            return receipt.encode("ascii")

    def _receive(self, env):
        if env.get("PATH_INFO") != PATH or env.get("QUERY_STRING"):
            raise Refused(404)
        if env.get("REQUEST_METHOD") != "POST":
            raise Refused(405)
        if (env.get("CONTENT_TYPE", "").lower() != "application/gzip"
                or env.get("HTTP_CONTENT_ENCODING")):
            raise Refused(415)
        if env.get("HTTP_TRANSFER_ENCODING") or not VERSION.fullmatch(env.get("HTTP_X_BLD_VERSION", "")):
            raise Refused(400)
        length = env.get("CONTENT_LENGTH", "")
        if not length:
            raise Refused(411)
        if not re.fullmatch(r"[0-9]+", length):
            raise Refused(400)
        length = length.lstrip("0")
        if not length:
            raise Refused(400)
        if len(length) > 9 or int(length) > self.compressed:
            raise Refused(413)
        return self._store(env["wsgi.input"], int(length))

    def __call__(self, environ, start_response):
        payload = b""
        try:
            payload = self._receive(environ)
            status = 201
        except Refused as exc:
            status = exc.status
        except (zlib.error, UnicodeDecodeError):
            status = 400
        except OSError:
            status = 507
        headers = [("Content-Type", "text/plain"), ("Content-Length", str(len(payload))),
                   ("Cache-Control", "no-store"), ("X-Content-Type-Options", "nosniff")]
        if status == 405:
            headers.append(("Allow", "POST"))
        if status == 429:
            headers.append(("Retry-After", "30"))
        start_response(f"{status} {HTTPStatus(status).phrase}", headers)
        return [payload]


def create_app(directory=None, **limits):
    """Gunicorn factory. Test harnesses may supply their own private directory."""
    if directory is None:
        directory = os.environ.get("BLD_DIAGNOSTICS_DIR", "/var/lib/bld-diagnostics")
    return Receiver(directory, **limits)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--directory")
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument("--cleanup", action="store_true")
    args = parser.parse_args()
    app = create_app(args.directory)
    if args.cleanup:
        try:
            app.cleanup()
        except Refused as exc:
            if exc.status != 429:
                raise
            # A concurrent upload already runs the same cleanup.
        return

    # Loopback fixture only. Use a production WSGI server behind TLS in service.
    from wsgiref.simple_server import make_server, WSGIRequestHandler

    class Quiet(WSGIRequestHandler):
        def log_message(self, fmt, *values):
            pass

    with make_server("127.0.0.1", args.port, app, handler_class=Quiet) as server:
        server.serve_forever()


if __name__ == "__main__":
    main()
