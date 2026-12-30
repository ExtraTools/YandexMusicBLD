#!/usr/bin/env python3
"""Verify the time base and listener coverage of a test-only WaveRun log."""
import json
import re
import statistics
import sys
from pathlib import Path

FIELDS = ("i ms cpu rx tx pss track pos play wait error format frames "
          "late dropped frozen max_ns sum_ns").split()


def require(condition, message):
    if not condition:
        raise ValueError(message)


def measure(log):
    samples = []
    for line in log.splitlines():
        if not line.startswith("data,"):
            continue
        fields = line.split(",")[1:]
        require(len(fields) == len(FIELDS), "Incomplete sample")
        samples.append({k: v if k == "format" else int(v) for k, v in zip(FIELDS, fields)})
    require([p["i"] for p in samples] == list(range(-1, 301)), "Incomplete recording")
    first = re.search(r"^tap_ms=\d+ first_ms=(\d+) pos=\d+", log, re.M)
    last = re.search(r"^complete window_ms=(\d+) changes=(\d+) fixture_bytes=(\d+)", log, re.M)
    require(first and last and int(last[3]) > 0, "Missing local FLAC fixture measurements")
    data = samples[1:]  # Exclude setup and the tap from the sustained window.
    def diff(key):
        return data[-1][key] - data[0][key]
    duration = diff("ms")
    require(298000 <= duration <= 305000, "Wrong measurement window")
    require(all(p["rx"] == p["tx"] == 0 for p in data), "Unexpected network traffic")
    require(any(p["format"] == "flac" and p["pos"] > 0 for p in data), "No FLAC playback")
    pss = [p["pss"]/1024 for p in data if p["pss"] > 0]
    require(len(pss) >= 50, "Missing memory samples")
    last_frame = data[0]["ms"]
    longest_gap = 0
    waits = stalled = changes = 0
    for a, b in zip(data, data[1:]):
        dt = b["ms"] - a["ms"]
        require(dt >= 0 and b["frames"] >= a["frames"] and b["cpu"] >= a["cpu"],
                "Counter reset")
        longest_gap = max(longest_gap, b["ms"] - last_frame)
        if b["frames"] > a["frames"]:
            last_frame = b["ms"]
        if b["wait"]:
            waits += dt
        if a["track"] != b["track"]:
            changes += 1
        elif a["play"] and a["pos"] == b["pos"]:
            stalled += dt
    # A configuration change may recreate the window without stopping audio.
    # Do not silently report measurements from the first minute as a full run.
    require(diff("frames") > 0 and longest_gap < 20000, "Check window recreation or stalls")
    require(changes > 0 and int(last[2]) == changes+1, "Missing track transitions")
    return dict(duration_ms=duration, tap_to_progress_ms=int(first[1]),
                cpu_percent=round(diff("cpu")*100/duration, 2),
                mean_pss_mib=round(statistics.mean(pss), 2), max_pss_mib=round(max(pss), 2),
                fixture_bytes=int(last[3]), track_changes=changes, error_samples=sum(p["error"] for p in data),
                waiting_estimate_ms=waits, same_position_estimate_ms=stalled, frames=diff("frames"),
                late_frames=diff("late"), over_700_ms=diff("frozen"), lost_reports=diff("dropped"),
                mean_frame_ms=round(diff("sum_ns")/diff("frames")/1e6, 2))


if __name__ == "__main__":
    for arg in sys.argv[1:]:
        print(json.dumps(measure(Path(arg).read_text()), indent=2))
