#!/usr/bin/python3 -I
"""Install the private stdio bridge from a locally verified operator archive."""
import argparse
import getpass
import hashlib
import http.client
import os
from pathlib import Path
import platform
import re
import socket
import stat
import subprocess
import sys
import tempfile
import time
import urllib.parse
import urllib.request
import warnings
import zipfile

CLIENT_VERSION = 'v0.0.23'
CLIENTS = {
    'x86_64':('amd64','efec9415c4a565f569d93cb535782428bf53d0ec9566afbb80a352e8525c192f'),
    'aarch64':('arm64','eb2613d8d6dbcfdb6ed1babf9e7cedb031a4294e9ebddeead74b59621a06787a'),
}
COMPONENTS = ('tunnel-client','cloudflared','cloudflared-manifest.json','LICENSE','NOTICE')
BASE = Path('/usr/local/lib/bld-mcp')
CONFIG = Path('/etc/bld-tunnel')
CREDENTIAL = CONFIG/'runtime.key'
UNIT = Path('/etc/systemd/system/bld-tunnel.service')
SOCKET = Path('/run/bld-tunnel/health.sock')
ENV = {'PATH':'/usr/sbin:/usr/bin:/sbin:/bin','LANG':'C.UTF-8','HOME':'/root','SYSTEMD_COLORS':'0'}
MARK = b'# Managed by BLD Tunnel 1\n'
STDIO = '/usr/bin/env -i PATH=/usr/bin:/bin LANG=C.UTF-8 /usr/local/lib/bld-mcp/bld_mcp.py'
# Keep API keys off argv, out of the profile, and out of the child process
# environment. The root-owned source file is opened by systemd, not by MCP.
SERVICE = MARK + b'''[Unit]
Description=OpenAI Secure MCP Tunnel for BLD
Wants=network-online.target
After=network-online.target
StartLimitIntervalSec=180
StartLimitBurst=5

[Service]
Type=simple
User=bld-mcp
Group=bld-mcp
WorkingDirectory=/var/lib/bld-mcp-client
RuntimeDirectory=bld-tunnel
RuntimeDirectoryMode=0700
UMask=0077
LoadCredential=key:/etc/bld-tunnel/runtime.key
ExecStart=/usr/local/lib/bld-mcp/tunnel-client run --config /etc/bld-tunnel/client.yaml
Restart=on-failure
RestartSec=15
TimeoutStopSec=15
PrivateTmp=yes
ProtectHome=yes
TasksMax=64
MemoryMax=224M
LimitCORE=0

[Install]
WantedBy=multi-user.target
'''


class SetupError(Exception):
    pass


def require(ok,reason):
    if not ok:
        raise SetupError(reason)


def profile(tunnel):
    require(re.fullmatch(r'tunnel_[0-9a-f]{32}',tunnel),'Проверь ID туннеля')
    text = f'''config_version: 1
control_plane:
  base_url: "https://api.openai.com"
  tunnel_id: "{tunnel}"
  api_key: "file:/run/credentials/bld-tunnel.service/key"
health:
  unix_socket: "/run/bld-tunnel/health.sock"
admin_ui:
  enabled: false
  open_browser: false
log:
  level: info
  format: json
mcp:
  commands:
    - channel: main
      command: "{STDIO}"
'''
    return MARK + text.encode()


def verified_client(archive,machine):
    arch,expected = CLIENTS[machine]
    require(hashlib.sha256(archive.read_bytes()).hexdigest()==expected,'Не совпал SHA-256 tunnel-client')
    with zipfile.ZipFile(archive) as z:
        names = COMPONENTS + (f'tunnel-client-{CLIENT_VERSION}-linux-{arch}-licenses.txt',)
        # Extract named files only. Do not copy permissions or paths from ZIP.
        out = {name:z.read(name) for name in names}
    require(all(out[n].startswith(b'\x7fELF') for n in COMPONENTS[:2]),'Неверный формат клиента')
    return out


class ClientRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self,req,fp,code,msg,headers,newurl):
        target = urllib.parse.urlsplit(newurl)
        require(target.scheme=='https' and target.netloc in (
            'release-assets.githubusercontent.com','objects.githubusercontent.com',
            'github-releases.githubusercontent.com'),'Неизвестный адрес загрузки клиента')
        return super().redirect_request(req,fp,code,msg,headers,newurl)


def download(tmp):
    machine=platform.machine()
    require(machine in CLIENTS,'Поддерживаются только Ubuntu x86_64 и aarch64')
    arch=CLIENTS[machine][0]
    name=f'tunnel-client-{CLIENT_VERSION}-linux-{arch}.zip'
    uri=f'https://github.com/openai/tunnel-client/releases/download/{CLIENT_VERSION}/{name}'
    archive=tmp/name
    print('Загружаю официальный OpenAI tunnel-client',CLIENT_VERSION,arch,flush=True)
    opener=urllib.request.build_opener(ClientRedirect())
    with opener.open(uri,timeout=60) as response,archive.open('xb') as output:
        require(response.status==200,'Не удалось получить tunnel-client')
        while True:
            chunk=response.read(262144)
            if not chunk:
                break
            require(output.tell()+len(chunk)<=48*1024*1024,'Ответ сервера слишком велик')
            output.write(chunk)
    files=verified_client(archive,machine)
    print('SHA-256 клиента проверен')
    return files


def run(*cmd):
    subprocess.run(cmd,check=True,env=ENV,cwd='/')


def safe(path,directory):
    for p in (list(reversed(path.parents))+[path]):
        st=p.lstat()
        require(st.st_uid==0 and not st.st_mode&0o022 and
                (stat.S_ISDIR(st.st_mode) if directory or p!=path else stat.S_ISREG(st.st_mode)),
                'Проверь владельца и права '+str(p))


def put(path,data,mode):
    safe(path.parent,True)
    if os.path.lexists(path):
        safe(path,False)
        if path==UNIT or path==CONFIG/'client.yaml':
            require(path.read_bytes().startswith(MARK),'Уже существует чужая конфигурация '+str(path))
    with tempfile.NamedTemporaryFile(dir=path.parent,delete=False) as out:
        tmp=Path(out.name)
        try:
            out.write(data)
            out.flush()
            os.fchmod(out.fileno(),mode)
            os.fsync(out.fileno())
            os.replace(tmp,path)
        finally:
            tmp.unlink(missing_ok=True)


def ready(sock=SOCKET):
    try:
        with socket.socket(socket.AF_UNIX,socket.SOCK_STREAM) as conn:
            conn.settimeout(1)
            conn.connect(str(sock))
            conn.sendall(b'GET /readyz HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n')
            with http.client.HTTPResponse(conn) as reply:
                reply.begin()
                return reply.status==200
    except (OSError,http.client.HTTPException):
        return False


def key_input():
    # Fail closed if echo cannot be disabled, even with piped stdin.
    with warnings.catch_warnings():
        warnings.simplefilter('error',getpass.GetPassWarning)
        try:
            key=getpass.getpass('Вставь ограниченный ключ OpenAI для Tunnels и нажми Enter (ввод скрыт) — ').strip()
        except (getpass.GetPassWarning,EOFError):
            raise SetupError('Для ключа нужен интерактивный терминал с выключенным эхом') from None
    require(re.fullmatch(r'sk-[A-Za-z0-9_-]{20,600}',key) and not key.startswith('sk-admin-'),
            'Нужен отдельный runtime-ключ с разрешениями Tunnels Read и Use')
    return key.encode('ascii')


def preflight():
    require(sys.platform=='linux' and os.geteuid()==0 and sys.flags.isolated and sys.version_info>=(3,10),
            'Запусти на Ubuntu через sudo /usr/bin/python3 -I')
    safe(UNIT.parent,True)
    if os.path.lexists(BASE):
        safe(BASE,True)
        require((BASE/'bld_mcp.py').is_file() and (BASE/'bld_mcp.py').read_bytes().startswith(
            b'#!/usr/bin/python3 -I\n# Managed by BLD MCP 1\n'),'Проверь каталог существующего MCP')
    require(not os.path.lexists(str(UNIT)+'.d'),'Обнаружены локальные переопределения bld-tunnel')
    if os.path.lexists(UNIT):
        safe(UNIT,False)
        require(UNIT.read_bytes().startswith(MARK),'Проверь существующую службу bld-tunnel')
    else:
        require(not any((Path(d)/UNIT.name).exists() for d in
                        ('/run/systemd/system','/usr/lib/systemd/system','/usr/local/lib/systemd/system')),
                'В системе уже есть другая служба bld-tunnel')
    if os.path.lexists(CONFIG):
        safe(CONFIG,True)
        require(all(p.name in ('client.yaml','runtime.key') for p in CONFIG.iterdir()),
                'В /etc/bld-tunnel обнаружены чужие файлы')
        if os.path.lexists(CONFIG/'client.yaml'):
            safe(CONFIG/'client.yaml',False)
            require((CONFIG/'client.yaml').read_bytes().startswith(MARK),'Проверь конфигурацию BLD')
        elif os.path.lexists(CREDENTIAL):
            raise SetupError('Проверь существующий каталог ключей')
    safe(Path('/usr/local/sbin/bld-updates'),False)
    require(all(Path(p).is_file() for p in ('/usr/bin/sudo','/usr/sbin/visudo','/usr/sbin/runuser')),
            'Установи sudo и util-linux на сервере и повтори установку')
    run('/usr/local/sbin/bld-updates','verify')


def install(tunnel,renew):
    conf=profile(tunnel)
    preflight()
    os.umask(0o077)
    with tempfile.TemporaryDirectory(dir='/var/tmp',prefix='bld-install-') as name:
        tmp=Path(name)
        with zipfile.ZipFile(sys.argv[0]) as z:
            for file in ('bld_updates.py','bld_mcp.py'):
                (tmp/file).write_bytes(z.read(file))
        files=download(tmp)
        # Install from a private archive only after both downloads were checked.
        run('/usr/bin/python3','-I',str(tmp/'bld_updates.py'),'enable-live')
        run('/usr/bin/python3','-I',str(tmp/'bld_mcp.py'),'--install')
        for file,data in files.items():
            put(BASE/file,data,0o755 if file in COMPONENTS[:2] else 0o644)
    if not os.path.lexists(CONFIG):
        CONFIG.mkdir(mode=0o700)
    safe(CONFIG,True)
    if os.path.lexists(CREDENTIAL) and not renew:
        safe(CREDENTIAL,False)
        require(stat.S_IMODE(CREDENTIAL.stat().st_mode)==0o600 and
                (CONFIG/'client.yaml').read_bytes()==conf,
                'Для новой привязки повтори с --renew-key и введи новый ключ')
        key=None
    else:
        key=key_input()
    # The service only reads non-sensitive configuration via this directory.
    CONFIG.chmod(0o711)
    put(CONFIG/'client.yaml',conf,0o644)
    if key is not None:
        put(CREDENTIAL,key,0o600)
        del key
    put(UNIT,SERVICE,0o644)
    run('systemctl','daemon-reload')
    run('systemctl','enable',UNIT.name)
    subprocess.run(['systemctl','reset-failed',UNIT.name],env=ENV,stderr=subprocess.DEVNULL)
    run('systemctl','restart',UNIT.name)
    print('Проверяю готовность туннеля, до 45 с…',flush=True)
    for _ in range(90):
        if ready():
            print('BLD Tunnel READY. Теперь подключи частный MCP в Plugins и проверь bld_status.')
            return
        time.sleep(.5)
    raise SetupError('Туннель пока не подтвердил готовность. Проверь systemctl is-active bld-tunnel и права Tunnels Read + Use. Не отправляй ключ или содержимое конфигурации.')


def main():
    parser=argparse.ArgumentParser(description='BLD Live и частный MCP для уже установленного сервера BLD')
    parser.add_argument('tunnel',nargs='?')
    parser.add_argument('--renew-key',action='store_true',help='Заменить runtime-ключ на введённый в терминале')
    parser.add_argument('--status',action='store_true',help='Проверить доступность без изменений')
    args=parser.parse_args()
    if args.status:
        require(ready(),'Туннель не подтвердил готовность')
        print('BLD Tunnel READY')
        return
    require(args.tunnel,'Укажи ID туннеля')
    install(args.tunnel,args.renew_key)


if __name__=='__main__':
    try:
        main()
    except SetupError as exc:
        raise SystemExit('BLD — '+str(exc)) from None
    except subprocess.CalledProcessError as exc:
        raise SystemExit('BLD — ошибка '+Path(exc.cmd[0]).name+', код '+str(exc.returncode)) from None
    except (OSError,ValueError,KeyError,zipfile.BadZipFile,http.client.HTTPException) as exc:
        raise SystemExit('BLD — '+type(exc).__name__+'. Проверь сеть, права и целостность архива.') from None
