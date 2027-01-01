#!/usr/bin/python3 -I
# Managed by BLD updates
"""Publish validated Android and opt-in PC updates on the existing diagnostics Nginx."""
import argparse
import base64
import contextlib
import datetime as dt
import fcntl
import hashlib
import http.client
import ipaddress
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import socket
import ssl
import stat
import subprocess
import sys
import tempfile
import urllib.parse
import urllib.request

REPO = 'ExtraTools/YandexMusicBLD'
GH = f'https://github.com/{REPO}/releases'
API = f'https://api.github.com/repos/{REPO}/releases?per_page=100'
FEED = f'https://raw.githubusercontent.com/{REPO}/main/announcement-v2.json'
ROOT = Path('/var/lib/bld-updates')
ETC = Path('/etc/bld-diagnostics')
SITE = Path('/etc/nginx/conf.d/bld-diagnostics.conf')
CONF = Path('/etc/bld-updates.d/static.conf')
BIN = Path('/usr/local/sbin/bld-updates')
PUBLIC = Path('v1/updates')
RELEASES, NEWS = 'releases.json', 'announcement-v2.json'
MAX_RELEASES, MAX_NEWS, MAX_FILE = 3_072_000, 1_550_000, 134_217_728
MAX_TOTAL = 1 << 30
VERSION = r'(?:0|[1-9][0-9]{0,3})(?:[.](?:0|[1-9][0-9]{0,3})){2,3}(?:[A-Za-z](?:[1-9][0-9]{0,2})?)?'
TAG = re.compile(r'v(' + VERSION + r')-build([1-9][0-9]{0,8})')
SNAPSHOT = re.compile(r'[0-9]{8}T[0-9]{6}Z-[a-f0-9]{12}')
PINNED_HOSTS = {'release-assets.githubusercontent.com', 'objects.githubusercontent.com',
                'github-releases.githubusercontent.com'}
EMPTY = {'enabled': False, 'items': []}


class UpdateError(ValueError):
    """Only these messages are safe to show to the operator."""


def require(ok, message='Некорректные данные'):
    if not ok:
        raise UpdateError(message)


def parse(data):
    def pairs(items):
        row = dict(items)
        require(len(row) == len(items), 'Повторяющийся ключ в JSON')
        return row
    return json.loads(data.decode('utf-8'), object_pairs_hook=pairs,
                      parse_constant=lambda _: require(False, 'Недопустимое число'))


def encode(value, limit):
    data = (json.dumps(value, ensure_ascii=False, separators=(',', ':'), allow_nan=False)+'\n').encode()
    require(len(data) <= limit, 'Превышен размер JSON для клиента')
    return data


def regular(file):
    fd = os.open(file, os.O_RDONLY | os.O_NONBLOCK | os.O_NOFOLLOW)
    stream = os.fdopen(fd, 'rb')
    if not stat.S_ISREG(os.fstat(fd).st_mode):
        stream.close()
        raise UpdateError('Нужен обычный файл')
    return stream


def load(file, limit):
    with regular(file) as src:
        data = src.read(limit+1)
    require(len(data) <= limit, 'Слишком большой JSON')
    return parse(data)


def version(value):
    require(type(value) is str and re.fullmatch(VERSION, value) and len(value)<=23, 'Неверная версия')
    digits = re.split('[A-Za-z]', value)[0]
    require(any(int(v) for v in digits.split('.')), 'Нулевая версия')
    base = tuple(map(int,digits.split('.')))
    suffix = value[len(digits):]
    return (base+(0,)*(4-len(base)),suffix[:1].lower(),int(suffix[1:] or 0))


def markup(html):
    stack = []
    pos = 0
    count = 0
    while '<' in html[pos:]:
        start = html.index('<', pos)
        end = html.find('>', start+1)
        require(0 < end-start <= 40 and count < 256, 'Повреждён HTML')
        pos, count = end+1, count+1
        tag = html[start+1:end].strip()
        if tag in ('br', 'br/', 'br /', 'hr', 'hr/', 'hr /'):
            continue
        if tag.startswith('/'):
            require(stack and stack.pop() == tag[1:], 'Несогласованные теги')
            continue
        if tag in ('a href="#history"', 'a href="#updates"', "a href='#history'", "a href='#updates'"):
            require('a' not in stack, 'Вложенная ссылка')
            tag = 'a'
        else:
            require(tag in 'p b i u em strong code s del small blockquote h1 h2 h3 h4 li ul ol'.split(),
                    'Запрещённый HTML')
        in_list = 'ul' in stack or 'ol' in stack
        require(not (tag in ('ul', 'ol') and in_list or tag == 'li' and not in_list), 'Ошибка списка')
        stack.append(tag)
        require(sum(3+len(x) for x in stack) <= 78, 'Слишком глубокий HTML')
    require(not stack, 'Незакрытые теги')


def webp(value):
    require(isinstance(value, str) and len(value)<=700000, 'Слишком большой постер')
    b = base64.b64decode(value, validate=True)
    require(len(b)>=30 and b[:4]==b'RIFF' and b[8:12]==b'WEBP' and
            int.from_bytes(b[4:8], 'little')+8 == len(b), 'Ожидался WebP')
    le = lambda start, size: int.from_bytes(b[start:start+size], 'little')
    if b[12:16]==b'VP8X':
        w, h = le(24, 3)+1, le(27, 3)+1
    elif b[12:16]==b'VP8L' and b[20]==47:
        wh = le(21, 4)
        w, h = (wh & 16383)+1, ((wh >> 14) & 16383)+1
    else:
        require(b[12:16]==b'VP8 ' and b[23:26]==bytes.fromhex('9d012a'), 'Неизвестный WebP')
        w,h = le(26,2)&16383, le(28,2)&16383
    require(0<w<=1600 and 0<h<=1600, 'Постер больше 1600×1600')


def news(raw):
    require(type(raw) is dict and type(raw.get('enabled')) is bool, 'Нужен enabled')
    if 'items' in raw:
        require(set(raw)=={'enabled','items'}, 'Неверный формат ленты')
        rows = raw['items']
    else:
        rows = [raw] if raw['enabled'] or len(raw)>1 else []
    require(type(rows) is list and len(rows)<=16, 'Лента содержит больше 16 записей')
    ids = set()
    for item in rows:
        allowed = ('id title body html poster poster_description kind action enabled starts_at expires_at '
                   'min_build max_build min_version max_version platform').split()
        require(type(item) is dict and set(item)<=set(allowed), 'Недопустимые поля новости')
        key = item.get('id')
        require(type(key) is str and re.fullmatch(r'[A-Za-z0-9._-]{1,80}',key) and key not in ids, 'Неверный id')
        ids.add(key)
        require(type(item.get('enabled',True)) is bool and item.get('kind','info') in ('info','news','important')
                and item.get('action','') in ('','history','updates','windows')
                and item.get('platform','') in ('','android','all','windows','linux','desktop','pc'), 'Тип или действие новости')
        for field, cap in [('title',64), ('body',480), ('html',16000), ('poster_description',1000)]:
            s = item.get(field, '')
            require(isinstance(s,str) and len(s)<=cap, 'Неверная длина '+field)
            if field == 'title':
                require(s.strip(), 'Пустой заголовок')
            elif field in ('html','poster_description'):
                require(len(s.encode('utf-16-le'))<=2*cap, 'Слишком длинное поле '+field)
            require(all((field!='title' and c in '\n\t\r') or
                        (ord(c)>=32 and not 127<=ord(c)<=159 and not 0x2028<=ord(c)<=0x202e
                         and not 0x2066<=ord(c)<=0x2069) for c in s), 'Управляющий символ в тексте')
        require(len(item.get('html','').encode('utf-8'))<=32000, 'Превышено ограничение newsMarkup по UTF-8')
        markup(item.get('html',''))
        if 'poster' in item and item['poster']!='':
            webp(item['poster'])
        lo, hi = item.get('min_build',1), item.get('max_build',2147483647)
        require(type(lo) is int and type(hi) is int and 1<=lo<=hi<=2147483647, 'Границы сборок')
        bounds = [version(item[k]) for k in ('min_version','max_version') if item.get(k,'')!='']
        require(len(bounds)<2 or bounds[0]<=bounds[1], 'Неверные границы версий')
        dates = []
        for k in ('starts_at','expires_at'):
            s = item.get(k)
            if s is not None:
                require(isinstance(s,str) and re.fullmatch(r'[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:[.][0-9]{1,6})?(?:Z|[+-][0-9]{2}:[0-9]{2})',s), 'Дата RFC 3339 с часовым поясом')
                try:
                    date = dt.datetime.fromisoformat(s.replace('Z','+00:00'))
                except ValueError as exc:
                    raise UpdateError('Некорректная дата или часовой пояс') from exc
                require(date.year>=1970 and (s.endswith('Z') or int(s[-2:])<60) and
                        abs(date.utcoffset().total_seconds())<=18*3600, 'Недопустимая дата или смещение UTC')
                dates.append(date.replace(microsecond=0))
        require(len(dates)<2 or dates[0]<dates[1], 'Неверный срок показа')
    encode(raw,MAX_NEWS)
    return raw


def release(row, desktop=False, remote=False):
    require(type(row) is dict and row.get('draft') is False and row.get('prerelease') is False,
            'Допускаются только стабильные релизы')
    tag = row.get('tag_name','')
    match = TAG.fullmatch(tag) if type(tag) is str else None
    require(match and row.get('html_url')==GH+'/tag/'+tag, 'Неизвестный тег или источник')
    ver, build = match.groups()
    version(ver)
    stem = 'YandexMusicBLD-'+ver
    apk = stem+'-arm64-v8a.apk'
    files = {apk}
    if int(build)>1:
        files.add(f'YandexMusicBLD-{int(build)-1}-to-{build}.ympatch')
    pc = {stem+'-Windows-x64-Setup.exe', stem+'-Windows-x64-Portable.zip',
          stem+'-Linux-x86_64.tar.gz', f'yamusic-bld_{ver}-{build}_amd64.deb'}
    assets, seen = [], set()
    body = '' if row.get('body') is None else row['body']
    require(type(body) is str and len(body.encode())<=131072 and type(row.get('assets')) is list,
            'Нужны assets и текстовое описание')
    for asset in row['assets']:
        require(type(asset) is dict and type(asset.get('name')) is str, 'Ошибка имени файла')
        name = asset['name']
        if name not in files and not (desktop and name in pc):
            require(remote or name==stem+'-source.zip' or name in pc, 'Недопустимый артефакт')
            continue
        size, digest = asset.get('size'), asset.get('digest')
        url = f'{GH}/download/{tag}/{name}'
        require(asset.get('browser_download_url')==url and asset.get('state','uploaded')=='uploaded',
                'Не совпал адрес или статус файла')
        require(name not in seen and type(size) is int and 0<size<=MAX_FILE and type(digest) is str
                and re.fullmatch('sha256:[0-9a-f]{64}',digest), 'Повтор, размер или SHA-256 файла')
        seen.add(name)
        assets.append(dict(name=name,size=size,digest=digest,browser_download_url=url,state='uploaded'))
    require(apk in seen, 'Нет APK для стабильного релиза')
    return dict(tag_name=tag,html_url=GH+'/tag/'+tag,draft=False,prerelease=False,body=body,assets=assets)


def build(row):
    return int(row['tag_name'].rsplit('-build',1)[1])


def checked_rows(rows):
    require(type(rows) is list and len(rows)<=100, 'До 100 релизов')
    require(len({build(r) for r in rows})==len(rows), 'Повторяется номер сборки')
    require(sum(a['size'] for r in rows for a in r['assets'])<=MAX_TOTAL, 'Снимок превысит 1 ГиБ')
    encode(rows,MAX_RELEASES)
    return sorted(rows,key=build,reverse=True)


class GitHubRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        url = urllib.parse.urlsplit(newurl)
        require(req.full_url.startswith(GH+'/download/') and url.scheme=='https'
                and url.netloc in PINNED_HOSTS and not url.fragment, 'Неизвестный адрес перенаправления')
        return super().redirect_request(req,fp,code,msg,headers,newurl)


def fetch(url, size=None):
    require(url in (API, FEED) or url.startswith(GH+'/download/'), 'Запрещённый URL')
    req = urllib.request.Request(url,headers={'User-Agent':'BLD-Updates/1','Accept-Encoding':'identity'})
    # Standard HTTPS transport, no GitHub credentials or cookies.
    opener = urllib.request.build_opener(GitHubRedirect())
    src = opener.open(req, timeout=30)
    if src.status!=200 or src.headers.get('Content-Encoding','identity')!='identity' or (
            size and 'Content-Length' in src.headers and src.headers['Content-Length']!=str(size)):
        src.close()
        raise UpdateError('Не совпал HTTP-ответ GitHub')
    return src


def remote_json(url, limit):
    with fetch(url) as src:
        data = src.read(limit+1)
    require(len(data)<=limit, 'GitHub вернул слишком большой ответ')
    return parse(data)


def transfer(src, asset, dst=None):
    remaining = asset['size']
    digest = hashlib.sha256()
    while remaining>0:
        data = src.read(min(remaining, 256*1024))
        require(data, 'Преждевременный конец файла')
        digest.update(data)
        remaining -= len(data)
        if dst is not None:
            dst.write(data)
    require(not src.read(1) and ('sha256:'+digest.hexdigest())==asset['digest'], 'Неверный размер или SHA-256')


def directory(path):
    if not os.path.lexists(path):
        path.mkdir()
        path.chmod(0o755)
    st = path.lstat()
    require(stat.S_ISDIR(st.st_mode) and st.st_uid==os.geteuid() and not (st.st_mode&0o022),
            'Небезопасный каталог '+str(path))


def sync_dir(path):
    fd = os.open(path, os.O_RDONLY|os.O_DIRECTORY|os.O_NOFOLLOW)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


def atomic(path, data, mode=0o644):
    with tempfile.NamedTemporaryFile(dir=path.parent,delete=False) as out:
        tmp = Path(out.name)
        try:
            out.write(data)
            out.flush()
            os.fchmod(out.fileno(),mode)
            os.fsync(out.fileno())
            os.replace(tmp,path)
            sync_dir(path.parent)
        finally:
            tmp.unlink(missing_ok=True)


def asset_map(rows):
    return {Path('files', r['tag_name'], a['name']):a for r in rows for a in r['assets']}


def snapshot_name():
    return dt.datetime.now(dt.timezone.utc).strftime('%Y%m%dT%H%M%SZ-')+secrets.token_hex(6)


class Store:
    def __init__(self, path):
        self.path = Path(path)
        self.revisions = self.path/'snapshots'
        self.link = self.path/'current'

    @contextlib.contextmanager
    def lock(self):
        directory(self.path)
        fd = os.open(self.path,os.O_DIRECTORY|os.O_RDONLY|os.O_NOFOLLOW)
        try:
            fcntl.flock(fd,fcntl.LOCK_EX|fcntl.LOCK_NB)
            require(all(entry.name in ('snapshots','current') for entry in self.path.iterdir()),
                    'Найдены посторонние файлы в хранилище')
            directory(self.revisions)
            yield
        finally:
            os.close(fd)

    def locate(self, name):
        require(isinstance(name,str) and SNAPSHOT.fullmatch(name), 'Неверный ID снимка')
        path = self.revisions/name
        require(not path.is_symlink() and path.is_dir(), 'Нет такого снимка')
        return path

    def current(self):
        if not os.path.lexists(self.link):
            return None
        name = os.readlink(self.link)
        require(name=='snapshots/'+Path(name).name, 'Неверная ссылка current')
        return self.locate(Path(name).name)

    def inspect(self, path, verify=False):
        if not path:
            return [],EMPTY,{}
        base = path/PUBLIC
        for d in (path,path/'v1',base):
            require(d.is_dir() and not d.is_symlink(), 'Неверный каталог снимка')
        raw = load(base/RELEASES,MAX_RELEASES)
        require(type(raw) is list, 'Ждём массив релизов')
        rows = checked_rows([release(r,desktop=True) for r in raw])
        require(raw==rows,'Снимок изменён')
        feed = news(load(base/NEWS,MAX_NEWS))
        state = load(path/'state.json',1024)
        require(type(state) is dict and type(state.get('local_news')) is bool, 'Повреждён снимок')
        if verify:
            assets = asset_map(rows)
            names = {Path(NEWS),Path(RELEASES)} | set(assets)
            for entry in base.rglob('*'):
                require(not entry.is_symlink() and (entry.is_dir() or entry.relative_to(base) in names),
                        'Лишний файл или ссылка в снимке')
            for rel,asset in assets.items():
                with regular(base/rel) as src:
                    transfer(src,asset)
        return rows,feed,state

    def activate(self,path):
        tmp = self.path/('.switch-'+secrets.token_hex(8))
        try:
            tmp.symlink_to('snapshots/'+path.name)
            os.replace(tmp,self.link)
            sync_dir(self.path)
        finally:
            tmp.unlink(missing_ok=True)

    def update(self,rows,feed,local_news,local=None):
        rows = checked_rows(rows)
        feed = news(feed)
        old = self.current()
        old_rows, old_news, state = self.inspect(old)
        old_files = asset_map(old_rows)
        files = asset_map(rows)
        if old_rows:
            require(rows and build(rows[0])>=build(old_rows[0]), 'Сборка старее активной. Используй rollback')
        old_tags = {build(r):r['tag_name'] for r in old_rows}
        for row in rows:
            require(old_tags.get(build(row),row['tag_name'])==row['tag_name'], 'Смена тега для готовой сборки')
        for rel in old_files:
            if rel.parent.name in {r['tag_name'] for r in rows}:
                require(rel in files, 'Потерян файл уже опубликованной сборки. Проверь --desktop')
        for rel,asset in files.items():
            require(rel not in old_files or asset==old_files[rel], 'Замена опубликованного файла запрещена')
        if old and old_rows==rows and old_news==feed and local_news==state['local_news'] and not local:
            self.inspect(old,True)
            return old
        with tempfile.TemporaryDirectory(dir=self.revisions,prefix='.prepare-') as tmp:
            stage = Path(tmp)
            base = stage/PUBLIC
            directory(stage/'v1')
            directory(base)
            for rel,asset in files.items():
                dst = base/rel
                directory(base/'files')
                directory(dst.parent)
                source = (local or {}).get(rel)
                if source is None and rel in old_files:
                    src = old/PUBLIC/rel
                    require(not src.parent.is_symlink() and not src.parent.parent.is_symlink(),
                            'Каталог файлов подменён')
                    with regular(src) as stream:
                        transfer(stream,asset)
                    os.link(src,dst,follow_symlinks=False)
                else:
                    with (regular(source) if source is not None else
                          fetch(asset['browser_download_url'],asset['size'])) as stream:
                        with dst.open('xb') as out:
                            transfer(stream,asset,out)
                            out.flush()
                            os.fchmod(out.fileno(),0o644)
                            os.fsync(out.fileno())
                sync_dir(dst.parent)
            atomic(base/RELEASES,encode(rows,MAX_RELEASES))
            atomic(base/NEWS,encode(feed,MAX_NEWS))
            state = {'previous':old.name if old else None,'local_news':local_news}
            atomic(stage/'state.json',encode(state,1024),0o600)
            if files:
                sync_dir(base/'files')
            sync_dir(base.parent)
            stage.chmod(0o755)
            sync_dir(stage)
            new = self.revisions/snapshot_name()
            stage.rename(new)
            sync_dir(self.revisions)
            self.activate(new)
            return new

    def rollback(self,name=None):
        if not name:
            name = self.inspect(self.current())[2].get('previous')
        require(name, 'Нет предыдущего снимка')
        target = self.locate(name)
        self.inspect(target,True)
        self.activate(target)
        return target

    def sync(self,count=5,desktop=False,replace_news=False):
        old_rows,old_news,state = self.inspect(self.current())
        raw = remote_json(API,MAX_RELEASES)
        require(type(raw) is list and 0<len(raw)<=100 and 1<=count<=100, 'Нужно 1–100 релизов')
        rows = []
        for r in raw:
            require(type(r) is dict, 'Повреждён ответ GitHub')
            if r.get('draft') is True or r.get('prerelease') is True:
                continue
            rows.append(release(r,desktop,True))
        require(len(set(map(build,rows)))==len(rows), 'Повторяющийся номер сборки')
        rows = checked_rows(sorted(rows,key=build,reverse=True)[:count])
        require(rows, 'Не нашёл стабильных релизов')
        if old_rows:
            require(all(r['tag_name'] in {v['tag_name'] for v in rows} for r in old_rows
                        if build(r)>=build(rows[-1])), 'В ответе GitHub пропал активный релиз')
        keep = state.get('local_news',False) and not replace_news
        feed = old_news if keep else news(remote_json(FEED,MAX_NEWS))
        return self.update(rows,feed,keep)

    def publish(self,meta,folder,announcement=None,desktop=False):
        raw = load(meta,MAX_RELEASES)
        row = release(raw,desktop)
        require(not folder.is_symlink() and folder.is_dir(), 'Нужен каталог файлов')
        sources = {p:folder/p.name for p in asset_map([row])}
        rows,feed,state = self.inspect(self.current())
        if rows:
            require(build(row)>=build(rows[0]), 'Указана старая сборка')
        rows = [r for r in rows if r['tag_name']!=row['tag_name']]
        if announcement is not None:
            feed = news(load(announcement,MAX_NEWS))
        return self.update(([row]+rows)[:100],feed,announcement is not None or state.get('local_news',False),sources)

    def pull_news(self):
        rows,_,_ = self.inspect(self.current())
        return self.update(rows,news(remote_json(FEED,MAX_NEWS)),False)

    def announce(self,file):
        rows,_,_ = self.inspect(self.current())
        return self.update(rows,news(load(file,MAX_NEWS)),True)

    def show(self,verify=False):
        current = self.current()
        require(current,'Нет активного снимка')
        rows,feed,state = self.inspect(current,verify)
        print('Активен',current.name)
        for r in rows:
            print(r['tag_name'],len(r['assets']),'файлов,',sum(a['size'] for a in r['assets']),'байт')
        print('Объявления', 'включены' if feed['enabled'] else 'выключены',
              'локальные' if state.get('local_news') else 'GitHub')
        for item in feed.get('items',[feed] if 'id' in feed else []):
            print(item['id'],item['title'])
        print('Снимки',*sorted(p.name for p in self.revisions.iterdir() if SNAPSHOT.fullmatch(p.name)))
        if verify:
            print('SHA-256 и размеры проверены')


INCLUDE = '    include /etc/bld-updates.d/*.conf;\n'
MARK = '# Managed by BLD updates\n'


def config_site(site, ip):
    anchor = '    location / { return 404; }\n'
    require(site.startswith('# Managed by BLD diagnostics\n') and
            '    listen 8443 ssl default_server;\n' in site and
            f'    server_name {ip};\n' in site and '    location = /v1/diagnostics {\n' in site and
            '    ssl_certificate /etc/bld-diagnostics/server.crt;\n' in site and
            site.count(anchor)==1 and site.count(INCLUDE)<=1 and '/v1/updates' not in site,
            'Неизвестный конфиг BLD diagnostics. Ничего не меняю')
    if INCLUDE not in site:
        site = site.replace(anchor,INCLUDE+anchor)
    return site


def nginx_config():
    version_rx = r'[0-9]{1,4}(?:[.][0-9]{1,4}){2,3}(?:[a-zA-Z][0-9]{0,3})?'
    code = r'[1-9][0-9]{0,8}'
    files = (f'(?:YandexMusicBLD-{version_rx}-(?:arm64-v8a[.]apk|Windows-x64-(?:Setup[.]exe|Portable[.]zip)|'
             f'Linux-x86_64[.]tar[.]gz)|YandexMusicBLD-{code}-to-{code}[.]ympatch|'
             f'yamusic-bld_{version_rx}-{code}_amd64[.]deb)')
    paths = f'(?:releases[.]json|announcement-v2[.]json|files/v{version_rx}-build{code}/{files})'
    return MARK + '''location ~ "^/v1/updates/@PATHS@$" {
    if ($request_method !~ ^(GET|HEAD)$) { return 405; }
    if ($request_uri != $uri) { return 404; }
    root /var/lib/bld-updates/current;
    disable_symlinks on from=/var/lib/bld-updates/current;
    autoindex off;
    open_file_cache off;
    try_files $uri =404;
    types { application/json json; }
    default_type application/octet-stream;
    etag off;
    if_modified_since off;
    max_ranges 1;
    add_header Cache-Control "no-store" always;
    add_header X-Content-Type-Options nosniff always;
}
'''.replace('@PATHS@',paths)


def probe(ip, cert, expected, port=8443):
    """Connect only to loopback. Check IP SAN and the exact existing certificate."""
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    ctx.load_verify_locations(cafile=str(cert))
    pinned = ssl.PEM_cert_to_DER_cert(cert.read_text())
    for route, status, body in [('/v1/updates/releases.json',200,expected),('/v1/diagnostics',405,None)]:
        with socket.create_connection(('127.0.0.1',port),timeout=4) as raw:
            with ctx.wrap_socket(raw,server_hostname=ip) as conn:
                require(conn.getpeercert(binary_form=True)==pinned, 'Сертификат изменился')
                conn.sendall(f'GET {route} HTTP/1.1\r\nHost: {ip}\r\nConnection: close\r\n\r\n'.encode())
                with http.client.HTTPResponse(conn) as response:
                    response.begin()
                    require(response.status==status and (body is None or response.read(len(body)+1)==body),
                            'Ответ Nginx отличается от ожидаемого')


def run(*args):
    subprocess.run(args,check=True,env={'PATH':'/usr/sbin:/usr/bin:/sbin:/bin'})


def commit_site(site,program,check):
    changes = [(CONF,nginx_config().encode(),0o644),(SITE,site,0o644),(BIN,program,0o755)]
    saved = []
    reload_attempted = False
    try:
        for path, data, mode in changes:
            previous = path.read_bytes() if path.exists() else None
            if previous==data and stat.S_IMODE(path.stat().st_mode)==mode:
                continue
            saved.append((path,previous,stat.S_IMODE(path.stat().st_mode) if previous is not None else mode))
            atomic(path,data,mode)
        run('nginx','-t')
        # Reload even on a retry after an interrupted installation.
        reload_attempted = True
        run('systemctl','reload','nginx')
        check()
    except BaseException:
        for path,previous,mode in reversed(saved):
            if previous is None:
                path.unlink(missing_ok=True)
            else:
                atomic(path,previous,mode)
        if reload_attempted:
            run('nginx','-t')
            run('systemctl','reload','nginx')
        raise


def install(store):
    import time
    cert = ETC/'server.crt'
    owner = ETC/'receiver-ip'
    require(ETC.is_dir() and not ETC.is_symlink() and SITE.exists() and owner.exists() and cert.exists(),
            'Сначала установи сервер BLD diagnostics')
    for path in (SITE,cert,owner,BIN,CONF):
        if not os.path.lexists(path):
            continue
        st = path.lstat()
        require(stat.S_ISREG(st.st_mode) and st.st_uid==os.geteuid() and not st.st_mode&0o022,
                'Небезопасный системный файл '+str(path))
    directory(CONF.parent)
    require(all(p==CONF for p in CONF.parent.iterdir()) and
            (not CONF.exists() or CONF.read_text().startswith(MARK)) and
            (not BIN.exists() or BIN.read_text().startswith('#!/usr/bin/python3 -I\n'+MARK)),
            'Уже есть чужие файлы обновлений')
    ip = str(ipaddress.IPv4Address(owner.read_text().strip()))
    site = config_site(SITE.read_text(),ip).encode()
    run('systemctl','is-active','--quiet','nginx')
    active = store.current()
    if not active:
        require(not any(store.revisions.iterdir()), 'Потеряна ссылка current. Выбери снимок для rollback')
        active = store.update([],EMPTY,False)
    store.inspect(active,True)
    expected = (active/PUBLIC/RELEASES).read_bytes()

    def check():
        for attempt in range(20):
            try:
                probe(ip,cert,expected)
                return
            except (OSError,ValueError,http.client.HTTPException):
                if attempt==19:
                    raise
                time.sleep(.15)
    commit_site(site,Path(__file__).read_bytes(),check)
    print('Готово. TLS-сертификат и ответ сервера проверены')
    print(f'https://{ip}:8443/v1/updates/releases.json')


def compose(args):
    """Produce a validated local feed. Deliberately has no Store or network access."""
    item = {'id':args.id or 'news-'+snapshot_name(), 'kind':args.kind, 'title':args.title,
            'body':args.body, 'platform':args.platform, 'action':args.action}
    for key in ('min_build','max_build','min_version','max_version','starts_at','expires_at'):
        value = getattr(args,key)
        if value is not None:
            item[key] = value
    require(item['body'].strip(), 'Нужен непустой текст')
    if args.group=='all':
        require(args.build is None,'Для --build выбери --group older, exact или newer')
    else:
        require(args.build is not None and 1<=args.build<=2147483647,
                'Группе нужен --build от 1 до 2147483647')
        require(args.min_build is None and args.max_build is None,
                'Задай либо группу, либо явный диапазон сборок')
        if args.group=='older':
            item['max_build'] = args.build-1
        elif args.group=='newer':
            item['min_build'] = args.build+1
        else:
            item['min_build'] = item['max_build'] = args.build
    rows = []
    if args.append:
        existing = news(load(args.append,MAX_NEWS))
        require(existing['enabled'], 'Исходная лента выключена')
        rows = existing.get('items',[existing])
    result = news({'enabled':True,'items':[item]+rows})
    data = encode(result,MAX_NEWS)
    print('Проверено. Новость',item['id'],'•',item['title'])
    print(item['body'])
    print('Платформа',item['platform'],'• действие',item['action'] or 'закрыть')
    print('Сборки',item.get('min_build',1),'—',item.get('max_build',2147483647),
          '• версии',item.get('min_version','любая'),'—',item.get('max_version','любая'))
    print('Показ',item.get('starts_at','сразу'),'—',item.get('expires_at','без срока'))
    print('Всего записей',len(result['items']),'• размер',len(data),'байт')
    if args.dry_run:
        return
    require(not os.path.lexists(args.output),'Выходной файл существует, задай другое имя через --output')
    # Link only complete files and never follow or replace a target symlink.
    with tempfile.NamedTemporaryFile(dir=args.output.parent) as tmp:
        tmp.write(data)
        tmp.flush()
        os.fsync(tmp.fileno())
        os.link(tmp.name,args.output)
    print('Файл создан локально. Публикация не выполнялась')


def compose_parser(commands):
    cmd = commands.add_parser('compose',help='Подготовить и проверить локальный JSON без sudo')
    cmd.add_argument('--id',help='Уникальный ID без пробелов. По умолчанию создаётся автоматически')
    cmd.add_argument('--title',required=True,help='Заголовок, до 64 символов')
    cmd.add_argument('--body',required=True,help='Текст, до 480 символов')
    cmd.add_argument('--action',choices=['updates','history','windows'],default='',help='Кнопка в приложении')
    cmd.add_argument('--kind',choices=['info','news','important'],default='news')
    cmd.add_argument('--platform',choices=['all','android','windows','linux','pc','desktop'],default='all',
                     help='Все, Android, Windows, Linux или оба ПК (pc и desktop)')
    cmd.add_argument('--starts-at',help='Начало показа в RFC 3339, например 2027-01-01T10:00:00Z')
    cmd.add_argument('--expires-at',help='Конец показа в RFC 3339')
    cmd.add_argument('--group',choices=['all','older','exact','newer'],default='all',
                     help='Все, старее указанной сборки, ровно эта сборка, новее указанной сборки')
    cmd.add_argument('--build',type=int,help='Номер сборки для группы')
    cmd.add_argument('--min-build',type=int)
    cmd.add_argument('--max-build',type=int)
    cmd.add_argument('--min-version')
    cmd.add_argument('--max-version')
    cmd.add_argument('--append',type=Path,help='Поместить новость перед записями из указанной ленты')
    cmd.add_argument('--output',type=Path,default=Path(NEWS),help='Новый выходной файл')
    cmd.add_argument('--dry-run',action='store_true',help='Только проверка и предпросмотр')


def main():
    parser = argparse.ArgumentParser(description='Обновления и объявления YandexMusicBLD')
    commands = parser.add_subparsers(dest='command',required=True)
    compose_parser(commands)
    commands.add_parser('install',help='Подключить к серверу BLD diagnostics')
    sync = commands.add_parser('sync',help='Синхронизировать с GitHub')
    sync.add_argument('--count',type=int,default=5,help='Количество последних стабильных релизов')
    sync.add_argument('--replace-news',action='store_true',help='Заменить локальную ленту лентой GitHub')
    publish = commands.add_parser('publish',help='Добавить локальный релиз')
    publish.add_argument('metadata',type=Path)
    publish.add_argument('files',type=Path)
    publish.add_argument('--news',type=Path)
    for cmd in (sync,publish):
        cmd.add_argument('--desktop',action='store_true',help='Включить также сборки для ПК')
    commands.add_parser('announce',help='Заменить ленту объявлений').add_argument('file',type=Path)
    commands.add_parser('pull-news',help='Явно заменить ленту лентой GitHub без изменения релизов')
    commands.add_parser('show',help='Показать активную версию и список снимков')
    commands.add_parser('verify',help='Проверить файлы и метаданные')
    commands.add_parser('rollback',help='Активировать проверенный снимок').add_argument('snapshot',nargs='?')
    args = parser.parse_args()
    if args.command=='compose':
        return compose(args)
    require(sys.platform=='linux' and not os.geteuid(),'Запусти на Ubuntu через sudo')
    require(args.command=='install' or ROOT.is_dir(),'Сначала запусти install')
    store = Store(ROOT)
    with store.lock():
        if args.command=='install':
            install(store)
            return
        if args.command=='sync':
            store.sync(args.count,args.desktop,args.replace_news)
        elif args.command=='publish':
            store.publish(args.metadata,args.files,args.news,args.desktop)
        elif args.command=='pull-news':
            store.pull_news()
        elif args.command=='announce':
            store.announce(args.file)
        elif args.command=='rollback':
            store.rollback(args.snapshot)
        store.show(args.command=='verify')


if __name__=='__main__':
    try:
        main()
    except (ValueError,OSError,RecursionError,subprocess.CalledProcessError,http.client.HTTPException) as exc:
        # Never echo HTTP redirect URLs, response bodies, or untrusted JSON in the terminal.
        reason = str(exc) if isinstance(exc,UpdateError) else type(exc).__name__
        raise SystemExit('Ошибка BLD — '+reason)
