#!/system/bin/sh
# Pocket Nuts - device report (v1)
#
# Collects what is needed to add a handheld to Pocket Nuts: model identity, Android/kernel,
# root helpers, system packages, navigation overlays, display modes, CPU/GPU frequencies, memory
# and charging state, how the built-in controller gets its power, and whether AYANEO's side panel
# button has what it needs (its accessibility service, process and windows).
# It does NOT collect the serial number, accounts, Wi-Fi networks or the list of apps you installed
# (only which app is the home screen; accessibility services of apps you installed are only counted,
# and Bluetooth input devices are listed without their name, which often holds the owner's).
#
# How to run (any one):
#   - AYANEO: AyaSettings / Handheld Settings > Device > Root Script, pick this file.
#   - PC: tools\collect_device_report.bat (Windows) or tools/collect_device_report.sh (Linux/macOS).
#   - adb:  adb push collect_device_report.sh /data/local/tmp/ && adb shell sh /data/local/tmp/collect_device_report.sh
#   - The Pocket Nuts app: Home > Device > Share device report (needs Shizuku or root).
# Output: /sdcard/Download/pocketnuts_device_report.txt  -> send this file.
#
# Every line is self-contained on purpose: AYANEO's Root Script runs a file one line at a time,
# so no variable, loop or block may span lines.

echo "# Pocket Nuts device report v1" > /sdcard/Download/pocketnuts_device_report.txt
echo "date=$(date '+%Y-%m-%d %H:%M')" >> /sdcard/Download/pocketnuts_device_report.txt
echo "uptime=$(awk '{s=int($1); printf "%dd %dh %dm", s/86400, s%86400/3600, s%3600/60}' /proc/uptime 2>/dev/null)" >> /sdcard/Download/pocketnuts_device_report.txt
echo "runner=$(id -u) $(cat /proc/self/attr/current 2>/dev/null)" >> /sdcard/Download/pocketnuts_device_report.txt
echo "== identity ==" >> /sdcard/Download/pocketnuts_device_report.txt
for p in ro.product.model ro.product.device ro.product.name ro.product.brand ro.product.manufacturer ro.board.platform ro.soc.manufacturer ro.soc.model ro.hardware ro.build.display.id ro.build.version.release ro.build.version.sdk ro.build.fingerprint ro.vendor.build.fingerprint; do echo "$p=$(getprop $p)"; done >> /sdcard/Download/pocketnuts_device_report.txt
echo "== system ==" >> /sdcard/Download/pocketnuts_device_report.txt
echo "kernel=$(uname -r)" >> /sdcard/Download/pocketnuts_device_report.txt
echo "selinux=$(getenforce 2>/dev/null)" >> /sdcard/Download/pocketnuts_device_report.txt
echo "cgroup_freezer=$([ -e /sys/fs/cgroup/uid_0/cgroup.freeze ] && echo yes || echo no)" >> /sdcard/Download/pocketnuts_device_report.txt
echo "telephony_feature=$(pm list features 2>/dev/null | grep -c 'android.hardware.telephony$')" >> /sdcard/Download/pocketnuts_device_report.txt
echo "noril=$(getprop ro.radio.noril)" >> /sdcard/Download/pocketnuts_device_report.txt
echo "xsu=$([ -x /product/bin/xsu ] && echo yes || echo no) xsud_socket=$([ -e /dev/socket/xsud ] && echo yes || echo no)" >> /sdcard/Download/pocketnuts_device_report.txt
echo "su=$(ls /system/bin/su /system/xbin/su /product/bin/su /debug_ramdisk/su 2>/dev/null | tr '\n' ' ')" >> /sdcard/Download/pocketnuts_device_report.txt
echo "myroot_service=$(grep -c 'service myroot' /system/etc/init/hw/init.rc 2>/dev/null)" >> /sdcard/Download/pocketnuts_device_report.txt
echo "== display ==" >> /sdcard/Download/pocketnuts_device_report.txt
echo "wm_size=$(wm size | tr '\n' ' ') wm_density=$(wm density | tr '\n' ' ')" >> /sdcard/Download/pocketnuts_device_report.txt
echo "refresh_rates=$(dumpsys display 2>/dev/null | grep -o 'fps=[0-9.]*' | sort -u | tr '\n' ' ')" >> /sdcard/Download/pocketnuts_device_report.txt
echo "navigation_mode=$(settings get secure navigation_mode)" >> /sdcard/Download/pocketnuts_device_report.txt
cmd overlay list 2>/dev/null | grep -i -E 'navbar|cutout' >> /sdcard/Download/pocketnuts_device_report.txt
echo "== cpu ==" >> /sdcard/Download/pocketnuts_device_report.txt
for p in /sys/devices/system/cpu/cpufreq/policy*; do echo "${p##*/} cpus=$(cat $p/related_cpus) gov=$(cat $p/scaling_governor 2>/dev/null) hw=$(cat $p/cpuinfo_min_freq)-$(cat $p/cpuinfo_max_freq) cur_max=$(cat $p/scaling_max_freq 2>/dev/null) avail=$(cat $p/scaling_available_frequencies 2>/dev/null)"; done >> /sdcard/Download/pocketnuts_device_report.txt
echo "== gpu ==" >> /sdcard/Download/pocketnuts_device_report.txt
echo "kgsl_model=$(cat /sys/class/kgsl/kgsl-3d0/gpu_model 2>/dev/null) kgsl_freqs=$(cat /sys/class/kgsl/kgsl-3d0/gpu_available_frequencies 2>/dev/null) kgsl_max=$(cat /sys/class/kgsl/kgsl-3d0/max_gpuclk 2>/dev/null)" >> /sdcard/Download/pocketnuts_device_report.txt
echo "mali=$(ls -d /proc/gpufreq* /proc/mali /sys/kernel/ged 2>/dev/null | tr '\n' ' ') devfreq=$(ls /sys/class/devfreq 2>/dev/null | tr '\n' ' ')" >> /sdcard/Download/pocketnuts_device_report.txt
# MediaTek GPU clocks, read only, where the folder exists: each file on one line, cut at 2048 bytes. Often closed without root (SELinux).
for f in /proc/gpufreq/gpufreq_opp_dump /proc/gpufreq/gpufreq_var_dump /proc/gpufreqv2/gpufreq_status; do [ -d "${f%/*}" ] || continue; v=$(head -c 2048 "$f" 2>/dev/null | tr '\n' ';'); echo "${f#*/proc/}=${v:-not readable}"; done >> /sdcard/Download/pocketnuts_device_report.txt
echo "== memory ==" >> /sdcard/Download/pocketnuts_device_report.txt
# Memory blocks the firmware can take offline in sleep and not give back (Qualcomm PASR); 0 blocks: no such nodes, or not readable.
echo "blocks=$(cat /sys/devices/system/memory/memory*/online 2>/dev/null | grep -c .) offline=$(cat /sys/devices/system/memory/memory*/online 2>/dev/null | grep -c '^0') movable=$(cat /sys/devices/system/memory/memory*/valid_zones 2>/dev/null | grep -c '^Movable') block_size_hex=$(cat /sys/devices/system/memory/block_size_bytes 2>/dev/null)" >> /sdcard/Download/pocketnuts_device_report.txt
echo "$(grep -E '^(MemTotal|MemAvailable|SwapFree):' /proc/meminfo 2>/dev/null | tr -s ' ' | tr '\n' ' ')uptime_s=$(cut -d. -f1 /proc/uptime 2>/dev/null)" >> /sdcard/Download/pocketnuts_device_report.txt
echo "pasr_enabled=$(getprop vendor.pasr.enabled) pasr_hal=$(getprop init.svc.pasr-hal) pasr_app: on_device=$(pm list packages -u --user 0 2>/dev/null | grep -c ':com.qti.pasrservice$') installed=$(pm list packages --user 0 2>/dev/null | grep -c ':com.qti.pasrservice$') disabled=$(pm list packages -d --user 0 2>/dev/null | grep -c ':com.qti.pasrservice$')" >> /sdcard/Download/pocketnuts_device_report.txt
echo "== charge ==" >> /sdcard/Download/pocketnuts_device_report.txt
# Read only. "null", "no" or an empty value: this model does not have it, or it is not readable here.
echo "aya_bypass: status=$(settings get system ayaneo/share/bypass_power_supply_status 2>/dev/null) mode=$(settings get system ayaneo/share/bypass_power_supply_mode 2>/dev/null) battery=$(settings get system ayaneo/share/bypass_power_supply_battery 2>/dev/null) ayawindow_running=$(pidof com.ayaneo.gamewindow >/dev/null 2>&1 && echo yes || echo no)" >> /sdcard/Download/pocketnuts_device_report.txt
for p in /sys/class/seevision/bypass/bypass_enable /sys/class/power_supply/battery/online /sys/class/power_supply/ts_charger/online /sys/class/qcom-battery/restrict_chg /sys/class/qcom-battery/restrict_cur; do echo "$p exists=$([ -e $p ] && echo yes || echo no) value=$(cat $p 2>/dev/null)"; done >> /sdcard/Download/pocketnuts_device_report.txt
echo "battery: $(dumpsys battery 2>/dev/null | grep -E '^ *((AC|USB|Wireless|Dock) powered|status|level|voltage|temperature):' | tr -s ' ' | tr '\n' ';')" >> /sdcard/Download/pocketnuts_device_report.txt
echo "current_now=$(cat /sys/class/power_supply/battery/current_now 2>/dev/null) usb_type=$(cat /sys/class/power_supply/usb/type 2>/dev/null) usb_real_type=$(cat /sys/class/power_supply/usb/real_type 2>/dev/null) usb_types=$(cat /sys/class/power_supply/usb/usb_type 2>/dev/null)" >> /sdcard/Download/pocketnuts_device_report.txt
echo "== controller ==" >> /sdcard/Download/pocketnuts_device_report.txt
# What keeps the built-in controller powered in sleep. Read only: no pin is ever exported. Device tree lines only where the nodes exist.
echo "yt_usb_switch_status=$(settings get system yt_usb_switch_status 2>/dev/null) peripheral_power=$([ -e /sys/devices/platform/soc/soc:peripheral_power ] && echo yes || echo no)" >> /sdcard/Download/pocketnuts_device_report.txt
for n in $(find /sys/firmware/devicetree/base -maxdepth 5 -type d -name 'qcom,battery_charger' 2>/dev/null); do echo "charger ${n#/sys/firmware/devicetree/base} names=$(cat $n/pinctrl-names 2>/dev/null | tr '\0' ' ') pinctrl-0=$(od -An -v -tx4 $n/pinctrl-0 2>/dev/null | tr -s ' \n' ' ') pinctrl-1=$(od -An -v -tx4 $n/pinctrl-1 2>/dev/null | tr -s ' \n' ' ')"; done >> /sdcard/Download/pocketnuts_device_report.txt
for n in $(find /sys/firmware/devicetree/base -maxdepth 5 -type d 2>/dev/null | grep -E '/[^/]*(en5v|pwr5v)[^/]*$'); do echo "pin ${n#/sys/firmware/devicetree/base} phandle=$(od -An -v -tx4 $n/phandle 2>/dev/null | tr -d ' \n') pins=$(cat $n/*/pins 2>/dev/null | tr '\0' ' ') level=$(ls $n/* 2>/dev/null | grep '^output-' | tr '\n' ' ')"; done >> /sdcard/Download/pocketnuts_device_report.txt
for c in $(ls -d /sys/class/gpio/gpiochip* 2>/dev/null); do echo "${c##*/} label=$(cat $c/label 2>/dev/null) base=$(cat $c/base 2>/dev/null) ngpio=$(cat $c/ngpio 2>/dev/null) phandle=$(od -An -v -tx4 $c/device/of_node/phandle 2>/dev/null | tr -d ' \n')"; done >> /sdcard/Download/pocketnuts_device_report.txt
echo "== apps ==" >> /sdcard/Download/pocketnuts_device_report.txt
echo "shizuku=$(dumpsys package moe.shizuku.privileged.api 2>/dev/null | grep -m1 -o 'versionName=[^ ]*')" >> /sdcard/Download/pocketnuts_device_report.txt
for p in com.brumeh.pocketnuts com.ayaneo.home com.ayaneo.gamewindow com.ayaneo.settings com.aya.gsset com.ayaneo.update; do echo "$p $(dumpsys package $p 2>/dev/null | grep -m1 -o 'versionName=[^ ]*')"; done >> /sdcard/Download/pocketnuts_device_report.txt
# AyaWindow's exported AIDL service (clocks through AyaWindow), when a separate AyaSettings keeps it
# bound; models with both merged into com.ayaneo.home have none.
echo "aya_aidl_service=$(dumpsys activity services 2>/dev/null | grep -o '[a-z.]*/[a-z.]*AyaAidlService' | sort -u | tr '
' ' ')" >> /sdcard/Download/pocketnuts_device_report.txt
echo "default_ime=$(settings get secure default_input_method)" >> /sdcard/Download/pocketnuts_device_report.txt
echo "default_home=$(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null | tail -n 1)" >> /sdcard/Download/pocketnuts_device_report.txt
# Input devices (dumpsys input; /proc/bus/input is closed to shell): built-in and USB by name, Bluetooth ones (bus 0x0005) as "(bluetooth)".
echo "input_devices=$(dumpsys input 2>/dev/null | awk '/^Input Reader State/{exit} /^    -?[0-9]+: /{n=$0; sub(/^ *-?[0-9]+: /, "", n)} /^      Identifier: bus=/{b=$2; sub(/,$/, "", b); if (b == "bus=0x0005") n="(bluetooth)"; printf "%s %s; ", b, n}')" >> /sdcard/Download/pocketnuts_device_report.txt
# Accessibility services: system apps and Pocket Nuts by name, any other app only counted.
echo "accessibility_services=$(settings get secure enabled_accessibility_services 2>/dev/null | tr ':' '\n' | while read c; do p=${c%%/*}; [ -z "$p" ] || [ "$p" = null ] && continue; case "$p" in com.brumeh.*) echo "$c";; *) pm list packages -s 2>/dev/null | grep -qx "package:$p" && echo "$c" || echo "(user app)";; esac; done | tr '\n' ' ')" >> /sdcard/Download/pocketnuts_device_report.txt
echo "== aya_button ==" >> /sdcard/Download/pocketnuts_device_report.txt
# What AYANEO's side panel button needs: its accessibility service bound (a listed one can be dead), its process, its windows. Only AYANEO's and Pocket Nuts' names, any other is "(other)". Bound services are printed one per line, by label.
dumpsys accessibility 2>/dev/null | awk 'function add(n) {r = r " " (n ~ /^AYA|Pocket Nuts|^com[.](ayaneo|brumeh)[.]/ ? n : "(other)") ";"} function names(l, re, skip) {while (match(l, re)) {add(substr(l, RSTART + skip, RLENGTH - skip)); l = substr(l, RSTART + RLENGTH)}} /Bound services:/ {b = 1; seen = 1; r = r " bound:"} /Enabled services:/ {b = 0} b {names($0, "[[]label=[^,]*", 7)} /Binding services:/ {r = r " binding:"; names($0, "[{][^{}]+", 1)} /Crashed services:/ {r = r " crashed:"; names($0, "[{][^{}]+", 1)} END {print "accessibility_state=" (seen ? substr(r, 2) : "not read")}' >> /sdcard/Download/pocketnuts_device_report.txt
echo "accessibility_enabled=$(settings get secure accessibility_enabled 2>/dev/null)" >> /sdcard/Download/pocketnuts_device_report.txt
# Process state, age and cpu time: a young process was restarted, a large cpu time is a stuck one.
ps -A -o PID,S,ETIME,TIME,NAME 2>/dev/null | awk '$5 ~ /^com[.](ayaneo[.](home|gamewindow)|brumeh[.]pocketnuts)/ {print "process " $5 " pid=" $1 " state=" $2 " age=" $3 " cpu=" $4}' >> /sdcard/Download/pocketnuts_device_report.txt
# Main thread, twice a second apart: state, then user and system cpu ticks. R with growing ticks: busy or stuck.
p() { for n in com.ayaneo.gamewindow com.ayaneo.home; do for i in $(pidof $n); do echo "$n $(cut -d ' ' -f 3,14,15 /proc/$i/task/$i/stat 2>/dev/null)"; break; done; done; }; { p; sleep 1; p; } | awk '{n = $1; $1 = ""; v = (NF > 1 ? $0 : " not readable")} n in a {print "main_thread " n a[n] " ->" v; next} {a[n] = v}' >> /sdcard/Download/pocketnuts_device_report.txt
dumpsys window windows 2>/dev/null | awk 'function out() {if (a) print "window " t v; n += w; a = 0; v = ""} /^ *Window #/ {out(); w = 1; t = $0; sub(/^.*Window[{][^ ]+ [^ ]+ /, "", t); sub(/[}]:.*$/, "", t); t = (t ~ "^[A-Za-z0-9._/$-]+$" ? t : "(other)")} / package=com[.]ayaneo[.](home|gamewindow) / {a = 1} /^ *mAttrs=/ {v = v " " substr($1, 9); for (k = 2; k <= NF; k++) v = v ($k ~ /^ty=/ ? " " $k : "")} /^ *(isOnScreen|isVisible)=/ {v = v " " $1} END {out(); print "windows_read=" n + 0}' >> /sdcard/Download/pocketnuts_device_report.txt
echo "$(dumpsys power 2>/dev/null | grep -m1 -o 'mWakefulness=[A-Za-z]*') displays=$(dumpsys display 2>/dev/null | grep 'DisplayDeviceInfo{' | grep -o ', state [A-Z_]*' | cut -d ' ' -f 3 | tr '\n' ' ')" >> /sdcard/Download/pocketnuts_device_report.txt
# Only yes or no: the name of the app in front never goes in the report.
h=$(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null | tail -n 1); h=${h%%/*}; echo "home_in_front=$(dumpsys activity activities 2>/dev/null | grep -E 'topResumedActivity|^ *ResumedActivity' | awk -v h="$h" 'index($0, " " h "/") {y = 1} END {print (NR ? (y ? "yes" : "no") : "not read")}') home=$h" >> /sdcard/Download/pocketnuts_device_report.txt
# When AYANEO's processes were killed, died, hung or crashed; a crash only by its class, and no reason past the first name in it: it could be a file, a game or another app. am_crash logs the pid first.
echo "events_since=$(logcat -b events -d -v time 2>/dev/null | grep -m1 -o '^[0-9][0-9]-[0-9][0-9] [0-9:]*')" >> /sdcard/Download/pocketnuts_device_report.txt
logcat -b events -d -v time 2>/dev/null | awk -F '[][]' '$1 ~ /am_(kill|proc_died|anr|crash) *[(]/ && $2 ~ /^[0-9]+,[0-9]+,com[.]ayaneo[.](home|gamewindow)[,:]/ {split($2, f, ","); split($1, d, "[ /(]+"); sub(/ *[({].*| [^ ]*[.:\/].*/, "", f[5]); print d[1], d[2], d[4], f[3], "pid=" (d[4] ~ /crash/ ? f[1] : f[2]), f[5]}' | tail -n 6 >> /sdcard/Download/pocketnuts_device_report.txt
echo "== system_packages_installed ==" >> /sdcard/Download/pocketnuts_device_report.txt
pm list packages -s --user 0 2>/dev/null | sed 's/package://' | sort >> /sdcard/Download/pocketnuts_device_report.txt
echo "== system_packages_removed_for_user ==" >> /sdcard/Download/pocketnuts_device_report.txt
I=$(pm list packages -s --user 0 2>/dev/null); pm list packages -s -u --user 0 2>/dev/null | sed 's/package://' | sort | while read p; do echo "$I" | grep -qx "package:$p" || echo "$p"; done >> /sdcard/Download/pocketnuts_device_report.txt
echo "== system_packages_disabled ==" >> /sdcard/Download/pocketnuts_device_report.txt
pm list packages -s -d --user 0 2>/dev/null | sed 's/package://' | sort >> /sdcard/Download/pocketnuts_device_report.txt
echo "== end ==" >> /sdcard/Download/pocketnuts_device_report.txt
echo "Report saved to /sdcard/Download/pocketnuts_device_report.txt"
