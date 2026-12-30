#!/usr/bin/env python3
"""Exercise the Android transport and production WSGI receiver on loopback only."""
import gzip
from http.client import HTTPSConnection
import re
import ssl
import struct
import subprocess
import sys
import tempfile
import threading
import zlib
from pathlib import Path
from wsgiref.simple_server import make_server, WSGIRequestHandler

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
from server.receive import create_app, HEADER


class Quiet(WSGIRequestHandler):
    def log_message(self, fmt, *args):
        pass


def exact_body(size):
    # Deterministic stored DEFLATE blocks make an exact gzip length possible
    # without keeping either the 100 MB payload or the response in memory.
    yield bytes.fromhex("1f8b08000000000000ff")
    blocks = (size - 18 + 65539) // 65540
    total = size - 18 - 5 * blocks
    left, crc = total, 0
    for i in range(blocks):
        n = min(left, 65535)
        data = (HEADER if not i else b"").ljust(n, b"\n")
        left -= n
        crc = zlib.crc32(data, crc)
        yield struct.pack("<BHH", int(left == 0), n, n ^ 0xffff)
        yield data
    assert left == 0
    yield struct.pack("<II", crc, total)


def probe_boundary(port, pem, store):
    context = ssl.create_default_context(cafile=str(pem))
    for length in (100_000_000, 100_000_001):
        http = HTTPSConnection("127.0.0.1", port, context=context, timeout=100)
        try:
            http.putrequest("POST", "/v1/diagnostics")
            http.putheader("Content-Type", "application/gzip")
            http.putheader("X-BLD-Version", "0.1.1")
            http.putheader("Content-Length", str(length))
            http.endheaders()
            if length == 100_000_000:
                sent = 0
                for chunk in exact_body(length):
                    http.send(chunk)
                    sent += len(chunk)
                assert sent == length
            # The larger declared size must be refused before reading a byte.
            response = http.getresponse()
            receipt = response.read().decode("ascii")
            if length == 100_000_000:
                assert response.status == 201 and re.fullmatch("[0-9a-f]{16}", receipt)
                assert (store / (receipt + ".txt.gz")).stat().st_size == length
            else:
                assert response.status == 413 and not receipt
            print(f"PASS {length} bytes HTTP {response.status}")
        finally:
            http.close()


def run():
    with tempfile.TemporaryDirectory(prefix="bld-tls-") as work:
        root = Path(work)
        cert, key = root / "cert.pem", root / "key.pem"
        subprocess.run(["openssl", "req", "-x509", "-nodes", "-newkey", "rsa:2048",
                        "-days", "1", "-subj", "/CN=127.0.0.1",
                        "-addext", "subjectAltName=IP:127.0.0.1", "-keyout", key,
                        "-out", cert], check=True, stderr=subprocess.DEVNULL)
        java = ("ReportUpload", "LogStore", "TraceLine", "LogEvent", "LogExport")
        subprocess.run(["javac", "--release", "11", "-d", root, "tests/ReportTlsTest.java",
                        *[f"android/java/{name}.java" for name in java]], cwd=ROOT, check=True)
        store = root / "inbox"
        receiver = create_app(store, reserve_bytes=0)
        calls = []

        def observe(environ, start):
            calls.append((environ.get("HTTP_AUTHORIZATION"), environ.get("HTTP_COOKIE"),
                          environ.get("HTTP_X_BLD_VERSION")))
            return receiver(environ, start)

        ssl_context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        ssl_context.load_cert_chain(cert, key)
        with make_server("127.0.0.1", 0, observe, handler_class=Quiet) as httpd:
            httpd.socket = ssl_context.wrap_socket(httpd.socket, server_side=True)
            server = threading.Thread(target=httpd.serve_forever, daemon=True)
            server.start()
            try:
                subprocess.run(["java", "-Xmx32m", "-cp", root,
                                "app.local.yandexmusicbld.ReportTlsTest", root, str(httpd.server_port)],
                               check=True, timeout=150)
                receipt = (root / "receipt").read_text()
                assert re.fullmatch("[0-9a-f]{16}", receipt)
                payload = gzip.decompress((store / (receipt + ".txt.gz")).read_bytes())
                assert payload == (root / "local.txt").read_bytes()
                assert payload.count(b" play_move_ms next ") == 1800 and b"NEVER_EXPORT_ME" not in payload
                assert calls == [(None, None, "0.1.1cbt9")]
                print("PASS HTTPS, 1800 rows, exact TXT match, redaction, single POST, no credentials")
                probe_boundary(httpd.server_port, cert, store)
                assert len(list(store.glob("*.txt.gz"))) == 2 and len(calls) == 3
            finally:
                httpd.shutdown()
                server.join()


if __name__ == "__main__":
    run()
