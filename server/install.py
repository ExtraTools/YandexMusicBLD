"""Install a private BLD diagnostics receiver on Ubuntu. Run the zipapp as root."""
import argparse
import base64
import gzip
import http.client
import ipaddress
import os
from pathlib import Path
import pwd
import re
import socket
import ssl
import subprocess
import sys
import tempfile
import time
import zipfile

NAME = 'bld-diagnostics'
ETC = Path('/etc') / NAME
APP = Path('/opt') / NAME
DATA = Path('/var/lib') / NAME
SITE = Path('/etc/nginx/conf.d/bld-diagnostics.conf')
UNITS = Path('/etc/systemd/system')
HEADER = '# YandexMusicBLD · Журнал событий · МСК (UTC+03:00)\n'.encode()


def run(*cmd, quiet=False):
    return subprocess.run(cmd, check=True, text=True, stdout=subprocess.PIPE if quiet else None).stdout


def public_ip(value):
    try:
        addr = ipaddress.IPv4Address(value)
        return (addr.is_global and not addr.is_multicast and not addr.is_reserved
                and addr not in ipaddress.IPv4Network('192.0.0.0/24')
                and addr not in ipaddress.IPv4Network('192.88.99.0/24'))
    except ValueError:
        return False


def detect():
    ssh = os.environ.get('SSH_CONNECTION', '').split()
    if len(ssh) == 4 and public_ip(ssh[2]):
        return ssh[2]
    ips = {ip for ip in run('hostname', '-I', quiet=True).split() if public_ip(ip)}
    if len(ips) == 1:
        return ips.pop()
    raise ValueError('Укажи публичный IPv4 сервера после имени файла. Адрес можно взять в панели VPS.')


def make_cert(ip, folder):
    ip = str(ipaddress.IPv4Address(ip))
    key = folder / 'server.key'
    cert = folder / 'server.crt'
    if os.path.lexists(key) or os.path.lexists(cert):
        raise ValueError('Сертификат или ключ уже существует.')
    run('openssl', 'req', '-new', '-x509', '-newkey', 'ec', '-pkeyopt',
        'ec_paramgen_curve:prime256v1', '-nodes', '-sha256', '-days', '825',
        '-subj', '/CN=' + ip, '-addext', 'subjectAltName=IP:' + ip,
        '-addext', 'basicConstraints=critical,CA:FALSE', '-addext', 'keyUsage=critical,digitalSignature',
        '-addext', 'extendedKeyUsage=serverAuth', '-keyout', str(key), '-out', str(cert))
    key.chmod(0o600)
    cert.chmod(0o644)


def pairing(ip, folder):
    key, cert = folder / 'server.key', folder / 'server.crt'
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.load_cert_chain(cert, key)
    run('openssl', 'x509', '-in', str(cert), '-noout', '-checkend', '0', quiet=True)
    san = run('openssl', 'x509', '-in', str(cert), '-noout', '-ext', 'subjectAltName', quiet=True)
    if san.splitlines()[-1].strip() != 'IP Address:' + ip:
        raise ValueError('Сертификат выпущен для другого IP. Существующий ключ сохранён.')
    der = ssl.PEM_cert_to_DER_cert(cert.read_text())
    return 'BLD1:' + ip + ':' + base64.b64encode(der).decode('ascii')


def nginx_config(ip):
    ip = str(ipaddress.IPv4Address(ip))
    return '''# Managed by BLD diagnostics
limit_req_zone $binary_remote_addr zone=bld_rate:1m rate=2r/m;
limit_conn_zone $server_name zone=bld_total:1m;
server {
    listen 8443 ssl default_server;
    server_name @IP@;
    ssl_certificate /etc/bld-diagnostics/server.crt;
    ssl_certificate_key /etc/bld-diagnostics/server.key;
    ssl_protocols TLSv1.2 TLSv1.3;
    access_log off;
    error_log /dev/null emerg;
    client_max_body_size 100000000;
    client_body_buffer_size 64k;
    client_body_timeout 30s;
    limit_req_status 429;
    limit_conn_status 429;
    location = /v1/diagnostics {
        if ($request_method != POST) { return 405; }
        if ($args != "") { return 404; }
        if ($http_transfer_encoding != "") { return 400; }
        if ($http_content_encoding != "") { return 415; }
        if ($content_length = "") { return 411; }
        if ($content_type != application/gzip) { return 415; }
        limit_req zone=bld_rate burst=2 nodelay;
        limit_conn bld_total 2;
        proxy_request_buffering on;
        proxy_pass_request_headers off;
        proxy_set_header Content-Type $content_type;
        proxy_set_header Content-Length $content_length;
        proxy_set_header X-BLD-Version $http_x_bld_version;
        proxy_send_timeout 90s;
        proxy_read_timeout 100s;
        proxy_pass http://127.0.0.1:8765;
    }
    include /etc/bld-updates.d/*.conf;
    location / { return 404; }
}
'''.replace('@IP@', ip)


def assets():
    """Only these bundled files can be installed. Never extract paths from a supplied ZIP."""
    names = ('receive.py', NAME+'.service', NAME+'-clean.service', NAME+'-clean.timer')
    if not zipfile.is_zipfile(sys.argv[0]):
        raise ValueError('Запусти собранный файл BLD-VPS.pyz.')
    with zipfile.ZipFile(sys.argv[0]) as z:
        files = {name: z.read('server/'+name) for name in names}
    compile(files['receive.py'], 'receive.py', 'exec')
    return files


def write(path, data, mode=0o644):
    if isinstance(data, str):
        data = data.encode('utf-8')
    if path.is_symlink() or (path.exists() and not path.is_file()):
        raise ValueError('Проверь системный путь ' + str(path))
    tmp = None
    try:
        with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as f:
            tmp = Path(f.name)
            f.write(data)
            f.flush()
            os.fchmod(f.fileno(), mode)
            os.fsync(f.fileno())
        os.replace(tmp, path)
    finally:
        if tmp is not None:
            tmp.unlink(missing_ok=True)


def directory(path, mode):
    if path.is_symlink():
        raise ValueError('Недопустимая ссылка ' + str(path))
    path.mkdir(mode=mode, exist_ok=True)
    if path.stat().st_uid or path.stat().st_mode & 0o022:
        raise ValueError('Каталог должен принадлежать root и быть защищён от записи ' + str(path))
    path.chmod(mode)


def guard_fresh_nginx(root):
    # nginx-common's postinst creates and starts a :80 site unless this file
    # exists. Never replace an existing configuration, even a dangling link.
    if os.path.lexists(root):
        return
    enabled = root / 'sites-enabled'
    root.mkdir()
    root.chmod(0o755)
    enabled.mkdir()
    enabled.chmod(0o755)
    with (enabled / 'default').open('x') as marker:
        marker.write('# BLD diagnostics uses HTTPS on port 8443 only.\n')
        os.fchmod(marker.fileno(), 0o644)


def packages():
    required = {'/usr/bin/gunicorn':'gunicorn', '/usr/sbin/nginx':'nginx', '/usr/bin/openssl':'openssl'}
    missing = [v for k,v in required.items() if not os.access(k,os.X_OK)]
    if not missing:
        return
    env = dict(os.environ, DEBIAN_FRONTEND='noninteractive', NEEDRESTART_MODE='l')
    print('Пакеты Ubuntu — '+', '.join(missing), flush=True)
    subprocess.run(['apt-get', 'update'], env=env, check=True, umask=0o022)
    if 'nginx' in missing:
        guard_fresh_nginx(Path('/etc/nginx'))
    subprocess.run(['apt-get','install','-y','--no-install-recommends',*missing],env=env,check=True,umask=0o022)


def can_bind(ip, port):
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        try:
            s.bind((ip,port))
        except OSError as exc:
            raise ValueError(f'Порт {port} занят. Другие службы оставлены без изменений.') from exc


def ensure_user():
    try:
        user = pwd.getpwnam(NAME)
    except KeyError:
        run('useradd','--system','--user-group','--no-create-home','--home-dir',str(DATA),
            '--shell','/usr/sbin/nologin',NAME)
        user = pwd.getpwnam(NAME)
    import grp
    if (user.pw_uid==0 or user.pw_gid==0 or user.pw_dir != str(DATA)
            or user.pw_shell not in ('/usr/sbin/nologin','/bin/false','/sbin/nologin')
            or grp.getgrgid(user.pw_gid).gr_name != NAME):
        raise ValueError('Проверь существующего пользователя '+NAME)
    if DATA.is_symlink() or (DATA.exists() and
            (not DATA.is_dir() or DATA.stat().st_uid!=user.pw_uid or DATA.stat().st_mode & 0o077)):
        raise ValueError('Каталог отчётов должен принадлежать службе и иметь права 0700.')
    return user.pw_uid


def verify(ip, folder, store, port=8443):
    """Pin the server cert and verify its IP SAN while connecting through loopback."""
    cert=folder/'server.crt'
    expected=ssl.PEM_cert_to_DER_cert(cert.read_text())
    ctx=ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    ctx.minimum_version=ssl.TLSVersion.TLSv1_2
    ctx.load_verify_locations(cafile=str(cert))
    data=HEADER+b'# BLD installation self-test '+os.urandom(16).hex().encode()+b'\n'
    payload=gzip.compress(data,mtime=0)
    with socket.create_connection(('127.0.0.1',port),timeout=10) as raw:
        with ctx.wrap_socket(raw,server_hostname=ip) as conn:
            if conn.getpeercert(binary_form=True)!=expected:
                raise ValueError('Получен чужой сертификат.')
            req=(f'POST /v1/diagnostics HTTP/1.1\r\nHost: {ip}:{port}\r\n'
                 f'Content-Type: application/gzip\r\nContent-Length: {len(payload)}\r\n'
                 'X-BLD-Version: 0.1.1-test\r\nConnection: close\r\n\r\n')
            conn.sendall(req.encode('ascii')+payload)
            resp=http.client.HTTPResponse(conn)
            resp.begin()
            body=resp.read(17)
            if resp.status!=201 or not re.fullmatch(rb'[0-9a-f]{16}',body):
                raise ValueError(f'Проверка HTTPS не пройдена. Ответ HTTP {resp.status}.')
    report=store/(body.decode('ascii')+'.txt.gz')
    if (report.is_symlink() or report.stat().st_mode&0o077 or
            report.stat().st_size!=len(payload) or report.read_bytes()!=payload):
        raise ValueError('Не совпало содержимое или права тестового файла.')
    report.unlink()


def enable(site, check=None):
    old=SITE.read_bytes() if SITE.is_file() else None
    modified=False
    try:
        write(SITE,site)
        run('nginx','-t')
        modified=True
        run('systemctl','enable','--now','nginx')
        run('systemctl','reload','nginx')
        if check is not None:
            check()
    except BaseException:
        if old is None:
            SITE.unlink(missing_ok=True)
        else:
            write(SITE,old)
        if modified:
            run('nginx','-t')
            run('systemctl','reload','nginx')
        raise


def check_services():
    # systemctl is-active with multiple names succeeds if ANY one is active.
    for service in (NAME+'.service', NAME+'-clean.timer', 'nginx'):
        run('systemctl','is-active','--quiet',service)


def install(ip, files):
    if sys.platform!='linux' or os.geteuid()!=0 or not Path('/run/systemd/system').is_dir():
        raise ValueError('Нужны Ubuntu с systemd и права root. Используй sudo.')
    if not public_ip(ip):
        raise ValueError('Нужен публичный IPv4 сервера без порта и без https://.')
    owner=ETC/'receiver-ip'
    existing=owner.is_file() and not owner.is_symlink()
    if existing and owner.read_text().strip()!=ip:
        raise ValueError('Уже настроен другой IP. Ключ и отчёты оставлены на месте.')
    for f in (ETC,APP,SITE,*(UNITS/n for n in files if n!='receive.py')):
        if f.is_symlink() or not existing and f.exists():
            raise ValueError('Уже существует неуправляемая конфигурация '+str(f))
    if SITE.exists() and not SITE.read_text().startswith('# Managed by BLD diagnostics\n'):
        raise ValueError('Конфигурация nginx создана вручную. Она сохранена.')
    if not existing:
        can_bind('0.0.0.0',8443)
        can_bind('127.0.0.1',8765)
    packages()
    run('nginx','-t')
    ensure_user()
    directory(ETC,0o700)
    if not existing:
        write(owner,ip+'\n',0o600)
    directory(APP,0o755)
    key,cert=ETC/'server.key',ETC/'server.crt'
    if not key.exists() and not cert.exists():
        if existing and (ETC/'pair.txt').exists():
            raise ValueError('Восстанови сохранённую пару ключа и сертификата. Старый APK привязан к ней.')
        with tempfile.TemporaryDirectory(dir=ETC) as td:
            make_cert(ip,Path(td))
            for f in (key,cert):
                os.replace(Path(td)/f.name,f)
    if key.is_symlink() or cert.is_symlink() or key.stat().st_mode&0o077 or key.stat().st_uid!=0:
        raise ValueError('Проверь файлы сертификата и закрытого ключа.')
    code=pairing(ip,ETC)
    pairfile=ETC/'pair.txt'
    if pairfile.exists() and pairfile.read_text().strip()!=code:
        raise ValueError('Сертификат изменился, проверь привязку приложения.')
    write(pairfile,code+'\n',0o600)
    for name,payload in files.items():
        write((APP if name=='receive.py' else UNITS)/name,payload)
    run('systemctl','daemon-reload')
    run('systemctl','enable',NAME+'.service',NAME+'-clean.timer')
    # Type=notify makes this wait for Gunicorn to bind its own socket.
    # A connection probe alone could mistake another service for this one.
    run('systemctl','restart',NAME+'.service',NAME+'-clean.timer')
    def check():
        time.sleep(1)
        check_services()
        verify(ip,ETC,DATA)
    enable(nginx_config(ip),check)
    print('OK · HTTPS на VPS проверен, тестовый отчёт записан и удалён.')
    print('Отчёты сохраняются в',str(DATA))
    print('Извне нужен только TCP 8443 для этого сервиса. Внешний доступ отдельно не проверялся.')
    print('Для подключения APK скопируй строку ниже или файл /etc/bld-diagnostics/pair.txt')
    print(code,flush=True)


def main():
    parser=argparse.ArgumentParser(description='BLD · установка приёмника журналов для Ubuntu')
    parser.add_argument('ip',nargs='?',help='Публичный IPv4 сервера. По умолчанию определяется локально.')
    parser.add_argument('--check',action='store_true',help='Проверить комплект без установки')
    parser.add_argument('--pair',action='store_true',help='Повторно вывести только публичный код подключения')
    args=parser.parse_args()
    os.environ['PATH']='/usr/sbin:/usr/bin:/sbin:/bin'
    os.umask(0o077)
    if args.check:
        import unittest
        from server import test_install, test_receive
        assets()
        suites = unittest.TestSuite(unittest.defaultTestLoader.loadTestsFromModule(module)
                                    for module in (test_receive, test_install))
        if not unittest.TextTestRunner().run(suites).wasSuccessful():
            raise SystemExit(1)
        return
    if args.pair:
        print(pairing((ETC/'receiver-ip').read_text().strip(),ETC))
        return
    import fcntl
    if os.geteuid()!=0:
        raise ValueError('Запусти от root через sudo.')
    with open('/run/bld-diagnostics-install.lock','a') as lock:
        fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
        ip=args.ip or ((ETC/'receiver-ip').read_text().strip() if (ETC/'receiver-ip').is_file() else detect())
        files=assets()
        os.chdir('/')
        install(ip,files)


def cli():
    try:
        main()
    except (ValueError,OSError,subprocess.CalledProcessError,http.client.HTTPException) as exc:
        sys.exit('BLD · '+str(exc))


if __name__=='__main__':
    cli()
