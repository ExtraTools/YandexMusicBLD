from pathlib import Path
import json
for k,path in json.loads(Path('tools/paths.json').read_text()).items():
    fill=k in ('play','pause','next','prev','liked','alpha8')
    style='android:fillColor="#ffffffff"' if fill else 'android:strokeWidth="'+('3.5' if k=='menu' else '2')+'" android:strokeColor="#ffffffff" android:strokeLineCap="round" android:strokeLineJoin="round"'
    Path(f'android/res/drawable/i_{k}.xml').write_text(f'<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp" android:viewportHeight="24" android:viewportWidth="24"><path {style} android:pathData="{path}"/></vector>\n')
