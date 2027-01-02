#!/usr/bin/env python3
"""Verify the mobile deliverable. Only public signature metadata is queried."""
from pathlib import Path
import tempfile, hashlib, subprocess, sys, os, re, zipfile

ROOT=Path(__file__).resolve().parents[1]
TOOLS=Path(os.environ["ANDROID_HOME"])/"build-tools/35.0.0"

PREVIOUS={22:"0.2.1.1",21:"0.2.1",20:"0.2.0.2",19:"0.2.0.1",18:"0.2.0",17:"0.1.3",16:"0.1.2f1",15:"0.1.2",14:"0.1.1",1:"0.1.0",2:"0.1.0",13:"0.1.1cbt10p1",
          **{n+2:f"0.1.1cbt{n}" for n in (1,2,3,4,6,7,8,9,10)}}

def check(valid, note):
    if not valid: raise SystemExit("FAIL: "+note)
    print("PASS:",note)
def android(*args):
    return subprocess.check_output([str(TOOLS/args[0]),*map(str,args[1:])],text=True)
def signed(apk):
    out=android("apksigner","verify","--verbose","--print-certs",apk)
    v2="Verified using v2 scheme (APK Signature Scheme v2): true" in out
    v3="Verified using v3 scheme (APK Signature Scheme v3): true" in out
    # Oreo requires v2. The first test APK targeted Android 9 and was v3.
    check(v3,"valid APK signature "+("v2 and v3" if v2 else "v3")+" · "+apk.name)
    if "sdkVersion:'26'" in android("aapt","dump","badging",apk):
        check(v2,"Android 8-compatible v2 signature")
    codes=re.findall(r"^Signer #[0-9]+ certificate SHA-256 digest: ([0-9a-f]{64})$",out,re.M)
    if len(codes)!=1: raise SystemExit("Unexpected signer count")
    return codes[0]
def verify_history(payload):
    rows=[row.split("\t") for row in payload.decode("utf-8").splitlines()]
    expected=[("0.2.1.2",23),("0.2.1.1",22),("0.2.1",21),("0.2.0.2",20),("0.2.0.1",19),("0.2.0",18),("0.1.3",17),("0.1.2f1",16),("0.1.2",15),("0.1.1",14),("0.1.0",2)]
    check(all(len(row)==4 for row in rows) and
          [(name,int(code)) for name,code,_,_ in rows]==expected and
          [row[3] for row in rows]==["android","android","all","android","all","pc"]+["android"]*(len(expected)-6) and
          all(0<len(note.encode())<=3000 and "<!--" not in note for _,_,note,_ in rows) and
          "предзагруз" in next(row[2] for row in rows if row[0]=="0.1.2") and "CBT5" not in str(rows),
          "offline history includes platform labels and eleven stable versions, newest first")
def verify(apk, prior=None):
    original=signed(apk)
    android("zipalign","-c","-P","16","4",apk)
    print("PASS: native zip alignment 16 KiB")
    current=android("aapt","dump","badging",apk)
    check("name='app.local.yandexmusicbld' versionCode='23' versionName='0.2.1.2'" in current and
        "sdkVersion:'26'" in current and "targetSdkVersion:'35'" in current and
        "application-label:'YandexMusicBLD'" in current and "native-code: 'arm64-v8a'" in current,
        "0.2.1 FIX2 (23), BLD application ID, SDK 26/35, ARM64")
    if prior:
        old=android("aapt","dump","badging",prior)
        check(any(f"name='app.local.yandexmusicbld' versionCode='{code}' versionName='{name}'" in old
                  for code,name in PREVIOUS.items()),"previous APK is a compatible stable or preview build")
        check(signed(prior)==original,"matches the signing certificate of the previous APK")
        def code(badging):
            return int(re.search(r"versionCode='(\d+)'",badging).group(1))
        check(code(current)>code(old),"version code increases for in-place update")
    xml=android("aapt","dump","xmltree",apk,"AndroidManifest.xml")
    checks=["android.permission.INTERNET","android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK",
            "android.permission.FOREGROUND_SERVICE_DATA_SYNC","android.permission.POST_NOTIFICATIONS"]
    check(all(k in xml for k in checks),"network, media, downloads and notifications declared")
    forbidden=["android:debuggable","android:testOnly","E: instrumentation","android.permission.MANAGE_EXTERNAL_STORAGE",
               "android.permission.QUERY_ALL_PACKAGES","android.permission.READ_CONTACTS","android.permission.RECORD_AUDIO",
               "android.permission.ACCESS_FINE_LOCATION","android.permission.READ_SMS","android.permission.WRITE_EXTERNAL_STORAGE"]
    check(not any(k in xml for k in forbidden),"no fixture harness, debug flags or unrelated broad device permissions")
    with zipfile.ZipFile(apk) as z, tempfile.TemporaryDirectory() as work:
        check(z.testzip() is None and len(z.namelist())==len(set(z.namelist())),"archive structure and CRC")
        check(all(entry.date_time==(1980,1,1,0,0,0) for entry in z.infolist()),"fixed ZIP timestamps for repeatable builds")
        verify_history(z.read("assets/release-notes.txt"))
        names=z.namelist()
        chrome={f"assets/update/{material}/{d}.webp" for d in range(10)
                for material in ("yellow","green","red","green-pulse","red-pulse")}
        chrome.update({"assets/update/yellow/dot.webp","assets/update/yellow/alpha-star.webp"})
        check({p for p in names if p.startswith("assets/update/")}==chrome
              and "assets/update-chrome.webp" not in names,"mobile version artwork and no obsolete atlas")
        check("assets/update-silk.png" not in names and "assets/update-wave.png" in names and "res/drawable/alpha.webp" not in names,
              "plain version banner, separate news artwork and no obsolete launcher")
        marks=[p for p in names if p.startswith("res/drawable-nodpi") and p.endswith("/alpha_bld.webp")]
        check(len(marks)==1 and z.read(marks[0])!=z.read("assets/update/yellow/alpha-star.webp"),
              "separate home and updates alpha-star marks")
        for image in ("bld_logo.png","bld_sun.webp"):
            check(sum(p.startswith("res/drawable-nodpi") and p.endswith("/"+image) for p in names)==1,
                  "BLD Sun 06 "+image)
        check(not any(p.endswith("/ic_bld_foreground.png") for p in names),
              "no obsolete reduced-size launcher copies")
        resources=android("aapt2","dump","resources",apk)
        def drawable(name):
            match=re.search(r"resource (0x[0-9a-f]+) drawable/"+name+r"\b",resources)
            check(match,"launcher drawable "+name)
            return "@"+match[1]
        mark=drawable("launcher_mark")
        base=drawable("launcher_ground")
        inset=android("aapt","dump","xmltree",apk,"res/drawable/launcher_mark.xml")
        check(drawable("bld_sun") in inset and "android:inset" in inset,
              "adaptive foreground uses the shared transparent Sun 06")
        for sdk in (26,33):
            icon=android("aapt","dump","xmltree",apk,f"res/mipmap-anydpi-v{sdk}/launcher.xml")
            check("E: adaptive-icon" in icon and "E: background" in icon and base in icon
                  and "E: foreground" in icon and icon.count(mark)==(2 if sdk==33 else 1)
                  and ("E: monochrome" in icon)==(sdk==33), f"adaptive layers on API {sdk}")
        png=[p for p in names if p.startswith("assets/test.") or p.lower().endswith((".key",".jks",".p12",".keystore",".rs",".slint",".m4a",".flac",".mp3"))]
        check(not png,"no signing stores, test media or old client sources")
        dex=z.read("classes.dex")
        check(not any(k in dex for k in (b"/Fixtures;",b"/Smoke;",b"/Tones;",b"local-qa-session",b"off-grid",b"app.local.yandexmusicbld.qa",b"app.local.yandexmusicbld.lab",b"BLDqc",b"environment-proxy-ca")),
              "device package excludes synthetic API and synthetic player inputs")
        libs={p for p in names if p.startswith("lib/") and not p.endswith("/")}
        check(libs=={"lib/arm64-v8a/libgate.so","lib/arm64-v8a/libbld.so"},"only the Blood library and JNI bridge")
        for p in sorted(libs):
            path=Path(work)/Path(p).name
            path.write_bytes(z.read(p))
            info=subprocess.check_output(["readelf","-hlWd",path],text=True)
            sizes=[int(row.split()[-1],0) for row in info.splitlines() if row.strip().startswith("LOAD ")]
            deps=re.findall(r"Shared library: \[([^\]]+)\]",info)
            check(not re.search(r'\b(?:ANDROID_)?RELR(?:SZ|ENT)?\b|0x0*6fffe00[013]\b',info,re.I),
                  "no API 28 packed relative relocations · "+path.name)
            safe={"libm.so","libc.so","libdl.so","libbld.so","liblog.so","libandroid.so"}
            check(sizes and "AArch64" in info and min(sizes)>=16384 and "TEXTREL" not in info and
                  not (set(deps)-safe), "AArch64 ELF, dependencies and 16 KiB segments · "+path.name)
    print("SHA256",hashlib.sha256(apk.read_bytes()).hexdigest(),apk.name)
if __name__=="__main__":
    verify(Path(sys.argv[1]) if len(sys.argv)>1 else ROOT/"build/arm64-v8a/YandexMusicBLD-0.2.1.2-arm64-v8a.apk",
           Path(sys.argv[2]) if len(sys.argv)>2 else None)

