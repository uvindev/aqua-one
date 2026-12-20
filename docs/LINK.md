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

**Handshake (v3), on every connection.** Plain JSON lines, each at most 4 KB (longer drops the connection), the whole handshake within 5 s in total (not per read). A line with more than 32 `[` or `{` is refused unparsed: `org.json` recurses, and deep nesting could overflow the stack.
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
- It binds to the hotspot interface's IPv4 address only, never `0.0.0.0`: the first up, non-loopback, non-point-to-point interface with a site-local IPv4 that belongs to none of the phone's own networks (Wi-Fi, cellular, VPN). No such interface, no server.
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

The Gemini key and the bot token arrive only as adb intent extras to the Link app's setup screen, one extra each; there is no field to type them into. They're wrapped with the Vault's Keystore key (StrongBox, TEE fallback) before they reach private prefs, and never shown or logged. The player does the same with its bot token.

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
