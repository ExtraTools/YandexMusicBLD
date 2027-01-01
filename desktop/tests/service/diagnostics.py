"""Private, local acceptance test for the desktop diagnostics receiver."""
from pathlib import Path
import base64, gzip, hashlib, io, os, socket, ssl, subprocess, sys, threading
from http.server import BaseHTTPRequestHandler, HTTPServer
sys.path.insert(0,str(Path(__file__).resolve().parents[3]))
from server.receive import Receiver, HEADER

assert {n for i,n in socket.if_nameindex()}=={'lo'}
os.environ['NO_PROXY']=os.environ['no_proxy']='*'
subprocess.run(['./journal'],check=True)
original=Path('BLD-diagnostics.txt').read_bytes()
assert original.startswith(HEADER) and original.count(b'\n')==2050
assert b'FLAC' in original and b'orpheus' not in original
assert gzip.decompress(Path('diagnostics.gz').read_bytes())==original
assert not Path('BLD-diagnostics.txt').stat().st_mode & 0o077
subprocess.run(['./journal','reload'],check=True)
assert b'FLAC' in Path('BLD-diagnostics.txt').read_bytes()
Path('events-v1.bin').write_bytes(b'unknown-record-and-personal-data')
subprocess.run(['./journal','reload'],check=True)
assert b'personal-data' not in Path('BLD-diagnostics.txt').read_bytes()
print('PASS concurrent ring, snapshots, opt-in, export, reload, malformed journal')
subprocess.run(['openssl','req','-x509','-newkey','ec','-pkeyopt','ec_paramgen_curve:prime256v1',
                '-nodes','-days','1','-subj','/CN=127.0.0.1','-addext','subjectAltName=IP:127.0.0.1',
                '-addext','extendedKeyUsage=serverAuth','-addext','basicConstraints=CA:FALSE',
                '-addext','keyUsage=digitalSignature','-keyout','cert.key','-out','cert.pem'],
               check=True,stderr=subprocess.DEVNULL)
der=subprocess.check_output(['openssl','pkey','-in','cert.key','-pubout','-outform','der'])
pin='sha256//'+base64.b64encode(hashlib.sha256(der).digest()).decode()
receiver=Receiver('received',reserve_bytes=0)
requests=[]
errors=[]
class Server(HTTPServer):
    def handle_error(self,request,client_address):
        # Propagate failures from the server thread into the test result.
        errors.append(sys.exc_info()[1])

class Handler(BaseHTTPRequestHandler):
    def log_message(self,*args):pass
    def handle(self):
        try:
            super().handle()
        except (BrokenPipeError,ConnectionResetError,ssl.SSLEOFError):
            # A client refusing the pin may abort after the TLS handshake
            # before sending any HTTP request. No POST may reach this case.
            if mode!='bad-pin' or getattr(self,'command',None) is not None:
                raise
    def do_POST(self):
        requests.append(self.path)
        assert self.path=='/v1/diagnostics'
        for key in ('Authorization','Cookie','Content-Encoding','Transfer-Encoding','X-Yandex-Music-Device'):
            assert key not in self.headers
        version=self.headers['X-BLD-Version']
        assert version=='0.2.1.1-linux-22'
        data=self.rfile.read(int(self.headers['Content-Length']))
        assert gzip.decompress(data)==original
        status=[];url=None
        if mode=='store':
            env={'PATH_INFO':self.path,'REQUEST_METHOD':'POST','CONTENT_TYPE':self.headers['Content-Type'],
                 'HTTP_X_BLD_VERSION':version,'CONTENT_LENGTH':self.headers['Content-Length'],'wsgi.input':io.BytesIO(data)}
            body=b''.join(receiver(env,lambda code,headers:status.append(int(code.split()[0]))))
            assert status==[201] and gzip.decompress(Path('received',body.decode()+'.txt.gz').read_bytes())==original
        else:
            status=[{'redirect':302,'wrong':200,'malformed':201,'rate':429}[mode]]
            url=origin+'/elsewhere' if mode=='redirect' else None
            body=b'0123456789abcdef' if mode!='malformed' else b'0123456789abcdeg'
        self.send_response(status[0])
        if url:self.send_header('Location',url)
        self.send_header('Content-Length',str(len(body)));self.end_headers();self.wfile.write(body)
with Server(('127.0.0.1',0),Handler) as server:
    ctx=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.load_cert_chain('cert.pem','cert.key')
    server.socket=ctx.wrap_socket(server.socket,server_side=True)
    origin=f'https://127.0.0.1:{server.server_port}'
    thread=threading.Thread(target=server.serve_forever,daemon=True);thread.start()
    try:
        for mode,code in [('store',0),('redirect',3),('wrong',3),('malformed',6),('rate',15),('bad-pin',14)]:
            check_pin=pin if mode!='bad-pin' else 'sha256//'+base64.b64encode(bytes(32)).decode()
            subprocess.run(['./journal',origin,check_pin,str(code)],timeout=40,check=True)
    finally:
        server.shutdown();thread.join()
assert not errors,errors
assert requests==['/v1/diagnostics']*5
print('PASS exact gzip/TXT match on receiver, receipt, redirect denial, status, rate limit and pin')
