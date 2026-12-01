# HARDWARE: the player, the car, the signals

## Player (read from Settings › About device, 1 Dec 2026)

| Item | Value |
|---|---|
| Brand / model string | Nakamichi / `auto_rk_t20` |
| SoC | Rockchip RK3326 (config `RK3326_001_250907_V1.0.001`) |
| Android | 11 (API 30), build `V1.09.01-20250907` |
| RAM / storage | 2 GB / 32 GB, 20 GB free |
| Screen | 9" MIPI panel `720x1280`, used as 1280×720 landscape at 160 dpi |
| MCU | `IAP90\|CM06.21.03.1M_250605` |
| CAN box | none (CAN version: Unknown) |
| Vehicle settings | Lamp detection on, Brake detection on, External amplifier on, Video input AV IN |
| Ports | no USB |
| Apps seen | Google Maps, Play Store (so Google Play services), YouTube, Themes, USBTvOut |
| CarPlay app | [UNVERIFIED] Check every app page for ZLINK, CarbitLink, Phone Link, TLink, AutoKit or CarPlay |

## Car

- **Model:** Toyota Aqua NHP10, 1NZ-FXE hybrid, 2014–2017.
- **Body:** white [UNVERIFIED: the colour code is on the door pillar plate], plate CAC 7014, steel wheels.
- **Engine:** no turbo, so it needs no cool-down idle.
- **Gear lever:** has a B position for engine braking on long descents.
- **Photos:** `assets/photos/front.jpg` and `assets/photos/side.jpg`.

## Signals

| Signal | Source today | Status | Plan |
|---|---|---|---|
| Speed, heading, altitude | GPS | available | M1 |
| Headlights | ILL wire → `Settings.System carletter_night_mode` (1 on, 0 off) | available (in-car diagnostics) | 0.6.0: night cockpit and lights-on car |
| Reverse | Reverse trigger for AV IN | [UNVERIFIED] | Diagnostics |
| Steering buttons | Player's steering-wheel learning | [UNVERIFIED] whether the keys reach apps | Diagnostics |
| Car power on/off | Player sleep and wake → `SCREEN_OFF` and `SCREEN_ON` | likely | Diagnostics |
| Phone identity | Player Bluetooth | [UNVERIFIED] Android stack or a separate module | Diagnostics |
| Doors | — | not available | M4: CAN box or OBD |
| Fuel litres, hybrid battery, temperatures, EV mode | — | not available | M4: Bluetooth OBD |

## CarPlay

- The Nakamichi manual lists both a CarbitLink and a ZLink interface.
- ZLink activation is tied to the player's hardware ID, and players without Apple's MFi chip fail with "MFi Chip not found".
- If the firmware doesn't support ZLink, no APK download fixes it.
- With no USB port, wired CarPlay and plug-in CarPlay adapters are out.
- While wireless CarPlay runs, the player's Wi-Fi works as a hotspot for the iPhone, so the player has no internet. Core features keep working and online ones queue. Bluetooth tethering from the iPhone during CarPlay is [UNVERIFIED]. The diagnostics run shows whether the Android Bluetooth stack is even present.
- If no phone-link app is found: ask the Nakamichi dealer whether `auto_rk_t20` has CarPlay firmware.

### Under CarPlay (built 2026-12-01)

Research: ZLink is middleware built into the head unit, and while its CarPlay runs the head unit's Wi-Fi shows "No Internet". No source covers drawing over ZLink or how it ducks other audio, so both are tested in the car.

What Aqua One does:
- `CopilotService` (foreground, location + microphone) keeps GPS, voice, guidance, trip stats and Telegram running under CarPlay. It's started while Aqua One is visible, as Android 11 requires.
- A co-pilot pill (`Bubble`) floats over CarPlay: speed, voice dot, a 6 s caption. Tap to talk, hold to return, drag to move.
- Split brain: the iPhone plays music and calls through CarPlay, and navigation runs in Google Maps on the player underneath, offline maps plus the player's GPS. Aqua One speaks the turns over the music.
- Internet bridge: iPhone Personal Hotspot over Bluetooth (PAN) while the Wi-Fi serves CarPlay. [UNVERIFIED] whether this player's Bluetooth stack supports PAN.
- Telegram messages queue with no internet and send when it returns.

Emulator-verified: service in the foreground, pill over another app, guidance spoken from the background, tap-to-talk, hold-to-return, pill hidden over System.

**In-car CarPlay test** (add to the steps above): open System, then connect the iPhone so ZLink takes the screen. Diagnostics keep logging behind it.
1. Check the pill is on top of CarPlay. Tap it and say "what time is it".
2. Play music on the iPhone, then send `/say test` from Telegram. Does the music duck under her voice?
3. Turn on the Bluetooth bridge and check the log for `network bluetooth, internet yes`.
4. Close CarPlay and read the log: `audio playing: usage …`, `notification <zlink package>: …`, `media sessions: …` show what ZLink exposes.

[Sources](https://cartechstudio.com/blogs/in-vehicle-apps/zlink-carplay) · [Wireless CarPlay needs Bluetooth + Wi-Fi AP (Apple WWDC 2017)](https://developer.apple.com/videos/play/wwdc2017/717/) · [Android 11 foreground service rules](https://developer.android.com/about/versions/11/privacy/foreground-services)

## Door detection options (M4)

1. **Toyota CAN decoder box** behind the player. The player already has a CAN setting. Confirm with the installer that the Aqua NHP10 box reports doors. [UNVERIFIED]
2. **Toyota OBD body data.** Gen 2 Prius PID lists include door/hatch and headlight status. The Aqua equivalents are [UNVERIFIED].
3. **No hardware:** a spoken passenger welcome (M1 #7).

## OBD (M4)

- **Connection:** Bluetooth only. There's no USB, and Wi-Fi conflicts with wireless CarPlay.
- **Adapter quality:** most cheap ELM327 clones can't switch between ECUs, so they can't read hybrid data. The Dr. Prius author recommends the OBDLink LX.
- **Naming:** some players only connect to an adapter named "OBD".
- **Order:** buy one only after diagnostics confirms the player's Android Bluetooth stack.

## Diagnostics (M0)

The System screen shows a live log. It runs only while that screen is open.

**At open, it prints:**
- Display width × height and dpi.
- Location and microphone permissions, notification access and overlay permission.
- Whether `SpeechRecognizer` is available, and the default TTS engine.
- The Bluetooth adapter (present or absent, on or off, paired device names).
- The CarPlay app it found.

**While open, it logs:**
- Changes to `Settings.System`, `Settings.Global` and `Settings.Secure`, using one `ContentObserver` per table with `notifyForDescendants = true`. Each line has the key and the new value.
- Changes to `getprop`, polled every 1.5 s and diffed against the last snapshot.
- Key events from `dispatchKeyEvent`: the key code name and scan code.
- Broadcasts: `SCREEN_ON` and `SCREEN_OFF`, Bluetooth `ACL_CONNECTED` and `ACL_DISCONNECTED` with the device name, power connected and disconnected, and `CONFIGURATION_CHANGED` with the uiMode night bit.

**In-car test.** Note the time of each step.

1. Ignition on. Open System and wait 10 s.
2. Headlights on, wait 5 s, then off. Repeat twice.
3. Reverse, wait 5 s, then back to P. The camera screen may cover the app. Return to System afterwards.
4. Press every steering button once.
5. Connect the iPhone over Bluetooth, then disconnect it.
6. Ignition off for 3 min, then on again.
7. Photograph the log and add it here under "Results".

**Reading the results**

| If the log shows | Then |
|---|---|
| A settings key that flips with the headlights | Watch that key with a `ContentObserver` (lowest cost) |
| A property that flips with the headlights | Poll that property every 1 s in a background thread |
| The uiMode night bit flips | Use `onConfigurationChanged` |
| Nothing | Keep the time rule, and ask the installer whether ILL feeds an app-visible signal |
| Steering keys appear | Map one to listen (M2 #4) |
| Bluetooth adapter present with paired names | Phone-based greeting and a Bluetooth OBD dongle are possible |

### Results

**Headlights (in-car run, 1 Dec 2026).** The ILL signal shows up as the `Settings.System` key `carletter_night_mode`: `1` with the headlights on, `0` with them off. `screen_brightness_float` also moves with the lights but is the dimmer, not the signal, so it is ignored. From 0.6.0, `MainActivity` reads the key with `Settings.System.getInt(cr, "carletter_night_mode", -1)` and watches it with a `ContentObserver`: `1` gives the night cockpit and the lights-on car frames, `0` the day look. The 18:15 to 06:15 clock rule only applies when the key is missing (`-1`), for example on the emulator.

**Speech ("Speech recognition isn't available on this player yet").** `SpeechRecognizer.isRecognitionAvailable()` returned false, which means no service answered the `android.speech.RecognitionService` intent for Aqua One.
- Working root cause (Uvin): with targetSdk 34 on Android 11, package visibility hides the recognition and TTS services. 0.6.0 declares `<queries>` for `RecognitionService` and `TTS_SERVICE`.
- [UNVERIFIED] The manifest already holds `QUERY_ALL_PACKAGES`, a normal permission granted at install, which makes every package visible. So the other candidates stay open: no recognition service installed (the Google app, `com.google.android.googlequicksearchbox`, carries it), or `Settings.Secure voice_recognition_service` unset.
- How to settle it: System › Diagnostics now shows "Speech services" (every package answering `RecognitionService`) and `voice_recognition_service`. If the list reads `none`, the voice bar says "Install Google voice" and a tap opens the Google app in Play.

**GPS ("No GPS").** Cause [UNVERIFIED]: no fix seen in the car. From 0.6.0 the position falls back to Wi-Fi and cell (`NETWORK_PROVIDER`) after 10 s without a GPS fix; speed, distance and trips stay GPS-only. Diagnostics shows the provider flags, satellites in view and used in fix, and the age of the last fix per provider: satellites in view but none used points at the antenna or sky view; none in view points at the GPS module or its antenna lead.

Still to photograph: the 0.6.0 Diagnostics summary card, plus reverse, steering-key and Bluetooth results from the in-car steps above.

## Sources

- Nakamichi NAM5230 manual (CarbitLink / ZLink): https://cdn.shopify.com/s/files/1/0259/6444/5749/files/NAM5230_Series--User_Manual-EN.pdf
- ZLink tied to hardware ID: https://cartipsdaily.com/zlink-carplay-not-working
- MFi chip not found: https://www.dasaita.com/community/forum/topic/85204/vivid-android-10-and-zlink-mfi-chip-not-found-issue
- Gen 2 Prius PIDs (fuel litres, headlights, doors): https://oguchi-rd.com/Accomplishment/Automobile/07%20Toyota%20Prius/Parameter%20IDs/Toyota%20Gen%202%20Prius%20PIDs.pdf
- Dr. Prius, cheap ELM327 clones can't switch ECUs: https://apps.apple.com/app/id1321750222
- Head unit needs adapter named "OBD": https://hybridassistant.blogspot.com/2016/09
