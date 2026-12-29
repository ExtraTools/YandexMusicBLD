from pathlib import Path
import os
import re
root=Path(__file__).resolve().parents[1]
r=Path(os.environ["RS_ROOT"]).resolve() if "RS_ROOT" in os.environ else next(
    (path for path in (root.parent/"YandexMusicRS", root.parent/"YandereMusic")
     if (path/"shared/glyphs.rs").is_file()), None)
if r is None or not (r/"shared/glyphs.rs").is_file():
    raise SystemExit("Set RS_ROOT to a local RS checkout containing shared/glyphs.rs")
os.chdir(root)
glyphs=(r/'shared/glyphs.rs').read_text()
java=Path('android/java/RsResources.java').read_text()
android=Path('android/res/drawable')
def draw(key,path,width=2,fill=False):
    assert re.fullmatch('[a-z0-9_]+',key)
    assert re.fullmatch(r'[ ,\.\-0-9a-zA-Z]+',path),path
    stroke= f'android:strokeWidth="{width}" android:strokeColor="#ffffffff" android:strokeLineCap="round" android:strokeLineJoin="round" ' if width else ''
    paint= 'android:fillColor="#ffffffff" ' if fill else ''
    (android/f'rs_{key}.xml').write_text(f'''<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp" android:viewportHeight="24" android:viewportWidth="24">
    <path {paint}{stroke}android:pathData="{path}"/>
</vector>
''')
for key,name in re.findall(r'symbol\(r,"(.*?)","(.*?)"\)',java):
    p=re.search(r'"'+name+r'".*?=> "(.*?)",',glyphs)
    if p:draw(key,p[1],0 if key=='burst' else 2,key in ('play','pause','burst','liked'))
common=(r/'android/ui/common.slint').read_text()
skips=common.split('component SkipIcon inherits Path')[1].split('component DeviceIcon')[0]
for key,path in zip(['next','prev'],re.findall(r'"(M.*?)"',skips)): draw(key,path,0,True)
draw('devices',re.search('commands: "(.*?)"',common.split('component DeviceIcon')[1])[1],1.8)
player=(r/'android/ui/player.slint').read_text()
glyphs=re.findall(r'glyph: "(.*?)"',player)
assert len(glyphs)==5
for key,path in zip(['repeat','timer','lyrics','quality','shuffle'],glyphs):draw('tool_'+key,path)
draw('tool_repeat_one',glyphs[0]+' M10.5 10.7L12.5 9.5V14.5')
draw('profile','M16 8a4 4 0 1 1-8 0a4 4 0 1 1 8 0M3 21Q4 14 12 14T21 21')
print('RS symbols',len(list(android.glob('rs_*.xml'))))
draw('prev_page','M15 4l-8 8 8 8')
profile=(r/'android/ui/profile.slint').read_text()
draw('to_top',re.search('commands: "(.*?)"',profile.split('accessible-label: "В начало настроек"')[1])[1])
draw('chevron',re.search('commands: "(.*?)"',profile.split('component Chevron inherits Path')[1])[1])
