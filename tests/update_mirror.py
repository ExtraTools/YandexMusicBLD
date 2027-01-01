"""Loopback-only GET integration test for Android update and notice mirrors."""
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
import ssl,subprocess,tempfile,threading
from pathlib import Path
from email.utils import formatdate

repo=Path(__file__).resolve().parents[1]
sample=bytes(range(256))*1024
bad=[]
paths=set()
class Get(BaseHTTPRequestHandler):
    def log_message(self,*a):pass
    def do_GET(self):
        fixture,_,path=self.path[1:].partition('/v1/updates/')
        if not path or fixture=='forbidden' or any(self.headers.get(k) for k in ('Cookie','Authorization','X-BLD-Version','Referer')):
            bad.append(self.path)
        paths.add(path)
        if path.startswith("files/"):body=sample
        elif path=="releases.json":body=b"[1]"
        else:body=b'{"enabled":false}'
        if fixture=="badutf":body=b"\xff"
        if fixture=="badjson":body=b"!"
        if fixture=="badsha":body=bytes(len(body))
        if fixture=="extra":body+=b"."
        if fixture=="large":body=b"x"*1000
        self.send_response({"missing":404,"redirect":302}.get(fixture,200))
        if fixture=="redirect":self.send_header("Location","/forbidden/v1/updates/releases.json")
        self.send_header("Content-Length",str(len(body)))
        self.send_header("Last-Modified",formatdate(usegmt=True))
        self.end_headers()
        try:self.wfile.write(body[:-1] if fixture=="partial" else body)
        except (BrokenPipeError,ConnectionResetError,ssl.SSLError):pass

def main():
    with tempfile.TemporaryDirectory(prefix="bld-get-") as work:
        root=Path(work)
        def run(*cmd):subprocess.run(cmd,check=True,cwd=root,timeout=60)
        (root/"sample").write_bytes(sample)
        for name in ['pair','other']:
            run("openssl","req","-new","-x509","-sha256","-newkey","ec","-pkeyopt","ec_paramgen_curve:prime256v1",
                "-nodes","-days","2","-keyout",name+".key","-out",name+".pem","-subj","/CN=93.184.216.34",
                "-addext","subjectAltName=IP:93.184.216.34,IP:127.0.0.1","-addext","basicConstraints=critical,CA:FALSE")
            run("openssl","x509","-in",name+".pem","-outform","DER","-out",name+".der")
        classes=("ReportUpload","UpdateMirror","UpdatePatch","BoundedBody")
        run("javac","--release","11","-d",root,repo/"tests/UpdateMirrorTest.java",*[repo/f"android/java/{s}.java" for s in classes])
        context=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.load_cert_chain(root/"pair.pem",root/"pair.key")
        with ThreadingHTTPServer(("127.0.0.1",0),Get) as server:
            server.socket=context.wrap_socket(server.socket,server_side=True)
            th=threading.Thread(target=server.serve_forever,daemon=True);th.start()
            try:run("java","-cp",root,"app.local.yandexmusicbld.UpdateMirrorTest",root,str(server.server_port))
            finally:server.shutdown();th.join()
        assert not bad,bad
        assert {"releases.json","announcement-v2.json"}<=paths and len(paths)==4,paths

if __name__=="__main__":main()
