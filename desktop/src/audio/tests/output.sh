#!/usr/bin/env bash
# Launch only the supplied test against a private PulseAudio server.
set -eu
work="$(mktemp -d "${TMPDIR:-/tmp}/bld.XXXXXXXX")"
mkdir -p "$work/run" "$work/state"
export XDG_RUNTIME_DIR="$work/run" PULSE_RUNTIME_PATH="$work/run" PULSE_STATE_PATH="$work/state" PULSE_SERVER="unix:$work/run/native" PULSE_COOKIE="$work/cookie"
pulseaudio --daemonize=no --use-pid-file=no --exit-idle-time=-1 -n \
    -L "module-native-protocol-unix socket=$work/run/native" \
    -L 'module-null-sink sink_name=bldcheck rate=48000' > "$work/pulse.log" 2>&1 &
server=$!
cleanup() {
    if [ -n "${rec:-}" ]; then kill "$rec" 2>/dev/null || true; fi
    kill "$server" 2>/dev/null || true
    wait "$server" 2>/dev/null || true
    rm -rf "$work"
}
trap cleanup EXIT
for i in {1..100}; do test -S "$work/run/native" && break; sleep .05; done
if ! pactl list short sinks | grep -q bldcheck; then tail -10 "$work/pulse.log"; exit 1; fi
parec --device=bldcheck.monitor --format=s16le --channels=1 --rate=48000 --latency-msec=30 --raw >"$work/monitor.pcm" &
rec=$!
tones="50 840 9000"
if [ "${1:-}" = --stream ]; then
    shift
    # Keep the new recording separate from the local-file test. Those tones
    # correspond to 0 s, 5.1 s, 20.5 s and 31.5 s in the generated files.
    tones="400 800 2400 3200"
fi
"$@"
sleep .2
kill "$rec" 2>/dev/null || true
wait "$rec" || true
rec=''
python3 - "$work/monitor.pcm" $tones <<'PY'
import array,sys
pcm=array.array('h',open(sys.argv[1],'rb').read())
tones=list(map(int,sys.argv[2:]))
found=set()
for j in range(0,len(pcm)-4800,1200):
    w=pcm[j:j+4800]
    if max(w)<300: continue
    f=10*sum(x<0<=y for x,y in zip(w,w[1:]))
    found.update(t for t in tones if abs(t-f)<=max(10,.02*t))
print("PCM monitor (Hz)",sorted(found))
if sorted(found)!=tones: sys.exit(1)
PY
