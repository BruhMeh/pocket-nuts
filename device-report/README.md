# Pocket Nuts — device report

Helps add your handheld to Pocket Nuts. It creates one text file with the model, Android and
kernel versions, root helpers, display modes, CPU/GPU frequencies, memory and charging state
(AYANEO's charge setting, charge switches, battery and charger), what powers the built-in controller
(read from the firmware's device tree, nothing is switched) and the list of **system** packages.

It does **not** collect your serial number, accounts, Wi-Fi networks or the apps you installed.

## Option 1 — on the handheld (AYANEO devices)

1. Copy `collect_device_report.sh` to the handheld.
2. Open **AyaSettings** (or Handheld Settings) › **Device** › **Root Script** and run the file.
3. Send `Download/pocketnuts_device_report.txt`.

## Option 2 — from a PC (any device)

1. Enable USB debugging on the handheld and connect only that device.
2. Put `collect_device_report.sh` and the PC script in the same folder.
3. Run `collect_device_report_pc.bat` (Windows) or `sh collect_device_report_pc.sh` (Linux/macOS).
4. Send the `pocketnuts_device_report.txt` created next to the scripts.

## Option 3 — from the app

With Shizuku or root active, open Pocket Nuts › **Device** › **Share device report**.
This one also has Pocket Nuts' own crashes and warnings, its charge limit setting and what the limit
did since the app started.
