# Aqua One Link: the Pixel 8a hub

The Pixel rides in the car as its internet, GPS and sensor hub. The **Link app** (`link/`, package `com.iamuvin.copilot.link`) runs on the Pixel. The **player** (Aqua One, `app/`) is its only client. Brief: `docs/MASTER-PROMPT.md` › 0.8.x and 0.9.

## Network

- The Pixel's hotspot is the car's Wi-Fi. The player joins it and connects to the **Wi-Fi gateway address** (the Pixel), TCP port **7014**.
- Prefer Instant Hotspot (cross-device services, same Google account). Otherwise keep the Pixel hotspot always on, with "Turn off hotspot automatically" off.
- "Car on" means the player's socket is connected. It never depends on charging. The Pixel sends fixes only while a player is connected.
- **Link app HTTPS (`link/app/src/main/res/xml/network_security_config.xml`):** no cleartext, system CAs only. `api.telegram.org` (and its subdomains) is pinned to the car's two Telegram root keys with the same 2027-12-20 expiry. Gemini (`generativelanguage.googleapis.com`), Routes (`routes.googleapis.com`), the Share redirect hosts and the Maps SDK use system CAs, no pins. The car link on 7014 is a raw socket, which this policy doesn't cover; it has its own handshake and sealing.

## Protocol (v3)

UTF-8, newline-delimited JSON: one object per line, at most 4 KB, field `t` = type (sealed after the handshake, below). Unknown types are ignored. Times are Unix milliseconds.

**Pairing (QR, Uvin's security pass 2026-12-20).** No short code: one recorded handshake would let anyone brute-force it offline.
- **The car:** System › Pixel makes 32 random bytes, the link secret, and shows them as a QR code of the deep link `aquaone-link://pair?k=<base64url, no padding>`, with the car code in the same dialog. The dialog is `FLAG_SECURE`: no screenshot, recording or recents snapshot.
- **Car code:** the first 6 hex digits of SHA-256(secret), upper case. Both screens show it, so a link planted by a web page or another app shows a different code.
- **The Pixel:** its camera opens the link in the Link app, which shows the car code, says pairing replaces the current car, and stores the secret only when Uvin taps Pair.
- **Re-pairing:** a new QR replaces the secret on both sides and closes any live connection.
- **Storage:** the Pixel keeps the secret wrapped with an Android Keystore AES-256-GCM key, StrongBox-backed (TEE if StrongBox is missing; the log says which). The car wraps it too, with an Android Keystore AES-256-GCM key (TEE), in its private prefs (`Vault.kt`); a plain value from an older version is wrapped at start and deleted. The secret is never logged.

**Handshake (v3), on every connection.** Plain JSON lines, each at most 4 KB (longer drops the connection), the whole handshake within 5 s in total (not per read). A line with more than 32 `[` or `{` is refused unparsed: `org.json` recurses, and deep nesting could overflow the stack. So the car never sends brackets inside a string: in every sealed line it sends, `[` `{` inside JSON strings become `(` and `]` `}` become `)` (`PixelLink.unbracket`, in `send`), so free text such as a road name, a destination or a reply line can't get a line dropped.
- `nCar` and `nPixel` are 16 fresh random bytes, sent as 32 lowercase hex characters.
- A proof is `HMAC-SHA256(key = the 32 secret bytes, msg = "role:" + nCarHex + ":" + nPixelHex)` as lowercase hex.

```
P→X {"t":"hello","v":3,"n":"<nCar>"}
X→P {"t":"chal","n":"<nPixel>","mac":"<HMAC(secret, "pixel:nCar:nPixel")>"}     or {"t":"bad"} and close (no secret stored)
P→X {"t":"auth","mac":"<HMAC(secret, "player:nCar:nPixel")>"}   (only if the Pixel's mac is right; else the car closes)
X→P {"t":"ok","v":3,"device":"Pixel 8a"}                        or {"t":"bad"} and close
```

**Session.**
- **Key:** `K = HMAC-SHA256(secret, "aqua-link-v3" ‖ nCar ‖ nPixel)`: the label as UTF-8, then both nonces as raw bytes. One key serves both directions.
- **A sealed line:** `base64(iv ‖ AES-256-GCM(K, iv, json, aad))`, standard base64 with padding and no line breaks.
  - `iv` is 12 fresh random bytes.
  - `aad` is 1 direction byte (`0x01` Pixel → car, `0x02` car → Pixel) followed by an 8-byte big-endian counter.
- **Counters:** each side counts its own sends from 1. The counter isn't in the line: the receiver uses the counter it expects next. So a dropped, replayed, reordered or reflected line fails the tag, and the connection closes.

**Pixel server.**
- It binds to the hotspot interface's IPv4 address only, never `0.0.0.0`: the first up, non-loopback, non-point-to-point interface with a site-local IPv4 that belongs to none of the phone's own networks (Wi-Fi, cellular, VPN). No such interface, no server. Android 16 and later list the tethered hotspot itself as a network with `NET_CAPABILITY_LOCAL_NETWORK` (the 8a on Android 17: `wlan1`), so local networks don't count as the phone's own (0.9.1; before it the server never started on the 8a).
- With no hotspot it doesn't poll: it looks again only on the tethering broadcast (`android.net.conn.TETHER_STATE_CHANGED`, [UNVERIFIED on the 8a]), at screen on, or when the app opens. Parked with no hotspot, the app wakes nothing.
- It takes one connection at a time.
- After 3 failed handshakes it refuses everything for 60 s, timed on `elapsedRealtime` so a clock change can't stretch it.
- Known limit: anyone who has the hotspot password can keep tripping the lockout. The hotspot's WPA password is the barrier.

**Test vectors.** Secret = 32 bytes of `0xa5`, `nCar` = 16 bytes of `0x00`, `nPixel` = 16 bytes of `0x11`.

| | |
|---|---|
| deep link | `aquaone-link://pair?k=paWlpaWlpaWlpaWlpaWlpaWlpaWlpaWlpaWlpaWlpaU` |
| pixel mac | `6af054763ffb47d079392191bfe4587cd4697ef1e83ae4cab3de8de075cb9d72` |
| player mac | `a88df52bf0a48410ae66fb2ee1a40af176c549076dd4841305a8a32cfc810eaa` |
| K | `0de620b96fc2330224486297726bd57370f750c59babe5383b1402191dc25af7` |
| car code | `FC8B64` |
| sealed Pixel → car, counter 1, iv = 12 × `0x22`, `{"t":"ping"}` | `IiIiIiIiIiIiIiIiIQ9ZtiuHYyv5CxnmiDKr4I29sosdzHre5TD7xA==` |
| sealed car → Pixel, counter 1, same iv | `IiIiIiIiIiIiIiIiIQ9ZtiuHYyv5Cxnmh6s2sOcBX2dDTOA1Oz+qOQ==` |

**What's left.** The secret has 256 bits and never crosses the network, so the proofs leak nothing useful. Someone who photographs the QR during pairing has the secret, so show it only in the car, and re-pair if it's ever exposed. A `token` from the Pixel is accepted only while the car has no bot token.

**Pixel → player**

| `t` | Fields | When |
|---|---|---|
| `fix` | `lat`, `lon`, `acc` (m), `spd` (m/s or null), `brg` (deg or null), `alt` (m or null), `ts` | 1 Hz from the Pixel's GNSS/fused location, only while connected |
| `bat` | `pct` (0–100), `chg` (bool) | on connect, on change, at most once a minute |
| `imu` | `ev`: `brake` \| `bump` \| `corner` \| `jolt` (1.1.2), `g` (peak, in g) | brake: longitudinal ≤ −0.36 g; bump: vertical jolt ≥ 0.5 g; jolt: vertical 0.25 to 0.5 g (the car only logs it, `jolt_log`); corner: lateral ≥ 0.4 g; each kind at most every 3 s |
| `place` | `name` | the Geocoder's locality, else sub-locality, else thoroughfare; when it changes, looked up at most once a minute |
| `baro` | `alt` (m) | every 5 s when the Pixel has a barometer (`SensorManager.getAltitude`, standard pressure) |
| `heard` | `text` (string or null) | the answer to `listen` |
| `answer` | `id`, `text` (string or null), `err` (null, `"429"`, `"offline"`, `"error"`) | the answer to `ask` |
| `next` | `place`, `lat`, `lon`, `at` | the next calendar event with a location starting within 3 h (`READ_CALENDAR`), geocoded on the Pixel; the place and start only, never the title or attendees; on connect and when it changes |
| `token` | `bot` | once after the first `ok`, if Uvin entered a bot token on the Pixel and it hasn't been sent yet |
| `act` | `a`, `q` (string, may be empty) | a control on the Pixel: `a` is one of the Mini App actions `go`, `home`, `say`, `spin`, `status`, `brief`, `fuel`, `done`, `lim`, `sp` (below), and from 1.0 `talk`, `mute`, `yt`, `welcome`, from 1.0.4 `end` and `dp`; at most one a second |
| `pong` | | the reply to `ping` |
| `alert` | `k`: `fatigue` \| `distract` \| `siren` \| `fcw` \| `sign` \| `hot` (1.0.0 final); `v` (int, optional): the fatigue level (1 or 2) for `fatigue`, the limit in km/h for `sign` | a Pixel AI warning (0.10). The car only speaks, sounds or colours a tile; it never acts on one. The same `k` at least 10 s apart: the Pixel doesn't send it sooner, and the car drops a repeat inside 10 s |
| `stop` | `score` (0–100) | Smooth Landing (0.9): one per stop, after the Pixel's speed falls from 15 km/h or more to under 2 |
| `crash` | `g` (peak, in g), `kmh` (speed before the impact), `ms` (time left, 60000) | Crash Call (0.9): the Pixel's crash rule fired and its 60 s countdown started; the car counts to the same end (`ms` after it arrived), not a count of its own that drifts |
| `crash_cancel` | | the countdown was cancelled on the Pixel |

**Player → Pixel**

| `t` | Fields | Meaning |
|---|---|---|
| `listen` | | Listen once with the Pixel's on-device `SpeechRecognizer`, then reply `heard` |
| `ask` | `id`, `q`, `ctx`, `ids`, `lang` | A question for Captain Aqua (Gemini), then reply `answer`. 1.0: `ids` is the car's intent ids as one comma list (`Intents.ids()` without `reply`, `welcome`, `yes` and `save_home`, which Gemini may never pick), and `ctx` ends by asking Gemini to reply only with a JSON object with the keys `intent` (one of the ids, or null), `arg` (text or null) and `say` (the spoken reply); the Pixel's system prompt lists `ids` (`Gemini.system`). The car runs a known `intent` through its intent table's dispatch (same moving rules, never `yes`, `save_home`, `reply` or `welcome`), else speaks `say`, else the raw text when it holds no JSON. `lang` is `si` or `en` (Captain language, 0.11) |
| `ping` | | Every 10 s. A side that hears nothing for 30 s closes the socket. |
| `snap` | `snap`: the Mini App snapshot object (`snapJson()`, never with a group nonce). It includes `vo` (bool: the offline voice model is loaded) and `ob` (`"none"`: no OBD adapter fitted; the Pixel shows "Not fitted"); the Mini App does not render these two yet (`tools/qa/snapshot_keys.py`, PENDING) | on connect, every 5 s while driving, every 60 s parked, and at once when `s`, `sl`, `d`, `tf` or the places change, and after each `act` |
| `places` | `p`: `[{"n","la","lo"}]`, Home first as `"home"`, then the saved places by name, at most 18; in `n`, `[` `{` become `(` and `]` `}` become `)`, then the name is cut to 40 characters (code points) | on connect and when a place or Home changes |
| `acted` | `a`, `ok` (bool), `why` (string or null) | the answer to every `act`: `why` is `"moving"` when refused for movement, `"busy"` when a second act came within 1 s (1.0), else the car's reply line (at most 200 characters) |
| `bye` | | the screen goes off (ACC off): the player pauses its link until the screen comes back |
| `tg` | `chat` (int) | the owner's Telegram chat id, at every link up and whenever it changes; `0` when the car has no Telegram link (unlinked, wiped), and the Pixel then forgets it. The Pixel keeps it for Crash Call and Leave-by, and forgets it when it is paired to another car |
| `crash_cancel` | | the countdown was cancelled on the car (tap or "cancel") |
| `look` | `id` | "What does that sign say" (0.10): the Pixel sends its latest rear-camera frame to Gemini once and replies `answer` with the same `id` |

**Car sync (0.8.3).**
- **Allowlist:** the car accepts only `go`, `home`, `say`, `spin`, `status`, `brief`, `fuel`, `done`, `lim` and `sp` from the Pixel, and since 1.0 `talk`, `mute`, `yt` and `welcome`, since 1.0.4 `end` and `dp` (from the Pixel only: the Mini App and Telegram get "isn't supported" for these, so a typed "yes" can't confirm a message reply). Any other `a`, or none, gets `ok: false` and changes nothing (`MainActivity.fromApp`, its `else`).
- **`act` runs the Mini App's handler** (the one behind `web_app_data`), with the same `q` rules: at most 200 characters, control and invisible format characters stripped. The session is mutually authenticated, so there is no Telegram Confirm, not even for `sp`.
- **Moving:** at 5 km/h or more, by the cockpit's current speed when the `act` arrives (the car's own speed while fresh, otherwise the freshest GPS: the Pixel, the player or an iPhone; 0 until the first reading after a wake), the car refuses the parked set (1.0, below: `Acts.allowed`) with `ok: false, why: "moving"` and changes nothing, before the action is run. Until 0.9 every act was refused while moving. The Pixel greys its parked controls whenever `snap.s` is `"driving"` or there is no link; the car's check is the one that counts.
- **Nothing reaches the car's bus.** No `act` touches OBD or CAN. Both are read-only listeners in `CarSpeed.kt`: the CAN box's speed signal through the player's vehicle service, and OBD-II PID 0D (speed) from a paired ELM327 adapter, whose only other commands set up the adapter itself. No adapter is fitted today, so `ob` is `"none"`.
- **Speed alert:** the Pixel's up and down step through 50, 70, 120 and 150 from `snap.sl` and send `lim`.
- **Places are sealed and in-car only.** The Mini App still gets names only (`pl`).
- **Place names are sanitised** before sending: `[` `{` become `(`, `]` `}` become `)`, then the name is cut to 40 characters (code points, never half a character). The 32-bracket limit counts brackets inside strings too, so after this a `places` body holds only its own: one `{` per place plus two. Every other car → Pixel line (`snap`, `acted`, `ask`) gets the same mapping in `PixelLink.send`, so a `snap` holds only its own 5 brackets whatever `d`, `rd`, `nav`, `pl` or the other strings contain.
- **Size:** a sealed line stays under 4 KB and its body under 32 `[` or `{`. With 40-character names in a 3-byte UTF-8 script such as Sinhala, 20 places would not fit, so `places` stops at **18** (3,905 B sealed; a 19th goes to 4,121 B). A unit test (`LogicTest.carSyncSize`) checks 18 such places, 18 places with names made of brackets (20 `[`/`{` in the body), that a 19th place overflows, and a full snapshot with `vo` and `ob` (2,981 B sealed, 5 brackets); `LogicTest.snapBrackets` checks a snapshot whose strings are all brackets still holds 5 after the mapping and fits. Names saved on the car are at most 24 characters today, so the cap has room; a 40-character name in a 4-byte script would not fit even at 18.
- **Never logged:** `snap` and `places` carry coordinates, the name and the plate.

**Car on and off.**
- **The player** sends `bye` when its screen goes off, then pauses its link. At screen-on it drops the old socket at once (dead after the sleep) and reconnects with a 0.5, 1, 2, 4 s backoff, capped at 4 s while the screen is on.
- **The Pixel** counts the car as off only when the socket has been gone for 60 s, not on one blip. A reconnect within 10 min continues the same flight. It starts GNSS on the player's `hello`, before the handshake finishes, so the first `fix` is ready sooner. At car off, location, GNSS, sensors and its wake lock stop. Sensor rates while linked: linear acceleration 50 Hz, gravity about 15 Hz, pressure 1 Hz (`baro` still every 5 s).
- **Live Update (Pixel only):** in flight (linked or inside the 60 s, and `s` is `driving` or there's no `pt`), the Link notification is promoted to a Live Update: a plane-icon chip in the status bar, titled "Flight to `d`" or "In flight", with the traffic words from `tf`. Parked, it's a plain notification. It posts only when what it shows changes, never shows `n` or `p`, and isn't promoted again in a flight the user swiped it away. With the car's `eta` (1.0) the chip reads "N min" and the text "`d` · N min": whole minutes rounded up, recomputed at each snap, so it reposts at most once a minute. Text, not a chronometer: a seconds countdown would tick (rule 5), and the chip is meant for about 7 characters, so `d` stays in the title and text.

## 0.9 features

**Smooth Landing (Pixel).** Forward acceleration (`Imu` forward axis) is averaged into 100 ms steps; jerk is the change between steps ÷ 0.1 s. A stop is the Pixel's fix speed falling from 15 km/h or more to under 2. Score = 100 − 8 × the peak |jerk| (m/s³) in the 3 s before the stop, clamped to 0–100, rounded. `Landing.JERK_K = 8` is the knob to tune on a smooth road. The car averages a trip's scores into the trip report.

**Black Box and Crash Call (Pixel).**
- A 60 s ring at 10 Hz of `ts`, speed (km/h), `lat`, `lon` and |linear acceleration| (g). It runs while sensors run (car on).
- Crash = a peak |linear acceleration| of 4 g or more while the speed before it was 15 km/h or more, then 3 km/h or less within 5 s, then still (3 km/h or less) for 10 s. The speed before is the highest fix speed in the 3 s up to the impact; the peak is the highest |a| in the 1 s from it. A pothole slam that doesn't end in a stop within 5 s resets it, and so does moving off before the 10 s are up. Speed alone decides "still": a phone knocked loose or picked up after a real crash would otherwise keep restarting the 10 s.
- Then a 60 s countdown on the Pixel: a high-importance notification with **Cancel** and **Call 1990** (`ACTION_DIAL tel:1990`: it opens the dialer, never places the call). The Pixel sends `crash` to the car if linked, and holds its own wake lock for the countdown and the send, so neither depends on the link or the car.
- Cancel by tap or by voice on either side; each side sends `crash_cancel` to the other. A car cancel that can't be sent (no link) keeps the car's screen up, says "Cancel it on the Pixel's screen", and goes at the next link up if the countdown is still running.
- **Voice on the Pixel:** the on-device recogniser, the word "cancel" on its own only. While linked it starts 15 s after the countdown, after the car's line (which contains "cancel"); the car's own recogniser starts only once that line has ended. From 1.0 the countdown holds the Pixel's microphone from its start to its end (one owner, § 1.0 › Pixel side): a Talk or a car `listen` running then stops (the car gets `heard` null), and a car `listen` during the countdown gets `heard` null at once. Before 1.0 a car listen took the microphone first.
- **Late cancel:** at 0 the Pixel's notification becomes "Sending the crash message" with no Cancel, and the car's Cancel becomes Close. A cancel that still reaches the Pixel stops the retries; if the message already went in the last 10 min, a second one says "Crash call cancelled: the driver says they're all right."
- **Moving:** while the car moves the cockpit never shows the countdown full screen (CLAUDE.md rule 5) and doesn't listen; it shows again once stopped. Close disappears once the car moves.
- **Black box:** the ring is copied when the rule fires, so the saved file holds the impact and the 60 s before it, not the parked minute after the countdown.
- No cancel: the Pixel sends a Telegram message to the owner chat (`tg`) with its own bot token over its own SIM, for example `Possible crash 08:14 at https://maps.google.com/?q=6.90120,79.86040. 46 km/h before, peak 5.2 g`, retrying every 20 s for 10 min, and saves the ring as `filesDir/blackbox/<ts>.csv` (the newest 10 kept). It never calls anyone.
- **The cockpit:** a full-screen countdown (the number, a Cancel button at least 64 dp, "Call 1990 from the Pixel"). It speaks one line and listens for "cancel" with the offline recogniser. It isn't animated: the car has stopped.

**Telegram on the Pixel.** Crash Call (and Leave-by in 0.11) use `sendMessage` to the chat from `tg`, with the bot token from `SetupActivity`. Without a token or chat the Pixel shows the failure in its notification. 3 s connect and 10 s read timeouts.

## 0.10: Full Power (Pixel AI)

Built 2026-12-22 in Link step 2 (`Ai.kt`, `CameraCheckActivity.kt`). Built and unit-tested only; nothing below has run on the Pixel yet.

**When it runs.**
- Full Power runs when all three hold: on a charger (`EXTRA_PLUGGED`, not "charging": the 80% charge limit stops charging but not Full Power), thermal status below SEVERE (`Thermal.fullPower`), and the car linked (sensors on, from the sealed connect to car off). The last condition means a Pixel on a bedside charger runs no camera or microphone.
- **Foreground types.** Android adds the camera and microphone service types only from a visible app. When MainActivity is open and the charger and heat conditions hold, it restarts LinkService with `location|microphone|camera`. It checks again every 10 s while open, so plugging in or unplugging with the app open adds or drops the camera type.
  - `onStartCommand` skips `startForeground` only when the types are exactly the same (it used to skip on a subset, which kept a camera type the app no longer wanted).
  - Otherwise Settings › Full Power reads "Open Aqua One Link to start Full Power".
- **Heat** (`addThermalStatusListener`, each change logged as `thermal N`; 1.0.0 final): MODERATE stops the live camera view (`Thermal.video`, read as `Ai.video`) and slows Vision's detection from 15 to 10 Hz (`Thermal.visionGapMs`); SEVERE turns off Vision and every other camera and sound AI (`Thermal.vision`, `Thermal.cameraAndSound`) and sends `alert {k: hot}` once per SEVERE spell (`Hot`). Below SEVERE it comes back by itself while the service still has the camera type; MainActivity drops that type when it sees SEVERE (`fullWanted`), and only an app open adds it again, so a Pixel that cooled with the app in the background resumes Vision at the next app open. Crash detection never steps down.
- **Cameras.** `CameraManager.concurrentCameraIds` is read once. With a front+back pair, both run at once through CameraX's concurrent bind; otherwise `Cameras.plan` picks one, re-planned every minute. A failed concurrent bind falls back to one at a time. CameraX binds to a `LifecycleRegistry` owner in `Ai` (RESUMED while a camera runs). Every change of cameras starts with `unbindAll()`, never `unbind(useCase)`: CameraX 1.7.0 throws `UnsupportedOperationException` on that in concurrent mode and stays concurrent until `unbindAll` (it crashed at the end of every drive with a pair). Each analysis asks for the camera's lowest `CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES` entry whose top is at least 15 fps (back, objs) or 5 fps (front) through `Camera2Interop`, logged `cameras: facing N fps [lo, hi]` [UNVERIFIED on the 8a].
- **Below the rules' speed floors no model runs** (heat): the cameras stay bound, but a front frame under 20 km/h (`Fatigue.MIN_KMH`) is closed unread, and a siren window under 10 km/h (`SirenGate.minKmh`) is read but not classified. Back object detection (objs, 1.0.0 final), text recognition for signs and `look` run at any speed; the collision rule reads only at 30 km/h or more (`Ttc.MIN_KMH`).
- **Switches** (Settings › Full Power, prefs): Guardian Eye (default on), Siren Alert (default on), Pixel Vision (default off, and off until the Camera check is ticked). A switch takes effect at once: LinkService hears the prefs change.
- **Camera check** (Settings, parked only): `CameraCheckActivity`, a `PreviewView` of the back camera with a "Road visible" tick (prefs `road_ok`). It closes once `snap.s` is `driving`. While it is open, Full Power leaves the cameras alone.

**Guardian Eye (front).**
- `ImageAnalysis` 640×480, keep only the latest frame, about 5 fps (frames inside 200 ms are closed unread).
- ML Kit face detection, fast mode with classification. The largest face is the driver.
- Below 20 km/h the frame is closed before ML Kit and `Fatigue.reset()` runs, so the yaw baseline now builds only from frames at 20 km/h or more.
- `Fatigue.feed` gives `fatigue2` → `alert {k: fatigue, v: 2}`, `fatigue1` → `v: 1`, and `distract` → `alert {k: distract}`.
- Each frame is closed when ML Kit is done with it. No frame is stored or sent.

**Siren Alert (microphone).**
- MediaPipe `AudioClassifier` in `AUDIO_STREAM` mode, with the bundled YAMNet (`assets/yamnet.tflite`, stored uncompressed).
- Categories allowlist, spelled as in the model's own label list: Siren, Civil defense siren, Police car (siren), Ambulance (siren), Fire engine, fire truck (siren), Emergency vehicle.
- One 0.975 s window a second. The top score goes to `SirenGate.feed(score, kmh, now, paused = the mic is TALK or CRASH)` → `alert {k: siren}`.
- It takes the microphone as `Mic.SIREN`. Talk, the car's `listen` or a crash countdown preempt it, and the recorder stops before the recogniser starts. When they release the mic, it starts again if Full Power still wants it. Nothing is recorded.

**Pixel Vision (back camera).** Only with the switch on and the Camera check ticked.
- `ImageAnalysis` 1280×720 (a sign needs the pixels), RGBA turned upright by CameraX (`setOutputImageRotationEnabled`), paced to 15 Hz (10 Hz from MODERATE) by `Pace` whatever the camera's rate.
- **Objects** (1.0.0 final): MediaPipe `ObjectDetector`, EfficientDet-Lite0 int8, tracked by `Tracker` and sent as `objs` (§ 1.0.0 final › Objects).
- **Collision warning.** The tracked box of the centre third with the greatest height (traffic lights left out): its height and centre x, as fractions of the upright frame, go to `Ttc.feed`. A different track id or no box calls `Ttc.lost`. A warning sends `alert {k: fcw}` and a 300 ms beep on the Pixel's alarm stream.
- **Speed signs.** Text recognition once a second. Whole-number words, each once per frame, go to `Signs.feed` → `alert {k: sign, v}`.
- **`look {id}`.**
  - The next back frame (within 2 s) becomes an upright JPEG (quality 80) in memory, for one Gemini call: inline image plus "What does the road sign say? One short sentence." Then `answer {id, text, err}`.
  - No back camera running, no frame within 2 s, a newer `look`, 429 or a timeout: `text` null with `err` set. The car says "Can't see right now."
  - The frame goes to the Gemini free tier, which may keep it. It shows the road ahead, never the cabin.

**Alerts.** The same `k` at most every 10 s on the Pixel too (`AlertGate`, per `k`). A `fatigue` v2 within 10 s of a v1 therefore waits, as the rule says. Only `k` and `v` leave the Pixel; the log has `alert k`, never more.

**Speed.** The AI rules read the last fix speed (unknown after 3 s). The debug build only (`src/debug`, package `com.iamuvin.copilot.link.debug`, installs beside the release) has a speed override for a desk test: `adb shell am broadcast -n com.iamuvin.copilot.link.debug/com.iamuvin.copilot.link.SpeedOverrideReceiver --ef kmh 40`; `--ef kmh -1` ends it. Only DUMP holders may send it. With an override set, Full Power runs without a linked car (bench mode: a `.debug` install has no pairing and can't link at a desk). Order: plug in, send the broadcast, then open the debug app, whose `onResume` adds the camera type. Alerts then show only in `adb logcat -s AquaLink` (`alert fatigue`). Afterwards uninstall or force-stop the debug build: its own LinkService also tries port 7014, and an unpaired app holding it would make the car's handshakes fail. The release APK has neither the receiver nor the override: the release dex has no `SpeedOverride` string. The debug build's Map tab stays blank, because the Maps key is restricted to the release package. `tools/qa/pixel_setup.sh` targets the release package.

## 0.11: Leave-by (Pixel)

Built 2026-12-22 in Link step 3 (`LeaveByReceiver.kt`). Built and unit-tested only; nothing below has run on the Pixel yet.

- **Runs with the car off.** Its own alarm (`AlarmManager.setAndAllowWhileIdle`, inexact, `RTC_WAKEUP`), not the link's `calendarTick`. LinkService arms it at start (boot, every app open), so a reboot doesn't lose it; Settings › Leave-by turns it on or off (prefs `leave_by`, on by default; it also needs the Calendar permission).
- **When.** Each run re-arms first (`LeaveBy.wake`): every 15 min while no check is near; over 6 min from a check minute, half the way there; within 6 min, the minute itself. An inexact alarm fires up to 3/4 of its delay late, so it still lands in the 5 min window `LeaveBy.due` allows.
- **What.** Calendar instances starting in the next 3 h with a typed location (all-day events left out). For each whose 60 or 20 min check is due: one location (`LocationManager.getCurrentLocation`, fused, at most 20 s; else the last known fix if under 10 min old), Routes `computeRoutes` TRAFFIC_AWARE from there to the event's address (field mask `routes.duration`, 3 s connect, 10 s read), then `LeaveBy.leaveBy` (start − drive − 5 min) and `LeaveBy.line`: "Leave by 08:15 for Dentist at 09:00 (40 min)". It goes to the owner's Telegram (`Tg.send`, the chat from `tg`) and a notification (one per event, the 20 min line replacing the 60 min one).
- **Done checks** per instance (`event id@begin`) in prefs (`leave_done`), dropped once the event starts. A check is marked before the network: one attempt each. No location, no key, offline or a refused route: nothing is sent for that check; the 20 min one is the second chance.
- **Key.** The Vault's `maps_key` (the adb extra, `tools/qa/pixel_setup.sh`), with `X-Android-Package` and `X-Android-Cert` (the signing SHA-1); never the manifest's SDK-only key. The `.debug` package doesn't match the key's restriction, so Leave-by gets 403 there.
- **Privacy.** The event title goes only to the owner's Telegram and the notification; the typed location goes to Google Routes as the destination, with the Pixel's position as the origin. The log has `leaveby: check N sent, telegram=…` or the reason, never the title, the address or a coordinate.

## 1.0: the Pixel as a remote, messages, AI alerts

**Acts in two sets (both sides, `Acts.allowed` on the car, `DriveActs.enabled` on the Pixel).** At most one `act` a second.

| Set | Acts |
|---|---|
| One tap, any speed | `home`; `go` with a saved place name (any case) or `@lat,lng Name`; `status`; `brief`; `lim`; `talk`; `mute`; `end` |
| Parked only (typing, moving pictures or a delete) | `say`, `sp`, `fuel`, `done`, `spin`, `yt`, `welcome`, `dp`; `go` with free text |

At 5 km/h or more the car refuses only the parked set, `acted {ok:false, why:"moving"}`. The 0.8.3 allowlist grows by `talk`, `mute`, `yt`, `welcome`.
- `talk` {q}: words said on the Pixel's on-device recogniser. The car treats them as said in the car (the intent table, with the in-car moving rules: "show me the car" while moving is refused), else asks Gemini. Every reply the car speaks for a `talk` also goes back as `said`, sent before the car's mute and no-repeat rules, so the Pixel's screen gets it even when the voice stays quiet. `acted` says "Heard.".
- `look` {id} (car → Pixel, 0.10) shares `answer` with `ask`: the car keeps one pending id; a `look` answer is spoken as it comes, a null text is "Can't see right now."
- `mute` {q: "on" | "off" | ""}: Captain stops non-safety speech (speed, crash, fatigue, siren and collision always speak; so does the answer to something the driver asked). `""` toggles. The snap carries `mu`.
- `yt` {q}: a YouTube video id, exactly `[A-Za-z0-9_-]{11}`; parked only; the car opens it in the YouTube app (`vnd.youtube:ID`, else `https://www.youtube.com/watch?v=ID`), never a raw URL, and arms the Cinema moving guard (SPEC › Cinema). `acted` says "Playing in the car." or "YouTube didn't open on the car.".
- `end` (1.0.4, no `q`, the Pixel only): End trip. The car clears the destination and any waiting route card (the car's End trip buttons, the full-screen map's Clear and "end trip" / "cancel navigation" run the same path) and ends Google Maps' navigation through its notification's Exit action (title "Exit" or "Exit navigation", any case; none: Maps is left alone). `acted` says "Trip ended.". The Pixel shows End trip on the Map tab's sheet and the Drive tab while the snap has `d`.
- `dp` {q: a saved place's name} (1.0.4, the Pixel only, parked): Remove a saved place. The name goes through `placeName` as `sp`'s does; `acted` says "Removed Gym.", or why not: Home can't be removed this way ("Save a new Home to move it."), an unknown name "isn't a saved place on the car", a blank one asks for a name (`MainActivity.keepWhy`). The car then sends `places` again. The Pixel's Remove is on the Map tab's marker sheet, next to Go, for every saved place but Home, after "Remove Gym?". On the car, a long-press on a destination chip or a Navigate row asks the same, parked only.
- `welcome` {q}: a guest's name (letters and spaces, at most 30), parked only (it was typed). On the Pixel the field has `IME_FLAG_NO_PERSONALIZED_LEARNING` (the keyboard doesn't learn guest names); the name is sent once and the field cleared, never stored.

**New Pixel → car**

| `t` | Fields | When |
|---|---|---|
| `msg` | `id` (12 hex), `from` (≤ 40, emoji removed), `app` (WhatsApp, Messages, Telegram) | a new message notification while linked; no text |
| `msg_text` | `id`, `text` (≤ 300) | the answer to `msg_read`; not sent for an unknown or expired id (a JSON null would read as "null"), so the car's 8 s timeout speaks |
| `msg_sent` | `id`, `ok` | the answer to `msg_reply` |
| `diag` | `line` (≤ 200) | after the `ok` of each link, every queued Link app line, oldest first (at most 10 kept): a crash, native crash, ANR or low-memory kill from `ActivityManager.getHistoricalProcessExitReasons` newer than the last seen one, as `Link <reason> <yyyy-MM-dd HH:mm:ss> imp <importance>[ pss N MB][ rss N MB][ · <exception class> at <class.method:line>]`. Class names, frames and numbers only: never an exception message, the exit description or user data. For the car to post to HQ › System: the car (C2) posts each as one line "Pixel: <line>" (System › Features › `pixel_diag`), never spoken or logged. The Pixel also sends the new lines once to the owner's chat at service start, when a bot token and chat are stored |
| `alert` | `k`, `v?` | Pixel AI warning (see the 0.9 row above). Car side: fatigue 2 and `fcw` chime first; fatigue 1 adds the nearest saved place; `hot` says "The Pixel is hot, vision paused"; `sign` `v` becomes the car's limit while OpenStreetMap has none for the road, until the OSM way changes (SPEC › Pixel alerts) |

**New car → Pixel**

| `t` | Fields | When |
|---|---|---|
| `said` | `text` (≤ 400) | what Captain said in reply to a `talk`, for the Pixel's screen |
| `msg_read` | `id` | "read it", or a tap on the message chip |
| `msg_reply` | `id`, `text` (≤ 200) | only after the driver said "yes" to "Send '…' to X?"; the Pixel answers through the notification's RemoteInput |

**Snap keys (1.0):** `eta` (unix s: now + the route's seconds left) and `dm` (metres left: the route's length scaled by the time left) while the flight has a fresh Google route (under 10 min old moving, 15 parked); `dla`/`dlo` (the destination, 5 decimals) while a flight has coordinates; `mu` (bool, Captain muted). All PENDING in `snapshot_keys.py` until the Mini App renders them.

**Pixel side (Link 1.0).**
- **One `act` a second:** `LinkService.act` drops a second act inside 1 s (a dropped one doesn't move the window); the car gates too.
- **Drive tab** (was Home). 88 dp buttons: Talk to Captain; Home; Briefing (`brief`); Status; Mute Captain (`mute` `on`/`off` from `snap.mu`); the first four saved places after Home as `go` by name (the Home button is Home); the speed alert up and down (`lim`). Parked only: Search (opens the Map tab), Cinema (paste a link: its YouTube id as `yt`), Spin, Save place, Welcome a guest. Every control is enabled by `DriveActs.enabled(a, q, driving, place names)` and needs a link and a snap; nothing greys everything while driving any more. A text field that its gate disables loses focus and closes the keyboard, and the Cinema dialog closes, once `snap.s` is `driving`; with no snap yet, once the Pixel's own fix speed is 5 km/h or more (`LinkService.kmhNow`), so Search can't be typed in while moving before the first snap. The car's check is the one that counts.
- **Save place** sends `sp` with `q` = `"lat,lng,Name"` (Locale.US, 5 decimals: the car's `exactPlace` wants a dot) at the car's own `snap.la`/`lo`. Since 1.0.4 the name may be `Home`: a Pixel act is confirmed on the car (the sealed session), which saves it as Home and answers "Home updated." when it replaces one ("Home saved." otherwise, and says it in the car). For a Pixel `sp` the car saves its own satellite fix under 30 s old, not `q`'s coordinates (the last snap's, which can be coarse or remembered), and refuses without one ("Not saved: the car has no satellite fix yet…"); `q` still needs valid coordinates. The Mini App's `sp` keeps `q`'s, a shared location. Without `snap.la` the Pixel sends nothing and says "Not saved: the car has no position yet. It works once the Map tab shows the car.". The car sends a new snap at once when its position appears or turns from coarse to satellite (both are in the snap key), and a Pixel fix coarser than 50 m is kept as the car's position, never its speed, when no accepted fix came for 10 s.
- **Talk:** the Pixel's on-device recogniser, then `act talk {q: the words, at most 200}`; the Drive tab shows "Listening…", what it heard, and the car's `said` for 15 s (memory only, never logged). `LinkService.onDestroy` clears the listening flag, so a stopped service never leaves "Listening…" up.
- **One microphone owner** (`MicOwner`, one in `LinkService`): crash "cancel" > Talk and the car's `listen` (same rank: the newer replaces the older, and a replaced car `listen` gets `heard` null) > the siren classifier (0.10). A preempted owner is stopped.
- **Car-on notification:** while linked the Link notification has Talk, Home and Mute (the three actions a notification shows; in the 60 s grace it has Open Google Maps instead). Talk runs in the service when it has the microphone type, else it opens the app (Android starts no microphone service from the background).
- **Walk to car:** each snap with `pt`, `la` and `lo` stores the spot in private prefs (`car_at`, never logged); parked or car off, Drive shows Walk to car, `google.navigation:q=lat,lng&mode=w` in Google Maps.
- **Map tab:** one Maps SDK `MapView`, created in code on the first visit to the tab (never at app start), lifecycle forwarded by hand; satellite with road names, no toolbar. The car's marker follows `snap.la`/`lo` with `moveCamera` only (at most once a second, when it moved; never `animateCamera`), and the camera follows until a finger moves the map (a tap on the car resumes). While `snap.s` is `driving`, zoom, rotate and tilt gestures are off; a one-finger drag still pans. Saved places are markers; a tap opens a sheet with Go, `go "@lat,lng Name"`, one tap at any speed. Search (parked only): Android's `Geocoder.getFromLocationName(text, 5)`, each result with Go. Recent: the last 10 pinned go's sent from the Pixel (private prefs). Without `MAPS_SDK_KEY` in the build the tab says so and makes no map.
- **Share to car** (`ShareActivity`, `ACTION_SEND` `text/plain`, no window): `Share.parse`, on the text cut to 2,000 characters. Only the first `https://` URL counts, and only with a bare host (no user info, port or backslash; look-alikes such as `maps.app.goo.gl.evil.com` fail). Coordinates in a Maps link: `go "@lat,lng Name"`. A Maps link without them: if `Share.mayFollow` (https `maps.app.goo.gl`, or `goo.gl`, `google.com` or `www.google.com` with a `/maps…` path; not `maps.google.com`), its redirects one hop at a time (at most 3, each hop checked by `mayFollow`, 5 s connect and read timeouts, the `Location` header only, never a body, no cache), stopping at the first URL with coordinates; else the shared name through the Geocoder. No cookies: `HttpURLConnection` sends and stores cookies only through `CookieHandler.getDefault()`, which the app never sets; if one is ever set in the process, nothing is followed, and no `Cookie` header is set by hand. YouTube: `yt` with an id of exactly `[A-Za-z0-9_-]{11}`, refused on the Pixel when `snap.s` is `driving`. Anything else (no link, `http://`, another host, `javascript:`, `intent:`): the text's first line once every URL-like token is removed, through the Geocoder; nothing left, nothing sent. The car only ever gets an 11-character id or `"@lat,lng Name"`, never a URL. A toast says "Sent to the car", "Parked only" or "Not linked to the car". The URL is never logged.
- **`ask` with `ids`:** `ids` is read as the car's comma list (an array too). The system prompt asks Gemini for JSON only, with `generationConfig.responseMimeType` `application/json`; the Pixel drops an intent that isn't in `ids` (and a JSON null read as text), cuts `arg` to 100 and `say` to 250 so the object survives the 800-character `answer` cut, wraps a reply that isn't JSON as `say`, and answers `err: "error"` when there is neither an intent nor words. Ids that aren't `[a-z0-9_]{1,24}` never reach the prompt. `lang` `"si"` asks for Sinhala, anything else British English.

- **Messages (Part I):** `MsgListener`, a NotificationListenerService exported only to `BIND_NOTIFICATION_LISTENER_SERVICE` (the system); Settings › Messages to the car opens Android's notification access screen. `Msg.APPS` is exactly `com.whatsapp`, `com.google.android.apps.messaging` and `org.telegram.messenger` (no WhatsApp Business, no Telegram forks), and group summaries are skipped. `Msg.kt` and `MsgListener.kt` hold no `Log` call. While linked, a notification from a `Msg.APPS` package goes through `Msg.parse` (title, text, conversation title, group summary, group conversation, the self name from the messaging person or the older self display name); a parsed message is kept in memory (by `Msg.id(pkg, key)`: its text and the first reply action with a free-form RemoteInput) and sent as `msg {id, from: Msg.speakable(from), app}`. A repost of the same key with the same text, or with the text the Pixel just replied, sends nothing. `msg_read` answers `msg_text` from memory. `msg_reply` (id checked, control characters dropped, cut to 200) fills the action's RemoteInputs and fires its PendingIntent; `msg_sent ok` is false with no reply action, a cancelled one or empty text. An entry goes 30 min after its message, or when the app removes the notification.

- **Screens and taps:** PairActivity is `FLAG_SECURE` (no screenshot, recording or recents picture of the car code) and hides overlays; its Pair button and the Settings "Car and keys" card filter touches while obscured. MainActivity is `FLAG_SECURE` only while the Settings tab shows (set and cleared on each tab switch), so Drive and Map can still be screenshotted for QA. The Pixel has no message-reply confirm control: a reply goes only after the driver's spoken "yes" on the car. BootReceiver acts only on `ACTION_BOOT_COMPLETED`.

**Message privacy.** Message text crosses only the sealed link, and only when asked (`msg_read`). It is never logged, stored, put in a snap, sent to Telegram or Supabase. A reply goes only after a spoken "yes".

## 1.0.0 final: a link that never feels dropped, music, Pixel Vision (brief 2026-12-22)

**Liveness.** `ping` every 2 s both ways is replaced by: the car pings every 2 s with `ts` (car `elapsedRealtime` ms); the Pixel answers `pong {ts, px}` (`px` = Pixel `elapsedRealtime` ms). 6 s with no line from the other side = dead: close and reconnect. Round trip = now − ts; clock offset (Pixel − car) = px − (ts + now) / 2, smoothed over the last 8 pongs (the median). Reconnect backoff on the car: 0.5, 1, 2 s, capped at 2 s.

**Command ids.** A command is `act` (Pixel → car) and `listen`, `ask`, `look`, `msg_read`, `msg_reply`, `crash_cancel`, `media` (car → Pixel). Each carries `cid` (16 hex chars, random). The receiver keeps the last 64 cids, runs each once, and always answers `{"t":"ack","cid"}` (a repeat gets the ack again, never a second run). The sender resends the same line (same cid) until acked: up to 3 times within 5 s, across a reconnect. On the car, the same `act` (a + q) from any source (Pixel, Telegram, Mini App) runs once within 3 s, so a Telegram tap and the same Pixel tap never both run.

**Music (`media`).** Car → Pixel `media {cid, a: play|pause|next|previous}` when the command came from Telegram or the Mini App; the Pixel runs it on its own playing media session (`MediaSessionManager.getActiveSessions` through MsgListener's notification access). Car buttons and car voice use the player's Bluetooth sink MediaController (AVRCP), not this message.

**Pixel status (`stat`).** Pixel → car every 5 s while Full Power runs: `stat {th, fps}` (thermal status 0–6, vision detector fps). For System › Diagnostics and the self-test only.

**Pixel side as built (L1, 2026-12-22).** Two runtime gates, so a car from before 1.0.0 final still links: the Pixel moves a socket from the handshake's 30 s to the 6 s dead rule only on the first `ping` that carries `ts` (a `ping` without `ts` gets a plain `pong`), and resends an `act` only to a car that has shown it acks (a `ping` with `ts`, a `cid` or an `ack`), since an older car would run each resend. Resends: the first send, then up to 3 resends 1.25 s apart (0, 1.25, 2.5, 3.75 s), none after 5 s; a tick with no linked car doesn't count, so a resend can go on the next socket. Settings › Fast link (default on) switches both the 6 s rule and the resends; acks and the cid set (the last 64, kept across reconnects) always run, as the receiver's half of the car's resends. `stat.fps` counts Pixel Vision's object detections: 15 a second while it runs (10 from MODERATE heat), at any speed (L2).

**Car side as built (C1, 2026-12-23).** `PixelLink.kt` and `Link10.kt` (`Link10Test`). The first `ping {ts}` goes 2 s after `ok` (the snap and places go first), then every 2 s; the read timeout is 6 s after the handshake, and the pinger closes the socket after 6 s without a line. `pong {ts, px}` feeds `ClockSync` (round trip, offset = median of the last 8, for the objs clock); a `pong` without `px` (an older Pixel) marks it as one that doesn't ack. Reconnect backoff 0.5, 1, 2 s. Commands go through `PixelLink.command`: a random 16-hex `cid`, resent with the same cid at 1.25, 2.5 and 3.75 s (none after 5 s, a tick with no session doesn't count, so across a reconnect), and only to a Pixel that has shown it acks (an `ack` or a `pong` with `px`). With no session `command` returns false at once, as `send` does, so the caller's fallback line still speaks. An `act` with a valid cid is acked on the reader thread before anything else and runs once (the last 64, across reconnects); an `act` without one just runs. `ack`, `pong`, `stat` and `objs` stay on the reader thread (`objs` latest-wins in `PixelLink.objs`, never queued to the main thread). System › Features › Fast link (`link_fast`, default on) switches the 2 s ping and 6 s rule (off: the 10 s ping without `ts` and 30 s, so the Pixel keeps its 30 s too), the 2 s backoff cap, the resends and the 3 s same-act rule; acks and the cid set always run. `tools/qa/fake_pixel.py` speaks the same: `pong {ts, px}`, acks every command cid (runs each once), `<log>.noack` withholds acks, and `<log>.cmd` injects `stat` and `objs` (a `ts` of -1 becomes its own clock).

**Car side as built (C2, 2026-12-23).** `media {cid, a}` goes through `PixelLink.command` (cid, resends) only for a Telegram or Mini App `play`, `pause`, `next` or `previous` act (`music_pixel`); a Pixel act of these is refused ("That action isn't supported."). `alert` with `test: true` is spoken after "Test." (a safety line, so it plays first); `hot` once a cockpit session. `diag` goes to HQ › System. `tools/qa/fake_pixel.py` needed no change (it already acks `media` and injects any line); link_e2e checks diag, test and hot.

**Car side as built (C3, 2026-12-23).** `Vision10.kt` (`Vision10Test`), `LiveCam.kt`, `PixelLink`, `MainActivity`. `objs`: at most 12 parsed on the reader thread, `ts` − the `ClockSync` offset = car time (nothing used before the first pong), the last two frames per id, projected to now along them, never used past 300 ms old (or 50 ms ahead); "Vision paused" after 500 ms without `objs` once one came on this socket. Captain Live runs on the reader thread after each `objs` (SPEC › Pixel Vision on the car). The 7016 client: the 7014 handshake to the same peer with roles `video-pixel` / `video-player` and `HMAC-SHA256(secret, "aqua-video-v1" ‖ nCar ‖ nPixel)` (the vectors below pass), one `0x03` on connect and at most one a second after a decode error, every frame fed to the decoder, only the newest decoded one rendered, a read timeout of 5 s; opened only by a tap while linked and parked, closed the moment the car's shown speed goes above 0. `KEY_LOW_LATENCY` only on a decoder that reports `FEATURE_LowLatency`. `tools/qa/fake_pixel.py`: while `<log>.objs` exists, its line goes at 10 Hz (`ts` −1 restamped); link_e2e checks the gap line and "Vision paused". Video isn't in the e2e (no fake 7016) [UNVERIFIED on the devices].

**Objects (`objs`).** Pixel → car at up to 15 Hz while Pixel Vision runs, latest-wins (the writer drops an unsent `objs` when a newer one is ready; it never queues an old one):
`{"t":"objs","ts":<Pixel elapsedRealtime ms>,"o":[{"id":int,"k":"car"|"bus"|"truck"|"moto"|"bike"|"person"|"light","d":metres,"x":metres (+ right),"v":closing m/s (+ nearer)}]}`, at most 12 objects, nearest first. Classes are only what the model has (COCO via EfficientDet-Lite0); a three-wheeler shows as whatever class matched. The car converts `ts` with the clock offset, never draws an object older than 300 ms, interpolates between messages, and shows "Vision paused" after 500 ms without `objs`.

**Pixel Vision as built (L2, 2026-12-22).** Built and unit-tested (`Vision.kt`, `VisionTest`), not run on the Pixel yet.
- **Detector.** MediaPipe Tasks `ObjectDetector` (tasks-vision 1.5.0, which shares tasks-core's `libmediapipe_tasks_jni.so` with Siren Alert), `assets/efficientdet_lite0.tflite` (int8), `RunningMode.VIDEO` on the back camera's thread, score 0.4 or more, allowlist `car`, `bus`, `truck`, `motorcycle`, `bicycle`, `person`, `traffic light` (the labels.txt inside the model, spelt so). It replaces ML Kit object detection; text recognition (signs) and face detection stay ML Kit. Logged `vision: detector …` or `vision: no detector (…)` (one try per service).
- **Tracker** (`Tracker`, pure): greedy IoU matching, best pair first, 0.3 or more; class-blind, so a car the model calls a truck for a frame keeps its id. A track unseen for 1 s is dropped; an `objs` carries only the tracks seen in that frame.
- **Distance.** d = focalPx × class width / box width, class widths car 1.8, bus 2.5, truck 2.5, motorcycle 0.8, bicycle 0.6, person 0.5, traffic light 0.4 m. focalPx = the bound back camera's first `LENS_INFO_AVAILABLE_FOCAL_LENGTHS` / `SENSOR_INFO_PHYSICAL_SIZE` width × the analysis frame's long side, read after each bind and logged `vision: focal N px (lens …, sensor …, frame WxH)`. A camera without them logs `NaN` and sends no `objs` (the collision warning still runs on box heights).
- **Side and lane.** bearing = atan((box centre x − width / 2) / focalPx), x = d × tan(bearing), + right; lane = round(x / 3.5), kept on the track for the rules and never sent.
- **Closing speed.** v = (d at the newest sample at least 0.5 s old − d now) / the real time between them, 0 until a track is 0.5 s old and for 0.5 s after its class changes (a new class width jumps d); + nearer.
- **Wire.** `ts` is the frame's `elapsedRealtime`; `d`, `x`, `v` one decimal; at most 12, nearest first; `"o":[]` when nothing is seen (the road is clear, not paused). Latest-wins on the writer: one slot (`LinkService.sendObjs`), a newer line replaces an unsent one, at most one write queued. Sent only to a car that has shown it is 1.0.0 final (a `ping` with `ts`, a `cid` or an `ack`, as for resends).
- **Switch.** Settings › Full Power › Objects to the car (`ai_objs`, default on): only the `objs` lines; detection, the collision warning and `stat` don't depend on it.
- **Camera start.** The car-on notification's content action opens MainActivity, whose `onResume` restarts LinkService with the camera type when Full Power's conditions hold (§ 0.10 › Foreground types); boot and sticky restarts never ask for it.

**Live camera view (port 7016), parked only.** A second socket, opened by the car only while parked (speed 0) and closed the moment speed goes above 0. The Pixel fails closed: it serves 7016 only after a snap with `s: "parked"` and a known speed `k` on the current 7014 session (none yet, a speed dropout, a dropped link or a re-pair all count as not parked). The car also offers and keeps the view only while its speed is known.
- Handshake: as 7014 (`hello`, `chal`, `auth`, `ok`, with the pairing secret), but the proofs carry the port: roles `video-pixel` and `video-player` in place of `pixel` and `player`, so a 7014 handshake relayed to 7016 (or back) fails the proof. Then the session key is `HMAC-SHA256(secret, "aqua-video-v1" ‖ nCar ‖ nPixel)`: a different label, so the two sockets never share a key.
- Then binary frames both ways: a 4-byte big-endian length, then `iv (12) ‖ AES-256-GCM(ciphertext ‖ tag)`, AAD = direction byte (`0x01` Pixel → car, `0x02` car → Pixel) ‖ 8-byte big-endian counter (each side counts its own frames from 1, as on 7014). Plaintext: 1 type byte, 8-byte big-endian presentation time (µs), payload. Types: `0x01` codec config (SPS/PPS), `0x02` H.264 access unit, `0x03` keyframe request (car → Pixel, empty payload). A frame over 512 KB closes the socket.
- Video: CameraX Preview surface → MediaCodec H.264, 1280×720, 30 fps, 2.5 Mbps, keyframe every 1 s, `KEY_MAX_B_FRAMES` 0. A keyframe is requested on every (re)connect and on any decode error.
- The Pixel sends nothing while the snap says driving.

**Live camera view as built (L3, 2026-12-22).** Built and unit-tested (`Wire.sealFrame`/`readFrame`, `LiveView`, `LinkTest`, `Rules10Test`), not run on the Pixel yet.
- **Server.** `ServerSocket(7016)` on the same hotspot address as 7014, opened and closed with 7014's (a new hotspot address rebinds both), backlog 1. The same admission as 7014: a peer at the Pixel's own address is refused uncounted, the same lockout (3 failed handshakes on either port lock both for 60 s), and one handshake at a time across both ports (a car that opens both at once may see one closed and retries). A video hello doesn't start GNSS.
- **Gate (`LiveView.why`).** Refused after `ok` (the socket closes), and closed within 1 s once it fails (a main-thread tick): Settings › Full Power › Live view off (`live_view`, default on); no 7014 link (so a stale snap can't pass); `snap.s` is `driving`; `LinkService.kmhNow()` 1 km/h or more (−1, no fresh fix, counts as parked); thermal MODERATE or above. Logged `video: refused (why)` or `video: closed (why)`. Driving or moving is also checked before every frame, so none goes after the snap or fix that says so. A new authenticated connection replaces the old one; re-pairing and the service stopping close it. The car's socket has no read timeout after `ok` (it sends only `0x03`); the 1 s tick ends one whose 7014 link is gone.
- **Framing.** The length field counts `iv ‖ ciphertext ‖ tag`; over 524,288 (512 KB) or under 37 (12 + 9 + 16) closes the socket, read before the body. The Pixel never sends one over: an access unit that wouldn't fit is dropped and a keyframe requested, and no `0x02` goes until that keyframe.
- **Camera.** The back camera's CameraX `Preview` (1280×720, closest) is bound beside Pixel Vision's analysis, alone when Vision is off, or in the concurrent pair's back group; without a pair the front camera yields while the live view runs (parked: Guardian Eye says nothing below its speed floor). It needs the service's camera type, the camera permission and the Camera check closed. The camera type comes only from MainActivity opened with the camera allowed, on the charger, below SEVERE (`fullWanted`), and stays until the service restarts without it; the live view itself doesn't check the charger. No camera type, and the connection is closed (`video: no back camera (…)`). A bind refused with the Preview is retried without it and the connection closed; the pair is never given up for it. Rebinds use `unbindAll()` only (lessons 2026-12-22).
- **Encoder.** One per surface request: CameraX asks again after every rebind (Vision switched, the time-share flips), and each new encoder sends its codec config (`0x01`) and starts on a requested keyframe; the counter runs on across them. On every `0x03` the newest codec config goes again as `0x01` (pts 0), then `PARAMETER_KEY_REQUEST_SYNC_FRAME`, so a car that resets its decoder gets SPS/PPS back; a new encoder requests a sync frame too. The size is the one CameraX picked for the Preview, checked with `MediaCodecList.findEncoderForFormat` (H.264, 30 fps); none, and the connection closes. `KEY_LOW_LATENCY` is not set: it is a decoder option as far as known [UNVERIFIED: not checked against the SDK docs in this build], so it belongs to the car's decoder. The stream is in the sensor's orientation; the Pixel logs the turn (`video: rotation N`) but doesn't send it [UNVERIFIED on the 8a mount].
- **Pts.** The encoder's `presentationTimeUs` (the camera's timestamp, µs), not wall time.
- **Never stored.** Frames live in memory between the encoder and the socket: never written to disk or logged.

| Live view test vectors (secret, nCar, nPixel as above) | |
|---|---|
| K (`"aqua-video-v1"`) | `5c2a5d64ace3c8de5331fe4ba871a6350de26c6c1515a4efb9786d80ffd81b0d` |
| Pixel → car, counter 1, iv = 12 × `0x22`, type `0x01`, pts 1000 µs, payload `00 00 00 01 67` | `0000002a222222222222222222222222afe813a099e50232a03e905b943410afe0b55f6d159d4291e62120c7fc60` (hex, length prefix included) |

## Pixel Vision Live (1.0.0, UDP 7017)

Replaces the 15 Hz `objs` above when both ends have it switched on (Pixel: Settings › Vision › Vision Live, `vision_live`; car: System › Features, `vision_live`). Either switch off, or a car that never sends `vlive`, and the 15 Hz `objs` on 7014 run exactly as before. Both switches ship off until the self-test below passes on the devices.

**Who speaks it.** After `ok` on each 7014 session, a car with `vision_live` on sends `{"t":"vlive","tcp":false}`. Only then does the Pixel run the two-pass detector and send datagrams to that car; it stops the 15 Hz `objs` for that session.

**Key.** `K_objs = HMAC-SHA256(secret, "aqua-objs-v1" ‖ nCar ‖ nPixel)`, the 7014 session's nonces, the same construction as the 7014 and 7016 keys. Used for nothing else. A new 7014 session means a new key; datagrams of an old session fail to open.

**Datagram.** Pixel → car only, one per detection pass, from a socket bound to the hotspot address, to the 7014 peer's address, port 7017:
`seq (8 bytes, big-endian) ‖ AES-256-GCM(K_objs, iv = 4 zero bytes ‖ seq, aad = the 8 seq bytes, plaintext)`.
- `seq` starts at 1 on each 7014 session and goes up by 1 per pass; never reused under one key.
- The car's socket listens on 7017 bound to the Pixel's Wi-Fi network. It drops, silently and counted: a source address other than the 7014 peer's; a datagram over 1200 bytes or under 25 (8 + 1 + 16); `seq` ≤ the last one accepted this session; one that fails to open; a plaintext whose `s` differs from the header's `seq`; JSON it can't read.
- Plaintext, UTF-8 JSON, under 1 KB: `{"s":seq,"t":<capture time, Pixel elapsedRealtimeNanos>,"o":[[id,k,x,Z,vx,vZ],...]}`.
  - `id` int, stable per track. `k` one of `car`, `bus`, `truck`, `moto`, `bike`, `person` (the class most common in the track's last 10 labels).
  - `x` metres right of the car's centre line, `Z` metres ahead of our front bumper: the Pixel applies Settings › Vision (camera height 1.25 m, camera to front bumper 1.8 m, camera offset from the centre line 0 m) before sending. `vx`, `vZ` m/s, relative to us (`vZ` < 0: closing). Two decimals.
  - Confirmed tracks only (3 hits in the last 5 updates), including coasting ones (up to 0.6 s without a hit); at most 12, nearest first. `"o":[]` is a clear road.
- Road View draws in the README's ego-centre frame: `Z_view = Z + 2.03` (our bumper at 2.03 m), `x_view = x`.

**TCP fallback.** No datagram accepted for 2 s while 7014 is alive and the Pixel says Vision runs (`stat.pps` > 0): the car sends `{"t":"vlive","tcp":true}`; the Pixel then also sends each pass on 7014 as `{"t":"objv","p":<the same plaintext object>}` and keeps sending datagrams. The first datagram accepted after that: the car sends `{"t":"vlive","tcp":false}`. Both paths feed one input with one `seq` rule, so whichever copy comes first wins. The car logs each change: `vision: transport UDP|TCP`.

**Clock.** The car's offset is the pong with the smallest round trip in the last 20 s (from the 2 s pings), not a median. Pixel time = car time + offset. Age at draw = Pixel time now − `t`.

**Pixel status.** `stat` gains `cf` (camera fps), `i50` and `i95` (inference ms, p50 and p95 over the last 5 s) and `pps` (detection passes a second), alongside `th` and `fps`.

**Self-test (car, Vision Live line).** Uvin's decision of 2026-12-23, after the Pixel 8a measured EfficientDet-Lite0 at about 65 ms a pass idle and about 5 passes a second live (no MediaPipe detector reaches 30/s on it): the bar tests the link and the drawing against the Pixel's own rate, not a fixed rate. It passes when, over 10 s: `objs` accepted a second are at least 90% of the Pixel's `stat.pps`; age at draw p50 is at most the Pixel's `i50` + 120 ms; and the transport is UDP, or the TCP fallback is active and logged. The line shows the measured objs/s, pps, age p50/p95 and i50, so the car session records the real rate. (Replaces "at least 20 a second, age p50 under 150 ms".)

| Vision Live test vectors (secret, nCar, nPixel as above) | |
|---|---|
| K_objs (`"aqua-objs-v1"`) | `ec4232fca05131221a99446262db6873ab8b6e627a23fb82c68ddd8890a1668e` |
| seq 1, plaintext `{"s":1,"t":123456789000,"o":[[7,"car",-0.25,18.4,0,-2.5]]}` | `0000000000000001df101b28af498c88a448dd4f013b8043c40dc9762873fc0532ee8fd8517deca265f189cfde209c9e54858585c0ed819a08bc11e4fbc847c7991019b99d6e1d39aa90b3bed441a5432b39` (82 bytes, the whole datagram) |

## 1.1 additions: Pixel music in the car, My Roads (brief 2026-12-24, parts H and I)

Every line stays under the 4 KB cap (sealing grows a line by a third), and Pixel → car text has `[` `{` `]` `}` turned into `(` `)` as the car does (`PixelLink.unbracket`), so a title can never trip the car's 32-bracket parse limit. No title, artist or app name is logged on either side, put in the snap, or sent to Telegram or the Mini App.

**Now playing (Pixel → car).** The Pixel reads its own active media session (any app) through `MediaSessionManager.getActiveSessions` with MsgListener's notification access, from LinkService (MsgListener itself never logs: verify.sh). The playing session first, else the first one.

| `t` | Fields | When |
|---|---|---|
| `np` | `app` (source app label, ≤ 40), `ti` (title, ≤ 120), `ar` (artist, ≤ 80), `dur` (ms, 0 unknown), `pos` (ms, at sending), `st`: `play` \| `pause` \| `buf` \| `none`, `tid` (8 hex: the track id, from app, title, artist and duration), `art` (number of `npa` chunks that follow, 0 for none) | on link up, then whenever the session, track, state or position jump changes, at most 2 a second; `st: "none"` (other fields empty) when no session plays or is paused |
| `npa` | `tid`, `i` (0-based), `n`, `d` (base64 of the cover JPEG, ≤ 2400 characters) | right after an `np` whose `tid` changed, only then: the cover scaled to 256 px on the long side, JPEG, quality lowered until it fits 16 chunks, else no art (`art: 0`) |

The car extrapolates `pos` from the arrival time while `st` is `play`. It shows a cover only when all `n` chunks of the current `tid` arrived, and drops chunks of any other `tid`.

**Music commands (car → Pixel).** `mc {cid, a: play|pause|next|previous|seek, ms}` (`ms` only for `seek`, the position in ms). A command: in the Pixel's command set, acked, run once per cid, resent by the car as other commands. The Pixel runs it on the session its last `np` described, else the first active one. The car sends `mc` only while the link is up and the last `np` on this session had `st` other than `none`; otherwise its buttons and voice use the player's Bluetooth sink session (AVRCP), as before. `media` stays for Telegram and Mini App music. Audio stays on Bluetooth.

**My Roads (Pixel → car, parked only).** Through `act` (cid, ack, the car's moving rule: `acted {ok: false, why: "moving"}` while moving). The car refuses them from Telegram and the Mini App.

| `act` `a` | `q` | The car answers |
|---|---|---|
| `roads` | empty | `acted`, then `roads {r: [{n, ph, bu, fl, be}]}`: Uvin's roads (a stretch driven on 3 or more days in the last 30), by name (`n` ≤ 40, "Unnamed road" when OpenStreetMap had none), with counts of potholes, bumps, flood spots and bends; most spots first, at most 18 |
| `spots` | a road name, or empty for every known spot | `acted`, then `spots {n, i, of, s: [{id, k, la, lo, f, l, h}]}` pages (`i` of `of`, from 0), at most 30 spots each: `id` (the spot's id), `k`: `pothole` \| `bump` \| `flood` \| `rough` \| `dog` \| `bend`, `la` `lo` at 5 decimals, `f` `l` first and last seen (wall ms, 0 unknown), `h` hits. The 1.1 GeoJSON export (part D) reads the same pages with `q` empty |
| `spot_del` | a spot id | `acted {ok, why: "Spot removed."}`; the spot is gone from the car's memory (a pothole's whole cluster) |

**Pixel side as built (1.1).** `NowPlaying.kt` and `MyRoads.kt` hold the pure parts (NowPlayingTest, MyRoadsTest); LinkService and MainActivity do the wiring.

- **Switches on the Pixel, all off by default until seen working with a 1.1 car:** Settings › "Now playing to the car" (`now_playing`; it also needs Music control), › Map and My Roads › "My Roads" (`my_roads`) and "Dark map at night" (`map_dark`: the Map tab's map gets `MapColorScheme.FOLLOW_SYSTEM`, else `LIGHT`). `mc` is gated by Music control, as `media` is.
- **np:** LinkService follows the active sessions (`addOnActiveSessionsChangedListener` with MsgListener's component) and the picked session's `MediaController.Callback`, on its own `link-np` thread, while a car is linked and both switches are on; it unregisters when the car goes, a switch goes off, or the service stops. It sends np afresh on every link up. `pos` is PlaybackState's position moved on by its speed since its update. A position jump means more than 2 s from where the last np puts it. `app` is the app's label, or its package name when Android's package visibility hides the app (the manifest queries `MediaBrowserService` apps). No notification access: np says `none`.
- **npa:** sent only right after an np whose `tid` changed (and on link up). That np's `art` is the chunk count. **Every later np for the same `tid` carries `art: 0`: the car keeps the cover it has.** A cover that the app sets only after its track's first metadata isn't sent until the next track. The cover comes from `ALBUM_ART`, else `ART`, else `DISPLAY_ICON`, as JPEG at quality 80, 65, 50, 35, 20 until it fits.
- **mc:** in the command set (ack, run once per cid through the same `CidSet`). `seek` needs `ms` ≥ 0; an unknown `a` is ignored. It runs on the session the last np described, else the first active one.
- **My Roads:** the Map tab's panel shows it under Recent. Parked only (`Review.WHILE_DRIVING` while driving, nothing to tap). It covers no link, `acted ok: false` (the car's `why`, such as an older car's "isn't supported"), and no `roads` within 8 s. A road's spots go on the Map tab's map as orange markers and in a list with Delete. After a `spot_del` is acted ok, Link asks for the road's spots again at least 1.1 s later (both sides allow one act a second). Link takes any `spots` page of up to 30 spots and `of` up to 64. It drops pages for a road it didn't ask about.
- **For the car: page size.** A sealed line over 4096 bytes makes Link drop the link (`Wire.readLine`). A 30-spot page with 4-digit ids, 13-digit times and a 40-character name is 3019 bytes plain, about 4063 sealed. Longer ids or non-ASCII names go over. Cut pages by size (about 2900 bytes plain), not only at 30 spots.

**Car side as built (1.1.1).** `NowPlaying.kt` (`NowPlayingTest`), `MainActivity`. With `pixel_music` on: `np` and `npa` (pieces kept per `tid`, an unfinished set dropped when the `tid` changes) feed the music card and the Now Playing panel (the Music tile opens it; "Player app" opens the player's music app). Buttons and voice send `mc` through `PixelLink.command` (cid, resends) while linked and the last `np` had a session; otherwise the Bluetooth session as before, and a link drop clears the Pixel state at once. `act roads`, `spots`, `spot_del` are not answered yet (Link › My Roads stays off).

**Blend (1.1.5, car → Pixel).** `duck {on}`: `on: true` when Captain starts a spoken burst while music plays, `false` when the burst ends. This head unit answers any audio-focus request with a permanent LOSS for Bluetooth (its AudioConflictManager, seen 2026-12-24), which pauses the phone and never resumes; so with music playing the car speaks without focus, and the Pixel fades its own media volume to about 35% over 0.3 s and back over 0.8 s (`Blend`, `NowPlayingTest`). No `duck off` within 30 s (a dropped link): the volume comes back anyway. Car switches `blend` and `blend_duck`.

**Road name (1.1.7, Pixel → car).** `road {name}` (≤ 40, brackets turned into parentheses): the street from the Pixel's Geocoder (`Address.thoroughfare`), moving only, at most every 15 s and after 100 m, sent when it changes. The car's road line and "What road is this" use OpenStreetMap's name when fresh, else this one from the last minute (the public Overpass server timed out or answered 502 on 3 of 3 tries, 2026-12-24).

**Trip review (1.1.7 D, Pixel ↔ car, parked only).** Car switch `trip_review` (off by default; off, nothing is logged and both acts are refused). The car logs every road warning it says (pothole, bump, learned bump `jolt`, rough, dog, flood, hazard, `slow`, `fast`) to `warns.json` on the player, the newest 200. No place goes over the link.

| Message | Fields | When |
|---|---|---|
| `warns` (car → Pixel) | `w: [[t, rule, mark], …]`: the newest 30, `t` wall ms (also the warning's id), `mark` 1 Right, -1 Wrong, 0 none | at each trip end while `trip_review` is on, and in answer to `act warns` |
| `act warns` (Pixel → car) | `q` empty | `acted`, then `warns`. "Trip review is off in the car's System." when the switch is off |
| `act warn_mark` (Pixel → car) | `q`: `"<t> <mark>"` | `acted {ok, why}`: "Marked right.", "Marked wrong.", "Cleared.", or "Marked wrong. That spot is gone." on a spot's second Wrong |

Both acts are parked only, the Pixel only (refused from Telegram and the Mini App), one a second, like `roads`. On the car, two Wrongs on one Pothole Memory spot drop it, and a rule gets a higher bar when, among its last 20 marked warnings, there are 10 or more and half or more are Wrong (`slow`: 35 km/h over the usual speed instead of 25; `fast`: 1.4 times instead of 1.25). Pixel AI alerts (`alert`) are not logged here and never tuned by a tap. Link shows Trip review on the Map tab under My Roads once a car has sent `warns` (pref `review_car`); while driving, `Review.WHILE_DRIVING` and nothing to tap. A tap on the mark already set clears it. Link shows a mark only once the car's `acted` for it is ok.

## Captain Aqua (Gemini, free tier)

- **Request:** REST `generateContent` on `gemini-flash-latest`, with the key as the `x-goog-api-key` header and no `X-Android-*` headers. The key is bound to a service account and works only with the Gemini API. 3 s connect timeout, 10 s read timeout.
- **Billing:** the project has none, and it is never linked.
- **Privacy:** free tier, so Google may use prompts to improve its products. `ctx` never carries coordinates, the plate, names, phone numbers or Bluetooth addresses: it holds a place name at most, plus trip facts (ETA in minutes, speed band, weather words). `q` is the driver's Talk words (the `talk` act, or `heard` after Ask Captain) as said, sent only when no command in the intent table matches them; the car doesn't filter them, so whatever the driver says there reaches Gemini.
- **On 429, offline or any other error:** no retry. Reply `answer` with `text: null` and `err` set; the player speaks a built-in offline line.
- **No Grounding with Google Maps:** it is paid tier only.

## Secrets on the Pixel

Release builds strip `Log.d` and `Log.v` calls (R8 `-assumenosideeffects`, `link/app/proguard-rules.pro`); `i`, `w` and `e` stay.

The Gemini key and the bot token arrive only as adb intent extras to the Link app's setup screen, one extra each; there is no field to type them into. They're wrapped with the Vault's Keystore key (StrongBox, TEE fallback) before they reach private prefs, and never shown or logged. The player does the same with its bot token.

Send them over adb's stdin, never as `adb shell` arguments: Android 17's `adbd` writes an adb shell command line, extras included, to logcat (seen 2026-12-20). One key per command, a few seconds apart; `tools/qa/pixel_setup.sh` does this.

```bash
printf 'am start --activity-clear-task -n com.iamuvin.copilot.link/.SetupActivity --es gemini_key %s\n' \
  "$(security find-generic-password -s aqua-one-gemini -w)" | adb -s <pixel> shell
```

**Map tab (1.0).** The Maps SDK key is a build input like the car's: `MAPS_SDK_KEY` in `~/.gradle/gradle.properties`, put in the manifest as `com.google.android.geo.API_KEY`. It is SDK-only and restricted to both packages and the release SHA-1, so an extracted key can't call Routes or Static Maps. The Maps Static image and its 50-a-day quota are gone; the Link app deletes the cached image and its quota keys at start. The `maps_key` adb extra (`tools/qa/pixel_setup.sh`) is used again from 0.11, by Leave-by's Routes call only (§ 0.11).

## Player side

- Use a Pixel `fix` under 3 s old as the speed source `pixel`, ahead of the player's own GPS. Otherwise fall back silently. (0.9.2, speed review 2026-12-21) Pixel fixes are ordered by their own `ts`, never by arrival, so a burst after a Wi-Fi stall shows the newest; a fix without `spd` shows "—" (no speed made up from two positions); the head unit's own GPS speed and NMEA never outrank a fresh Pixel fix; only a fix the car accepts (±50 m) holds the other sources off. CAN and OBD wheel speed still come first.
- Show the Pixel's battery on the boarding tile and warn once at 20%.
- Take place names from `place`, which replaces TomTom reverse geocoding once it works.
- Take altitude from `baro`.
- Feed `imu` into the flight score and the cabin's smooth or turbulence.
- If no Link answers 20 s after boot, show a full-width "Connect Pixel" card that opens the Wi-Fi panel.
- **Mock location:** with the developer option "Select mock location app" set to Aqua One, the player feeds Pixel fixes to Android's GPS provider so Google Maps on the player gets them [UNVERIFIED on this head unit]. It removes the test provider as soon as the Pixel goes away.
