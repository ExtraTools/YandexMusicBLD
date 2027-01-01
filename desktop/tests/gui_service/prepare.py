"""Generate a private, disposable Linux development copy. Never alters the app tree."""
import argparse, json, shutil, struct, subprocess, sys, zlib
from pathlib import Path
src=Path(__file__).parent.resolve()
parser=argparse.ArgumentParser()
parser.add_argument('desktop',type=Path)
parser.add_argument('out',type=Path)
parser.add_argument('--assets',type=Path)
parser.add_argument('--news',type=Path)
parser.add_argument('--updates',type=Path)
args=parser.parse_args()
desk=args.desktop.resolve()
out=args.out.resolve()
if out.is_relative_to(desk.parent) or desk.is_relative_to(out):raise SystemExit('Use a separate output directory')
out.mkdir(exist_ok=True,parents=True)
marker=out/'.offline-bld'
if not marker.exists() and any(out.iterdir()):raise SystemExit('Use an empty scratch directory')
marker.touch()
work=out/'source'
copy=work/'desktop'
dist=out/'build/linux/dist'
files=dist/'fixtures'
files.mkdir(parents=True,exist_ok=True)
copy.mkdir(parents=True,exist_ok=True)
def sync(a,b):
    if any(p.is_symlink() for p in a.rglob('*')):raise SystemExit('Expected plain source directory')
    if b.exists():shutil.rmtree(b)
    shutil.copytree(a,b)
for name in ['src','vendor','blood','tools']:sync(desk/name,copy/name)
sync(desk.parent/'blood',work/'blood')
if args.assets:
    sync(args.assets.resolve(),dist/'assets')
else:
    subprocess.run([sys.executable,desk/'tools/assets.py',dist],check=True)

linux=copy/'packaging/linux';linux.mkdir(parents=True,exist_ok=True)
shutil.copy2(desk/'packaging/linux/link.sh',linux/'link.sh')
def replace(text,key,value):
    if text.count(key)!=1:raise SystemExit('Inspect updated build anchor '+key[:32])
    return text.replace(key,value)
script=(desk/'build.py').read_text()
script=replace(script,'"-DBLD_MONOLITHIC=1"','"-DBLD_MONOLITHIC=1","-DBLD_TEST=1","-DBLD_GUI_FIXTURE=1"')
a=script.index('keys=obj/');b=script.index('archive=lib/',a)
script=script[:a]+'# No production key compiler in this test build.\n'+script[b:]
script=replace(script,'binpath=dist/("YandexMusicBLD.exe" if win else "yamusic-bld")','binpath=dist/"bld-gui-tests-only"')
(copy/'build.py').write_text(script)
x=copy/'src/x11.c'
text=x.read_text()
a=text.index('        char *av[]={"xdg-open"')
b=text.index('    }else if(',a)
text=text[:a]+'        return 0; /* test window never opens external apps */\n'+text[b:]
text=replace(text,'int os_dirs(char *exe,char *data,char *cache,char *music,size_t cap){','''int os_dirs(char *exe,char *data,char *cache,char *music,size_t cap){
    const char *allow=getenv("BLD_GUI_TEST_ONLY");
    if(!allow||strcmp(allow,"1")||!getenv("BLD_GUI_FILES"))return 0;''')
x.write_text(text.replace('title("Яндекс Музыка BLD")','title("BLD · Офлайн-тест интерфейса")'))
platform=copy/'src/service/platform_linux.c'
text=platform.read_text()
a=text.index('int bld_open_device(void) {')
b=text.index('\n}',a)+2
text=text[:a]+'int bld_open_device(void) {return BLD_UNAVAILABLE;}'+text[b:]
text=replace(text,'v->lib=dlopen("libsecret-1.so.0",RTLD_NOW|RTLD_LOCAL|RTLD_NODELETE);','return BLD_OK; /* no user keyring */')
platform.write_text(text)
shutil.copyfile(src/'fixture.c',copy/'src/service/fixture_backend.c')
def encode(o):return json.dumps(o,ensure_ascii=False,separators=(',',':'))
def save(name,o): (files/name).write_text(encode(o))
def make_cover(path, seed):
    # Plain RGB test pattern with an index-dependent central disk. No artwork is read.
    n=240
    def block(kind, data):
        return struct.pack('>I',len(data))+kind+data+struct.pack('>I',zlib.crc32(kind+data))
    scan=bytearray()
    for y in range(n):
        scan.append(0)
        for x in range(n):
            disk=(x-120)**2+(y-120)**2 < (32+seed*4)**2
            scan.extend((255 if disk else (seed*31+y//2)%200, (x//2+seed*15)%190+30, 252 if disk else (seed*59+y//4)%180+36))
    ihdr=struct.pack('>IIBBBBB',n,n,8,2,0,0,0)
    path.write_bytes(bytes.fromhex('89504e470d0a1a0a')+block(b'IHDR',ihdr)+block(b'IDAT',zlib.compress(scan))+block(b'IEND',b''))

tracks=[];artists=[];albums=[];lists=[];search=[]
seconds=22
for i in range(12):
    codec='flac' if i==0 else 'mp3'
    local=files/f'sound-{i}.{codec}'
    options=['-c:a','flac'] if i==0 else ['-c:a','libmp3lame','-b:a','128k']
    subprocess.run(['ffmpeg','-hide_banner','-nostdin','-loglevel','error','-y','-threads','1',
                    '-filter_threads','1','-f','lavfi','-i',f'sine=frequency={220+i*27}:sample_rate=44100:duration={seconds}',
                    '-af','volume=0.25,afade=in:d=0.15,afade=out:st=21:d=1','-ac','2',*options,
                    '-threads','1',str(local)], check=True)
    make_cover(files/f'cover-{i}.png',i)
    tags={'title':'River Panel' if i==1 else f'Орбита {i+1:02d}',
          'artist':f'Тестовый ансамбль {i+1:02d}', 'album':f'Signals {i+1:02d}'}
    cover=f'avatars.mds.yandex.net/get-music-content/{i+1}/%%'
    artist=dict(id=200+i,name=tags['artist'],coverUri=cover)
    album=dict(id=300+i,title=tags['album'],artists=[artist],year=2026,coverUri=cover)
    track=dict(id=100+i,title=tags['title'],artists=[artist],albums=[album],
               coverUri=cover,durationMs=seconds*1000,available=True)
    tracks.append(track);artists.append(artist);albums.append(album)
    search.append(' '.join([tags['title'],tags['artist'],tags['album']]).lower())
    save(f'artist-{i}.json',dict(result=dict(tracks=[track])))
    save(f'album-{i}.json',dict(result={**album,'volumes':[[track]]}))
    save(f'stream-{i}.json',dict(result=dict(downloadInfo=dict(codec=codec,transport='raw',bitrate=128000,
         url=f'https://storage.mds.yandex.net/gui/sound-{i}.{codec}'))))
for i,(title,items) in enumerate([('Вечерний маршрут',tracks[:6]),('В движении',tracks[6:]),('Все записи',tracks)]):
    row=dict(kind=400+i,uid=77,owner=dict(uid=77,name='Тест BLD'),title=title,trackCount=len(items),coverUri=items[0]['coverUri'])
    lists.append(row)
    save(f'list-{i}.json',dict(result={**row,'tracks':[dict(track=t) for t in items]}))
save('playlists.json',dict(result=lists))
save('artists.json',dict(result=dict(artists=artists)))
save('albums.json',dict(result=dict(albums=albums)))
save('similar.json',dict(result=dict(similarTracks=tracks[1:6])))
for i in [0,1]:
    seq=tracks[i*6:i*6+6]
    save(f'wave-{i}.json',dict(result=dict(radioSessionId='fixture-session',batchId=f'fixture-{i}',sequence=[dict(track=t) for t in seq])))
header=copy/'src/service/catalogue_fixtures.h'
with header.open('w') as f:
    for label,rows in [('tracks',tracks),('artists',artists),('albums',albums),('lists',lists),('index_rows',search),('list_names',[r['title'].lower() for r in lists])]:
        f.write('static const char *const fixture_'+label+'[]={\n')
        for row in rows:f.write(encode(row if isinstance(row,str) else encode(row))+',\n')
        f.write('};\n')
tag='v0.2.1.2-build23'
updates=[dict(tag_name='v0.9.9-build88',draft=False,prerelease=False,assets=[dict(name='mobile.apk',size=72000)]),
         dict(tag_name=tag,draft=False,prerelease=False,html_url=f'https://github.com/ExtraTools/YandexMusicBLD/releases/tag/{tag}',
              body='- Тестовая карточка обновления\n- Установка отключена',assets=[dict(name='YandexMusicBLD-0.2.1.2-Linux-x86_64.tar.gz',state='uploaded',size=10763452)])]
article=('<p>Длинная статья для проверки колеса мыши и клавиатуры.</p>'+
         ''.join(f'<p>Раздел {n}. В каталоге есть записи, подборки и альбомы. Откройте первую карточку и вернитесь к результатам поиска.</p>' for n in range(1,13))+
         '<p>Конец статьи. Переход к обновлениям остаётся доступен.</p>')
news=dict(enabled=True,items=[dict(id='mobile-only',title='Не показывать на ПК',body='Контроль фильтра',platform='android'),
    dict(id='gui-local-notice',enabled=True,platform='pc',kind='news',action='updates',
         title='Проверка уведомлений',html=article,body='Тестовое сообщение. Никакие данные не отправляются.')])
for file,obj,override in [('news.json',news,args.news),('updates.json',updates,args.updates)]:
    if override is not None:
        obj=json.loads(override.read_text())
        if len(encode(obj).encode())>3000000:raise SystemExit('Oversized test data')
    save(file,obj)
print('Prepared a Linux test-only build under',out)
