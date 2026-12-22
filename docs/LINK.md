# Aqua One Link: the Pixel 8a hub

The Pixel rides in the car as its internet, GPS and sensor hub. The **Link app** (`link/`, package `com.iamuvin.copilot.link`) runs on the Pixel. The **player** (Aqua One, `app/`) is its only client. Brief: `docs/MASTER-PROMPT.md` › 0.8.x and 0.9.

## Network

- The Pixel's hotspot is the car's Wi-Fi. The player joins it and connects to the **Wi-Fi gateway address** (the Pixel), TCP port **7014**.
- Prefer Instant Hotspot (cross-device services, same Google account). Otherwise keep the Pixel hotspot always on, with "Turn off hotspot automatically" off.
- "Car on" means the player's socket is connected. It never depends on charging. The Pixel sends fixes only while a player is connected.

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
| `act` | `a`, `q` (string, may be empty) | a control on the Pixel: `a` is one of the Mini App actions `go`, `home`, `say`, `spin`, `status`, `brief`, `fuel`, `done`, `lim`, `sp` (below) |
| `pong` | | the reply to `ping` |
| `alert` | `k`: `fatigue` \| `distract` \| `siren` \| `fcw` \| `sign`; `v` (int, optional): the fatigue level (1 or 2) for `fatigue`, the limit in km/h for `sign` | a Pixel AI warning (0.10). The car only speaks, sounds or colours a tile; it never acts on one. The same `k` at least 10 s apart: the Pixel doesn't send it sooner, and the car drops a repeat inside 10 s |
| `stop` | `score` (0–100) | Smooth Landing (0.9): one per stop, after the Pixel's speed falls from 15 km/h or more to under 2 |
| `crash` | `g` (peak, in g), `kmh` (speed before the impact), `ms` (time left, 60000) | Crash Call (0.9): the Pixel's crash rule fired and its 60 s countdown started; the car counts to the same end (`ms` after it arrived), not a count of its own that drifts |
| `crash_cancel` | | the countdown was cancelled on the Pixel |

**Player → Pixel**

| `t` | Fields | Meaning |
|---|---|---|
| `listen` | | Listen once with the Pixel's on-device `SpeechRecognizer`, then reply `heard` |
| `ask` | `id`, `q`, `ctx` | A question for Captain Aqua (Gemini), then reply `answer` |
| `ping` | | Every 10 s. A side that hears nothing for 30 s closes the socket. |
| `snap` | `snap`: the Mini App snapshot object (`snapJson()`, never with a group nonce). It includes `vo` (bool: the offline voice model is loaded) and `ob` (`"none"`: no OBD adapter fitted; the Pixel shows "Not fitted"); the Mini App does not render these two yet (`tools/qa/snapshot_keys.py`, PENDING) | on connect, every 5 s while driving, every 60 s parked, and at once when `s`, `sl`, `d`, `tf` or the places change, and after each `act` |
| `places` | `p`: `[{"n","la","lo"}]`, Home first as `"home"`, then the saved places by name, at most 18; in `n`, `[` `{` become `(` and `]` `}` become `)`, then the name is cut to 40 characters (code points) | on connect and when a place or Home changes |
| `acted` | `a`, `ok` (bool), `why` (string or null) | the answer to every `act`: `why` is `"moving"` when refused for movement, else the car's reply line (at most 200 characters) |
| `bye` | | the screen goes off (ACC off): the player pauses its link until the screen comes back |
| `tg` | `chat` (int) | the owner's Telegram chat id, at every link up and whenever it changes; `0` when the car has no Telegram link (unlinked, wiped), and the Pixel then forgets it. The Pixel keeps it for Crash Call and Leave-by, and forgets it when it is paired to another car |
| `crash_cancel` | | the countdown was cancelled on the car (tap or "cancel") |
| `look` | `id` | "What does that sign say" (0.10): the Pixel sends its latest rear-camera frame to Gemini once and replies `answer` with the same `id` |

**Car sync (0.8.3).**
- **Allowlist:** the car accepts only `go`, `home`, `say`, `spin`, `status`, `brief`, `fuel`, `done`, `lim` and `sp` from the Pixel. Any other `a`, or none, gets `ok: false` and changes nothing (`MainActivity.fromApp`, its `else`).
- **`act` runs the Mini App's handler** (the one behind `web_app_data`), with the same `q` rules: at most 200 characters, control and invisible format characters stripped. The session is mutually authenticated, so there is no Telegram Confirm, not even for `sp`.
- **Moving:** at 5 km/h or more, by the cockpit's current speed when the `act` arrives (the car's own speed while fresh, otherwise the freshest GPS: the Pixel, the player or an iPhone; 0 until the first reading after a wake), the car refuses every `act` with `ok: false, why: "moving"` and changes nothing, before the action is even read. That covers `spin` and anything else that would animate or speak. The Pixel greys its controls whenever `snap.s` is `"driving"` or there is no link; the car's check is the one that counts.
- **Nothing reaches the car's bus.** No `act` touches OBD or CAN. Both are read-only listeners in `CarSpeed.kt`: the CAN box's speed signal through the player's vehicle service, and OBD-II PID 0D (speed) from a paired ELM327 adapter, whose only other commands set up the adapter itself. No adapter is fitted today, so `ob` is `"none"`.
- **Speed alert:** the Pixel's up and down step through 50, 70, 120 and 150 from `snap.sl` and send `lim`.
- **Places are sealed and in-car only.** The Mini App still gets names only (`pl`).
- **Place names are sanitised** before sending: `[` `{` become `(`, `]` `}` become `)`, then the name is cut to 40 characters (code points, never half a character). The 32-bracket limit counts brackets inside strings too, so after this a `places` body holds only its own: one `{` per place plus two. Every other car → Pixel line (`snap`, `acted`, `ask`) gets the same mapping in `PixelLink.send`, so a `snap` holds only its own 5 brackets whatever `d`, `rd`, `nav`, `pl` or the other strings contain.
- **Size:** a sealed line stays under 4 KB and its body under 32 `[` or `{`. With 40-character names in a 3-byte UTF-8 script such as Sinhala, 20 places would not fit, so `places` stops at **18** (3,905 B sealed; a 19th goes to 4,121 B). A unit test (`LogicTest.carSyncSize`) checks 18 such places, 18 places with names made of brackets (20 `[`/`{` in the body), that a 19th place overflows, and a full snapshot with `vo` and `ob` (2,981 B sealed, 5 brackets); `LogicTest.snapBrackets` checks a snapshot whose strings are all brackets still holds 5 after the mapping and fits. Names saved on the car are at most 24 characters today, so the cap has room; a 40-character name in a 4-byte script would not fit even at 18.
- **Never logged:** `snap` and `places` carry coordinates, the name and the plate.

**Car on and off.**
- **The player** sends `bye` when its screen goes off, then pauses its link. At screen-on it drops the old socket at once (dead after the sleep) and reconnects with a 0.5, 1, 2, 4 s backoff, capped at 4 s while the screen is on.
- **The Pixel** counts the car as off only when the socket has been gone for 60 s, not on one blip. A reconnect within 10 min continues the same flight. It starts GNSS on the player's `hello`, before the handshake finishes, so the first `fix` is ready sooner. At car off, location, GNSS, sensors and its wake lock stop. Sensor rates while linked: linear acceleration 50 Hz, gravity about 15 Hz, pressure 1 Hz (`baro` still every 5 s).
- **Live Update (Pixel only):** in flight (linked or inside the 60 s, and `s` is `driving` or there's no `pt`), the Link notification is promoted to a Live Update: a plane-icon chip in the status bar, titled "Flight to `d`" or "In flight", with the traffic words from `tf`. Parked, it's a plain notification. It posts only when what it shows changes, never shows `n` or `p`, and isn't promoted again in a flight the user swiped it away. The ETA countdown waits for the car to send one.

## 0.9 features

**Smooth Landing (Pixel).** Forward acceleration (`Imu` forward axis) is averaged into 100 ms steps; jerk is the change between steps ÷ 0.1 s. A stop is the Pixel's fix speed falling from 15 km/h or more to under 2. Score = 100 − 8 × the peak |jerk| (m/s³) in the 3 s before the stop, clamped to 0–100, rounded. `Landing.JERK_K = 8` is the knob to tune on a smooth road. The car averages a trip's scores into the trip report.

**Black Box and Crash Call (Pixel).**
- A 60 s ring at 10 Hz of `ts`, speed (km/h), `lat`, `lon` and |linear acceleration| (g). It runs while sensors run (car on).
- Crash = a peak |linear acceleration| of 4 g or more while the speed before it was 15 km/h or more, then 3 km/h or less within 5 s, then still (3 km/h or less) for 10 s. The speed before is the highest fix speed in the 3 s up to the impact; the peak is the highest |a| in the 1 s from it. A pothole slam that doesn't end in a stop within 5 s resets it, and so does moving off before the 10 s are up. Speed alone decides "still": a phone knocked loose or picked up after a real crash would otherwise keep restarting the 10 s.
- Then a 60 s countdown on the Pixel: a high-importance notification with **Cancel** and **Call 1990** (`ACTION_DIAL tel:1990`: it opens the dialer, never places the call). The Pixel sends `crash` to the car if linked, and holds its own wake lock for the countdown and the send, so neither depends on the link or the car.
- Cancel by tap or by voice on either side; each side sends `crash_cancel` to the other. A car cancel that can't be sent (no link) keeps the car's screen up, says "Cancel it on the Pixel's screen", and goes at the next link up if the countdown is still running.
- **Voice on the Pixel:** the on-device recogniser, the word "cancel" on its own only. While linked it starts 15 s after the countdown, after the car's line (which contains "cancel"); the car's own recogniser starts only once that line has ended. A listen for the car takes the Pixel's microphone first and hands it back.
- **Late cancel:** at 0 the Pixel's notification becomes "Sending the crash message" with no Cancel, and the car's Cancel becomes Close. A cancel that still reaches the Pixel stops the retries; if the message already went in the last 10 min, a second one says "Crash call cancelled: the driver says they're all right."
- **Moving:** while the car moves the cockpit never shows the countdown full screen (CLAUDE.md rule 5) and doesn't listen; it shows again once stopped. Close disappears once the car moves.
- **Black box:** the ring is copied when the rule fires, so the saved file holds the impact and the 60 s before it, not the parked minute after the countdown.
- No cancel: the Pixel sends a Telegram message to the owner chat (`tg`) with its own bot token over its own SIM, for example `Possible crash 08:14 at https://maps.google.com/?q=6.90120,79.86040. 46 km/h before, peak 5.2 g`, retrying every 20 s for 10 min, and saves the ring as `filesDir/blackbox/<ts>.csv` (the newest 10 kept). It never calls anyone.
- **The cockpit:** a full-screen countdown (the number, a Cancel button at least 64 dp, "Call 1990 from the Pixel"). It speaks one line and listens for "cancel" with the offline recogniser. It isn't animated: the car has stopped.

**Telegram on the Pixel.** Crash Call (and Leave-by in 0.11) use `sendMessage` to the chat from `tg`, with the bot token from `SetupActivity`. Without a token or chat the Pixel shows the failure in its notification. 3 s connect and 10 s read timeouts.

## 1.0: the Pixel as a remote, messages, AI alerts

**Acts in two sets (both sides, `Acts.allowed` on the car, `DriveActs.enabled` on the Pixel).** At most one `act` a second.

| Set | Acts |
|---|---|
| One tap, any speed | `home`; `go` with a saved place name (any case) or `@lat,lng Name`; `status`; `brief`; `lim`; `talk`; `mute` |
| Parked only (typing or moving pictures) | `say`, `sp`, `fuel`, `done`, `spin`, `yt`, `welcome`; `go` with free text |

At 5 km/h or more the car refuses only the parked set, `acted {ok:false, why:"moving"}`. The 0.8.3 allowlist grows by `talk`, `mute`, `yt`, `welcome`.
- `talk` {q}: words said on the Pixel's on-device recogniser. The car treats them as said in the car (the intent table, with the in-car moving rules: "show me the car" while moving is refused), else asks Gemini. Every reply the car speaks for a `talk` also goes back as `said`.
- `mute` {q: "on" | "off" | ""}: Captain stops non-safety speech (speed, crash, fatigue, siren and collision always speak). The snap carries `mu`.
- `yt` {q}: a YouTube video id, exactly `[A-Za-z0-9_-]{11}`; parked only; the car opens it in the YouTube app, never a raw URL.
- `welcome` {q}: a guest's name (letters and spaces, at most 30), parked only (it was typed).

**New Pixel → car**

| `t` | Fields | When |
|---|---|---|
| `msg` | `id` (12 hex), `from` (≤ 40, emoji removed), `app` (WhatsApp, Messages, Telegram) | a new message notification while linked; no text |
| `msg_text` | `id`, `text` (≤ 300) | the answer to `msg_read` |
| `msg_sent` | `id`, `ok` | the answer to `msg_reply` |
| `alert` | `k`, `v?` | Pixel AI warning (see the 0.9 row above) |

**New car → Pixel**

| `t` | Fields | When |
|---|---|---|
| `said` | `text` (≤ 400) | what Captain said in reply to a `talk`, for the Pixel's screen |
| `msg_read` | `id` | "read it", or a tap on the message chip |
| `msg_reply` | `id`, `text` (≤ 200) | only after the driver said "yes" to "Send '…' to X?"; the Pixel answers through the notification's RemoteInput |

**Snap keys (1.0):** `eta` (unix s) and `dm` (metres left) while the flight has a route; `dla`/`dlo` (destination); `mu` (bool, Captain muted). PENDING in `snapshot_keys.py` until the Mini App renders them.

**Message privacy.** Message text crosses only the sealed link, and only when asked (`msg_read`). It is never logged, stored, put in a snap, sent to Telegram or Supabase. A reply goes only after a spoken "yes".

## Captain Aqua (Gemini, free tier)

- **Request:** REST `generateContent` on `gemini-flash-latest`, with the key as the `x-goog-api-key` header and no `X-Android-*` headers. The key is bound to a service account and works only with the Gemini API. 3 s connect timeout, 10 s read timeout.
- **Billing:** the project has none, and it is never linked.
- **Privacy:** free tier, so Google may use prompts to improve its products. `q` and `ctx` never carry coordinates, the plate, names, phone numbers or Bluetooth addresses. `ctx` holds a place name at most, plus trip facts (ETA in minutes, speed band, weather words).
- **On 429, offline or any other error:** no retry. Reply `answer` with `text: null` and `err` set; the player speaks a built-in offline line.
- **No Grounding with Google Maps:** it is paid tier only.

## Secrets on the Pixel

The Gemini key and the bot token arrive only as adb intent extras to the Link app's setup screen, one extra each; there is no field to type them into. They're wrapped with the Vault's Keystore key (StrongBox, TEE fallback) before they reach private prefs, and never shown or logged. The player does the same with its bot token.

Send them over adb's stdin, never as `adb shell` arguments: Android 17's `adbd` writes an adb shell command line, extras included, to logcat (seen 2026-12-20). One key per command, a few seconds apart; `tools/qa/pixel_setup.sh` does this.

```bash
printf 'am start --activity-clear-task -n com.iamuvin.copilot.link/.SetupActivity --es gemini_key %s\n' \
  "$(security find-generic-password -s aqua-one-gemini -w)" | adb -s <pixel> shell
printf 'am start --activity-clear-task -n com.iamuvin.copilot.link/.SetupActivity --es maps_key %s\n' \
  "$(security find-generic-password -s aqua-one-google -w)" | adb -s <pixel> shell
```

**Map tab (`maps_key`).** The car's Google key, with the Link app's package and release SHA-1 added to its Android restriction in Cloud Console. The Link app is signed with the same release keystore as the car, so the SHA-1 is the same. Requests send `X-Android-Package` and `X-Android-Cert` (the Gemini rule against `X-Android-*` is for Gemini only). A Maps Static image is fetched only while the Map tab is visible, cached, at most 50 a day; a 403 or 429 means not again today. Markers come from `places`, the car from `snap.la`/`lo`; the sheet shows `d` and `tf`.

## Player side

- Use a Pixel `fix` under 3 s old as the speed source `pixel`, ahead of the player's own GPS. Otherwise fall back silently. (0.9.2, speed review 2026-12-21) Pixel fixes are ordered by their own `ts`, never by arrival, so a burst after a Wi-Fi stall shows the newest; a fix without `spd` shows "—" (no speed made up from two positions); the head unit's own GPS speed and NMEA never outrank a fresh Pixel fix; only a fix the car accepts (±50 m) holds the other sources off. CAN and OBD wheel speed still come first.
- Show the Pixel's battery on the boarding tile and warn once at 20%.
- Take place names from `place`, which replaces TomTom reverse geocoding once it works.
- Take altitude from `baro`.
- Feed `imu` into the flight score and the cabin's smooth or turbulence.
- If no Link answers 20 s after boot, show a full-width "Connect Pixel" card that opens the Wi-Fi panel.
- **Mock location:** with the developer option "Select mock location app" set to Aqua One, the player feeds Pixel fixes to Android's GPS provider so Google Maps on the player gets them [UNVERIFIED on this head unit]. It removes the test provider as soon as the Pixel goes away.
