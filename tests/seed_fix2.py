"""Insert an offline upgrade fixture into a scratch checkout of Android build 20.

Production sources and their signing configuration stay unchanged. Run the
upgrade-seed suite on that QA APK, then upgrade-check on build 21 via -r.
"""
import pathlib
import sys

project=pathlib.Path(sys.argv[1]).resolve()
if 'android:versionCode="20"' not in (project/"android/AndroidManifest.xml").read_text():
    raise SystemExit("Expected FIX2 source")
def change(path, old, new):
    target=project/path
    text=target.read_text()
    if text.count(old)!=1:
        raise SystemExit("Unexpected test structure in "+path)
    target.write_text(text.replace(old,new))

java="tests/java/Smoke.java"
change(java,"    private void cloud()", "    private boolean seedFix2;\n    private void cloud()")
change(java,'        upgradeCheck="upgrade-check"', '        seedFix2="upgrade-seed".equals(mode);\n        upgradeCheck="upgrade-check"')
change(java,'fixture=musicCheck||','fixture=seedFix2||musicCheck||')
change(java,"        if(waveTiles){",'''        if(seedFix2){
            expect((main.getApplicationInfo().flags&android.content.pm.ApplicationInfo.FLAG_TEST_ONLY)!=0,
                "synthetic emulator only");
            ui(()->{
                put("offline","1");put("resume","1");
                Core.selectQueue(Arrays.asList(library.lookup("3"),library.lookup("1"),library.lookup("2")),
                     1,false,17345,call("origin","radio",0),true,false);
                persistLikes();saveLibrary();
            });
            java.lang.reflect.Field writer=Store.class.getDeclaredField("disk");
            writer.setAccessible(true);
            ((java.util.concurrent.ExecutorService)writer.get(null)).submit(()->{}).get(45,java.util.concurrent.TimeUnit.SECONDS);
            // Instrumentation.finish can kill the process without an Activity
            // pause. Commit the actual settings file as well as the fixtures.
            expect(number("index",-1)==1&&number("elapsed",-1)==17345&&on("offline"),"position before exit");
            expect(prefs.edit().putString("qaCheckpoint","fix2").commit(),"flush player preferences");
            expect(main.getSharedPreferences("bld-releases",0).edit().putString("releaseRows","[]").commit(),"flush history");
            String order=UserLibrary.favorites().getString("likedOrder","");
            expect(!order.isEmpty()&&main.getSharedPreferences("qa-upgrade",0).edit()
                .putString("order",order).commit(),"seed likes");
            note("fix2-seed-synthetic-session-ordered-likes-and-position");
            fixture=false;return;
        }
        if(waveTiles){''')
change("tests/run-device.sh","    upgrade-check|","    upgrade-seed|upgrade-check|")
