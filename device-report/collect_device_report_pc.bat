@echo off
rem Pocket Nuts - collects a device report over adb (Windows).
rem Needs: adb (Android platform-tools) and USB debugging enabled. Connect ONE device only.
setlocal
set "HERE=%~dp0"
set "SCRIPT=%HERE%collect_device_report.sh"
set "OUT=%HERE%pocketnuts_device_report.txt"

where adb >nul 2>nul
if errorlevel 1 (
  echo adb was not found. Install Android platform-tools and add it to PATH:
  echo https://developer.android.com/tools/releases/platform-tools
  pause
  exit /b 1
)
if not exist "%SCRIPT%" (
  echo collect_device_report.sh must be in the same folder as this file.
  pause
  exit /b 1
)

echo Waiting for the device (accept the USB debugging prompt on it)...
adb wait-for-device
adb push "%SCRIPT%" /data/local/tmp/pocketnuts_report.sh >nul || goto :fail
rem Write to /data/local/tmp instead of /sdcard: it works even while the device is locked.
adb shell "sed 's#/sdcard/Download/#/data/local/tmp/#g' /data/local/tmp/pocketnuts_report.sh > /data/local/tmp/pocketnuts_report_pc.sh" || goto :fail
adb shell sh /data/local/tmp/pocketnuts_report_pc.sh || goto :fail
adb pull /data/local/tmp/pocketnuts_device_report.txt "%OUT%" >nul || goto :fail
adb shell rm -f /data/local/tmp/pocketnuts_report.sh /data/local/tmp/pocketnuts_report_pc.sh /data/local/tmp/pocketnuts_device_report.txt
echo.
echo Done: %OUT%
echo Send this file to the Pocket Nuts developer.
pause
exit /b 0

:fail
echo Something went wrong. With more than one device connected, unplug the others.
pause
exit /b 1
