#!/usr/bin/env bash
# Launch-time and memory baseline for Ink on a BOOX tablet connected over adb.
#
#   scripts/benchmark-boox.sh [package]
#
#   package  com.neonboox.ink (default), com.neonboox.ink.perf or com.neonboox.ink.debug
#
# Prints the tablet's model, firmware and display, force-stops and cold-starts the app five times
# (`am start -W`), then reports its memory use (`dumpsys meminfo`). The app must already be installed.
# Force-stopping only closes the app; saved pages are not touched. With more than one device attached,
# pick one with ANDROID_SERIAL=<serial from `adb devices`>.
set -euo pipefail

if ! adb devices | grep -w "device" >/dev/null 2>&1; then
  echo "ERROR: No ADB device connected. Enable USB Debugging on the BOOX and accept the RSA prompt." >&2
  exit 1
fi

PKG="${1:-com.neonboox.ink}"
if ! adb shell pm path "$PKG" | grep '^package:' >/dev/null; then
  echo "ERROR: $PKG is not installed on the connected device." >&2
  exit 1
fi

echo "=== DEVICE & FIRMWARE ==="
echo "Model:       $(adb shell getprop ro.product.model | tr -d '\r')"
echo "Device:      $(adb shell getprop ro.product.device | tr -d '\r')"
echo "Android:     $(adb shell getprop ro.build.version.release | tr -d '\r') (SDK $(adb shell getprop ro.build.version.sdk | tr -d '\r'))"
echo "Build ID:    $(adb shell getprop ro.build.display.id | tr -d '\r')"
echo "Display:     $(adb shell wm size | tr -d '\r') / $(adb shell wm density | tr -d '\r')"
echo "Battery:     $(adb shell dumpsys battery | grep -E 'level:|status:' | tr '\r\n' ' ')"
echo ""
echo "=== COLD START LATENCY (5 RUNS) ==="
for _ in 1 2 3 4 5; do
  adb shell am force-stop "$PKG"
  sleep 1
  adb shell am start -W -n "$PKG/com.neonboox.ink.MainActivity" | grep -E 'TotalTime|WaitTime'
done
echo ""
echo "=== MEMORY FOOTPRINT (PSS) ==="
adb shell dumpsys meminfo "$PKG" | grep -E 'TOTAL PSS|Native Heap|Dalvik Heap|Graphics' | head -n 10
echo ""
echo "NOTE: Pen-to-display latency cannot be measured here. Compare it with BOOX Notes by filming both with a high-speed camera."
