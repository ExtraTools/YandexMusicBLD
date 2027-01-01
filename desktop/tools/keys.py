"""Compile the same public client configuration as BLD tools/client.py.
No credentials are read from user profiles, printed, or written to source files.
Usage: RS_ROOT=... python3 keys.py clang [target flags...] -o bld_keys.o
"""
import os,re,sys,json,subprocess
from pathlib import Path
if len(sys.argv)<4 or '-o' not in sys.argv or any(x in sys.argv for x in ('-E','-S','-save-temps','-v','-###')):
    raise SystemExit('usage: python3 keys.py clang [flags] -o bld_keys.o')
root=os.environ.get('RS_ROOT')
src=Path(root) / 'crates/core/src/api/client.rs' if root else None
base=src.read_text() if src and src.is_file() else ''
obj=[]
for name,alias in [('OAUTH_CLIENT_ID','client_id'),('OAUTH_CLIENT_SECRET','client_secret'),
                   ('ANDROID_CLIENT','client'),('ANDROID_APP_CLIENT','mobile'),('SIGN_KEY','sign')]:
    match=re.search(r'pub const '+name+r': &str = "([^"]+)";',base)
    value=os.environ.get('BLD_'+name) or (match.group(1) if match else '')
    if not value and name=='ANDROID_APP_CLIENT': value=os.environ.get('BLD_ANDROID_CLIENT','')
    if not value or len(value)>512 or not all(32<=ord(c)<=126 for c in value):
        raise SystemExit('Missing public BLD client setting '+name)
    obj.append('const char svc_'+alias+'[]='+json.dumps(value)+';')
# Optional public TLS mirror. The default object has no such endpoint.
import ipaddress,urllib.parse,ssl,hashlib,base64
origin=os.environ.get('BLD_MIRROR_ORIGIN','').rstrip('/')
cert_path=os.environ.get('BLD_MIRROR_CERT','')
pem=pin=''
if origin or cert_path:
    url=urllib.parse.urlsplit(origin)
    host=url.hostname or ''
    if url.scheme!='https' or url.username or url.password or url.path or url.query or url.fragment or not host:
        raise SystemExit('Expected BLD_MIRROR_ORIGIN=https://host[:port]')
    try:
        addr=ipaddress.ip_address(host)
    except ValueError:
        addr=None
        if not re.fullmatch(r'(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}', host):
            raise SystemExit('Expected a valid DNS hostname')
    if addr and not cert_path:
        raise SystemExit('An IP endpoint requires BLD_MIRROR_CERT')
    if url.port is not None and not 1<=url.port<=65535:raise SystemExit('Bad mirror port')
    pretty='['+host+']' if ':' in host else host
    origin='https://'+pretty+(':'+str(url.port) if url.port else '')
    if cert_path:
        pem=Path(cert_path).read_text('ascii').strip()+'\n'
        if len(pem)>16384 or not re.fullmatch(r'-----BEGIN CERTIFICATE-----\n[A-Za-z0-9+/=\n]+-----END CERTIFICATE-----\n',pem):
            raise SystemExit('Expected exactly one public PEM certificate')
        subprocess.run(['openssl','verify','-purpose','sslserver','-CAfile',cert_path,
                        '-verify_ip' if addr else '-verify_hostname',host,cert_path],
                       check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
        pub=subprocess.check_output(['openssl','x509','-pubkey','-noout'],input=pem.encode())
        spki=subprocess.check_output(['openssl','pkey','-pubin','-outform','DER'],input=pub)
        pin='sha256//'+base64.b64encode(hashlib.sha256(spki).digest()).decode()
for name,value in [('mirror',origin),('anchor',pem),('pin',pin)]:
    obj.append('const char svc_'+name+'[]='+json.dumps(value)+';')
run=subprocess.run([*sys.argv[1:],'-x','c','-c','-'],input='\n'.join(obj)+'\n',text=True,
                   stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
if run.returncode:raise SystemExit('Build of BLD configuration object failed')
