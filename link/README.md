# Aqua One Link

The Pixel 8a app that serves the car (`com.iamuvin.copilot.link`). It's the player's GPS, sensors, ears and Captain Aqua. The protocol and its rules are in [`docs/LINK.md`](../docs/LINK.md), which is the source of truth.

- **LinkService:** a foreground service (type location, plus microphone when the setup screen starts it), started at boot and by the setup screen. It runs a `ServerSocket` on port 7014 for one paired player at a time, bound to the hotspot's IPv4 address only (never `0.0.0.0`, a Wi-Fi the Pixel joins or cellular). With no hotspot it waits, with no timer, for the tethering broadcast, screen on or the app opening. 3 failed handshakes refuse every connection for 60 s. After `ok`, every line both ways is sealed with AES-256-GCM.
- **While a player is connected:** `fix` at 1 Hz, `bat`, `imu`, `place`, `baro` and `next`. GNSS starts on the player's `hello`, before the handshake ends. Location, sensors and the wake lock stop only when the car counts as off: the socket gone for 60 s (or 60 s after `bye`). A reconnect within 10 min continues the same flight. Pressure is read at 1 Hz, gravity at UI rate and linear acceleration at game rate.
- **Live Update:** in flight the notification becomes a promoted Live Update (plane chip), posted only when it changes; parked, a plain notification (docs/LINK.md).
- **Car sync (0.8.3):** the car sends `snap`, `places` and `acted`; the app keeps the latest in memory only, never logged or stored, and sends `act {a, q}` from its controls.
- **On request:** `listen` uses the on-device `SpeechRecognizer`; `ask` calls Gemini on the free tier (`Gemini.kt`).
- **Platform APIs only:** no AndroidX, no libraries.

| File | Job |
|---|---|
| `LinkService.kt` | hotspot socket, handshake, sealed session, location, sensors, listen, ask |
| `Wire.kt` | line framing (4 KB cap), JSON lines, v3 proofs, session key, seal/open, pairing link parser, lockout |
| `Vault.kt` | secrets in prefs, wrapped with an Android Keystore key (StrongBox, else TEE) |
| `PairActivity.kt` | the car's pairing QR (day look): car code, then store the secret on Pair |
| `Imu.kt` | linear acceleration plus gravity → `brake`, `bump`, `corner` |
| `Gemini.kt` | `generateContent`, privacy guard, error mapping, no retry |
| `MainActivity.kt` | the day-look app: Home, Map (Maps Static), Car, Settings tabs, rendered from the car's snap |
| `Ui.kt` | day-look colours, Exo 2, cards and buttons as plain Views (docs/DESIGN.md › Phone look (day)) |
| `Rules.kt` | pure rules with tests: speed alert steps, Maps quota per day, car on and off timing |
| `SetupActivity.kt` | adb-only door for the Gemini key, the maps key and the bot token |
| `BootReceiver.kt` | starts the service after boot |

## Build

This is its own Gradle build (AGP 9.5, compile and target SDK 37, min SDK 34), so the car app's build doesn't change. You need JDK 17 or later.

```bash
cd link
./gradlew assembleDebug lintDebug testDebugUnitTest
```

`local.properties` (not committed) holds `sdk.dir`. The root `.claude/verify.sh` also builds this.

## Install

```bash
adb -d install -r aqua-one-link.apk   # from the GitHub release, or link/app/build/outputs/apk/release/app-release.apk
```

The Pixel runs the release build. Debug and release share one package but not one certificate, so either one refuses to install over the other, and uninstalling wipes the pairing and every key in the Pixel's Vault. After that: re-pair with the car's QR and resend the keys with `tools/qa/pixel_setup.sh`.

`./gradlew assembleRelease` signs with the car's release keystore when `~/.gradle/gradle.properties` has `AQUA_STORE_FILE`, `AQUA_STORE_PASSWORD`, `AQUA_KEY_ALIAS` and `AQUA_KEY_PASSWORD` (the same as the car app), so both apps share one certificate SHA-1 and the Maps key's Android restriction covers both. Without them the release APK is unsigned. Release builds are minified and resource-shrunk with R8, as in the car app: keep `app/build/outputs/mapping/release/mapping.txt` with each release APK, or its stack traces can't be read. A debug build gets 403 from Maps Static, which stops map requests for the day.

## Set up the Pixel

1. Open **Aqua One Link** and go to **Settings**.
2. Tap **Permissions** until it shows a check: precise location, then "Allow all the time" (Android opens Settings for that step), then notifications and, on Android 17, local network. The service can't start at boot without "all the time".
3. Tap **Microphone** and **Calendar** (optional) and allow them.
4. Tap **Battery: Unrestricted** and allow it, so Doze doesn't cut the socket.
5. Turn on the hotspot (**Hotspot always on** opens the settings), and turn off "Turn off hotspot automatically". Battery Saver and Data Saver stay off.
6. Pair: scan the QR the player shows (System › Pixel) with the Pixel's camera, open the `aquaone-link://pair` link, and tap **Pair**. Pairing again replaces the old secret and drops the connected player. Whether the camera offers to open a custom-scheme link is [UNVERIFIED]; if it doesn't, send the link over adb: `adb -s <pixel> shell am start -a android.intent.action.VIEW -d "aquaone-link://pair?k=<43 characters>"`.
7. The checklist reads "4 of 4" once the hotspot is on and the car is paired. **Car** shows "Linked" on the Player row once the player joins.

## Secrets

The pairing secret is 32 random bytes from the car's QR. Both sides key every handshake with it, and each connection derives a fresh session key from it. The Gemini key, the maps key and the bot token come in through adb, one intent extra each. All four are wrapped with an Android Keystore AES-256-GCM key (StrongBox, else the TEE), stored only as the wrapped blob in private prefs, and never shown or logged. Plain values from an earlier version are wrapped and deleted at start-up. Settings shows only a check or "Not set · by adb only", never a value.

Only adb (the shell holds `DUMP`) can open `SetupActivity`, so no other app can plant a key. The prefs are excluded from cloud backup and from phone-to-phone transfer.

```bash
adb -s <pixel> shell am start -n com.iamuvin.copilot.link/.SetupActivity --es gemini_key "$(security find-generic-password -s aqua-one-gemini -w)"
adb -s <pixel> shell am start -n com.iamuvin.copilot.link/.SetupActivity --es maps_key "$(security find-generic-password -s aqua-one-google -w)"
adb -s <pixel> shell am start -n com.iamuvin.copilot.link/.SetupActivity --es bot_token "<token>"
```

A new bot token goes to the paired player once, after its next `ok`.

## Known limits

- **Listening after a reboot:** Android won't start a microphone service from boot, so after a reboot the service is type location only and `listen` answers `heard {text: null}`. Open **Aqua One Link** once after each reboot to add the microphone back. Whether listening works with the screen off in the mount is [UNVERIFIED].
- **On-device speech only:** if the Pixel's on-device recognizer isn't available, `listen` answers `heard {text: null}` rather than sending cabin audio to a server.
- **IMU axes:** these assume the vent mount holds the screen towards the driver. The thresholds are constants in `Imu.kt`; tune them after a real drive.
- **Hotspot address:** the server picks the up, non-loopback, non-point-to-point interface whose IPv4 address isn't on the default network, and logs the interface name. That this finds the hotspot on the 8a is [UNVERIFIED]. With USB or Bluetooth tethering on too, it may pick that interface instead.
- **Local network permission:** whether Android 17 needs `ACCESS_LOCAL_NETWORK` for incoming connections on the hotspot is [UNVERIFIED]. The app asks for it either way.
