# Aqua One Link: the Pixel 8a hub

The Pixel rides in the car as its internet, GPS and sensor hub. The **Link app** (`link/`, package `com.iamuvin.copilot.link`) runs on the Pixel. The **player** (Aqua One, `app/`) is its only client. Brief: `docs/MASTER-PROMPT.md` › 0.8.x and 0.9.

## Network

- The Pixel's hotspot is the car's Wi-Fi. The player joins it and connects to the **Wi-Fi gateway address** (the Pixel), TCP port **7014**.
- Prefer Instant Hotspot (cross-device services, same Google account). Otherwise keep the Pixel hotspot always on, with "Turn off hotspot automatically" off.
- "Car on" means the player's socket is connected. It never depends on charging. The Pixel sends fixes only while a player is connected.

## Protocol (v1)

UTF-8, newline-delimited JSON: one object per line, at most 4 KB, field `t` = type. Unknown types are ignored. Times are Unix milliseconds.

**Handshake (v2, mutual challenge-response).** The code never crosses the network. Each side proves it knows the code with `HMAC-SHA256(key = code, msg = "role:n1:n2")`, as lowercase hex. `n1` and `n2` are 16 random bytes, as 32 hex characters. The player checks the Pixel's proof before it trusts anything, so a network that isn't the paired Pixel gets nothing and can inject nothing. The Pixel checks the player's proof the same way. After 5 failed proofs it refuses every connection for 10 minutes. Nothing else is sent before `ok`.

```
P→X {"t":"hello","v":2,"n":"<n1>"}
X→P {"t":"chal","n":"<n2>","mac":"<HMAC(code, "pixel:n1:n2")>"}
P→X {"t":"auth","mac":"<HMAC(code, "player:n1:n2")>"}      (only if the Pixel's mac is right; else the player drops the socket)
X→P {"t":"ok","v":2,"device":"Pixel 8a"}                   or {"t":"bad"}, then close
```

**Limits.** Someone on the Pixel's hotspot who records a handshake could brute-force the 6-digit code offline. Messages after `ok` aren't individually authenticated. Both attacks need a device on the Pixel's own WPA2 hotspot. A PAKE and per-message MACs would close them; they aren't worth the code for one car (YAGNI). A `token` from the Pixel is accepted only while the car has no bot token, so it can never re-point an existing Telegram link.

**Pairing.** The player makes a random 6-digit code once and shows it once (System › Pixel). Uvin types it in the Link app. Both keep it in private prefs. A new code on the player means pairing again.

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
| `pong` | | the reply to `ping` |

**Player → Pixel**

| `t` | Fields | Meaning |
|---|---|---|
| `listen` | | Listen once with the Pixel's on-device `SpeechRecognizer`, then reply `heard` |
| `ask` | `id`, `q`, `ctx` | A question for Captain Aqua (Gemini), then reply `answer` |
| `ping` | | Every 10 s. A side that hears nothing for 30 s closes the socket. |

## Captain Aqua (Gemini, free tier)

- **Request:** REST `generateContent` on `gemini-flash-latest`, with the key as the `x-goog-api-key` header and no `X-Android-*` headers. The key is bound to a service account and works only with the Gemini API. 3 s connect timeout, 10 s read timeout.
- **Billing:** the project has none, and it is never linked.
- **Privacy:** free tier, so Google may use prompts to improve its products. `q` and `ctx` never carry coordinates, the plate, names, phone numbers or Bluetooth addresses. `ctx` holds a place name at most, plus trip facts (ETA in minutes, speed band, weather words).
- **On 429, offline or any other error:** no retry. Reply `answer` with `text: null` and `err` set; the player speaks a built-in offline line.
- **No Grounding with Google Maps:** it is paid tier only.

## Secrets on the Pixel

The Gemini key and the bot token arrive through the Link app's setup screen. Each is one adb intent extra, or typed. They're kept in the app's private prefs and never logged. This is the same pattern as the bot token on the player.

```bash
adb -s <pixel> shell am start -n com.iamuvin.copilot.link/.SetupActivity --es gemini_key "$(security find-generic-password -s aqua-one-gemini -w)"
```

## Player side

- Use a Pixel `fix` under 3 s old as the speed source `pixel`, ahead of the player's own GPS. Otherwise fall back silently.
- Show the Pixel's battery on the boarding tile and warn once at 20%.
- Take place names from `place`, which replaces TomTom reverse geocoding once it works.
- Take altitude from `baro`.
- Feed `imu` into the flight score and the cabin's smooth or turbulence.
- If no Link answers 20 s after boot, show a full-width "Connect Pixel" card that opens the Wi-Fi panel.
- **Mock location:** with the developer option "Select mock location app" set to Aqua One, the player feeds Pixel fixes to Android's GPS provider so Google Maps on the player gets them [UNVERIFIED on this head unit]. It removes the test provider as soon as the Pixel goes away.
