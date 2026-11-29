#!/bin/sh
# Pocket Nuts - collects a device report over adb (Linux/macOS).
# Needs: adb (Android platform-tools) and USB debugging enabled. Connect ONE device only.
set -e
HERE=$(cd "$(dirname "$0")" && pwd)
SCRIPT="$HERE/collect_device_report.sh"
OUT="$HERE/pocketnuts_device_report.txt"

command -v adb >/dev/null 2>&1 || { echo "adb not found: install Android platform-tools"; exit 1; }
[ -f "$SCRIPT" ] || { echo "collect_device_report.sh must be next to this file"; exit 1; }

echo "Waiting for the device (accept the USB debugging prompt on it)..."
adb wait-for-device
adb push "$SCRIPT" /data/local/tmp/pocketnuts_report.sh >/dev/null
# Write to /data/local/tmp instead of /sdcard: it works even while the device is locked.
adb shell "sed 's#/sdcard/Download/#/data/local/tmp/#g' /data/local/tmp/pocketnuts_report.sh > /data/local/tmp/pocketnuts_report_pc.sh"
adb shell sh /data/local/tmp/pocketnuts_report_pc.sh
adb pull /data/local/tmp/pocketnuts_device_report.txt "$OUT" >/dev/null
adb shell rm -f /data/local/tmp/pocketnuts_report.sh /data/local/tmp/pocketnuts_report_pc.sh /data/local/tmp/pocketnuts_device_report.txt
echo
echo "Done: $OUT"
echo "Send this file to the Pocket Nuts developer."
