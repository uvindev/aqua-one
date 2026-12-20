# Master prompt: IAMUVIN Airlines redesign and the Pixel 8a hub

Uvin's brief of 2026-12-20 (08:56), with his same-day update on Gemini folded in. Other sessions start here. The repo is public, so this copy carries no plate, emails, Cloud project IDs, Bluetooth addresses or LAN IPs.

Uvin approved a full redesign plus a Google Pixel 8a as the car's internet and sensor hub.

- **Design:** three screens, the source of truth, copied to `docs/design/` (`Main.dc.html` boarding, `Announce.dc.html`, `InFlight.dc.html`).
- **Mini App:** the Telegram Mini App was redone in PR #1 on gh-pages. Don't edit gh-pages `app/` until it's merged, then pull first.
- **Rules:** CLAUDE.md still applies (KISS, platform APIs, offline core, read-only toward the car, 3 s network timeout). Rule 6 is replaced by the IAMUVIN Airlines look.

## Decisions (Uvin, 2026-12-20)

- **Map card: yes.** It was removed on 1 Dec and comes back, on the parked screen only.
- **Boarding music** is YouTube Music on the Pixel, played to the car over Bluetooth and controlled from the media card (AVRCP). There's no bundled track and no Android Auto projection: projection would turn the player's Wi-Fi into an access point and drop the hotspot, like CarPlay.
- **Gemini runs on the free tier.** The Cloud project has no billing, and billing is never linked. See "0.9" below.

## 0.8.0 car screen redesign (released 2026-12-20)

1. **Docs:** update `docs/DESIGN.md` and CLAUDE.md rule 6 to "IAMUVIN Airlines", and log the decision in `tasks/lessons.md`.
   - **Font:** Exo 2 400/500/600/700 (OFL), from `@fontsource/exo-2`, converted to TTF with fonttools, in `res/font`. Instrument Serif and Schibsted Grotesk are removed.
   - **Background:** a 155° gradient `#0A1430` → `#11255A` → `#1A3B78` → `#0D1B42`, plus a soft light at the top right. It is drawn once as a static drawable.
   - **Cards:** glass. Fill `rgba(150,180,235,.17)` at the top fading to `rgba(110,140,205,.09)`, 1 dp stroke `rgba(255,255,255,.11)`, 18 dp radius. Android 11 has no live blur; the background never moves, so translucent fills look the same.
   - **Text:** `#FFFFFF`, secondary `#C9D5EE`.
   - **Colours:** cyan `#45C8F5`, selected `#4C6FFF`, gauge gradient `#2FE6A0` → `#45C8F5` → `#9180FF`, amber `#F5C76B`, red `#F0506E`.
   - **Orange** `#F7931A` only for the IAMUVIN mark, speaking or listening, and alerts.
2. **Boarding screen** (parked), 1280×720:
   - **Left rail, 76 dp:** Home, In flight, Navigate, Trips, Messages, Weather; Settings at the bottom.
   - **Top bar, 56 dp:** clock, date, "Ask Captain Aqua" voice pill, day/night toggle (auto from headlights), bell with the HQ count, avatar.
   - **Grid:** columns 320 | rest | 320, rows 220 | rest.
   - **Left card** (both rows): car cut-out, greeting, 200° gradient speed gauge, 3 stats (today km, flight score, altitude), 2×2 tiles (Pixel battery, GPS source, hotspot, next service), and a flight phase strip BOARD TAXI FLIGHT ARRIVE.
   - **Middle top:** media card and weather card.
   - **Right top:** Captain Aqua card with an announcements switch, an ETA ring and 4 destination buttons (Home, Office, Fuel, Parked).
   - **Middle bottom:** boarding pass (DEP and ARR codes, depart, flight time, arrive, route) and an 8-icon app grid.
   - **Right bottom:** live map card. It uses a Maps Static API image (dark style, `HttpURLConnection`, parked only, a tap opens Google Maps). Whether an Android-restricted key works for Maps Static is [UNVERIFIED]: test it first.
3. **Announcement overlay:** a lit FASTEN SEAT BELT sign, the captain's line, the transcript, orange voice bars, Skip and "Cleared for take-off".
4. **In-flight screen:**
   - Big 240° gradient gauge, limit sign and road name.
   - Flight progress: DEP → ARR, arrive, time left, distance.
   - Cabin card: altitude, score, smooth or turbulence, the last captain note.
   - Media.
   - Glance rules stay: only the speed number animates.
5. **Car frames with transparent backgrounds:** copy the 7 cut-out day frames from gh-pages `app/car/` once PR #1 is merged. Cut the `_lights` frames and `car_270` the same way: rembg model `isnet-general-use`, keep the 960×540 canvas, fill holes in the mask, keep only the largest blob. The cut step lives in `tools/spin`.

## 0.8.x Pixel 8a: "Aqua One Link"

A new module, package `com.iamuvin.copilot.link`, platform APIs only.

1. **Connection,** tried in this order, one at a time:
   - a) Instant hotspot, settings only, no code: sign the player into Uvin's Google account, turn on Bluetooth, turn on cross-device services on both devices. Record the result in HARDWARE.md.
   - b) If that fails: the Pixel hotspot always on, with "Turn off hotspot automatically" off. The player saves the network.
   - If the player has no Pixel link 20 s after boot, show a full-width "Connect Pixel" card that opens the Wi-Fi panel.
   - "Car on" means the player's socket is connected. It never depends on charging.
2. **Link:** one foreground service (type location), started on `BOOT_COMPLETED`.
   - Permissions: `ACCESS_BACKGROUND_LOCATION`. Target SDK 37, so also `ACCESS_LOCAL_NETWORK`.
   - `ServerSocket` on port 7014. The player connects to the Wi-Fi gateway IP.
   - Protocol: newline-delimited JSON.
     - Pixel → player: `fix {lat,lon,acc,spd,brg,alt,ts}` at 1 Hz, only while the player is connected; `bat {pct,chg}`; `imu {ev: brake|bump|corner, g}`; `place {name}`; `baro {alt}`.
     - Player → Pixel: the mutual HMAC handshake in `docs/LINK.md` (v3: `hello`, `chal`, `auth`, `ok`; the secret never crosses the network; every later line AES-256-GCM sealed), then `listen`, `ask {q,ctx}`.
   - Pairing: the player shows a QR code once (`aquaone-link://pair?k=<256-bit secret, base64url>`); the Pixel camera opens the Link app, which asks Uvin to confirm.
3. **Player side:**
   - Use the Pixel fix when it is under 3 s old, else the player's own GPS.
   - Register as a mock location provider so Google Maps on the player gets the Pixel GPS ([UNVERIFIED] on this head unit).
   - Place names come from the Pixel's `android.location.Geocoder` (free, no key). Remove TomTom once that works.
   - Show the Pixel battery and warn at 20%. If the Pixel goes away, fall back to the old behaviour silently.
4. **Secrets:** they reach the Pixel's Link app through its setup screen. Each is one adb intent extra (or typed by Uvin), stored in the Link app's private prefs and never logged. This is the same pattern as the bot token on the player.
   - The Link app sends the bot token to the paired player once.
   - Secrets never go in the repo, an APK, logs, commits or chat.
5. **Pixel setup,** recorded in HARDWARE.md: battery limit at 80%, hotspot auto-off off, Battery Saver and Data Saver off, vent mount, and out of the car when parked in the sun (45°C limit).

## 0.9 airline layer and Captain Aqua

1. **Flight phases:**
   - board: car on and parked.
   - taxi: under 15 km/h for the first 2 min.
   - flight: moving after that.
   - arrive: stopped over 60 s within 150 m of the destination, or parked.
   - Put the phase in the snapshot as `fp: board|taxi|flight|arrive` (the Mini App in PR #1 reads it; add it to the snapshot once PR #1 is merged, so `tools/qa/snapshot_keys.py` passes).
2. **Sounds, all original:** a two-tone chime generated in code with `AudioTrack`; boarding music from the Pixel (above). No airline's chime or music.
3. **Announcements** through the existing TTS (en-GB voice), each with a template that works offline:
   - welcome ("Welcome aboard IAMUVIN Airlines, flight UV" plus the plate's digits)
   - briefing (destination, Google traffic ETA, weather, "please fasten your seat belt")
   - turbulence on a hard bump: once per trip, with a setting to turn it off
   - cruising altitude when the barometer crosses 500, 1000 or 1500 m
   - arrival: flight time and score, then the boarding pass to the Trips topic
4. **Gemini runs on the Pixel, on the free tier:**
   - REST `generateContent` with the current Flash model.
   - **The key:** kept in the Mac Keychain under service `aqua-one-gemini` (tested: HTTP 200 on `models.list`). It reaches the Pixel through the Link app's setup as one adb intent extra. It's stored in private prefs and never logged.
   - **How it's sent:** as the `x-goog-api-key` header. The key is bound to a service account, so Google allows no Android app restriction; it works only with the Gemini API. No `X-Android-*` headers.
   - **Billing:** the project has none, and it is never linked.
   - **Free tier means Google may use prompts to improve its products.** A prompt never carries coordinates, the plate, names, phone numbers or Bluetooth addresses: a place name at most, with trip context only.
   - **On 429 or any error:** no retry loop. Captain Aqua speaks a built-in offline line.
   - **No Grounding with Google Maps:** it is paid tier only, so it is dropped from the plan. Nearby questions are answered from the Pixel's own Geocoder place names, or with the offline line.
   - **Destination:** `READ_CALENDAR` for the next event with a location within 3 h.
   - **"Ask Captain Aqua":** the player sends `listen`, the Pixel's on-device `SpeechRecognizer` turns speech into text, Gemini answers, and the player speaks the answer.
   - **Vosk stays on the player** for the fixed offline commands, so core voice works without the Pixel.

## Later, not now

The OBD-II Bluetooth adapter on the Pixel (read-only), and camera-based sign and vehicle detection.

## Dropped

Putting the live keys in the HQ card's startapp link: anyone can forge `start_param`. Opening the Mini App once from the bot chat stores the keys, and after that the card goes live.

**Done means:** it builds, it's installed on the player, and there's a photo of the real screen. One commit per logical change.
