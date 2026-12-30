#!/usr/bin/env python3
"""Exercise the Android transport and production WSGI receiver on loopback only."""
import gzip
from contextlib import ExitStack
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


def probe_pair(root, receiver, calls):
    def openssl(*command):
        subprocess.run(["openssl", *command], cwd=root, check=True, stdout=subprocess.DEVNULL,
                       stderr=subprocess.DEVNULL, timeout=30)

    def issue(name, serial, names, key="pair.key"):
        openssl("req", "-new", "-x509", "-key", key, "-sha256", "-set_serial", str(serial),
                "-days", "825", "-subj", "/CN=93.184.216.34", "-addext", "subjectAltName="+names,
                "-addext", "basicConstraints=critical,CA:FALSE", "-addext", "keyUsage=critical,digitalSignature",
                "-addext", "extendedKeyUsage=serverAuth",
                "-out", name+".pem")

    for key, curve in (("pair.key", "prime256v1"), ("other.key", "secp384r1")):
        openssl("ecparam", "-name", curve, "-genkey", "-noout", "-out", key)
    addresses = "IP:93.184.216.34,IP:127.0.0.1"
    issue("pair", 1, addresses)
    issue("reissued", 2, addresses)
    issue("public-only", 3, "IP:93.184.216.34")
    issue("dns", 4, "DNS:93.184.216.34,IP:127.0.0.1")
    issue("other-curve", 5, addresses, "other.key")
    (root / "index").touch()
    (root / "serial").write_text("07\n")
    (root / "expired.cnf").write_text(
        "[ca]\ndefault_ca=test\n[test]\ndatabase=index\nserial=serial\nnew_certs_dir=.\n"
        "default_md=sha256\npolicy=subject\nx509_extensions=ext\n[subject]\ncommonName=supplied\n"
        "[ext]\nsubjectAltName="+addresses+"\n")
    openssl("req", "-new", "-key", "pair.key", "-subj", "/CN=93.184.216.34", "-out", "expired.csr")
    openssl("ca", "-batch", "-selfsign", "-keyfile", "pair.key", "-config", "expired.cnf",
            "-startdate", "200101000000Z", "-enddate", "210101000000Z",
            "-in", "expired.csr", "-out", "expired.pem")
    for name in ("pair", "public-only", "dns", "other-curve", "expired"):
        openssl("x509", "-in", name+".pem", "-outform", "DER", "-out", name+".der")
    der = (root / "pair.der").read_bytes()
    (root / "trailing.der").write_bytes(der+b"x")
    (root / "not-self-signed.der").write_bytes(der[:-1]+bytes([der[-1] ^ 1]))
    start = len(calls)
    with ExitStack() as stack:
        ports = []
        for name in ("pair", "reissued", "public-only"):
            context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
            context.load_cert_chain(root / (name+".pem"), root / "pair.key")
            srv = stack.enter_context(make_server("127.0.0.1", 0, receiver, handler_class=Quiet))
            srv.socket = context.wrap_socket(srv.socket, server_side=True)
            thread = threading.Thread(target=srv.serve_forever, daemon=True)
            thread.start()
            stack.callback(thread.join)
            stack.callback(srv.shutdown)
            ports.append(str(srv.server_port))
        subprocess.run(["java", "-Xmx32m", "-cp", root, "app.local.yandexmusicbld.ReportPairTest",
                        root, *ports], check=True, timeout=60)
    assert calls[start:] == [(None, None, "0.1.1")], "unexpected request reached HTTP"
    print("PASS BLD1 IPv4, port 8443, EC certificate, exact DER, validity, SAN, default hostname checks")


def run():
    with tempfile.TemporaryDirectory(prefix="bld-tls-") as work:
        root = Path(work)
        cert, key = root / "cert.pem", root / "key.pem"
        subprocess.run(["openssl", "req", "-x509", "-nodes", "-newkey", "rsa:2048",
                        "-days", "1", "-subj", "/CN=127.0.0.1",
                        "-addext", "subjectAltName=IP:127.0.0.1", "-keyout", key,
                        "-out", cert], check=True, stderr=subprocess.DEVNULL)
        java = ("ReportUpload", "LogStore", "TraceLine", "LogEvent", "LogExport")
        subprocess.run(["javac", "--release", "11", "-d", root, "tests/ReportTlsTest.java", "tests/ReportPairTest.java",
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
                assert calls == [(None, None, "0.1.1cbt10p1")]
                print("PASS HTTPS, 1800 rows, exact TXT match, redaction, single POST, no credentials")
                probe_boundary(httpd.server_port, cert, store)
                assert len(list(store.glob("*.txt.gz"))) == 2 and len(calls) == 3
                probe_pair(root, observe, calls)
            finally:
                httpd.shutdown()
                server.join()


if __name__ == "__main__":
    run()
