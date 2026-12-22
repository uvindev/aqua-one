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
| `imu` | `ev`: `brake` \| `bump` \| `corner`, `g` (peak, in g) | brake: longitudinal ≤ −0.36 g; bump: vertical jolt ≥ 0.5 g; corner: lateral ≥ 0.4 g; each kind at most every 3 s |
| `place` | `name` | the Geocoder's locality, else sub-locality, else thoroughfare; when it changes, looked up at most once a minute |
| `baro` | `alt` (m) | every 5 s when the Pixel has a barometer (`SensorManager.getAltitude`, standard pressure) |
| `heard` | `text` (string or null) | the answer to `listen` |
| `answer` | `id`, `text` (string or null), `err` (null, `"429"`, `"offline"`, `"error"`) | the answer to `ask` |
| `next` | `place`, `lat`, `lon`, `at` | the next calendar event with a location starting within 3 h (`READ_CALENDAR`), geocoded on the Pixel; the place and start only, never the title or attendees; on connect and when it changes |
| `token` | `bot` | once after the first `ok`, if Uvin entered a bot token on the Pixel and it hasn't been sent yet |
| `act` | `a`, `q` (string, may be empty) | a control on the Pixel: `a` is one of the Mini App actions `go`, `home`, `say`, `spin`, `status`, `brief`, `fuel`, `done`, `lim`, `sp` (below), and from 1.0 `talk`, `mute`, `yt`, `welcome`; at most one a second |
| `pong` | | the reply to `ping` |
| `alert` | `k`: `fatigue` \| `distract` \| `siren` \| `fcw` \| `sign`; `v` (int, optional): the fatigue level (1 or 2) for `fatigue`, the limit in km/h for `sign` | a Pixel AI warning (0.10). The car only speaks, sounds or colours a tile; it never acts on one. The same `k` at least 10 s apart: the Pixel doesn't send it sooner, and the car drops a repeat inside 10 s |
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
- **Allowlist:** the car accepts only `go`, `home`, `say`, `spin`, `status`, `brief`, `fuel`, `done`, `lim` and `sp` from the Pixel, and since 1.0 `talk`, `mute`, `yt` and `welcome` (from the Pixel only: the Mini App and Telegram get "isn't supported" for these four, so a typed "yes" can't confirm a message reply). Any other `a`, or none, gets `ok: false` and changes nothing (`MainActivity.fromApp`, its `else`).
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
- **Heat** (`addThermalStatusListener`, each change logged as `thermal N`): MODERATE turns Vision off (`Thermal.vision`); SEVERE turns off every camera and sound AI (`Thermal.cameraAndSound`). Crash detection never steps down.
- **Cameras.** `CameraManager.concurrentCameraIds` is read once. With a front+back pair, both run at once through CameraX's concurrent bind; otherwise `Cameras.plan` picks one, re-planned every minute. A failed concurrent bind falls back to one at a time. CameraX binds to a `LifecycleRegistry` owner in `Ai` (RESUMED while a camera runs). Every change of cameras starts with `unbindAll()`, never `unbind(useCase)`: CameraX 1.7.0 throws `UnsupportedOperationException` on that in concurrent mode and stays concurrent until `unbindAll` (it crashed at the end of every drive with a pair). Each analysis asks for the camera's lowest `CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES` entry whose top is at least 10 fps (back, signs) or 5 fps (front) through `Camera2Interop`, logged `cameras: facing N fps [lo, hi]` [UNVERIFIED on the 8a].
- **Below the rules' speed floors no model runs** (heat): the cameras stay bound, but a front frame under 20 km/h (`Fatigue.MIN_KMH`) is closed unread, back object detection runs only at 30 km/h or more (`Ttc.MIN_KMH`), and a siren window under 10 km/h (`SirenGate.minKmh`) is read but not classified. Text recognition for signs and `look` run at any speed.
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
- `ImageAnalysis` 1280×720 (a sign needs the pixels), about 5 fps.
- **Collision warning.** ML Kit object detection in stream mode (the most prominent object). The box height and centre x, as fractions of the upright frame, go to `Ttc.feed`. A new tracking id or no object calls `Ttc.lost`. A warning sends `alert {k: fcw}` and a 300 ms beep on the Pixel's alarm stream.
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
| One tap, any speed | `home`; `go` with a saved place name (any case) or `@lat,lng Name`; `status`; `brief`; `lim`; `talk`; `mute` |
| Parked only (typing or moving pictures) | `say`, `sp`, `fuel`, `done`, `spin`, `yt`, `welcome`; `go` with free text |

At 5 km/h or more the car refuses only the parked set, `acted {ok:false, why:"moving"}`. The 0.8.3 allowlist grows by `talk`, `mute`, `yt`, `welcome`.
- `talk` {q}: words said on the Pixel's on-device recogniser. The car treats them as said in the car (the intent table, with the in-car moving rules: "show me the car" while moving is refused), else asks Gemini. Every reply the car speaks for a `talk` also goes back as `said`, sent before the car's mute and no-repeat rules, so the Pixel's screen gets it even when the voice stays quiet. `acted` says "Heard.".
- `look` {id} (car → Pixel, 0.10) shares `answer` with `ask`: the car keeps one pending id; a `look` answer is spoken as it comes, a null text is "Can't see right now."
- `mute` {q: "on" | "off" | ""}: Captain stops non-safety speech (speed, crash, fatigue, siren and collision always speak; so does the answer to something the driver asked). `""` toggles. The snap carries `mu`.
- `yt` {q}: a YouTube video id, exactly `[A-Za-z0-9_-]{11}`; parked only; the car opens it in the YouTube app (`vnd.youtube:ID`, else `https://www.youtube.com/watch?v=ID`), never a raw URL, and arms the Cinema moving guard (SPEC › Cinema). `acted` says "Playing in the car." or "YouTube didn't open on the car.".
- `welcome` {q}: a guest's name (letters and spaces, at most 30), parked only (it was typed). On the Pixel the field has `IME_FLAG_NO_PERSONALIZED_LEARNING` (the keyboard doesn't learn guest names); the name is sent once and the field cleared, never stored.

**New Pixel → car**

| `t` | Fields | When |
|---|---|---|
| `msg` | `id` (12 hex), `from` (≤ 40, emoji removed), `app` (WhatsApp, Messages, Telegram) | a new message notification while linked; no text |
| `msg_text` | `id`, `text` (≤ 300) | the answer to `msg_read`; not sent for an unknown or expired id (a JSON null would read as "null"), so the car's 8 s timeout speaks |
| `msg_sent` | `id`, `ok` | the answer to `msg_reply` |
| `diag` | `line` (≤ 200) | after the `ok` of each link, every queued Link app line, oldest first (at most 10 kept): a crash, native crash, ANR or low-memory kill from `ActivityManager.getHistoricalProcessExitReasons` newer than the last seen one, as `Link <reason> <yyyy-MM-dd HH:mm:ss> imp <importance>[ pss N MB][ rss N MB][ · <exception class> at <class.method:line>]`. Class names, frames and numbers only: never an exception message, the exit description or user data. For the car to post to HQ › System. The car doesn't handle it yet (unknown types are ignored), so the Pixel also sends the new lines once to the owner's chat at service start, when a bot token and chat are stored |
| `alert` | `k`, `v?` | Pixel AI warning (see the 0.9 row above). Car side: fatigue 2 and `fcw` chime first; fatigue 1 adds the nearest saved place; `sign` `v` becomes the car's limit while OpenStreetMap has none for the road, until the OSM way changes (SPEC › Pixel alerts) |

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
- **Save place** sends `sp` with `q` = `"lat,lng,Name"` (Locale.US, 5 decimals: the car's `exactPlace` wants a dot) at the car's own `snap.la`/`lo`. The Pixel refuses the name `home`: a Pixel `sp` is unconfirmed on the car and would replace Home.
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

**Objects (`objs`).** Pixel → car at up to 15 Hz while Pixel Vision runs, latest-wins (the writer drops an unsent `objs` when a newer one is ready; it never queues an old one):
`{"t":"objs","ts":<Pixel elapsedRealtime ms>,"o":[{"id":int,"k":"car"|"bus"|"truck"|"moto"|"bike"|"person"|"light","d":metres,"x":metres (+ right),"v":closing m/s (+ nearer)}]}`, at most 12 objects, nearest first. Classes are only what the model has (COCO via EfficientDet-Lite0); a three-wheeler shows as whatever class matched. The car converts `ts` with the clock offset, never draws an object older than 300 ms, interpolates between messages, and shows "Vision paused" after 500 ms without `objs`.

**Live camera view (port 7016), parked only.** A second socket, opened by the car only while parked (speed 0) and closed the moment speed goes above 0.
- Handshake: exactly as 7014 (`hello`, `chal`, `auth`, `ok`, same proofs with the pairing secret), then the session key is `HMAC-SHA256(secret, "aqua-video-v1" ‖ nCar ‖ nPixel)`: a different label, so the two sockets never share a key.
- Then binary frames both ways: a 4-byte big-endian length, then `iv (12) ‖ AES-256-GCM(ciphertext ‖ tag)`, AAD = direction byte (`0x01` Pixel → car, `0x02` car → Pixel) ‖ 8-byte big-endian counter (each side counts its own frames from 1, as on 7014). Plaintext: 1 type byte, 8-byte big-endian presentation time (µs), payload. Types: `0x01` codec config (SPS/PPS), `0x02` H.264 access unit, `0x03` keyframe request (car → Pixel, empty payload). A frame over 512 KB closes the socket.
- Video: CameraX Preview surface → MediaCodec H.264, 1280×720, 30 fps, 2.5 Mbps, keyframe every 1 s, `KEY_MAX_B_FRAMES` 0. A keyframe is requested on every (re)connect and on any decode error.
- The Pixel sends nothing while the snap says driving.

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
