"""Offline WSGI tests. All payloads are generated in memory."""
import contextlib
import gzip
import io
import os
import stat
import tempfile
import threading
import time
import unittest
import zlib
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from unittest import mock

if __package__:
    from . import receive
else:
    import receive

HEADER = "# YandexMusicBLD · Журнал событий · МСК (UTC+03:00)\n".encode()
TEXT = HEADER + "# Тестовый журнал\n".encode()
BODY = gzip.compress(TEXT, mtime=0)


def request(app, body=BODY, stream=None, **changes):
    result = {}

    def respond(status, headers):
        result["status"] = int(status.split()[0])
        result["headers"] = dict(headers)

    env = {"REQUEST_METHOD": "POST", "PATH_INFO": "/v1/diagnostics",
           "HTTP_X_BLD_VERSION": "0.1.1cbt9", "CONTENT_TYPE": "application/gzip",
           "CONTENT_LENGTH": str(len(body)), "wsgi.input": stream or io.BytesIO(body)}
    env.update(changes)
    payload = b"".join(app(env, respond))
    assert len(payload) == int(result["headers"]["Content-Length"])
    return result["status"], payload, result["headers"]


class ReceiverTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.directory = Path(tmp.name) / "reports"
        self.app = self.receiver()

    def receiver(self, **limits):
        limits.setdefault("reserve_bytes", 0)
        return receive.create_app(self.directory, **limits)

    def test_exact_bytes_permissions_and_privacy(self):
        sink = io.StringIO()
        with contextlib.redirect_stderr(sink), contextlib.redirect_stdout(sink):
            status, body, headers = request(
                self.app, REMOTE_ADDR="192.0.2.1",
                HTTP_CONTENT_DISPOSITION='attachment; filename="../../malicious"',
                **{"wsgi.errors": sink})
        self.assertEqual(status, 201)
        self.assertEqual(headers["Content-Type"], "text/plain")
        self.assertEqual(headers["Cache-Control"], "no-store")
        self.assertRegex(body, rb"^[0-9a-f]{16}\Z")
        path = self.directory / (body.decode() + ".txt.gz")
        self.assertEqual(list(self.directory.iterdir()), [path])
        self.assertEqual(path.read_bytes(), BODY)
        self.assertEqual(stat.S_IMODE(path.stat().st_mode), 0o600)
        self.assertEqual(stat.S_IMODE(self.directory.stat().st_mode), 0o700)
        self.assertEqual(sink.getvalue(), "")
        self.assertEqual(request(self.app, REQUEST_METHOD="GET")[0], 405)
        self.assertEqual(request(self.app, PATH_INFO="/" + path.name)[0], 404)

    def test_metadata_rejected_before_body(self):
        for status, changes in [
                (405, dict(REQUEST_METHOD="GET")), (405, dict(REQUEST_METHOD="HEAD")),
                (404, dict(PATH_INFO="/")), (404, dict(QUERY_STRING="x=1")),
                (415, dict(CONTENT_TYPE="application/octet-stream")),
                (415, dict(HTTP_CONTENT_ENCODING="gzip")), (400, dict(HTTP_TRANSFER_ENCODING="chunked")),
                (400, dict(HTTP_X_BLD_VERSION="")), (400, dict(HTTP_X_BLD_VERSION="../../x")),
                (411, dict(CONTENT_LENGTH="")), (400, dict(CONTENT_LENGTH="-1")),
                (400, dict(CONTENT_LENGTH="0")), (400, dict(CONTENT_LENGTH="1,2")),
                (413, dict(CONTENT_LENGTH="100000001")), (413, dict(CONTENT_LENGTH="9"*10000))]:
            with self.subTest(status=status, fields=tuple(changes)):
                source = mock.Mock()
                code, payload, headers = request(self.app, stream=source, **changes)
                self.assertEqual((code, payload), (status, b""))
                source.read.assert_not_called()
                if status == 405:
                    self.assertEqual(headers["Allow"], "POST")
        self.assertFalse(list(self.directory.iterdir()))

    def test_gzip_and_utf8_errors(self):
        corrupt = bytearray(BODY)
        corrupt[-8] ^= 1
        for data in [b"not gzip", gzip.compress(b""), gzip.compress(HEADER[:-1]),
                     gzip.compress(HEADER.lower()), gzip.compress(HEADER + b"\xe2"),
                     gzip.compress(HEADER + b"\xff"), BODY[:-1], BODY + b"\x00",
                     BODY + BODY, bytes(corrupt), zlib.compress(TEXT)]:
            with self.subTest(index=len(data)):
                self.assertEqual(request(self.app, data)[:2], (400, b""))
                self.assertFalse(list(self.directory.iterdir()))
        self.assertEqual(request(self.app, CONTENT_LENGTH=str(len(BODY)+7))[0], 400)
        dropped = mock.Mock()
        dropped.read.side_effect = [BODY[:15], ConnectionResetError()]
        self.assertEqual(request(self.app, stream=dropped)[0], 400)
        self.assertFalse(list(self.directory.iterdir()))

    def test_fragmented_header_and_split_multibyte_text(self):
        class Fragmented(io.BytesIO):
            def read(self, size):
                if not 0 < size <= receive.CHUNK:
                    raise AssertionError("unbounded read")
                return super().read(min(1, size))
        raw = HEADER + b"x"*(receive.CHUNK-len(HEADER)-1) + "ж".encode()
        payload = gzip.compress(raw)
        self.assertEqual(request(self.app, payload, Fragmented(payload))[0], 201)
        self.assertEqual(request(self.app, payload + BODY, Fragmented(payload + BODY))[0], 400)

    def test_both_limits(self):
        # Check the exact decimal wire boundary at admission. The separate
        # streaming checks below exercise actual payloads and archive integrity.
        with mock.patch.object(self.app, "_store", return_value=b"0123456789abcdef") as store:
            self.assertEqual(request(self.app, CONTENT_LENGTH="100000000")[0], 201)
            self.assertEqual(store.call_args.args[1], 100_000_000)
            self.assertEqual(request(self.app, CONTENT_LENGTH="100000001")[0], 413)
            store.assert_called_once()
        with self.assertRaises(ValueError):
            self.receiver(compressed_limit=100_000_001)
        with self.assertRaises(ValueError):
            self.receiver(inflated_limit=116_000_001)
        exact = self.receiver(inflated_limit=len(TEXT), compressed_limit=len(BODY))
        self.assertEqual(request(exact)[0], 201)
        self.assertEqual(request(self.receiver(compressed_limit=len(BODY)-1))[0], 413)
        self.assertEqual(request(self.receiver(inflated_limit=len(TEXT)-1))[0], 413)
        self.assertEqual(len(list(self.directory.iterdir())), 1)

    def test_large_expansion_streamed(self):
        # Exercise the actual production ceiling without allocating a 116 MB string.
        def packed(length):
            writer = zlib.compressobj(1, wbits=31)
            data = bytearray(writer.compress(HEADER))
            part = b"0"*65536
            n, rest = divmod(length-len(HEADER), len(part))
            for _ in range(n):
                data.extend(writer.compress(part))
            data.extend(writer.compress(part[:rest]))
            data.extend(writer.flush())
            return bytes(data)
        self.assertEqual(request(self.app, packed(116_000_000))[0], 201)
        self.assertEqual(request(self.app, packed(116_000_001))[0], 413)
        self.assertEqual(len(list(self.directory.iterdir())), 1)

    def test_quotas_and_expiry(self):
        one = self.receiver(max_files=1, keep_seconds=60)
        self.assertEqual(request(one)[0], 201)
        original = next(self.directory.iterdir())
        self.assertEqual(request(one)[0], 507)
        self.assertEqual(request(self.receiver(max_bytes=len(BODY)*2-1))[0], 507)
        self.assertEqual(request(self.receiver(reserve_bytes=1<<62))[0], 507)
        self.assertEqual(original.read_bytes(), BODY)
        past = time.time() - 70
        os.utime(original, (past, past))
        self.assertEqual(request(one)[0], 201)
        self.assertFalse(original.exists())
        self.assertEqual(len(list(self.directory.iterdir())), 1)

    def test_cleanup_confined_to_owned_names(self):
        orphan = self.directory / (".incoming-" + "0"*16)
        unrelated = self.directory / "keep.txt.gz"
        link = self.directory / ("a"*16 + ".txt.gz")
        unrelated.write_bytes(b"untouched")
        orphan.touch()
        link.symlink_to(unrelated)
        with mock.patch.object(receive.os, "fsync", wraps=os.fsync) as sync:
            self.app.cleanup()
            sync.assert_called_once()
        self.assertFalse(orphan.exists())
        self.assertTrue(link.is_symlink())
        self.assertEqual(unrelated.read_bytes(), b"untouched")
        for mode in (0o755, 0o500):
            self.directory.chmod(mode)
            with self.assertRaises(PermissionError):
                self.receiver()
            self.assertEqual(request(self.app)[0], 507)
        self.directory.chmod(0o700)

    def test_collision_and_storage_failure(self):
        prior = self.directory / ("a"*16 + ".txt.gz")
        prior.write_bytes(b"untouched")
        with mock.patch.object(receive.secrets, "token_hex", side_effect=["b"*16, "a"*16, "c"*16]):
            self.assertEqual(request(self.app)[:2], (201, b"c"*16))
        self.assertEqual(prior.read_bytes(), b"untouched")
        before = set(self.directory.iterdir())
        for effects in ([OSError()], [None, OSError(), None]):
            with mock.patch.object(receive.os, "fsync", side_effect=effects) as sync:
                self.assertEqual(request(self.app)[0], 507)
                self.assertEqual(sync.call_count, len(effects))
            self.assertEqual(set(self.directory.iterdir()), before)

    def test_concurrent_uploads_and_cleanup(self):
        ready, resume = threading.Event(), threading.Event()

        class Paused(io.BytesIO):
            def read(self, size):
                ready.set()
                if not resume.wait(5):
                    raise AssertionError("upload stalled")
                return super().read(size)

        other = self.receiver()
        with ThreadPoolExecutor(max_workers=1) as pool:
            first = pool.submit(request, self.app, BODY, Paused(BODY))
            try:
                self.assertTrue(ready.wait(5))
                self.assertFalse(list(self.directory.glob("*.txt.gz")))
                status, _, headers = request(other)
                self.assertEqual(status, 429)
                self.assertEqual(headers["Retry-After"], "30")
                with self.assertRaises(receive.Refused) as refused:
                    other.cleanup()
                self.assertEqual(refused.exception.status, 429)
            finally:
                resume.set()
            self.assertEqual(first.result(timeout=5)[0], 201)
        self.assertEqual(request(other)[0], 201)
        self.assertEqual(len(list(self.directory.iterdir())), 2)


if __name__ == "__main__":
    unittest.main()
