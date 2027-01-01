"""Exercise a single isolated synthetic profile across X11 launches."""
import array, os, select, subprocess as sp, time
from pathlib import Path
if [line.split(':')[0].strip() for line in Path('/proc/net/dev').read_text().splitlines()[2:]] != ['lo']:
    raise RuntimeError('Expected an isolated network namespace')
def x(*args):
    return sp.check_output(['xdotool',*map(str,args)],stderr=sp.DEVNULL,text=True,timeout=5).strip()
def snap(name):
    time.sleep(.65)
    sp.run(['import','-window',wid,'-depth','8',name+'.png'],check=True,timeout=7)
def click(xp,yp):
    x('mousemove','--window',wid,xp,yp,'click','1')
    time.sleep(.25)
def key(k):
    x('key','--clearmodifiers',k)
    time.sleep(.35)
def tone(expected):
    # Explicitly read the virtual output instead of the default recording source.
    args=['parec','--device=bldtest.monitor','--raw','--rate=16000','--format=s16le',
          '--channels=1','--latency-msec=100']
    with sp.Popen(args,stdout=sp.PIPE,stderr=sp.DEVNULL) as reader:
        try:
            deadline=time.monotonic()+6
            buf=bytearray()
            while time.monotonic()<deadline and reader.poll() is None:
                if not select.select([reader.stdout],[],[],.3)[0]:
                    continue
                buf.extend(os.read(reader.stdout.fileno(),8192))
                while len(buf)>=16000:
                    samples=array.array('h',buf[:16000])
                    del buf[:16000]
                    hz=2*sum(a<0<=b for a,b in zip(samples,samples[1:]))
                    if max(samples)>35 and abs(expected-hz)<=8:
                        print('PulseAudio test tone verified:',hz,'Hz')
                        return
        finally:
            reader.terminate()
            try:reader.wait(2)
            except sp.TimeoutExpired:reader.kill()
    raise RuntimeError(f'Missing expected {expected} Hz signal in virtual sink')

from contextlib import contextmanager
import json
import shutil

root=Path.cwd()
base=Path(os.environ['BLD_DEV_OUT']).resolve()
if not (base/'.offline-bld').is_file() or root.parent!=base or not root.name.startswith('qa-'):
    raise RuntimeError('Use gui-check.sh --extended in a fresh test directory')
for variable,name in [('HOME',''),('XDG_CACHE_HOME','cache'),('XDG_DATA_HOME','data')]:
    if Path(os.environ[variable]).resolve()!=root/name:
        raise RuntimeError('Unexpected profile directory')
dist=base/'build/linux/dist'
files=root/'fixtures'
shutil.copytree(dist/'fixtures',files)
data=Path(os.environ['XDG_DATA_HOME'])/'yamusic-bld'
cache=Path(os.environ['XDG_CACHE_HOME'])/'yamusic-bld'
data.mkdir(mode=0o700)
ini=data/'desktop.ini'
ini.write_text('account\t1\nstar\t/Music/Кино — 夏.flac\n')
favorites=data/'favorites-v1.tsv'
(data/'blood-session-v1.ref').write_text('1'*32)
news=files/'news.json'
snapshot=cache/'announcements-v2.dat'

def write_feed(*ids):
    rows=[dict(enabled=True,platform='android',title='Только Android',id='ignore-android',body='Контроль фильтра')]
    for name in ids:
        rows.append(dict(enabled=True,platform='pc',id=name,kind='news',action='updates',
                         title=f'Статья {name}',body=f'Открыто тестовое сообщение {name}'))
    news.write_text(json.dumps(dict(enabled=True,items=rows),ensure_ascii=False))

def prefs():
    return dict(line.split('\t',1) for line in ini.read_text().splitlines() if '\t' in line)

def read_ids():
    return set(filter(None,prefs().get('read','').split(',')))

def wait(event,seconds=8):
    deadline=time.monotonic()+seconds
    while time.monotonic()<deadline and app.poll() is None:
        if ('fixture: '+event) in trace.read_text().splitlines():return
        time.sleep(.04)
    snap('failed')
    raise RuntimeError('No fixture event '+event)

@contextmanager
def session(label,mode,*,expect_wave=True):
    global app,wid,trace
    trace=root/(label+'.log')
    env=dict(os.environ,BLD_GUI_MODE=mode,BLD_GUI_FILES=str(files),BLD_GUI_TEST_ONLY='1')
    with trace.open('wb') as log:
        app=sp.Popen([dist/'bld-gui-tests-only'],env=env,stdout=log,stderr=log)
        try:
            until=time.monotonic()+15
            while time.monotonic()<until:
                if app.poll() is not None:raise RuntimeError('Test client exited')
                try:
                    wid=x('search','--onlyvisible','--pid',app.pid).splitlines()[-1]
                    break
                except (sp.CalledProcessError,IndexError):time.sleep(.1)
            else:raise RuntimeError('No test window')
            x('windowsize',wid,1279,799,'windowmove',wid,0,0,'windowfocus',wid)
            wait('profile')
            if expect_wave:wait('wave-0.json')
            wait('likes')
            wait('github' if mode in ('offline','broken') else 'news.json')
            time.sleep(.75)
            yield
            if app.poll() is not None:raise RuntimeError('Client exited during QA')
        finally:
            if app.poll() is None:app.terminate()
            try:app.wait(5)
            except sp.TimeoutExpired:
                app.kill()
                app.wait(3)
                raise RuntimeError('Shutdown timeout')
    if app.returncode!=0 or 'blood crash:' in trace.read_text():
        raise RuntimeError(f'Client exited with {app.returncode}')
    assert not list(cache.rglob('*.part')), 'Unfinished transfer'
    print('PASS',label,flush=True)

def mpris(method,*args,ok=True):
    player='org.mpris.MediaPlayer2'
    call=sp.run(['gdbus','call','--session','--dest',player+'.yamusic_bld','--object-path','/org/mpris/MediaPlayer2',
                 '--method','org.freedesktop.DBus.Properties.'+method,player+'.Player',*args],
                capture_output=True,text=True,timeout=4)
    assert (call.returncode==0)==ok,(call.stdout,call.stderr)
    time.sleep(.16)
    return call.stdout

def updates():
    click(91,694)
    click(1224,56)
    click(1102,729)

write_feed('alpha','beta','alpha')
with session('01-mirror-current','stale'):
    snap('01-first-notice')
    assert favorites.read_text()=='BLD1\n+\t/Music/Кино — 夏.flac\n'
    original_stars=favorites.stat().st_mtime_ns
    key('Escape')
    assert read_ids()=={'alpha'},read_ids()
    updates()
    wait('mirror-current')
    wait('github')
    wait('updates.json')
    snap('01-latest-from-reserve')
    assert trace.read_text().index('mirror-current')<trace.read_text().index('github')
    assert snapshot.read_text().split('\n',1)[1]==news.read_text()
    previous=snapshot.read_bytes()

with session('02-no-network','offline'):
    click(99,642)
    snap('02-cached-unread')
    assert snapshot.read_bytes()==previous and read_ids()=={'alpha'}
    click(644,345)
    snap('02-cached-second-open')
    key('Escape')
    assert read_ids()=={'alpha','beta'},read_ids()

write_feed('beta','alpha')
with session('03-reordered','normal'):
    assert read_ids()=={'alpha','beta'}
    snap('03-no-repeated-popup')
    click(99,642)
    snap('03-no-repeated-dots')
    assert snapshot.read_text().split('\n',1)[1]==news.read_text()

write_feed('alpha','gamma','beta')
with session('04-new-notice','normal'):
    snap('04-only-gamma')
    key('Escape')
    assert read_ids()=={'alpha','beta','gamma'},read_ids()

old=snapshot.read_bytes()
with session('05-bad-json','broken'):
    click(99,642)
    snap('05-fallback-cache')
    assert old==snapshot.read_bytes()
    updates()
    snap('05-error')
    assert trace.read_text().count('fixture: github')>=2

with session('06-cancel','slow'):
    click(322,200)
    wait('sound-0.flac')
    partial=list(cache.rglob('*.part'))
    assert partial, 'Expected a transfer in progress'
    # The full response takes ~7 s. Hear the partial FLAC, then ask for
    # another resource while its writer is still running. Neither action
    # may wait for the full file, even on a slow connection.
    tone(220)
    click(94,160)
    x('type','--clearmodifiers','--delay',35,'river')
    key('Return')
    wait('search')
    assert 'fixture: stream-done' not in trace.read_text()
    assert any(f.exists() for f in partial), 'Search blocked until cache commit'
    t=time.monotonic()
    key('ctrl+Right')
    wait('stream-cancelled')
    wait('sound-1.mp3')
    assert not any(f.exists() for f in partial)
    print('Switch dispatched in',round(time.monotonic()-t,3),'s')
    tone(247)
    snap('06-playing-next')
    assert not list(cache.rglob('*.flac')), 'Cancelled stream was committed'

with session('07-quality','slow'):
    click(322,200)
    wait('quality-normal')
    wait('sound-0.flac')
    click(91,694)
    click(555,454)
    snap('07-select')
    click(646,477)
    assert prefs().get('quality')=='high'
    wait('stream-done',12)
    tone(220)
    snap('07-old-track')
    click(800,748)
    wait('quality-high')
    wait('sound-1.mp3')
    tone(247)
    snap('07-next-quality')
    x('windowsize',wid,900,620)
    time.sleep(.45)
    snap('07-narrow')
    click(239,588)
    snap('07-narrow-quality')
    key('Escape')

stamp,body=snapshot.read_text().split('\n',1)
snapshot.write_text(str(int(time.time())-8*86400)+'\n'+body)
with session('08-expired','offline'):
    click(99,642)
    snap('08-no-expired')
# Verify the real controls and the persisted mixer setting. No BLD account,
# real audio device or diagnostics endpoint is used in this namespace.
write_feed()
with session('09-controls','normal'):
    click(322,200)
    wait('sound-0.flac')
    tone(220)
    click(1227,751)
    snap('09-volume')
    click(636,493)
    snap('09-devices')
    click(512,316)
    tone(220)
    click(1227,751)
    click(594,401)
    key('Right')
    key('Up')
    x('mousemove','--window',wid,630,380,'click',5)
    time.sleep(1.2)
    snap('09-level')
    assert prefs().get('volume')=='54',prefs().get('volume')
    assert 'star' not in prefs() and favorites.stat().st_mtime_ns==original_stars
    key('space')
    time.sleep(1.2)
    assert (prefs()['volume'],prefs()['audible'])==('0','54')
    key('Escape')
    click(91,694)
    x('mousemove','--window',wid,615,400,'click','--repeat',7,'--delay',70,5)
    snap('09-settings')
    click(579,516)
    snap('09-journal')
    click(485,626)
    text=(data/'BLD-diagnostics.txt').read_text()
    assert 'Журнал событий' in text and 'FLAC' in text and 'fixture' not in text and 'https:' not in text
    click(789,626)
    snap('09-consent')
    key('Escape')
    assert 'fixture: report' not in trace.read_text()
    click(789,626)
    click(785,501)
    wait('report')
    snap('09-receipt')
    assert trace.read_text().count('fixture: report')==1
    key('Escape')
with session('10-mixer-restore','normal'):
    click(322,200)
    time.sleep(1.2)
    click(1046,750)
    time.sleep(1.2)
    assert prefs().get('volume')=='54'
    tone(220)
    assert 'fixture: report' not in trace.read_text()
    mpris('Set','LoopStatus',"<'Playlist'>")
    assert 'Playlist' in mpris('Get','LoopStatus')
    mpris('Set','LoopStatus',"<'bad'>",ok=False)
    mpris('Set','LoopStatus',"<'None'>")
    mpris('Set','Shuffle','<true>')
    assert 'true' in mpris('Get','Shuffle')
    mpris('Set','Shuffle','<false>')
    assert 'false' in mpris('Get','Shuffle')
    key('space')
    time.sleep(.5)
    queue=data/'queue-v1.tsv'
    meta=queue.read_text().splitlines()[0].split('\t')
    assert meta[:2]==['Q1','77'] and int(meta[3])>1000,meta
    assert 'https:' not in queue.read_text() and str(cache) not in queue.read_text()

with session('11-resume','normal'):
    wait('tracks')
    assert 'fixture: sound-' not in trace.read_text()
    snap('11-restored')
    key('space')
    tone(220)
    assert int(mpris('Get','Position').split('int64 ')[1].split('>')[0])>=int(meta[3])*1000

with session('12-download','normal'):
    click(1219,279)
    snap('12-menu')
    click(585,573)
    library=root/'Music'/'BLD'
    deadline=time.monotonic()+8
    while not list(library.glob('*.flac')) and time.monotonic()<deadline:
        time.sleep(.15)
    saved,=library.glob('*.flac')
    original=saved.read_bytes()
    assert original==(files/'sound-0.flac').read_bytes() and 'Орбита' in saved.name
    assert not list(library.glob('*.part'))
    before=saved.stat()
    click(1219,279)
    click(585,573)
    time.sleep(.7)
    assert list(library.glob('*.flac'))==[saved] and saved.stat().st_ino==before.st_ino
    click(90,357)
    snap('12-saved')
    click(325,201)
    tone(220)
    key('space')
    assert (data/'queue-v1.tsv').read_text().startswith('Q1\tsaved\t')
    assert saved.read_bytes()==original

with session('13-optimization','normal',expect_wave=False):
    assert (data/'queue-v1.tsv').read_text().startswith('Q1\tsaved\t')
    snap('13-saved-on-restart')
    click(91,694)
    click(1119,255)
    snap('13-options')
    click(668,257)  # 30 fps
    click(849,320)  # energy saving
    click(851,414)  # covers
    click(851,469)  # preload
    click(851,524)  # animations
    click(699,624)  # 3 s fade
    time.sleep(.8)
    snap('13-selected')
    want={'fps':'30','eco':'1','ecoArt':'1','ecoPreload':'1','ecoMotion':'1','fadeMs':'3000'}
    assert all(prefs().get(k)==v for k,v in want.items()),prefs()
    key('Escape')
with session('14-optimization-restore','normal',expect_wave=False):
    click(91,694)
    click(1119,255)
    snap('14-restored')
    assert all(prefs().get(k)==v for k,v in want.items()),prefs()
    click(849,320)
    time.sleep(.8)
    assert 'eco' not in prefs()
    assert all(prefs().get(k)==v for k,v in want.items() if k!='eco')
    assert favorites.stat().st_mtime_ns==original_stars
    key('Escape')

# Exercise actual transfer, not the existing cache filled by the playback cases.
# Keep the separate user library and its durable download from case 12.
cache.rename(root/'previous-test-cache')
cache.mkdir(mode=0o700)
with session('15-download-queue','save-queue',expect_wave=False):
    click(91,109)
    wait('wave-0.json')
    time.sleep(.5)
    for i in [2,3,4]:
        click(1219,279+i*60)
        click(585,573)
        if i==2:wait('save-running')
    click(91,355)
    time.sleep(.75)
    click(470,199)
    snap('15-queue')
    click(814,379)  # make the last item next
    snap('15-raised')
    assert 'fixture: save-stopped' not in trace.read_text()
    click(863,269)  # interrupt the active transfer
    wait('save-stopped')
    wait('sound-4.mp3')
    wait('sound-3.mp3')
    deadline=time.monotonic()+8
    while len(list(library.glob('*.mp3')))<2 and time.monotonic()<deadline:time.sleep(.15)
    records=trace.read_text()
    assert records.index('save-stopped')<records.index('sound-4.mp3')<records.index('sound-3.mp3')
    assert len(list(library.glob('*.mp3')))==2
    for i in [3,4]:
        p,=[p for p in library.glob('*.mp3') if '['+str(i+100)+']' in p.name]
        assert p.read_bytes()==(files/f'sound-{i}.mp3').read_bytes()
    assert not list(library.glob('*.part')) and saved.read_bytes()==original
    snap('15-finished')

with session('16-play-during-save','save-retry',expect_wave=False):
    click(91,109)
    wait('wave-0.json')
    time.sleep(.5)
    click(1219,399)
    click(585,573)
    wait('save-running')
    click(387,339)
    wait('save-stopped')
    wait('sound-1.mp3')
    tone(247)
    deadline=time.monotonic()+9
    while len(list(library.glob('*.mp3')))<3 and time.monotonic()<deadline:time.sleep(.15)
    p,=[p for p in library.glob('*.mp3') if '[102]' in p.name]
    assert p.read_bytes()==(files/'sound-2.mp3').read_bytes()
    records=trace.read_text()
    assert records.count('fixture: sound-2.mp3')==2
    assert records.index('save-stopped')<records.index('sound-1.mp3')<records.rindex('sound-2.mp3')
    assert not list(library.glob('*.part')) and saved.read_bytes()==original
    tone(247)
    snap('16-save-restored')

print('PASS extended offline checks. Inspect the numbered screenshots for visual content.')
