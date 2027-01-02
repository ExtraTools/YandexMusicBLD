#!/usr/bin/env bash
# Run only against an expendable AVD. Refuse to replace an installed phone
# build. Verify each run.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_SERIAL:?select an isolated test emulator}"
[[ "$ANDROID_SERIAL" =~ ^emulator-[0-9]+$ ]] || exit 2
abi=$(adb shell getprop ro.product.cpu.abi |tr -d '\r')
case "$abi" in
    x86_64)    mode=qa; root=build/x86_64; reports=build;;
    arm64-v8a) mode=qa-arm64; root=build/qa-arm64-v8a; reports=build/device-arm64;;
    *) echo "Unsupported ABI $abi" >&2; exit 2;;
esac
p=app.local.yandexmusicbld
suite=${1:-smoke}
name=$suite
case "$suite" in
    smoke) name=qa; shots=(home updates opt likes player collection updates-mini playback);;
    icons) shots=(icons);;
    hardware) shots=(hw-home hw-profile hw-sound hw-profile-return hw-likes hw-artist hw-album hw-artist-return);;
    motion) shots=(motion-album motion-artist);;
    home-ui) shots=(ui-wave ui-wave-narrow ui-wave-detail ui-album-single ui-quality-sheet ui-vibes);;
    interface) shots=(ui-wave ui-wave-narrow ui-player ui-settings ui-profile ui-likes ui-collection ui-settings-playback ui-settings-downloads);;
    visual) shots=(login-tall login-wide fps-enabled storage updates-dark launcher presets profile settings appearance-light updates-light home-light appearance-black navigation equalizer player-long player-landscape settings-landscape);;
    panels) shots=(imported timer speed fade-time download-quality);;
    cloud) shots=(cloud-likes save-sheet cloud-artist cloud-album track-menu cloud-player cloud-signal cloud-details cloud-collection cloud-home cloud-nav cloud-overview cloud-search);;
    device) shots=(device-all device-zero device-result device-wide);;
    focus) shots=(focus-devices focus-queue focus-inline focus-full focus-related focus-prompt);;
    fade) shots=(playback);;
    live-save|flac-cache|eco-fade|cache-recovery|wave-fade) shots=();;
    release-art|controls-art|parity|narrow|landscape|tablet|phone|sections) shots=();;
    upgrade-check|wave-tiles|prefs-io|file-handoff|cancel-io|likes-return|search-big|wave-perf|wave-preload|performance|cold-service|wave-controls|pulse-audio|pulse-stream|pulse-eco|remove-downloads|smart-preload|transport|screen-off|screen-off-player|ui-cost|remote|library|news|catalog|actions) shots=();;
    logs) shots=(journal journal-issues journal-crash);;
    settings-rebind) shots=(profile-return profile-light);;
    player-rebind) shots=(bind-remote bind-local);;
    beta-history) shots=(history-installed history-all history-stable1 history-stable0);;
    wave) shots=(home-390-842-wave-wait home-390-842-wave-ready home-320-414-wave-ready home-320-680-wave-bell
        home-360-760-wave-ready home-412-915-wave-ready-oled home-539-344-wave-ready home-720-340-wave home-390-842-wave home-390-842-long);;
    search) shots=(cloud-likes cloud-search);;
    *) echo "Unknown suite" >&2; exit 2;;
esac
case ${2:-} in
    --built|--reuse) ;;
    '') ./build.sh "$mode";;
    *) echo "Use --built or --reuse" >&2;exit 2;;
esac
apk="$root/YandexMusicBLD-$(python3 tools/history.py --version)-$abi.apk"
aapt="$ANDROID_HOME/build-tools/35.0.0/aapt2"
manifest=$("$aapt" dump xmltree --file AndroidManifest.xml "$apk")
if [[ "$manifest" == *android.permission.INTERNET* || "$manifest" != *android:testOnly*"=true"* || "$manifest" != *'".Smoke"'* ]]; then
    echo "Expected only an isolated instrumentation APK" >&2; exit 3
fi
before=$(adb shell dumpsys package "$p" |tr -d '\r')
if [[ "$before" == *"Package [$p]"* && "$before" != *'TEST_ONLY'* ]]; then
    echo "Use an empty emulator. A regular BLD installation is present." >&2;exit 4
fi
mkdir -p "$reports"
if [[ ${2:-} == --reuse ]];then
    [[ "$before" == *'TEST_ONLY'* ]] || { echo 'Missing instrumentation build' >&2;exit 4; }
    base=$(adb shell pm path "$p" |tr -d '\r'|sed -n 's/^package:\(.*\/base\.apk\)$/\1/p')
    [[ "$base" =~ ^/data/app/[[:alnum:]_+=./~-]+/base\.apk$ ]] || exit 4
    localSha=$(sha256sum "$apk" |cut -d' ' -f1)
    deviceSha=$(adb shell -T "sha256sum '$base'"|cut -d' ' -f1|tr -d '\r')
    [[ "$localSha" == "$deviceSha" ]] || { echo 'Installed QA APK differs from requested build' >&2;exit 4; }
else
    adb install -r -t -g --no-streaming "$apk"
fi
run="$(date +%s)-$$-$RANDOM"
log="$reports/$name-run.txt"
if [[ $name == qa ]];then log="$reports/qa.txt";fi
adb shell am instrument -w -e runId "$run" -e mode "$suite" "$p/.Smoke" |tee "$log" || echo 'Reading durable test report'
report="$reports/$name-report.txt"
adb shell -T run-as "$p" cat files/qa-results |tee "$report"
[[ "$(head -1 "$report")" == "run-$run" && "$(tail -1 "$report")" == PASS ]] || exit 5
if [[ "$suite" == wave-perf || "$suite" == wave-preload ]];then
    python3 tests/wave_metrics.py "$log" |tee "$reports/$suite.json"
fi
dir=$reports/${SCREENS_DIR:-screens}
mkdir -p "$dir"
if [[ "$suite" =~ ^(release-art|controls-art|parity|narrow|landscape|tablet|phone|sections)$ ]];then
    # Match the exact set rendered by this installed APK. The probe fails
    # before PASS on any missing scene or layout assertion.
    mapfile -t shots < <(grep -E '^rs-[0-9]+-[A-Za-z0-9-]+$' "$report")
    case "$suite" in
        release-art) viewports=(390 320 720 800);minimum=24;;
        controls-art) viewports=(390 320 720 800);minimum=61;;
        parity) viewports=(390 320 720 800);minimum=47;;
        phone) viewports=(390);minimum=31;;
        sections) viewports=(390);minimum=20;;
        narrow) viewports=(320);minimum=31;;
        landscape) viewports=(720);minimum=31;;
        tablet) viewports=(800);minimum=31;;
    esac
    [[ ${#shots[@]} -ge $minimum ]] || exit 6
    for viewport in "${viewports[@]}";do
        required=wave
        if [[ $suite == release-art ]];then required=updates;fi
        if [[ $suite == controls-art ]];then
            required=player-fan
            grep -qx "rs-$viewport-files-error-light" "$report" || exit 6
        fi
        grep -qx "rs-$viewport-$required" "$report" || exit 6
    done
fi
if (( ${#shots[@]} ));then
    files=()
    for item in "${shots[@]}";do files+=("files/qa-$item.png");done
    adb exec-out run-as "$p" tar cf - "${files[@]}" | python3 tests/read_frames.py "$dir" "${shots[@]}"
fi
