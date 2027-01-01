"""Private loopback only. No account data, certificates or persistent fixtures."""
import os
import socketserver
import subprocess
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


class HTTP(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        try:
            if self.command == "POST":
                payload = self.rfile.read(int(self.headers["Content-Length"]))
                if self.path != "/post" or payload != b"test=yes":
                    raise ValueError("unexpected POST")
                self.server.post_received = True
            if self.headers.get("X-Test") != "localhost":
                raise ValueError("missing test header")
            if self.path in ("/headers", "/post", "/timeout"):
                time.sleep(2)
            if self.path == "/redirect":
                self.send_response(302)
                self.send_header("Location", "https://example.invalid/")
                self.end_headers()
                return
            self.send_response(200)
            self.send_header("Content-Length", "150000" if self.path == "/oversize" else "100000")
            self.end_headers()
            if self.path == "/trickle":
                for _ in range(10):
                    self.wfile.write(b"A" * 10000)
                    time.sleep(.1)
                return
            self.wfile.write(b"A" * 32768)
            if self.path == "/short":
                return
            if self.path in ("/stall", "/idle"):
                time.sleep(2 if self.path == "/stall" else 15)
            self.wfile.write(b"A" * 67232)
        except (BrokenPipeError, ConnectionResetError):
            pass

    do_POST = do_GET


class Handshake(socketserver.BaseRequestHandler):
    def handle(self):
        # Both secure attempts must start with a TLS handshake. The first
        # deliberately stalls. The second sends a plaintext HTTP response.
        if self.request.recv(1) != b"\x16":
            self.server.invalid = True
            return
        self.server.handshakes += 1
        if self.server.handshakes == 1:
            time.sleep(2)
        else:
            self.request.sendall(b"HTTP/1.1 200 OK\r\nContent-Length: 1\r\n\r\nA")


class TCP(socketserver.ThreadingTCPServer):
    daemon_threads = True


with TCP(("127.0.0.1", 443), Handshake) as secure, ThreadingHTTPServer(("127.0.0.1", 0), HTTP) as http:
    secure.handshakes = 0
    secure.invalid = http.post_received = False
    for srv in (secure, http):
        threading.Thread(target=srv.serve_forever, daemon=True).start()
    env = os.environ.copy()
    env.pop("TMPDIR", None)
    subprocess.run([env["WINELOADER"], "build/test.exe", str(http.server_port)],
                   env=env, timeout=100, check=True)
    if secure.invalid or secure.handshakes < 2 or not http.post_received:
        raise SystemExit("missing POST or TLS handshake")
    print("PASS WinHTTP loopback")
