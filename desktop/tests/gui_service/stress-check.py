"""Exercise a single isolated synthetic profile across eight X11 launches."""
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
ini.write_text('account\t1\n')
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
def session(label,mode):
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
            wait('wave-0.json')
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

def updates():
    click(91,694)
    click(1224,56)
    click(1102,729)

write_feed('alpha','beta','alpha')
with session('01-mirror-current','stale'):
    snap('01-first-notice')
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
    click(646,441)
    assert prefs().get('quality')=='high'
    wait('stream-done',12)
    tone(220)
    snap('07-old-track')
    click(800,748)
    wait('quality-high')
    wait('sound-1.mp3')
    tone(247)
    snap('07-next-quality')

stamp,body=snapshot.read_text().split('\n',1)
snapshot.write_text(str(int(time.time())-8*86400)+'\n'+body)
with session('08-expired','offline'):
    click(99,642)
    snap('08-no-expired')
print('PASS extended offline checks. Inspect the numbered screenshots for visual content.')
