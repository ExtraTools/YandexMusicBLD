"""Run via gui-check.sh --watch. Only an isolated synthetic guest profile."""
import json, os, socket, subprocess as sp, time
from pathlib import Path

root = Path.cwd()
base = Path(os.environ["BLD_DEV_OUT"]).resolve()
assert (base / ".offline-bld").is_file() and root.parent == base and root.name.startswith("qa-")
assert {name for _, name in socket.if_nameindex()} == {"lo"}
assert root == Path.home() and (root / "data") == Path(os.environ["XDG_DATA_HOME"])
app_path = base / "build/linux/dist/bld-gui-tests-only"
feed = root / "news.json"
trace = root / "watch.log"
ini = root / "data/yamusic-bld/desktop.ini"
snapshot = root / "cache/yamusic-bld/announcements-v2.dat"


def publish(item, extra=False):
    items = [dict(id="mobile", title="Только телефон", body="Тест", platform="android"),
             dict(id=item, title="Проверка " + item, body="Тестовое сообщение", platform="pc")]
    tmp = feed.with_suffix(".tmp")
    tmp.write_text(json.dumps(dict(enabled=True, items=items), ensure_ascii=False,
                              indent=2 if extra else None) + "\n")
    tmp.replace(feed)


def x(*args):
    return sp.check_output(["xdotool", *map(str, args)], text=True, timeout=6).strip()


def key(name):
    x("key", "--clearmodifiers", name)
    time.sleep(.25)


def read_ids():
    values = dict(line.split("\t", 1) for line in ini.read_text().splitlines() if "\t" in line)
    return set(filter(None, values.get("read", "").split(",")))


def wait_until(check, message, seconds=6):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline and app.poll() is None:
        if check():
            return
        time.sleep(.05)
    raise RuntimeError(message)


def wait_cached():
    wait_until(lambda: snapshot.is_file() and snapshot.read_bytes().split(b"\n", 1)[1] == feed.read_bytes(),
               "Feed was not cached")
    time.sleep(.25)


def wait_poll(n):
    wait_until(lambda: trace.read_text().count("fixture: watch-start") >= n, "No long poll")


def capture(name):
    sp.run(["import", "-window", wid, "-depth", "8", name + ".png"], check=True, timeout=8)


publish("first")
env = dict(os.environ, BLD_GUI_MODE="watch", BLD_GUI_FILES=str(root), BLD_GUI_TEST_ONLY="1")
with trace.open("wb") as log:
    app = sp.Popen([app_path], env=env, stdout=log, stderr=log)
    try:
        wid = x("search", "--sync", "--onlyvisible", "--pid", app.pid).splitlines()[-1]
        x("windowsize", wid, 1279, 799, "windowmove", wid, 0, 0, "windowfocus", wid)
        wait_cached()
        wait_poll(2)
        capture("first")
        publish("second")
        wait_cached()
        # Reading the first post survives a replacement without that post.
        key("Escape")
        assert read_ids() == {"first"}
        capture("second")
        key("Escape")
        assert read_ids() == {"first", "second"}
        wait_poll(3)
        key("ctrl+f")
        publish("third")
        wait_cached()
        key("Escape")  # leaves the input, then the deferred post appears
        assert read_ids() == {"first", "second"}
        key("Escape")
        assert read_ids() == {"first", "second", "third"}
        wait_poll(4)
        publish("third", extra=True)
        wait_cached()
        wait_poll(5)
        key("ctrl+comma")
        x("mousemove", "--window", wid, 760, 752, "click", "1")
        wait_until(lambda: "fixture: watch-cancelled" in trace.read_text(), "Poll not cancelled")
        assert "notices\t0" in ini.read_text()
        publish("fourth")
        time.sleep(2)
        assert trace.read_text().count("fixture: watch-start") == 5
        assert snapshot.read_bytes().split(b"\n", 1)[1] != feed.read_bytes()
        x("click", "1")
        wait_cached()
        key("Escape")
        assert read_ids() == {"first", "second", "third", "fourth"}
        wait_poll(7)
        stamp = snapshot.stat().st_mtime_ns
        wait_until(lambda: "fixture: watch-unchanged" in trace.read_text(), "Missing 204", 28)
        wait_poll(8)
        assert snapshot.stat().st_mtime_ns == stamp, "Unchanged response rewrote the cache"
        start = time.monotonic()
        publish("fifth")
        wait_cached()
        print("Changed feed following 204 reached UI within", round(time.monotonic() - start, 3), "s")
        key("Escape")
        assert "fifth" in read_ids()
        wait_poll(9)
        start = time.monotonic()
        x("key", "--clearmodifiers", "ctrl+q")
        assert app.wait(3) == 0
        print("PASS watch, preserved reader, deferred input, deduplication, off/on, shutdown",
              round(time.monotonic() - start, 3), "s")
    except Exception:
        if app.poll() is None and "wid" in globals():
            capture("failed")
        raise
    finally:
        if app.poll() is None:
            app.terminate()
            try:
                app.wait(3)
            except sp.TimeoutExpired:
                app.kill()
                app.wait()
