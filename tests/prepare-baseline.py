#!/usr/bin/env python3
"""Copy the 0.1.1 Android fixture to a fresh directory, changing test code only.

The optional --upgrade-seed inserts a test-only exit with a fake session.
Never install the fixture on a device with a regular installation.
"""
import argparse
import shutil
from pathlib import Path

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("source", type=Path)
parser.add_argument("destination", type=Path)
parser.add_argument("--upgrade-seed", action="store_true")
args = parser.parse_args()
src, dst = args.source.resolve(), args.destination.resolve()
here = Path(__file__).resolve().parent
if dst.exists() or src in dst.parents:
    parser.error("Choose an unused directory outside the 0.1.1 source tree")
if 'versionName="0.1.1"' not in (src/"android/AndroidManifest.xml").read_text():
    parser.error("Expected unmodified 0.1.1 sources")
target = dst/"tests"
main = (here/"java/Smoke.java").read_text()
section = main[main.index("    private static void collectViews("):main.index("    private void cloud()")]
before = (src/"tests/java/Smoke.java").read_text()
extra = ",upgradeSeed" if args.upgrade_seed else ""
injection = "    private boolean playerBinding"+extra+";\n"+section
flags = '        playerBinding="player-rebind".equals(mode);\n'
tests = '        if(playerBinding){bindingSteps();return;}\n'
modes = "    player-rebind) shots=(bind-remote bind-local);;\n"
if args.upgrade_seed:
    modes += "    upgrade-seed) shots=();;\n"
    flags += '        upgradeSeed="upgrade-seed".equals(mode);\n'
    tests += '''        if(upgradeSeed){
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
            ((ExecutorService)writer.get(null)).submit(()->{}).get(45,TimeUnit.SECONDS);
            expect(prefs.edit().putString("releaseRows","[]").commit(),"flush fixture");
            expect(!get("likedOrder").isEmpty()&&main.getSharedPreferences("qa-upgrade",0).edit()
                .putString("order",get("likedOrder")).commit(),"seed likes");
            note("legacy-seed-synthetic-session-ordered-likes-and-position");
            fixture=false;return;
        }
'''
def once(text, key, value):
    if text.count(key) != 1:
        raise ValueError(f"Unexpected 0.1.1 test structure: {key}")
    return text.replace(key, value)

before = once(before, "    private void cloud()", injection+"    private void cloud()")
before = once(before, "        if(uiAudit)", tests+"        if(uiAudit)")
before = once(before, '        largeSearch="search-big"', flags+'        largeSearch="search-big"')
before = once(before, "fixture=likesReturn||","fixture=playerBinding||"+("upgradeSeed||" if args.upgrade_seed else "")+"likesReturn||")
runner = (src/"tests/run-device.sh").read_text()
runner = once(runner, "    beta-history) shots=",modes+"    beta-history) shots=")
dst.mkdir(parents=True)
for path in src.iterdir():
    if path.name in ("android", "blood", "tests", "server", "tools", "docs"):
        shutil.copytree(path, dst/path.name, ignore=shutil.ignore_patterns("__pycache__", "*.pyc"))
    elif path.is_file() and (path.name in ("LICENSE", "build.sh", "announcement-v2.json") or path.suffix==".md"):
        shutil.copy2(path, dst/path.name)
(target/"java/Smoke.java").write_text(before)
(target/"run-device.sh").write_text(runner)
shutil.copy2(here/"java/PerformanceChecks.java",target/"java/PerformanceChecks.java")
print("Prepared test-only copy",dst)
