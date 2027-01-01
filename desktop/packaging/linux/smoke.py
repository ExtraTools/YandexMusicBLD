"""Start both packages on a private Xvfb display without inheriting build settings."""
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import time


def check(exe):
    with tempfile.TemporaryDirectory(dir=Path.cwd()) as temp:
        home=Path(temp)
        env={'HOME':str(home),'DISPLAY':os.environ['DISPLAY'],'PATH':'/usr/bin:/bin','LANG':'C.UTF-8'}
        if 'XAUTHORITY' in os.environ:
            env['XAUTHORITY']=os.environ['XAUTHORITY']
        for k in ('XDG_RUNTIME_DIR','XDG_CONFIG_HOME','XDG_DATA_HOME','XDG_STATE_HOME','XDG_CACHE_HOME'):
            dest=home/k
            dest.mkdir(mode=0o700)
            env[k]=str(dest)

        def run(*cmd):
            return subprocess.check_output(cmd,cwd=home,env=env,text=True,timeout=10)
        if (exe.parent/'shortcut.py').exists():
            shortcut=exe.parent/'shortcut.py'
            run(sys.executable,shortcut,'--install')
            target=Path(env['XDG_DATA_HOME'])/'applications/io.github.ExtraTools.YandexMusicBLD.desktop'
            if str(exe) not in target.read_text() or not (exe.parent/'assets/bld_sun.png').is_file():
                raise RuntimeError('Portable shortcut does not resolve')
            if shutil.which('desktop-file-validate',path=env['PATH']):
                run('desktop-file-validate',target)
            run(sys.executable,shortcut,'--remove')
            if target.exists():
                raise RuntimeError('Portable shortcut not removed')
        with subprocess.Popen([exe],cwd=home,env=env) as app:
            try:
                for _ in range(150):
                    if app.poll() is not None:
                        raise RuntimeError(f'{exe} exited with {app.returncode}')
                    tree=run('xwininfo','-root','-tree')
                    match=re.search(r'(0x[0-9a-f]+).*\("yamusic-bld" "YandexMusicBLD"\)\s+(\d+)x(\d+)',tree)
                    if match and 'IsViewable' in run('xwininfo','-id',match[1]):
                        break
                    time.sleep(.05)
                else:
                    raise RuntimeError('Expected X11 window did not appear')
                wid,w,h=match.groups()
                props=run('xprop','-id',wid,'WM_CLASS','_NET_WM_PID','_NET_WM_NAME')
                if f'= {app.pid}' not in props or '_NET_WM_NAME(UTF8_STRING)' not in props or int(w)<800 or int(h)<480:
                    raise RuntimeError('Window class, size or PID mismatch')
                time.sleep(.6)
                if app.poll() is not None:
                    raise RuntimeError('Unexpected shutdown during startup')
            finally:
                if app.poll() is None:
                    app.terminate()
                    try:
                        app.wait(timeout=8)
                    except subprocess.TimeoutExpired:
                        app.kill()
                        raise
            if app.returncode!=0:
                raise RuntimeError(f'Unexpected SIGTERM exit {app.returncode}')
        print(f'PASS {exe.parent.name}/{exe.name} • {w}×{h}, WM_CLASS YandexMusicBLD, PID, SIGTERM')


if __name__=='__main__':
    for name in sys.argv[1:]:
        check(Path(name))
