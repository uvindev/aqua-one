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

## Pixel 8a (the Link app's phone, read over adb -d, 21 Dec 2026)

Android 17 (SDK 37). Sensors from `dumpsys sensorservice`:

| Sensor | Part | Rate | Used for |
|---|---|---|---|
| Accelerometer | STMicro LSM6DSV | 1.87–479.85 Hz | not read directly |
| Linear acceleration | Google (fused) | 5–50 Hz | `imu` events, Smooth Landing (forward jerk), the black box and the crash rule (0.9) |
| Gravity | Google (fused) | | the "up" reference for `Imu` |
| Pressure | InvenSense ICP20100 | 1 Hz requested | `baro` |

- **Crash rule input [UNVERIFIED].** Linear acceleration is a fused sensor capped at 50 Hz. A crash pulse lasts tens of milliseconds, so the 50 Hz stream may read below the true peak, and the 4 g threshold may need the raw accelerometer (480 Hz, minus gravity) instead. The range of either sensor isn't in `dumpsys`; check `Sensor.getMaximumRange()` before tuning. Tune only from a real hard stop on the black box file, never from a guess.
- **Black box:** `filesDir/blackbox/<ts>.csv` on the Pixel (`run-as` only on a debug build; the release build keeps it private), the newest 10.

**Cameras and microphone (0.10 Full Power, built 2026-12-22, not yet run on the 8a):**

| Input | Requested | Used for |
|---|---|---|
| Front camera | `ImageAnalysis` 640×480 (closest), ~5 fps analysed, capture at the lowest AE fps range topping 5 or more, keep only the latest frame | Guardian Eye: ML Kit face detection (fast, eye-open and head yaw) |
| Back camera | `ImageAnalysis` 1280×720 (closest), RGBA turned upright by CameraX, objects at 15 Hz (10 Hz from MODERATE), capture at the lowest AE fps range topping 15 or more, text 1 fps | Pixel Vision (1.0.0 final): MediaPipe `ObjectDetector` with EfficientDet-Lite0 int8 (`assets/efficientdet_lite0.tflite`, 4,602,795 B, sha256 `0720bf24…c723bb`, from storage.googleapis.com/mediapipe-models/object_detector/efficientdet_lite0/int8/latest, 2026-12-22) for `objs` and the collision warning, ML Kit text recognition for speed signs, one frame for `look` |
| Back camera preview | `Preview` in `PreviewView` | the parked Camera check only |
| Back camera, live view | `Preview` 1280×720 (closest) into a MediaCodec H.264 input surface, parked only; with it the back analysis asks for the lowest AE fps range topping 30 | the car's live camera view on port 7016 (LINK.md › Live camera view) |
| Microphone | 16 kHz mono float, 0.975 s windows | Siren Alert: YAMNet (MediaPipe `AudioClassifier`, `assets/yamnet.tflite`, 4,126,810 B) |

- **Front and back at once [UNVERIFIED on the 8a].** The app reads `CameraManager.concurrentCameraIds` once and logs `cameras: concurrent pair=…`. With a front+back pair it binds both through CameraX's concurrent mode; without one, or if that bind fails, it runs one camera at a time (`Cameras.plan`: front 21:00–04:59 or after 90 min driving, back otherwise). Rebinds always go through `unbindAll()`: CameraX 1.7.0 throws on `unbind(useCase)` in concurrent mode and keeps that mode until `unbindAll`.
- **Capture frame rate [UNVERIFIED on the 8a].** Each analysis sets `CONTROL_AE_TARGET_FPS_RANGE` (`Camera2Interop`) to the first camera of that facing's lowest `CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES` entry (by top, then bottom) with a top of at least 10 (back) or 5 (front), and logs `cameras: facing N fps [lo, hi]` (`null`: none matched, the default stays). Check the logged ranges, and whether the concurrent pair still binds with a fixed range (a refusal logs `full power cameras refused` and drops to one at a time).
- **Resolutions are requests.** CameraX picks the closest size the sensor offers. The first frame after each bind logs `front|back frame WxH rot N`. In a service the rotation follows the display at bind time, so check it with the Pixel mounted [UNVERIFIED]. The back frame is turned upright by CameraX (1.0.0 final), so its `rot` is always 0 and its `WxH` shows the orientation: 720x1280 means it followed a portrait display.
- **Live view encoder [UNVERIFIED on the 8a].** The encoder is `MediaCodecList.findEncoderForFormat` for H.264 at the size CameraX picked for the Preview, 30 fps, 2.5 Mbps, keyframe every 1 s, no B-frames; CBR when the encoder lists it. Logged: `video: encoder NAME WxH 30 fps, CBR|default rate mode`, `video: rotation N` (the stream is in the sensor's orientation; N is the turn the car would need), and `full power cameras: … live=true` or `full power cameras refused: … live=true` when the Preview didn't fit beside the analysis (or in the concurrent pair's back group): then the set is bound again without it and the live view is refused. Check the encoder's name, the real frame rate (the AE range shared with the analysis), and whether the concurrent pair still binds with the Preview.
- **Thermal.** `PowerManager` thermal status changes are logged as `thermal N` (the 20-min thermal run reads them). MODERATE (2) stops the live camera view and slows Vision's detection to 10 Hz; SEVERE (3) turns off Vision and all other camera and sound AI and tells the car once (`alert hot`).
- **Distance from the back camera [UNVERIFIED on the 8a].** The app reads the bound back camera's `LENS_INFO_AVAILABLE_FOCAL_LENGTHS` (first entry) and `SENSOR_INFO_PHYSICAL_SIZE` width, and logs `vision: focal N px (lens …, sensor …, frame WxH)` at the first frame after each bind. focalPx = lens / sensor width × the frame's long side assumes the 16:9 stream spans the sensor's full width (cropping only the height) and that the physical size matches the active array; check N against a car of known width at a measured distance (d = N × 1.8 / box width). Class widths are typical, not measured: a calibration knob in `Vision.kt`.
- **Object model.** Native code: tasks-vision has none of its own; it runs in tasks-core's `libmediapipe_tasks_jni.so` (12,752,472 B), already in the APK for Siren Alert. ML Kit's object-detection library and model are gone. The POM's optional `litertlm-android` (22 MB of native code, ImageEmbedder only) is left out; R8 has `-dontwarn` lines for its classes. The accelerometer and the crash rule never step down.

## Car

- **Model:** Toyota Aqua NHP10, 1NZ-FXE hybrid, 2014–2017.
- **Body:** white [UNVERIFIED: the colour code is on the door pillar plate], plate CAC 7014, steel wheels.
- **Engine:** no turbo, so it needs no cool-down idle.
- **Gear lever:** has a B position for engine braking on long descents.
- **Photos:** `assets/photos/front.jpg` and `assets/photos/side.jpg`.

## Signals

| Signal | Source today | Status | Plan |
|---|---|---|---|
| Speed, heading, altitude | GPS chip (same source as the stock launcher; see Results › 0.7.0) | available | M1, all sources from 0.7.0 |
| Headlights | ILL wire → `Settings.System carletter_night_mode` (1 on, 0 off) | available (in-car diagnostics) | 0.6.0: night cockpit and lights-on car |
| Reverse | Reverse trigger for AV IN | [UNVERIFIED] | Diagnostics |
| Steering buttons | Player's steering-wheel learning | [UNVERIFIED] whether the keys reach apps | Diagnostics |
| Car power on/off | Player sleep and wake → `SCREEN_OFF` and `SCREEN_ON` | likely | Diagnostics |
| Phone identity | Player Bluetooth, Android stack (A2DP sink + HFP client) | available | 0.7.0: phone reported in the systems check; the name is always said (0.7.12) |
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

### Results: 0.7.0 audit over adb Wi-Fi (1 Dec 2026)

Collected from the player at `<player-lan-ip>` with `logcat`, `dumpsys`, `pm` and jadx. Raw files stay on the Mac; the facts are here.

**Player basics.** `ro.product.cpu.abilist` = `armeabi-v7a,armeabi`: 32-bit userspace, so native code ships armeabi-v7a only (the arm64 emulator would hide a mismatch). Wireless debugging changes port after the player sleeps; the adb server must run outside the Claude sandbox or `adb connect` fails with "No route to host".

**Speed: where the stock launcher gets it** (`com.android.launcher3`, `model/NaviModel.java`, decompiled with jadx):
- `LocationManager` `gps` provider (network only if gps is missing), 1 s, 0 m.
- Speed ≤ 1 m/s becomes 0; `notifySpeedChanged(0)` on attach and on provider disabled. With no fix it shows **0**, not "unknown": that is why it always seems to show a speed.
- A second input, the broadcast `AUTONAVI_STANDARD_EDIT_SPEED_IMOTOR` (int extra `AUTONAVI_STANDARD_SPEED_IMOTOR`), is only sent by a navigation app; nothing on this player sends it. Aqua One does not listen for it: an exported receiver would let any app fake the speed.
- `im_vehicle_service` (`com.clw.vehicleinfos`) has CAN-bus speed codecs, but the player has no CAN box.
- Conclusion: the stock speed source is the GPS chip, the same one Aqua One reads. Aqua One 0.7.0 adds every other source this player offers: the passive provider (fixes Google Maps asks for), Play services' fused provider when it is sharp (≤ 25 m), speed derived from consecutive fixes when a fix has none, NMEA `$xxRMC` speed over ground, and A-GPS assist (`force_time_injection`, `force_psds_injection`, `force_xtra_injection`) when online. A true wheel speed needs the Bluetooth OBD adapter (M4).

**GPS health** (GNSS KPI over 5 days, read once with `dumpsys location`; never run it again on the player: it calls IGnssDebug::getDebugData, which this HAL doesn't implement, so the GNSS HAL aborts and restarts): 9,104 location reports, 15% location failures, mean time to first fix 175 s (7 reports), mean accuracy 11 m, top-4 CN0 mean **21 dB-Hz** (weak; 30+ is normal under open sky), constellations used GPS, QZSS, BeiDou. The receiver works; the antenna sees a weak sky. Check where the GPS antenna lead is routed (behind metal, or a tinted windscreen film) before blaming software. Each run writes `gps.log` (sources, first fix and how long it took, assist results), shown in System › Diagnostics.

**Speech recognition.** `com.google.android.tts` declares `GoogleTTSRecognitionService`, but its `android:enabled` is `@bool/enable_tnt_components`: false below API 31, true from 31. Its `FORCE_ENABLE_TNT` activity only enables it on devices with `android.hardware.type.automotive` (this player has none), and Android 11 refuses `pm enable` from the shell. So no recognition service exists here; 0.7.0 uses Vosk offline (`Ears.kt`).

**Audio.** `dumpsys audio`: every stream, including `STREAM_ASSISTANT` and `STREAM_MUSIC`, routes to `speaker` at index 6, none muted; `com.carletter.car` and Bluetooth take focus normally. Speech uses **`USAGE_MEDIA`** (0.7.8). Uvin heard no voice with `USAGE_ASSISTANT`: the player's log showed the voice playing as usage 16 while music (usage 1) was audible, so on this head unit only the media path reaches the external amplifier. Speech still ducks the music (transient focus, may duck) and follows the media volume.

**Bluetooth.** Android's own stack: "Uvin's iPhone 17 Pro Max" `<iphone-bt-address>` connected as A2DP sink and HFP client (`HeadsetClientService`, operator Dialog). The active media session is `com.android.bluetooth` (AVRCP controller), so Aqua One's now-playing card controls the iPhone's music. Aqua One learns the owner's phone address the first time a connected phone's name holds the driver's name, and keeps it in prefs, never in the APK.

**Player apps** (`pm list packages`, launcher activities):

| Role | Package / activity |
|---|---|
| Phone (Bluetooth phone, contacts) | `com.imotor.contacts/.ui.MainActivity` (`com.imotor.dialer` is only the in-call screen) |
| Radio | `com.imotor.fmam/.view.MainActivity` |
| Bluetooth music | `com.imotor.btmusic/.ui.MainActivity` |
| Local music | `com.imotor.music/.ui.MainActivity` |
| Wireless CarPlay / AirPlay / Android Auto | `com.imotor.phoneconnect/.Carplay`, `.Airplay`, `.AndroidAuto` |
| Stock home | `com.android.launcher3` (with `com.imotor.launcher3` quickstep) |
| Media session owner seen | `com.carletter.car` |
| Google Maps (`com.google.android.apps.maps`) | Google's own UI, which no other app can restyle. To match the cockpit: Maps › profile › Settings › Theme › Always in dark theme (one tap on the player) |
| YouTube (`com.google.android.youtube`) | Cinema, parked only. Picture-in-picture is turned off with `adb shell appops set com.google.android.youtube PICTURE_IN_PICTURE ignore` (run during the in-car session), so the video can't float over the cockpit when the car brings it back [UNVERIFIED until run] |

**Memory and start.** 0.6.1: 159 MB PSS (map). 0.7.0 with the speech model loaded: 153 to 169 MB PSS (native heap about 132 to 142 MB is the Vosk model), above the 120 MB budget, with about 700 MB still available on the player. Cold start (`am start -W`): 0.6.1 918 to 1062 ms; 0.7.0 923 to 1047 ms.

### Internet in the car (decision 2026-12-01: "both, switchable")

**Why wireless CarPlay means no internet:** the player has one Wi-Fi radio (Unisoc "Marlin3" driver, one interface `wlan0`, no p2p or second interface). Wireless CarPlay (`com.imotor.phoneconnect`) turns it into a 5 GHz hotspot for the iPhone (`dumpsys wifi`: SoftAP on 5220/5765 MHz, 1 client). It can't be a hotspot and a Wi-Fi client at once. Bluetooth tethering is out too: the stack has no PAN service (only A2DP sink, HFP client, PBAP client, AVRCP, HID, GATT), and there is no USB.

**Default: Aqua One instead of CarPlay, internet from the iPhone's hotspot.**
- Music and calls stay on Bluetooth: now playing with controls, the Phone tile (`com.imotor.contacts`).
- Navigation is Google Maps on the player, with Google's live traffic for Sri Lanka; Aqua One speaks the turns.
- The player joins the iPhone's Personal Hotspot over Wi-Fi, so Telegram, the Mini App, weather, roads and traffic are live while driving.
- Setup, once:
  1. iPhone: Settings › Personal Hotspot › Allow Others to Join on, Maximise Compatibility on.
  2. Player: Settings › Wi-Fi › join the iPhone's hotspot (saved; Android rejoins it whenever it's visible).
  3. iPhone: Shortcuts › Automation › Bluetooth › RK3326S connects › Run Immediately › Set Personal Hotspot: On. [UNVERIFIED: whether "Set Personal Hotspot" exists in Shortcuts on Uvin's iOS version]
- **CarPlay on demand:** More › CarPlay (or "open car play") opens it. The tap first explains that the player goes offline until CarPlay ends; messages wait in the outbox.

### Traffic sources (tested 1 Dec 2026)

| Source | Sri Lanka | Use in Aqua One |
|---|---|---|
| OpenStreetMap Overpass | road names good, `maxspeed` sparse | road name and limit, every 250 m or 20 s while driving, online |
| TomTom Traffic Flow | **no coverage** ("Point too far from nearest existing segment" on Galle Road; London works) | kept for covered regions; backs off 15 min on a missing segment |
| TomTom Incident Details | 0 incidents in a central Colombo box | every 5 min while driving, spoken once if ahead |
| TomTom Reverse Geocoding | works, rough (Galle Road returned "Deanston Place", no limit) | fallback for "what road is this" |
| Google Routes API (`TRAFFIC_AWARE`) | live traffic | delay and ETA every 5 min on the way to Home, a saved place or a pinned spot; key over adb (`google_key`), restricted to package `com.iamuvin.copilot` + SHA-1 `E4:56:AA:B6:FA:FA:11:88:72:0B:3E:65:D5:19:23:86:43:10:F2:AF` |

Keys live in the player's prefs only, sent with `adb shell am start -n com.iamuvin.copilot/.SystemActivity --es tomtom_key … / --es google_key …` from the Mac Keychain (`aqua-one-tomtom`, `aqua-one-google`), never in the APK, logs or git.

## Sources

- Nakamichi NAM5230 manual (CarbitLink / ZLink): https://cdn.shopify.com/s/files/1/0259/6444/5749/files/NAM5230_Series--User_Manual-EN.pdf
- ZLink tied to hardware ID: https://cartipsdaily.com/zlink-carplay-not-working
- MFi chip not found: https://www.dasaita.com/community/forum/topic/85204/vivid-android-10-and-zlink-mfi-chip-not-found-issue
- Gen 2 Prius PIDs (fuel litres, headlights, doors): https://oguchi-rd.com/Accomplishment/Automobile/07%20Toyota%20Prius/Parameter%20IDs/Toyota%20Gen%202%20Prius%20PIDs.pdf
- Dr. Prius, cheap ELM327 clones can't switch ECUs: https://apps.apple.com/app/id1321750222
- Head unit needs adapter named "OBD": https://hybridassistant.blogspot.com/2016/09

**2026-12-02 drive test (0.7.9/0.7.10).** Android's GPS gave nothing for 25 minutes of driving: no GnssStatus, no NMEA, no fix, and the framework's last GPS location was null for the whole 6-day uptime. The chip (Unisoc marlin3lite) powers on and loads its firmware on every start (`WCN BASE: GNSS download finished and ok`), then reports nothing. Earlier runs did see satellites (21 dB-Hz, 0 used), so the antenna lead is the first suspect. The iMotor vehicle service answers (ACC on) but vehicle speed (1001) and head-unit speed (1000) read 0 while driving: no CAN speed box feeds it. The only live source was Google Play's fused location (Wi-Fi), one fix about every 10 s; Aqua One shows it as "KM/H · ESTIMATE", holds it 12 s and never chimes on it. Exact speed needs the GPS antenna fixed or a Bluetooth OBD-II adapter (already supported).

**Speed sources, ranked (research 2026-12-02, sources in the session's research notes).** Every GPS reads true speed; the Aqua's dashboard reads high by design (UN R39 allows 0 to +10% +4 km/h), so a GPS number a few km/h under the needle is correct.
1. Bluetooth OBD-II (PID 010D): the car's own speed, every drive, no phone. Classic SPP adapters work with CarSpeed.kt today; BLE-only adapters (Vgate iCar Pro BLE, OBDLink CX) need GATT code. Unplug a cheap clone when parked (no sleep mode).
2. Built-in GPS revived: full power-off reboot, then a GPS test app under open sky; then the antenna lead or a new active antenna (LKR ~2,000).
3. The iPhone's GPS: Telegram live location to the bot (0.7.11, provider "iphone", speed over 8-30 s of points, about 5 s lag, long-polls only while points flow); GPS2IP (iPhone app streaming NMEA over the hotspot at 1 Hz) is the faster next step.
4. Wi-Fi fused: estimate only, labelled ESTIMATE, never alerts.
Ruled out: a CAN decoder box (an active bus node; reported ABS faults on a Prius), the SPD wire (no input on this unit), GPS config files (root), Wi-Fi OBD (breaks the hotspot), a Mini App (phone screen on while driving).

**Reboot test, 2026-12-02 11:22 (parked at home, beside the house).** Before: 6.6 days of uptime (ACC off only sleeps the player), and no GnssStatus at all. After `adb reboot`, the chip came up at 11:22:35, and at 11:27:21 Android reported its first satellite in view: 1 satellite, 24 dB-Hz. Over the next 5 minutes it stayed at 1 satellite, 13–21 dB-Hz, with 0 used and no fix. Two faults, then. (1) The GNSS driver can wedge across sleeps, and a full restart clears it. (2) The signal is far too weak: a working antenna under open sky sees 8–12 satellites at 30–45 dB-Hz. The next test is the same check under open sky, away from the house. If it is still at most 2 satellites under 25 dB-Hz, the antenna or its lead is at fault.
