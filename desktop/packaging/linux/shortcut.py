#!/usr/bin/env python3
"""Add a user-only desktop shortcut for this extracted copy, on explicit request."""
import argparse
import os
from pathlib import Path
import tempfile

cli=argparse.ArgumentParser(description=__doc__)
action=cli.add_mutually_exclusive_group(required=True)
action.add_argument('--install',action='store_true')
action.add_argument('--remove',action='store_true')
args=cli.parse_args()
folder=Path(__file__).resolve().parent
exe=folder/'yamusic-bld'
icon=folder/'assets/bld_sun.png'
data=Path(os.environ.get('XDG_DATA_HOME') or Path.home()/'.local/share')
if not data.is_absolute() or any(ord(c)<32 for c in str(folder)):
    raise SystemExit('Нужны абсолютный путь и имя без управляющих символов.')
target=data/'applications/io.github.ExtraTools.YandexMusicBLD.desktop'
# Exec has two escaping layers, a desktop-entry string and a quoted argument.
quoted=''.join(('\\'+c if c in '\\"$\u0060' else '%%' if c=='%' else c) for c in str(exe))
escape=lambda s:str(s).replace('\\','\\\\')
text=f'''[Desktop Entry]
Type=Application
Name=Yandex Music BLD
Name[ru]=Яндекс Музыка BLD
Exec="{escape(quoted)}"
Icon={escape(icon)}
Terminal=false
StartupWMClass=YandexMusicBLD
StartupNotify=false
Categories=AudioVideo;Audio;Music;Player;
X-BLD-Portable=true
'''
if os.path.lexists(target):
    if target.is_symlink() or not target.is_file() or target.read_text()!=text:
        raise SystemExit('Уже существует другой ярлык. Он оставлен без изменений.')
    if args.remove:
        target.unlink()
        print('Ярлык удалён.')
    else:
        print('Этот ярлык уже установлен.')
elif args.install:
    if not os.access(exe,os.X_OK) or not icon.is_file():
        raise SystemExit('Проверьте, что архив распакован полностью.')
    target.parent.mkdir(parents=True,exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=target.parent,mode='w',encoding='utf-8') as f:
        f.write(text)
        f.flush()
        os.fchmod(f.fileno(),0o644)
        os.link(f.name,target)
    print('Ярлык создан в меню приложений.')
