#!/usr/bin/python3 -I
"""Offline BLD rescue archive. No network, service control or in-place restore."""
import argparse
import base64
from collections import Counter
import contextlib
import ctypes
import fcntl
import getpass
import hashlib
import io
import ipaddress
import json
import os
from pathlib import Path
import re
import shutil
import stat
import subprocess
import sys
import tarfile
import tempfile
import warnings

TLS = 'etc/bld-diagnostics/'
REPORTS = 'var/lib/bld-diagnostics'
UPDATES = 'var/lib/bld-updates'
LIVE = 'var/lib/bld-live'
SNAPS = UPDATES + '/snapshots'
CURRENT = UPDATES + '/current'
MANIFEST = 'BLD-MANIFEST.json'
CORE = {TLS + name for name in ('server.crt', 'server.key', 'receiver-ip')}
CONFIG = CORE | {
    TLS + 'pair.txt', 'opt/bld-diagnostics/receive.py',
    'etc/nginx/conf.d/bld-diagnostics.conf', 'etc/bld-updates.d/static.conf',
    'usr/local/sbin/bld-updates',
    'etc/systemd/system/bld-diagnostics.service',
    'etc/systemd/system/bld-diagnostics-clean.service',
    'etc/systemd/system/bld-diagnostics-clean.timer',
    'etc/systemd/system/bld-live.service',
}
SNAP = r'[0-9]{8}T[0-9]{6}Z-[a-f0-9]{12}'
VERSION = r'[0-9]{1,4}(?:\.[0-9]{1,4}){2}(?:[Ff][Ii][Xx](?:[1-9][0-9]{0,2})?|(?:\.[0-9]{1,4})?(?:[A-Za-z](?:[1-9][0-9]{0,2})?)?)'
TAG = rf'v{VERSION}-build[1-9][0-9]{{0,8}}'
BASE = SNAPS + '/' + SNAP
PUBLIC = BASE + '/v1/updates'
FILES = PUBLIC + '/files/' + TAG
ASSET = (rf'(?:YandexMusicBLD-{VERSION}-(?:arm64-v8a\.apk|Windows-x64-(?:Setup\.exe|Portable\.zip)|'
         rf'Linux-x86_64\.tar\.gz)|YandexMusicBLD-[0-9]+-to-[0-9]+\.ympatch|'
         rf'yamusic-bld_{VERSION}-[0-9]+_amd64\.deb)')
MAX_ENTRIES = 100000
MAX_ARCHIVE = 64 << 30
MAX_MANIFEST = 32 << 20
ENV = {'PATH': '/usr/bin:/bin', 'LC_ALL': 'C'}
SAFE = os.O_RDONLY | os.O_CLOEXEC | os.O_NOFOLLOW | os.O_NONBLOCK


class Failure(Exception):
    """Only operator-safe messages, never file contents or untrusted paths."""


def check(ok, message='Неверная структура архива BLD.'):
    if not ok:
        raise Failure(message)


def classify(name):
    """The same closed list governs both reading the VPS and extracting."""
    if name in CONFIG:
        return 'config', 1 << 20
    if name == CURRENT:
        return 'current', 0
    if name == LIVE + '/feed.json':
        return 'feed', 2 << 20
    if re.fullmatch(REPORTS + r'/[a-zA-Z0-9_][a-zA-Z0-9_.-]{0,127}\.txt\.gz', name):
        return 'report', 100_000_000
    if (name in (REPORTS, UPDATES, LIVE, SNAPS) or
            re.fullmatch(BASE + r'(?:/v1(?:/updates(?:/files)?)?)?', name) or
            re.fullmatch(FILES, name)):
        return 'dir', 0
    if re.fullmatch(BASE + r'/state\.json', name):
        return 'state', 1024
    if re.fullmatch(BASE + '/news-source', name):
        return 'marker', 7
    if re.fullmatch(PUBLIC + r'/releases\.json', name):
        return 'releases', 3_072_000
    if re.fullmatch(PUBLIC + r'/announcement-v2\.json', name):
        return 'news', 1_550_000
    if re.fullmatch(FILES + '/' + ASSET, name):
        return 'asset', 134_217_728
    return '', 0


@contextlib.contextmanager
def directory(root, relative):
    fd = os.open(root, SAFE | os.O_DIRECTORY)
    try:
        for part in Path(relative).parts:
            check(part not in ('/', '..'))
            child = os.open(part, SAFE | os.O_DIRECTORY, dir_fd=fd)
            os.close(fd)
            fd = child
        yield fd
    finally:
        os.close(fd)


def state_root(root, name):
    """Only the exact redirect created by systemd StateDirectory is legal."""
    with directory(root, 'var/lib') as parent:
        leaf = Path(name).name
        if stat.S_ISLNK(os.stat(leaf, dir_fd=parent, follow_symlinks=False).st_mode):
            link = os.readlink(leaf, dir_fd=parent)
            private = 'var/lib/private/' + leaf
            check(link in ('private/' + leaf, '/' + private), 'Неожиданная ссылка каталога systemd.')
            return private
    return name


def info_key(s):
    return s.st_dev, s.st_ino, s.st_mode, s.st_size, s.st_mtime_ns, s.st_ctime_ns


def inventory(root):
    entries = {}

    def record(name, path, st, link=''):
        kind, limit = classify(name)
        check(kind and len(entries) < MAX_ENTRIES)
        if kind == 'dir':
            check(stat.S_ISDIR(st.st_mode), 'Подмена каталога BLD ссылкой или файлом.')
        elif kind == 'current':
            check(stat.S_ISLNK(st.st_mode) and re.fullmatch('snapshots/' + SNAP, link),
                  'Неверная ссылка bld-updates/current.')
        else:
            check(stat.S_ISREG(st.st_mode) and st.st_size <= limit,
                  'Ссылка, особый файл или превышен лимит размера BLD.')
            check(kind == 'asset' or st.st_nlink == 1, 'Посторонняя жёсткая ссылка.')
        entries[name] = (path, st, link)

    def visit(name, path, fd):
        record(name, path, os.fstat(fd))
        for leaf in sorted(os.listdir(fd)):
            child = name + '/' + leaf
            kind, _ = classify(child)
            if not kind:
                if leaf.startswith(('.prepare-', '.switch-', '.incoming-')):
                    continue
                check(not name.startswith(UPDATES) and not leaf.endswith('.txt.gz'),
                      'Неизвестный формат снимка или имени отчёта. Проверьте версию утилиты.')
                continue
            st = os.stat(leaf, dir_fd=fd, follow_symlinks=False)
            if kind == 'dir':
                with directory(root, path + '/' + leaf) as sub:
                    visit(child, path + '/' + leaf, sub)
            else:
                target = os.readlink(leaf, dir_fd=fd) if kind == 'current' else ''
                record(child, path + '/' + leaf, st, target)

    for name in sorted(CONFIG):
        try:
            with directory(root, Path(name).parent) as fd:
                st = os.stat(Path(name).name, dir_fd=fd, follow_symlinks=False)
        except FileNotFoundError:
            continue
        record(name, name, st)
    check(CORE <= entries.keys(), 'Нужны server.key, server.crt и receiver-ip.')
    for name in (REPORTS, UPDATES, LIVE):
        try:
            path = state_root(root, name)
        except FileNotFoundError:
            continue
        with directory(root, path) as fd:
            # Snapshot only the inventory under the service lock. No lock is
            # held during encryption, verification or passphrase entry.
            if name != LIVE:
                fcntl.flock(fd, fcntl.LOCK_SH | fcntl.LOCK_NB)
            visit(name, path, fd)
    # Repeated binaries may be linked across BLD snapshots, never outside.
    links = Counter((s.st_dev, s.st_ino) for _, s, _ in entries.values() if stat.S_ISREG(s.st_mode))
    for _, s, _ in entries.values():
        if stat.S_ISREG(s.st_mode):
            check(s.st_nlink == links[s.st_dev, s.st_ino], 'Найдена ссылка за пределами комплекта BLD.')
    return entries


def encode(records):
    data = json.dumps({'format': 'bld-rescue-1', 'entries': records},
                      sort_keys=True, separators=(',', ':')).encode()
    check(len(data) <= MAX_MANIFEST)
    return data


def metadata(item, digest=''):
    return [item.mode, item.uid, item.gid, item.mtime, item.size,
            item.type.decode('ascii'), item.linkname, digest]


class Source:
    def __init__(self, stream):
        self.stream = stream
        self.digest = hashlib.sha256()

    def read(self, n):
        block = self.stream.read(n)
        self.digest.update(block)
        return block


def pack(root, output):
    entries = inventory(root)
    records, shared = {}, {}
    total = 0
    with tarfile.open(fileobj=output, mode='w|', format=tarfile.GNU_FORMAT) as tar:
        for name, (path, st, link) in sorted(entries.items()):
            item = tarfile.TarInfo(name)
            item.mode = st.st_mode & 0o777
            item.uid, item.gid, item.mtime = st.st_uid, st.st_gid, int(st.st_mtime)
            identity = (st.st_dev, st.st_ino)
            if stat.S_ISDIR(st.st_mode):
                item.type = tarfile.DIRTYPE
            elif link:
                item.type, item.linkname = tarfile.SYMTYPE, link
            elif identity in shared:
                item.type, item.linkname = tarfile.LNKTYPE, shared[identity]
            else:
                item.size = st.st_size
                total += item.size
                check(total < MAX_ARCHIVE, 'Превышен размер комплекта.')
                shared[identity] = name
                with directory(root, Path(path).parent) as parent:
                    fd = os.open(Path(path).name, SAFE, dir_fd=parent)
                with os.fdopen(fd, 'rb') as f:
                    source = Source(f)
                    check(info_key(st) == info_key(os.fstat(fd)), 'Файл изменился. Повторите копирование.')
                    tar.addfile(item, source)
                    check(info_key(st) == info_key(os.fstat(fd)), 'Файл изменился. Повторите копирование.')
                    records[name] = metadata(item, source.digest.hexdigest())
                continue
            tar.addfile(item)
            records[name] = metadata(item)
        data = encode(records)
        item = tarfile.TarInfo(MANIFEST)
        item.size, item.mode = len(data), 0o600
        tar.addfile(item, io.BytesIO(data))
    return records


def verify_identity(bundle):
    def openssl(data, *args):
        p = subprocess.run(['/usr/bin/openssl', *args], input=data, env=ENV, timeout=15,
                           stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
        check(p.returncode == 0, 'Не удалось проверить TLS. Нужна исходная пара BLD.')
        return p.stdout

    ip = str(ipaddress.IPv4Address(bundle[TLS + 'receiver-ip'].strip().decode('ascii')))
    cert = bundle[TLS + 'server.crt']
    pub = openssl(cert, 'x509', '-pubkey', '-noout')
    key = openssl(bundle[TLS + 'server.key'], 'pkey', '-passin', 'pass:', '-pubout')
    check(pub == key and pub, 'Сертификат и ключ различаются.')
    san = openssl(cert, 'x509', '-noout', '-ext', 'subjectAltName')
    check(san.splitlines()[-1].strip() == b'IP Address:' + ip.encode(), 'Не совпадает IP сертификата.')
    if TLS + 'pair.txt' in bundle:
        der = openssl(cert, 'x509', '-outform', 'DER')
        check(bundle[TLS + 'pair.txt'].strip() == b'BLD1:' + ip.encode() + b':' + base64.b64encode(der),
              'Файл pair.txt не согласован с сертификатом.')


def validate(records, identity, assets):
    check(CORE <= identity.keys(), 'Отсутствует комплект TLS.')
    verify_identity(identity)
    if UPDATES in records:
        check(SNAPS in records and CURRENT in records, 'Нет snapshots или current.')
        check(UPDATES + '/' + records[CURRENT][6] in records, 'Ссылка current не разрешается.')
    for name in records:
        if re.fullmatch(BASE, name):
            check(all(name + end in records for end in (
                '/state.json', '/v1/updates/releases.json', '/v1/updates/announcement-v2.json')),
                'Обнаружен неполный снимок обновлений.')
        if name.startswith(SNAPS + '/'):
            check(name.rsplit('/', 1)[0] in records)
        kind, _ = classify(name)
        if kind == 'asset':
            row = records[name]
            if row[6]:
                row = records[row[6]]
            check(assets.pop(name, None) == (row[4], 'sha256:' + row[7]),
                  'Неверный размер или SHA-256 файла релиза.')
    check(not assets, 'Отсутствует файл релиза.')


def inspect_data(name, kind, data, identity, assets):
    if name.startswith(TLS):
        identity[name] = data
    elif kind == 'config':
        check(not re.search(rb'(?i)cloudflared|tunnel_token|bld-mcp|mcp_token|--token[= ]', data),
              'В конфигурации BLD найдена посторонняя интеграция. Проверьте разделение служб.')
    elif kind == 'releases':
        rows = json.loads(data)
        check(isinstance(rows, list))
        for row in rows:
            tag = row['tag_name']
            check(re.fullmatch(TAG, tag))
            for asset in row['assets']:
                target = name.rsplit('/', 1)[0] + '/files/' + tag + '/' + asset['name']
                check(classify(target)[0] == 'asset' and target not in assets)
                assets[target] = (asset['size'], asset['digest'])
    elif kind == 'marker':
        check(data in (b'local\n', b'github\n'), 'Неизвестный источник объявлений.')
    elif kind in ('news', 'state'):
        obj = json.loads(data)
        check(isinstance(obj, dict))
        if kind == 'state':
            check(isinstance(obj.get('local_news'), bool), 'Повреждён флаг локальных объявлений.')


def unpack(stream, stage=None):
    records, identity, assets = {}, {}, {}
    total = 0
    done = False
    with tarfile.open(fileobj=stream, mode='r|') as tar:
        for item in tar:
            name = item.name
            check(not done and name not in records and not item.issparse())
            if name == MANIFEST:
                check(item.isreg() and 0 < item.size <= MAX_MANIFEST)
                check(tar.extractfile(item).read() == encode(records), 'Манифест или контрольная сумма не совпадает.')
                done = True
                continue
            kind, limit = classify(name)
            check(kind and len(records) < MAX_ENTRIES and 0 <= item.size <= limit)
            check(0 <= item.mode <= 0o777 and item.uid >= 0 and item.gid >= 0)
            target = stage / name if stage else None
            if target:
                target.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
            digest = ''
            if kind == 'current':
                check(item.issym() and re.fullmatch('snapshots/' + SNAP, item.linkname))
            elif kind == 'dir':
                check(item.isdir())
                if target:
                    target.mkdir(exist_ok=True, mode=0o700)
            elif item.islnk():
                old = item.linkname
                check(kind == 'asset' and old in records and item.size == 0 and
                      classify(old)[0] == 'asset' and old.split('/files/')[1] == name.split('/files/')[1]
                      and records[old][5] == '0')
                if target:
                    os.link(stage / old, target, follow_symlinks=False)
            else:
                check(item.type == tarfile.REGTYPE and not item.linkname)
                source = Source(tar.extractfile(item))
                small = kind not in ('report', 'asset')
                payload = bytearray()
                sink = target.open('xb') if target else contextlib.nullcontext()
                with sink as f:
                    while block := source.read(128 * 1024):
                        total += len(block)
                        check(total < MAX_ARCHIVE)
                        if small:
                            payload.extend(block)
                        if f:
                            f.write(block)
                    if f:
                        f.flush()
                        os.fsync(f.fileno())
                if small:
                    inspect_data(name, kind, bytes(payload), identity, assets)
                digest = source.digest.hexdigest()
                if target:
                    os.utime(target, (item.mtime, item.mtime))
            records[name] = metadata(item, digest)
    check(done, 'Нет итогового манифеста.')
    validate(records, identity, assets)
    if stage:
        # Never pass archived names to tar.extract(). The sole symlink is
        # materialized only after the last regular file has been validated.
        if CURRENT in records:
            os.symlink(records[CURRENT][6], stage / CURRENT)
        (stage / MANIFEST).write_bytes(encode(records))
    return records


@contextlib.contextmanager
def crypto(secret):
    check(16 <= len(secret) <= 1024 and b'\n' not in secret and b'\r' not in secret and b'\0' not in secret,
          'Нужна длинная парольная фраза без перевода строки.')
    with tempfile.TemporaryDirectory(prefix='bld-gpg-') as home:
        env = dict(ENV, HOME=home, GNUPGHOME=home)
        try:
            yield env
        finally:
            subprocess.run(['/usr/bin/gpgconf', '--kill', 'gpg-agent'], env=env,
                           stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=10)


def transform(f, env, secret, write=False, root=None, stage=None, authenticate=False):
    """Stream via private descriptors. No password in argv, files or environment."""
    read_fd, send_fd = os.pipe()
    try:
        with os.fdopen(send_fd, 'wb') as pipe:
            pipe.write(secret + b'\n')
        with tempfile.TemporaryFile(dir=env['HOME']) as status:
            args = ['/usr/bin/gpg', '--no-options', '--batch', '--no-tty', '--quiet',
                    '--pinentry-mode', 'loopback', '--passphrase-fd', str(read_fd),
                    '--no-symkey-cache', '--status-fd', str(status.fileno()),
                    '--rfc4880', '--output', '-']
            if write:
                args += ['--cipher-algo', 'AES256', '--s2k-mode', '3', '--s2k-digest-algo',
                         'SHA512', '--s2k-count', '65011712', '--compress-algo', 'none', '--symmetric']
            else:
                f.seek(0)
                args += ['--max-output', str(MAX_ARCHIVE), '--decrypt']
            result = None
            with subprocess.Popen(args, env=env, stdin=subprocess.PIPE if write else f,
                                  stdout=f if write else subprocess.DEVNULL if authenticate else subprocess.PIPE,
                                  stderr=subprocess.DEVNULL, pass_fds=(read_fd, status.fileno())) as proc:
                try:
                    if write:
                        result = pack(root, proc.stdin)
                        proc.stdin.close()
                    elif not authenticate:
                        result = unpack(proc.stdout, stage)
                        while proc.stdout.read(128 * 1024):
                            pass
                    rc = proc.wait()
                except BaseException:
                    proc.kill()
                    raise
            status.seek(0)
            flags = [line.split()[1] for line in status if line.startswith(b'[GNUPG:] ')]
            check(rc == 0 and (write or (flags.count(b'GOODMDC') == 1 and
                  flags.count(b'DECRYPTION_OKAY') == 1 and flags.count(b'BEGIN_DECRYPTION') == 1)),
                  'GnuPG не подтвердил операцию. Проверьте пароль, целостность и свободное место.')
            return result
    finally:
        os.close(read_fd)


def destination(path):
    path = Path(path).absolute()
    parent = path.parent.resolve(strict=True)
    check(path.name not in ('', '.', '..') and not os.path.lexists(path), 'Нужен новый путь.')
    check(parent.stat().st_uid == os.geteuid() and not parent.stat().st_mode & 0o022,
          'Нужен родительский каталог владельца без записи для группы и остальных.')
    check(parent.parts[1:2] not in [('etc',), ('var',), ('opt',), ('usr',), ('boot',), ('run',)],
          'Укажите отдельный каталог, например в домашней папке.')
    return parent / path.name


def backup(root, output, secret):
    path = destination(output)
    fd, tmp = tempfile.mkstemp(dir=path.parent, prefix='.bld-', suffix='.gpg.partial')
    try:
        with os.fdopen(fd, 'w+b') as f, crypto(secret) as env:
            records = transform(f, env, secret, write=True, root=root)
            os.fsync(f.fileno())
            check(transform(f, env, secret) == records, 'Результат проверки отличается от источника.')
        os.link(tmp, path)
        with directory(path.parent, '.') as parent:
            os.fsync(parent)
        return records
    finally:
        os.unlink(tmp)


def restore(archive, secret, target=None):
    dest = destination(target) if target else None
    stage = None
    fd = os.open(archive, SAFE)
    try:
        with os.fdopen(fd, 'rb') as f, crypto(secret) as env:
            st = os.fstat(fd)
            check(stat.S_ISREG(st.st_mode) and st.st_size > 0, 'Ожидался файл архива.')
            # Authenticate before parsing any archive headers or writing data.
            transform(f, env, secret, authenticate=True)
            if dest:
                stage = Path(tempfile.mkdtemp(dir=dest.parent, prefix='.bld-extract-'))
            records = transform(f, env, secret, stage=stage)
            check(info_key(st) == info_key(os.fstat(fd)), 'Во время чтения архив изменился.')
        if stage:
            # Linux renameat2(RENAME_NOREPLACE) also refuses empty destinations.
            rename = ctypes.CDLL(None, use_errno=True).renameat2
            check(rename(-100, os.fsencode(stage), -100, os.fsencode(dest), 1) == 0,
                  'Не удалось открыть новый каталог. Проверьте путь назначения.')
            stage = None
        return records
    finally:
        if stage:
            shutil.rmtree(stage)


def prompt(label):
    try:
        terminal = open('/dev/tty', 'rb')
    except OSError:
        raise Failure('Нужен интерактивный терминал.') from None
    with terminal as tty, warnings.catch_warnings():
        check(tty.isatty(), 'Нужен интерактивный терминал.')
        warnings.simplefilter('error', getpass.GetPassWarning)
        return getpass.getpass(label).encode('utf-8')


def main():
    os.umask(0o077)
    parser = argparse.ArgumentParser(description='BLD · локальная зашифрованная копия')
    sub = parser.add_subparsers(dest='operation', required=True)
    for name, text in [('backup', 'создать и проверить'), ('verify', 'проверить без извлечения'),
                       ('extract', 'извлечь в новый каталог для проверки')]:
        cmd = sub.add_parser(name, help=text)
        cmd.add_argument('archive', type=Path)
        if name == 'extract':
            cmd.add_argument('destination', type=Path)
    args = parser.parse_args()
    save = args.operation == 'backup'
    check(not save or os.geteuid() == 0, 'Создавайте копию через sudo.')
    secret = prompt('Парольная фраза GPG: ')
    if save:
        check(secret == prompt('Повторите парольную фразу: '), 'Парольные фразы не совпадают.')
        records = backup(Path('/'), args.archive, secret)
    else:
        records = restore(args.archive, secret, getattr(args, 'destination', None))
    counts = [sum(classify(name)[0] == k for name in records) for k in ('report', 'state', 'asset')]
    print('Проверено. TLS совпадает. Отчётов %d, снимков %d, файлов релизов %d.' % tuple(counts))
    for label, path in [('отчёты', REPORTS), ('обновления', CURRENT),
                        ('служба живых уведомлений', 'etc/systemd/system/bld-live.service')]:
        if path not in records:
            print('В копии отсутствует раздел «' + label + '».')


if __name__ == '__main__':
    try:
        main()
    except Failure as exc:
        sys.exit(str(exc))
    except BlockingIOError:
        sys.exit('Хранилище занято. Повторите попытку.')
    except KeyboardInterrupt:
        sys.exit('Операция отменена.')
    except Exception:
        sys.exit('Ошибка BLD. Проверьте доступ, целостность файлов, свободное место, GnuPG и терминал.')
