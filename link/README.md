# Aqua One Link

The Pixel 8a app that serves the car (`com.iamuvin.copilot.link`). It's the player's GPS, sensors, ears and Captain Aqua. The protocol and its rules are in [`docs/LINK.md`](../docs/LINK.md), which is the source of truth.

- **LinkService:** a foreground service (type location, plus microphone when the setup screen starts it), started at boot and by the setup screen. It runs a `ServerSocket` on port 7014 for one paired player at a time, bound to the hotspot's IPv4 address only (never `0.0.0.0`, a Wi-Fi the Pixel joins or cellular). With no hotspot it looks again every 10 s. 3 failed handshakes refuse every connection for 60 s. After `ok`, every line both ways is sealed with AES-256-GCM.
- **While a player is connected:** `fix` at 1 Hz, `bat`, `imu`, `place`, `baro` and `next`. Location, sensors and the wake lock stop when the player leaves.
- **On request:** `listen` uses the on-device `SpeechRecognizer`; `ask` calls Gemini on the free tier (`Gemini.kt`).
- **Platform APIs only:** no AndroidX, no libraries.

| File | Job |
|---|---|
| `LinkService.kt` | hotspot socket, handshake, sealed session, location, sensors, listen, ask |
| `Wire.kt` | line framing (4 KB cap), JSON lines, v3 proofs, session key, seal/open, pairing link parser, lockout |
| `Vault.kt` | secrets in prefs, wrapped with an Android Keystore key (StrongBox, else TEE) |
| `PairActivity.kt` | the car's pairing QR: confirm, then store the secret |
| `Imu.kt` | linear acceleration plus gravity → `brake`, `bump`, `corner` |
| `Gemini.kt` | `generateContent`, privacy guard, error mapping, no retry |
| `MainActivity.kt` | setup screen: status, permission buttons |
| `SetupActivity.kt` | adb-only door for the Gemini key and the bot token |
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
adb -s <pixel> install -r link/app/build/outputs/apk/debug/app-debug.apk
```

Debug signing only, for now.

## Set up the Pixel

1. Open **Aqua One Link**.
2. Tap **Allow location** (precise), then **Allow location all the time**. Android opens Settings for the second step: choose "Allow all the time". The service can't start at boot without it.
3. Tap **Allow microphone**, **Allow calendar**, **Allow notifications** and, on Android 17, **Allow local network**.
4. Tap **Battery: unrestricted** and allow it, so Doze doesn't cut the socket.
5. Turn on the hotspot, and turn off "Turn off hotspot automatically". Battery Saver and Data Saver stay off.
6. Pair: scan the QR the player shows (System › Pixel) with the Pixel's camera, open the `aquaone-link://pair` link, and tap **Pair**. Pairing again replaces the old secret and drops the connected player. Whether the camera offers to open a custom-scheme link is [UNVERIFIED]; if it doesn't, send the link over adb: `adb -s <pixel> shell am start -a android.intent.action.VIEW -d "aquaone-link://pair?k=<43 characters>"`.
7. The status line should read "Service running: yes". It reads "Player connected: yes" once the player joins the hotspot.

## Secrets

The pairing secret is 32 random bytes from the car's QR. Both sides key every handshake with it, and each connection derives a fresh session key from it. The Gemini key and the bot token come in through adb, one intent extra each. All three are wrapped with an Android Keystore AES-256-GCM key (StrongBox, else the TEE), stored only as the wrapped blob in private prefs, and never shown or logged. Plain values from an earlier version are wrapped and deleted at start-up. The screen shows only "set" or "not set".

Only adb (the shell holds `DUMP`) can open `SetupActivity`, so no other app can plant a key. The prefs are excluded from cloud backup and from phone-to-phone transfer.

```bash
adb -s <pixel> shell am start -n com.iamuvin.copilot.link/.SetupActivity --es gemini_key "$(security find-generic-password -s aqua-one-gemini -w)"
adb -s <pixel> shell am start -n com.iamuvin.copilot.link/.SetupActivity --es bot_token "<token>"
```

A new bot token goes to the paired player once, after its next `ok`.

## Known limits

- **Listening after a reboot:** Android won't start a microphone service from boot, so after a reboot the service is type location only and `listen` answers `heard {text: null}`. Open **Aqua One Link** once after each reboot to add the microphone back. Whether listening works with the screen off in the mount is [UNVERIFIED].
- **On-device speech only:** if the Pixel's on-device recognizer isn't available, `listen` answers `heard {text: null}` rather than sending cabin audio to a server.
- **IMU axes:** these assume the vent mount holds the screen towards the driver. The thresholds are constants in `Imu.kt`; tune them after a real drive.
- **Hotspot address:** the server picks the up, non-loopback, non-point-to-point interface whose IPv4 address isn't on the default network, and logs the interface name. That this finds the hotspot on the 8a is [UNVERIFIED]. With USB or Bluetooth tethering on too, it may pick that interface instead.
- **Local network permission:** whether Android 17 needs `ACCESS_LOCAL_NETWORK` for incoming connections on the hotspot is [UNVERIFIED]. The app asks for it either way.
