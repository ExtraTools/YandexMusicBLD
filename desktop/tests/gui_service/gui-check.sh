#!/usr/bin/env bash
set -eu
umask 077
here=$(cd "$(dirname "$0")" && pwd)
: "${BLD_DEV_OUT:?Set BLD_DEV_OUT to the test build directory}"
BLD_DEV_OUT=$(realpath "$BLD_DEV_OUT")
export BLD_DEV_OUT
base="$BLD_DEV_OUT"
test -f "$base/.offline-bld"
export BLD_GUI_TRACE=1 BLD_TEST_LAUNCH="$here/launch.sh"
HOME=$(mktemp -d "$base/qa-XXXXXX")
export HOME
cd "$HOME"
echo "$HOME"
export XDG_RUNTIME_DIR="$HOME/run" XDG_CONFIG_HOME="$HOME/config" XDG_CACHE_HOME="$HOME/cache" XDG_STATE_HOME="$HOME/state" XDG_DATA_HOME="$HOME/data" TMPDIR="$HOME/tmp"
mkdir -p "$XDG_RUNTIME_DIR" "$XDG_CONFIG_HOME" "$XDG_CACHE_HOME" "$XDG_STATE_HOME" "$XDG_DATA_HOME" "$TMPDIR"
export ALSA_CONFIG_PATH="$HOME/audio.conf"
export PULSE_RUNTIME_PATH="$HOME/run" PULSE_SERVER="unix:$HOME/run/native" PULSE_COOKIE="$HOME/run/cookie"
export PULSE_STATE_PATH="$HOME/state" PULSE_LATENCY_MSEC=200
echo 'pcm.!default { type pulse device "bldtest" }' > audio.conf
export LANG=C.UTF-8
case "${1:-}" in
    --extended) driver=stress-check.py;;
    --watch) driver=watch-check.py;;
    "") driver=gui-check.py;;
    *) echo "Use --extended, --watch or no arguments" >&2; exit 2;;
esac
exec unshare -rUn bash -ce '
    pulseaudio --daemonize=no --use-pid-file=no --exit-idle-time=-1 -n -L module-native-protocol-unix -L "module-null-sink sink_name=bldtest rate=48000" >pulse.log 2>&1 &
    pid=$!
    trap "kill $pid 2>/dev/null || true" EXIT
    dbus-run-session -- xvfb-run -a -s "-screen 0 1280x800x24 -noreset -ac -nolisten tcp" python3 -I "$@"
' -- "$here/$driver"
