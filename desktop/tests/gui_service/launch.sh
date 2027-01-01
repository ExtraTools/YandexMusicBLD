#!/usr/bin/env bash
# Use inside a private GUI / DBus session. This program never touches a real profile.
set -eu
umask 077
: "${BLD_DEV_OUT:?Set BLD_DEV_OUT to the test build directory}"
base=$(realpath "$BLD_DEV_OUT")
test -f "$base/.offline-bld"
dist="$base/build/linux/dist"
exe="$dist/bld-gui-tests-only"
test -x "$exe" && test -d "$dist/fixtures" || { echo 'Build the test client first.' >&2; exit 2; }
# Xauth can fall back to HOME, preserve its original location for isolated X11.
if [ -z "${XAUTHORITY:-}" ] && [ -f "$HOME/.Xauthority" ];then export XAUTHORITY="$HOME/.Xauthority";fi
case "${BLD_GUI_MODE:-normal}" in
 normal|all|pending|deny|locked|fallback|malformed|rate-limit|unavailable|stale|slow|offline|broken|watch) ;;
 *) echo 'Unknown BLD_GUI_MODE' >&2;exit 2;;
esac
export BLD_GUI_FILES="$dist/fixtures" BLD_GUI_TEST_ONLY=1
base="$base/profiles"
mkdir -p "$base"
HOME=$(mktemp -d "$base/session.XXXXXX")
export HOME
export XDG_DATA_HOME="$HOME/data" XDG_CACHE_HOME="$HOME/cache" XDG_CONFIG_HOME="$HOME/config" XDG_STATE_HOME="$HOME/state" TMPDIR="$HOME/tmp"
mkdir -m 700 -p "$XDG_DATA_HOME/yamusic-bld" "$XDG_CACHE_HOME" "$XDG_CONFIG_HOME" "$XDG_STATE_HOME" "$TMPDIR"
if [ "${BLD_GUI_SIGNED:-0}" = 1 ];then
    printf 'account\t1\n' >"$XDG_DATA_HOME/yamusic-bld/desktop.ini"
    printf '%s' 11111111111111111111111111111111 >"$XDG_DATA_HOME/yamusic-bld/blood-session-v1.ref"
fi
exec "$exe"
