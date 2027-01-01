"""Small X11 smoke test for the independent, local-only demo binary."""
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

def wait(op,seconds=8,count=1):
    deadline=time.monotonic()+seconds
    while time.monotonic()<deadline and app.poll() is None:
        if Path('trace.log').read_text().splitlines().count('fixture: '+op)>=count:return
        time.sleep(.1)
    snap('failed')
    raise RuntimeError('No expected fixture event '+op)
with open('trace.log','wb') as log:
    app=sp.Popen([os.environ['BLD_TEST_LAUNCH']],stdout=log,stderr=log)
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
        time.sleep(.4)
        if os.environ.get('BLD_GUI_SIGNED')!='1':
            snap('01-welcome')
            click(220,440)
            wait('device')
            snap('02-code')
        wait('profile')
        wait('wave-0.json')
        wait('likes')
        wait('news.json')
        snap('03-notification')
        key('Escape')
        snap('03-wave')
        click(322,200)
        wait('sound-0.flac')
        tone(220)
        snap('03-play')
        key('space')
        click(94,209)
        wait('tracks')
        snap('04-likes')
        click(94,258)
        wait('playlists.json')
        snap('05-playlists')
        click(346,183)
        wait('list-0.json')
        snap('05-tracks')
        click(94,160)
        x('type','--clearmodifiers','--delay',60,'river')
        key('Return')
        wait('search')
        snap('06-search')
        click(282,246)
        wait('sound-1.mp3')
        tone(247)
        snap('06-playing')
        click(746,749)
        click(412,180)
        snap('06-artists')
        click(352,322)
        wait('artist-1.json')
        snap('06-artist')
        click(268,53)
        snap('06-back')
        click(529,180)
        snap('06-albums')
        click(352,322)
        wait('album-1.json')
        snap('06-album')
        click(105,645)
        wait('news.json')
        snap('07-news')
        click(807,165)
        snap('07-details')
        x('mousemove','--window',wid,640,420,'click','--repeat',3,'--delay',80,5)
        snap('07-scrolled')
        key('End')
        snap('07-end')
        key('Return')
        click(1110,640)
        # A manual check compares both feeds to handle a lagging mirror.
        # The automatic news lookup still skips GitHub on mirror success.
        mode=os.environ.get('BLD_GUI_MODE','normal')
        wait('updates.json',count=2 if mode=='normal' else 1)
        loglines=Path('trace.log').read_text().splitlines()
        if 'fixture: unsupported' in loglines:
            raise RuntimeError('Unexpected catalogue operation')
        mirrors=loglines.count('fixture: mirror')
        backups=loglines.count('fixture: github')
        if mirrors < 2:
            raise RuntimeError('Update feeds were not requested through the mirror')
        if (mode=='fallback' and backups<2) or (mode=='normal' and backups!=1):
            raise RuntimeError('Unexpected fallback pattern')
        if mode=='normal':
            order=[s for s in loglines if s in ('fixture: mirror','fixture: github','fixture: updates.json')]
            assert order[-4:]==['fixture: mirror','fixture: updates.json','fixture: github','fixture: updates.json'],order
        snap('07-updates')
        click(95,759)
        snap('08-profile')
        if app.poll() is not None:
            raise RuntimeError('Test client exited before the final screenshot')
    finally:
        if app.poll() is None:app.terminate()
        try:app.wait(5)
        except sp.TimeoutExpired:
            app.kill()
            app.wait(3)
            raise RuntimeError('Test client did not stop on SIGTERM')
if app.returncode!=0 or 'blood crash:' in Path('trace.log').read_text():
    raise RuntimeError(f'Test client crashed on exit, code {app.returncode}')
print('PASS GUI exercised the local catalogue and closed cleanly without outside network')
