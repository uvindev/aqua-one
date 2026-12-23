# Parked car session, 1.0.0 (2026-12-23, 09:30)

Build: commit 8108684. Car 1.0.0 (versionCode 33), Link 1.0.0 (versionCode 8), both signed with the release key of 0.9.3 (certificate SHA-256 7878bb1c…027e), so `install -r` keeps every setting and the pairing.

| APK | SHA-256 |
|---|---|
| aqua-one-1.0.0.apk (player, 52.3 MB) | 70674b5048dffe4ddade6e69a0d77bfef9fbd14cdfe6dff070d3994c284f776e |
| aqua-one-link-1.0.0.apk (Pixel, 69.2 MB) | d19bd979a1dbead58dddcf70f9136fad59529b03bddf189187975e92a32278e1 |

Rules for the session: never toggle the player's Wi-Fi over adb; never run `dumpsys location` on the player; wireless debugging off at the end.

## 1. Connect

The Mac joins the Pixel's hotspot, like the player. On the player: Settings › System › Developer options › Wireless debugging (on) › Pair device with pairing code. Read out the IP:port and the code from that dialog, and the IP:port shown on the Wireless debugging screen itself.

```bash
cd "/Users/Desktop - Uvin’s MacBook Pro/UvinDev/dev/aqua_build/aqua-one/app/build/rc-1.0.0"
shasum -a 256 -c SHA256SUMS                      # both OK
adb pair <IP>:<PAIR_PORT> <CODE>                 # from the pairing dialog
adb connect <IP>:<PORT>                          # from the Wireless debugging screen
adb devices -l                                   # the player as <IP>:<PORT>, the Pixel as its USB serial (the only USB device, so adb -d)
P=<IP>:<PORT>
```

## 2. Install

```bash
adb -s $P install -r aqua-one-1.0.0.apk
adb -d install -r aqua-one-link-1.0.0.apk
adb -s $P shell dumpsys package com.iamuvin.copilot | grep -m1 versionName              # 1.0.0
adb -d shell dumpsys package com.iamuvin.copilot.link | grep -m1 versionName  # 1.0.0
adb -d shell am start -n com.iamuvin.copilot.link/.MainActivity  # opens Link once so its service restarts on 1.0.0
adb -s $P shell am start -n com.iamuvin.copilot/.MainActivity
```

## 3. Self-test and the checks for today

```bash
adb -s $P logcat -c
adb -s $P logcat -s AquaOne | grep -iE "self-test|link:|wifi lock|transport|say:|outbox|telegram"
```

The self-test runs by itself 30 s after the link comes up while parked (the speed may be unknown: it runs, skipping only the forced reconnect). To run it again: System › Run self-test. Its lines show in System › Diagnostics and in the log above; one summary goes to HQ › System.

Today's checks (Vision Live and Road View stay off):
1. **Link and music:** the Pixel tile goes green; round trip under 50 ms in the self-test; Play, Pause, Next, Previous from the Mini App or Telegram act on the Pixel's music; the cover art changes per track.
2. **Telegram:** /status answers; a Mini App Confirm saves a place (not "Already done"); a trip report is queued and sent.
3. **Speech queue:** start-up briefing with the bell once; a turn instruction cuts chat; the briefing comes back once after a turn without the bell; safety lines cut everything.
4. **Self-test:** every line pass or info, none fail; read the Connections row (Pixel ms, Internet, Telegram age, Live, Bluetooth audio, Wi-Fi band, link speed, lock).

## 4. End

```bash
adb -s $P shell settings put global adb_wifi_enabled 0   # wireless debugging off (not the Wi-Fi)
adb disconnect $P
```
