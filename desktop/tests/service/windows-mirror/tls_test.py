"""Only run on isolated loopback. Ephemeral fixture credentials never leave tmpfs."""
import ssl,sys,tempfile,os,socket,threading,datetime,subprocess,ipaddress,hashlib
from pathlib import Path
from cryptography import x509
from cryptography.x509.oid import NameOID,ExtendedKeyUsageOID as EKU
from cryptography.hazmat.primitives import hashes,serialization
from cryptography.hazmat.primitives.asymmetric import ec
assert {n for i,n in socket.if_nameindex()}=={'lo'}
exe=Path('build/test.exe').resolve()
pem=serialization.Encoding.PEM
now=datetime.datetime.now(datetime.timezone.utc)
day=datetime.timedelta(days=1)
IP=x509.IPAddress(ipaddress.IPv4Address('127.0.0.1'))
DNS=x509.DNSName('localhost')
def material(name,subject='127.0.0.1',names=(IP,DNS),eku=EKU.SERVER_AUTH,ca=False,valid=(now-day,now+day),key=None):
    k=key or ec.generate_private_key(ec.SECP256R1())
    dn=x509.Name([x509.NameAttribute(NameOID.COMMON_NAME,subject)])
    b=x509.CertificateBuilder().subject_name(dn).issuer_name(dn).public_key(k.public_key()).serial_number(x509.random_serial_number()).not_valid_before(valid[0]).not_valid_after(valid[1])
    if names:b=b.add_extension(x509.SubjectAlternativeName(names),False)
    b=b.add_extension(x509.BasicConstraints(ca,None),True)
    b=b.add_extension(x509.KeyUsage(True,False,False,False,False,False,False,False,False),True)
    if eku:b=b.add_extension(x509.ExtendedKeyUsage([eku]),False)
    cert=b.sign(k,hashes.SHA256())
    Path(name+'.pem').write_bytes(cert.public_bytes(pem))
    Path(name+'.key').write_bytes(k.private_bytes(pem,serialization.PrivateFormat.PKCS8,serialization.NoEncryption()))
    return k
seen={};planned={};jobs=[];issues=[]
def server(name,sock,ctx,status,body,header):
    try:
        conn,_=sock.accept();conn.settimeout(8)
        with ctx.wrap_socket(conn,server_side=True) as tls:
            data=b''
            while b'\r\n\r\n' not in data:
                piece=tls.recv(2048)
                if not piece:return
                data+=piece
            if data.startswith(b'POST '):
                pending=50000-len(data.split(b'\r\n\r\n',1)[1])
                while pending>0:
                    piece=tls.recv(pending)
                    if not piece:return
                    data+=piece
                    pending-=len(piece)
            seen[name]=data
            tls.sendall(f'HTTP/1.1 {status}\r\nConnection: close\r\n'.encode()+header+b'\r\n')
            for i in range(0,len(body),9031):tls.sendall(body[i:i+9031])
    except (TimeoutError,ConnectionError,ssl.SSLError,OSError):pass
    finally:sock.close()
def case(name,peer='valid',anchor=None,host='127.0.0.1',kind='updates',expect=0,send=True,status='200 OK',body=b'[{}]',header=None):
    s=socket.socket();s.setsockopt(socket.SOL_SOCKET,socket.SO_REUSEADDR,1);s.bind(('127.0.0.1',0));s.listen(3);s.settimeout(110)
    origin=f'https://{host}:{s.getsockname()[1]}'
    ctx=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.minimum_version=ssl.TLSVersion.TLSv1_2
    ctx.load_cert_chain(peer+'.pem',peer+'.key')
    if header is None:header=f'Content-Length: {len(body)}\r\n'.encode()
    thread=threading.Thread(target=server,args=(name,s,ctx,status,body,header),daemon=True);thread.start()
    jobs.append(f'{name} {origin} {anchor or peer}.pem {kind}')
    route='announcement-v2.json' if kind=='news' else 'releases.json'
    if kind.startswith('watch'):
        digest='0'*64 if kind=='watch0' else hashlib.sha256(b'{"enabled":false}\n').hexdigest()
        route='watch/'+digest
    req=f'GET /v1/updates/{route} HTTP/1.1\r\nHost: {origin[8:]}\r\nAccept-Encoding: identity\r\nConnection: close\r\n\r\n'.encode()
    if kind=='report':
        req=(f'POST /v1/diagnostics HTTP/1.1\r\nHost: {origin[8:]}\r\nContent-Type: application/gzip\r\n'
             'X-BLD-Version: 0.2.1.2-windows-23\r\nContent-Length: 50000\r\nAccept-Encoding: identity\r\nConnection: close\r\n\r\n').encode()
        req+=b'\x1f\x8b\x08'+bytes(i%256 for i in range(3,50000))
    planned[name]=(expect,len(body) if not expect else 0,req if send else None)
with tempfile.TemporaryDirectory(dir=str(Path('runtime').resolve())) as tmp:
    os.chdir(tmp)
    Path('unpaired.pem').write_bytes(b'')
    key=material('valid')
    material('other')
    material('reissued',key=key)
    material('expired',valid=(now-day*3,now-day*2))
    material('future',valid=(now+day,now+day*2))
    material('ipmismatch',names=(DNS,))
    material('dnsmismatch',subject='localhost',names=(IP,))
    material('cnonly',names=())
    material('client',eku=EKU.CLIENT_AUTH)
    material('noeku',eku=None)
    material('root',ca=True)
    case('release')
    case('news',kind='news',body=b'{"enabled":false}')
    feed=b'{"enabled":false}\n'
    json_header=f"Content-Type: application/json; charset=utf-8\r\nContent-Length: {len(feed)}\r\n".encode()
    case('first',kind='watch0',body=feed,header=json_header)
    case('changed',kind='watch',body=feed,header=json_header)
    case('same',kind='watch',status='204 No Content',header=b'',body=b'')
    case('same-zero',kind='watch',status='204 No Content',body=b'')
    case('unknown-same',kind='watch0',status='204 No Content',body=b'',expect=6)
    case('old-server',kind='watch',status='404 Not Found',expect=11)
    case('slow-down',kind='watch',status='429 Too Many Requests',expect=15)
    case('wrong-type',kind='watch',body=feed,expect=3)
    case('wrong-length',kind='watch',status='204 No Content',expect=3)
    case('wrong-server',kind='watch',peer='other',anchor='valid',expect=14,send=False)
    case('no-anchor',kind='watch',anchor='unpaired',expect=11,send=False)
    case('upload',kind='report',status='201 Created',body=b'0123456789abcdef')
    case('bad-receipt',kind='report',status='201 Created',body=b'bad',expect=6)
    case('upload-redirect',kind='report',status='302 Found',expect=3)
    case('upload-unauthorized-peer',kind='report',peer='other',anchor='valid',expect=14,send=False)
    case('upload-rate',kind='report',status='429 Too Many Requests',expect=15)
    case('dns',host='localhost',kind='news',body=b'{"enabled":false}')
    case('large',body=b'["'+b'x'*680000+b'"]')
    for cert in ['expired','future','ipmismatch','dnsmismatch','cnonly','client','noeku','root']:
        case(cert,peer=cert,host='localhost' if cert=='dnsmismatch' else '127.0.0.1',expect=14,send=False)
    for cert in ['other','reissued']:case(cert,peer=cert,anchor='valid',expect=14,send=False)
    case('unpaired',anchor='unpaired',host='localhost',expect=14,send=False)
    case('utf8',body=b'[\xff]',expect=6)
    case('length',body=b'[]',header=b'Content-Length: 1\r\n',expect=3)
    case('redirect',status='302 Found',header=b'Location: https://localhost/alternate\r\nContent-Length: 4\r\n',expect=3)
    case('short',header=b'Content-Length: 300\r\n',expect=14)
    case('gzip',header=b'Content-Length: 4\r\nContent-Encoding: gzip\r\n',expect=3)
    case('duplicate',header=b'Content-Length: 4\r\nContent-Length: 4\r\n',expect=3)
    case('chunked',header=b'Transfer-Encoding: chunked\r\n',expect=3)
    case('huge',header=b'Content-Length: 5000000\r\n',expect=3)
    for k in ['blockpath','blocktoken','blockpost','blockpublic','unknown']:case(k,kind=k,send=False,expect=5)
    Path('cases.txt').write_text('\n'.join(jobs))
    env=os.environ.copy();env.pop('TMPDIR',None)
    r=subprocess.run([env['WINELOADER'],str(exe)],env=env,stdout=subprocess.PIPE,timeout=140,text=True)
    print(r.stdout)
    assert r.returncode==0
    for line in r.stdout.splitlines():
        name,rc,status,size=line.split()
        erc,esize,req=planned.pop(name)
        if int(rc)!=erc or int(size)!=esize or seen.get(name)!=req:
            issues.append((name,int(rc),erc,int(size),esize,seen.get(name)!=req))
    print('Observed HTTP requests:',sorted(seen))
    assert not planned and not issues,(planned,issues)
    print('PASS',len(jobs),'tests including exact DER, TLS, both public GETs, watch digest and 204')
