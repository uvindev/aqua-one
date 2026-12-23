# SPEC: Aqua One

Get in, and the car greets you by name, runs a pre-flight check out loud, and shows your own Aqua turning on a dark, quiet stage. While you drive, the screen stays calm and the co-pilot speaks only when something changes.

**Core** means the feature works with no internet.

## M0: Foundation and diagnostics

| Feature | Acceptance |
|---|---|
| Gradle project per `CLAUDE.md`, with fonts bundled | `./gradlew assembleDebug` is green and installs over ADB Wi-Fi |
| Diagnostics log on the System screen (see `HARDWARE.md`) | The in-car test is run and its results are written into `HARDWARE.md` |

## M1: First Light (core)

| # | Feature | Behaviour | Acceptance |
|---|---|---|---|
| 1 | Auto-launch | Aqua One is the default Home. A boot receiver starts it if "display over apps" is granted. | Cold boot reaches Aqua One within 3 s of Android home. An ACC off/on cycle returns to Aqua One. |
| 2 | Start-up sequence | 1. The IAMUVIN mark fades in (2.3 s). 2. The car photo fades up. 3. The voice speaks the greeting and pre-flight check (see Voice). | It runs on boot and on wake after more than 2 min off. It never runs when you come back from another app. |
| 3 | Cockpit home | Shows the greeting, date, spoken caption, car, plate chip (from setup: `CAC 7014`), clock, weather, speed card, next turn, music, tiles (Navigate · CarPlay · Music · Apps) and the voice bar. | Everything fits 1280×720 with no clipping, and touch targets are at least 44 dp. |
| 4 | Glance mode | At 10 km/h or more, the date, caption, weather and tiles hide. They return after 5 s stopped. | Tested on a drive. |
| 5 | Night cockpit | Between 18:15 and 06:15, the car shows lights on, the background goes deeper and text turns amber. | The switch happens at the boundary times. |
| 6 | Voice commands | Tap the voice bar and speak. The offline grammar is in Voice. | Every command in the M1 grammar works with Wi-Fi off. |
| 7 | Passenger welcome | "This is Nimal" or "Say hello to Nimal" gets a spoken welcome. The name is not stored. | The name is gone after a restart. |
| 8 | CarPlay | The phone-link app (ZLINK, CarbitLink and so on) is found by label. It gets a tile and a voice command. If there's none, the tile is hidden. | Tested on the player. |
| 9 | Apps drawer | A grid of every launchable app. | It opens in under 500 ms. |
| 10 | System screen | Long-press the clock. It holds setup actions, diagnostics, hard reset, factory reset and the footer. | — |
| 12 | Self-update | System › Check for update installs the newer APK from `car.uvin.dev` (see `ARCHITECTURE.md`). | A 0.1.0 → 0.1.1 update installs on the player with no ADB. |
| 13 | First-run setup | Asks for the driver name, plate and call sign, and stores them in prefs. Nothing personal is built into the APK. | A fresh install asks. A hard reset asks again. |
| 11 | Hard reset (local) | Hold, then confirm. It calls `ActivityManager.clearApplicationUserData()`. | Afterwards, the app starts as on first install. |

## M2: Senses and the real car

| # | Feature | Behaviour |
|---|---|---|
| 1 | Real car stage | Your own Aqua with plate CAC 7014: 8 studio angles at 45° from Nano Banana, swipe snaps between them with a crossfade (see `DESIGN.md`). It spins once at start-up. Say "show me the car" to spin it. A 72-frame walk-around spin is the later upgrade. |
| 2 | Lights state | `_lights` frames for views 1, 2, 3 and 6. Shown when the headlights are on (by time until the M0 signal is known). |
| 3 | Headlight signal | Uses the source found in M0. It drives the lights state and the night cockpit. The time rule becomes the fallback. |
| 4 | Steering voice button | A steering key, if one reaches the app, starts listening. |
| 5 | Trip log | SQLite. A trip starts at the first speed above 5 km/h after power-on. It ends at power-off or after 10 min stopped. A point is saved every 5 s. |
| 6 | Landing report | Spoken at the end of a trip: "Welcome to Kandy. 116 km, 2 hours 41. Fuel about Rs 2,900. Parked spot saved." |
| 7 | Callouts | Speed limit chime. Long descent → "Select B". Rain where you are. Arrival time slipped (read from the Google Maps notification). Night drive check-in every 15 min after 23:00. |
| 8 | Fuel and money | Log fuel by voice: "Fuel, 5000 rupees". Real km/l from GPS distance, cost per km, estimated km left. |
| 9 | Reminders | Revenue licence, insurance, emission test, and service by km. Spoken in the pre-flight check when due within 14 days or 500 km. |
| 10 | Hazard memory | Say "mark hazard" or press and hold the car. You get a warning 300 m before the spot next time. |
| 11 | Valet mode and PIN | A 4-digit PIN protects System. Valet mode hides history and home and locks System. |
| 12 | Sinhala | Sinhala TTS voice and Sinhala commands (needs internet for recognition). |
| 13 | Premium voice pack | Fixed lines pre-rendered with a neural voice and played offline (see Voice). |

## M3: Phone link and brain (needs the ThinkPad server)

| # | Feature | Behaviour |
|---|---|---|
| 1 | Pairing and sync | One-time code to pair the player and the server. The outbox flushes every 60 s when the player is online. |
| 2 | Parked spot | The server marks the car parked when updates stop and sends a Telegram message with a map link. This works at home and at work too. |
| 3 | Send to car | Share a place to the bot. At the next start, the screen asks "Go to X?" |
| 4 | Live share | A link family can open in a browser to see the car's location and ETA. Expires after the trip. |
| 5 | Driver report | When someone else drives, Telegram gets the route, top speed and harsh braking. |
| 6 | Arrival ping and departure advisor | "Uvin is 5 min away." In the morning: "Leave by 7:50 to reach the office by 8:30." |
| 7 | Ask the car | Free questions in English or Sinhala, answered by Claude with tools over the trip log, fuel, reminders, weather and traffic. |
| 8 | Voice notes | "Note: call Kevin about the invoice." It's transcribed and sent to Telegram. |
| 9 | CarPlay overlay | A floating co-pilot bubble over CarPlay showing speed and callouts. |
| 10 | Expressway mode | Detects entry and exit, counts down to your exit, shows the toll. |
| 11 | Aqua Wrapped | A monthly summary card with km, places, most-driven road, fuel cost and smoothest drive. |
| 12 | Trip replay and eco ghost | Replay any trip on the map. Race your smoothest run on the same route. |
| 13 | Range planner | On long trips, names the last fuel station on the route before the tank runs low. |
| 14 | Hard reset (full) | Local wipe, then the server deletes the car's data and the Telegram link is removed. |

## M4: Car data (needs add-on hardware, see `HARDWARE.md`)

| # | Feature | Needs |
|---|---|---|
| 1 | Hybrid battery doctor: weekly block-voltage test, trend, early warning | Bluetooth OBD |
| 2 | Exact fuel litres, engine and inverter temperatures, EV mode, 12V watchdog | Bluetooth OBD |
| 3 | Fault codes read and explained in plain English or Sinhala, never cleared | Bluetooth OBD |
| 4 | Passenger door opens → "Good morning, welcome aboard" | CAN box or OBD door data |
| 5 | Theft alerts, live tracking, phone control while parked | ESP32 + 4G + GPS box |
| 6 | Tyre pressures on the car stage | Bluetooth TPMS |

## M5: Product

- A car catalogue: one 3D model per car type, recoloured, with the customer's plate, rendered in 360°.
- Licence keys, payment, and activation per player.
- Sinhala, Tamil and English UI.
- PickMe/Uber mode: daily km, fuel cost, profit after fuel.
- A shared hazard map built from every user's marks.
- A commercial weather licence (Open-Meteo paid tier).

## Voice

**Persona.** The call sign is Aqua One, and the owner can rename it. The voice is calm and British English, with a pilot's brevity: two short sentences at most while moving. It ducks the music and never talks over Google Maps. If a Maps notification changed in the last 3 s, it waits.

**Start-up pre-flight check.** Each line is spoken only when it has content.

> Welcome to IAMUVIN Toyota Aqua. Good {morning|afternoon|evening}, {name}. It's {7:41 AM}, {Tuesday, 1 December}.
> Outside it's {29} degrees and {cloudy}. {Rain is likely in the next few hours.}
> Your Aqua, {plate}, is ready. GPS is {locked|searching}{, and Telegram is connected}. {You've driven 12 kilometres today.}
> All systems go. Where would you like to go?

Then it listens: a place navigates there, "home" goes home, "not now" ends it. It waits up to 3 s for the weather. The voice says "I am Uvin" for IAMUVIN and spells the plate. Fuel and battery lines arrive with OBD (M4); nothing is spoken that the car can't measure.

**Telegram, direct (added 2026-12-01).** No server needed: paste the @BotFather token in System › Link Telegram, then send `/start <code>` (the 6-digit code on the car screen) from a private chat within 10 minutes. Only that account, in that chat, is obeyed. `/status`, `/where`, `/say <text>` (spoken in the car), `/go <place>` or a shared location (waits on the route card, tap to go). The car sends "is on" at start-up and "Parked" with a map link at power-off, queued while offline. `/app` brings up the Mini App button (below).

**Mini App (added 2026-12-01, v0.4.0).** Still no server. Every message the car sends carries one persistent keyboard button, "Open Aqua One", that opens `https://uvindev.github.io/aqua-one/app/#s=<snapshot>`, a static page on the `gh-pages` branch (`app/`). The snapshot is base64url JSON in the URL fragment, so GitHub never sees it; its keys are in `tasks/todo.md` › Now. The car also points the chat's menu button at the same URL, at most once a minute. `/app` summons the button.
- **Shows:** the car stage (drag to turn), live state, speed arc, today's km and drive time, a compass with the heading, coordinates with an Open in Google Maps link, and the waiting destination or next turn. A snapshot older than 10 minutes says so.
- **Actions** (only when opened from the keyboard button, because Telegram's `sendData` works only there): Go to…, Take me home, Say…, Spin the car, Read the briefing. They reach the car as `web_app_data` through the same poll, and the same linked-chat and linked-user checks apply. `go` waits on the route card like `/go`; text is capped at 200 characters. Opened from the menu button, the page is read-only.
- **Freshness:** the keyboard button holds the snapshot from the car's last message; the menu button's is at most about a minute old while the car runs.

**Voice.** A female en-GB Google TTS voice, chosen by measured pitch: `en-gb-x-gba` (230 Hz), then `fis`, then `gbc`. System › Co-pilot voice cycles them with a sample line. Speech rate 0.95 for road noise.

**Driving guidance (added 2026-12-01).** While Google Maps navigates, Aqua One speaks each new manoeuvre once ("In 800 metres, turn right onto Galle Road"), then "Turn right now" inside 120 m, then "You've arrived". Mute Maps' own voice so the two don't overlap. Guidance skips the 3 s Maps wait; other speech waits only after a new manoeuvre, not after distance updates.

**Under CarPlay (added 2026-12-01).** Aqua One keeps working when the iPhone connects. A foreground service holds GPS and the voice, a co-pilot pill floats over CarPlay (tap to talk, hold to return), Google Maps navigates underneath on offline maps, and she speaks the turns over the music. Details and the in-car test: `HARDWARE.md` › Under CarPlay.

**Aqua One HQ (added 2026-12-01).** The Telegram group "Aqua One HQ" (forum topics), bot @AquaOneHQ_bot. Uvin sends `/link` once in each topic; only his user id (from the private link) is obeyed.
- Launcher: a pinned dashboard card (driving or parked spot, fuel, last trip, next reminder), edited at most once a minute. Its button opens the Main Mini App with `startapp=<snapshot>` (≤512 chars, with a nonce). From there, actions go to the private chat as `/start <action>_<nonce>[_<text>]`; the car refuses a missing or stale nonce.
- Parked: a Telegram live location while a trip runs, stopped at park with a final pin.
- Trips: the landing report. Alerts: starts between 23:00 and 05:00, speeding (above `speed_alert`, default 100 km/h, for 10 s, once a trip), hazard warnings (marked by "mark hazard" or holding the car; warned within 300 m).
- Fuel & Costs: `/fuel 5000 [litres]` gives cost per GPS km, and km/l when litres are given. Service & Reminders: `/remind oil 5000km | insurance 12m | licence 2027-03-15`, `/done oil`; anything due within 14 days or 500 km is spoken in the briefing.
- Voice Notes: text posted there is read out at the next start. System: version, update and crash messages, `/version`, and `/wipe` (the car shows a code on screen; `/wipe <code>` within 2 min erases; a wrong code cancels).

**Command grammar (0.7.0, offline, Vosk grammar mode).** The recogniser only hears these phrases and the saved place names; anything else comes back as "[unk]".

| Says | Does |
|---|---|
| "take me home" · "go home" · "home" | Navigates home (Google Maps) |
| "navigate to / take me to / go to X", or just "X" | Navigates to the saved place X. Not a saved place: "Open Google Maps to search." and Maps opens |
| "save this as home" | Saves the GPS position as home (other places: Navigate › Save this spot, or the Mini App) |
| "open car play" · "phone link" | Opens the player's wireless CarPlay |
| "play" · "pause" · "next" · "previous" | The active media session (the iPhone over Bluetooth) |
| "what time is it" · "how fast" · "weather" | Speaks the answer ("how fast" says when there's no GPS speed) |
| "what road is this" · "which road" | Road name and mapped limit (OSM, online) |
| "limit fifty" · "limit seventy" · "limit hundred" | Sets the limit chip |
| "status" · "good morning" | Time, weather, GPS, Telegram, today, next reminder |
| "say hello" | A short welcome line; a guest by name is welcomed only from the Pixel app (Guest welcome, below) |
| "show me the car" · "mark hazard" · "open settings" · "who are you" | As before |
| "not now" · "no" · "cancel" … | Ends "Where to?" |

**Intent table (1.0 Part G).** The grammar above is now one table, `Intents.kt` › `Intents.ALL` (id, fixed phrases, keyword rules, prefixes that take words, parked flag). `MainActivity.handle(text, open)` → `Intents.match` (lower case, punctuation and filler gone: please, captain, hey, aqua, the, my, can/could/would you; exact phrase → prefix → saved place → keywords) → `doIntent(id, arg)`, one dispatch for the car's voice, the Pixel's `talk` and `heard`, and Gemini's pick.
- **Vosk grammar** = `Intents.grammar(places)`: every fixed phrase, and each place alone or after navigate to, take me to, go to. The prefix intents that take any words (`reply …`, `take me to <any road>`) work from the Pixel's open recogniser only.
- **Every intent ends in a spoken reply.** New since 0.9: "how long" / "when will we arrive" (minutes left on the route), "where did I park" (the parked spot's place and age), "where am I", "trip report", "briefing", "mute captain" / "be quiet", "unmute captain" / "speak again", "read messages" / "read it" / "reply <words>" / "yes", "what does that sign say" (the Pixel's camera to Gemini), "speak sinhala" / "speak english", "show the map" / "close the map" (the live map full screen, below) and "open cinema" (YouTube, parked), and "play", "pause", "next", "previous" now say what they did.
- **Parked intents** (`Intent.parked`: open settings, show me the car, cinema) are refused at 5 km/h or more with "That's available when we're stopped."
- **"Where to?"**: "cancel" and every not-now phrase end it; during a Crash Call countdown "cancel" cancels the crash first, from any listen.
- **No match.** From the Pixel and online: `ask` to Gemini with the intent ids; a JSON answer `{intent, arg, say}` with a known id runs through `doIntent` (same moving rules; never "yes", so a message reply always needs the driver's own yes, and never "save this as home"), else its `say` (JSON is never read aloud). Offline, or Vosk: "I didn't get that. Try: take me home, weather, or where am I."
- **No repeats.** A non-safety line identical to one spoken in the last 60 s is dropped, unless it answers a command just given (the driver asked again). A new greeting replaces a greeting still waiting.

**Mute (1.0 C2).** "mute captain" or the Pixel's `mute` sets prefs `mute`: Captain's own lines stop (message arrivals, cabin calls, Telegram notices, the greeting, a sign limit). Safety lines (speed, hazards, potholes, flooding, crash, fatigue, distraction, siren, collision), turn instructions, and the answer to anything the driver asks (a command, a read message, a welcome) still speak. The snap carries `mu`.

**Guest welcome (1.0 Part H).** One way in only (Uvin, 2026-12-22): the name is typed in the Pixel app while parked and arrives as the `welcome` act. There is no car keyboard, voice intent or Telegram `/welcome`. `Welcome.cleanName` (letters of any script, ≤ 30), then `Welcome.script` with the hour, the owner's name, the flight number, where we are, the weather (under 2 h old), and the destination with minutes when a route is planned; always "welcome aboard". The name is used for that one announcement and dropped: no prefs, no list, no "welcome back" (CLAUDE.md's passenger rule; the unreleased build's prefs `guests` is removed at start). It opens with the cabin bell and shows the announcement card when parked. The name is never logged, put in a snap or sent back to Telegram.

**Messages (1.0 Part I, car side).** A Pixel `msg` shows "Message from X. Tap to read." on the route card and says "Message from X on WhatsApp." once per sender per 2 min (muted: the card only). "Read it", "messages" or a tap sends `msg_read`; the text (`msg_text`) is spoken as "X says: …" and never stored or logged. "Reply on my way" asks "Send 'on my way' to X?"; only "yes" within 30 s sends `msg_reply`; then "Sent." or "Couldn't send it."

**Pixel alerts (0.10, car side).** `alert` lines, each kind at most every 10 s (`AlertGate`): fatigue 2 the chime, then "Wake up! Pull over when it's safe."; fatigue 1 "You look tired. Time for a break." then "The nearest stop is Office, 2.4 kilometres." (the nearest saved place or Home by straight line; that second line stays English); distract "Eyes on the road."; siren "Emergency vehicle nearby. Please make way." (speech ducks the music); fcw the chime, then "Watch out! Vehicle ahead."; sign "Speed limit 60.". All but the sign line are safety lines and speak when Captain is muted. The lines are the keys of `Sinhala.kt`, so they switch to Sinhala with the language. **Sign limit:** `sign {v}` (20–150) is remembered with the OpenStreetMap way id (`Roads.Road.id`) even when muted; `limit()` = the road's mapped limit (fresh, 2 min), else that sign while the way id is unchanged, else the chip. A new way clears it. The car never acts on an alert beyond that.

**Live map (1.0 B1).** One Maps SDK `MapView` (lessons.md 2026-12-22: the library and the 1 Hz map exception), created in code once the start-up greeting ends or 8 s after the first frame, whichever comes first (logged as `map: created in N ms` and the start mark `map`), never in the layout. It sits in a box (`mapBox`) laid over the boarding Live location card (`mapSlot`), the in-flight map card (`mapSlotFlight`, where the Cabin card was: altitude, score and air are now one line under Flight progress, the caption under the map), or the whole screen; the same view throughout, resized, never reparented, with its lifecycle forwarded by hand. Satellite with road names, traffic on, POI and transit styled off, no my-location layer. Our car marker (a flat arrow turned to the heading), the destination marker at the flight's coordinates and the route line from Google's encoded polyline (`LiveMapRules.decode`).
- **Follow:** each accepted fix, at most once a second, `moveCamera` (never `animateCamera`) to the car at `LiveMapRules.zoom` (17 / 16 / 15 by speed), tilt 45° from 5 km/h, heading up above 10 km/h. A finger drag stops following (`LiveMapRules.Follow`); a 64 dp Re-centre shows on the card; following resumes on a tap or 10 s after the drag. At 5 km/h and up the pinch-zoom, rotate and tilt gestures are off (set each second in `mapSecond`); the drag and our + and − stay.
- **Full screen:** a tap on the map or the card's open button, or "show the map". 64 dp Back (and the Back key), zoom + and − (`moveCamera`; kept as an offset on the speed zoom while following), Re-centre, Satellite/Road; the speed top right; a destination sheet (name, minutes, km left, traffic) with Go (Google Maps) and Clear (ends the flight).
- **Parked only:** a long-press drops a pin with Go here (the flight to "lat,lng", "Dropped pin", then Google Maps) and Save place (the Save this spot dialog: a keyboard, dismissed when the car moves; the name "home" moves Home, as in Save this spot). Moving removes the pin.
- No key in the build (`BuildConfig.HAS_MAPS_KEY`): the card says "This build has no Maps key" and there is no map. The Maps Static image, its 100-a-day count (`map_day`, `map_n`, deleted at start) and its use of the Routes key are gone.

**Cinema (1.0 B2, video parked only).** A Cinema tile in the apps grid and More › Cinema, enabled under 5 km/h; "open cinema" by voice (parked); a Pixel `yt` (parked). It opens the YouTube app (its launch intent, else its Play Store page), or a video id as `vnd.youtube:ID` (else the watch page), never a URL from outside. `CinemaGuard`: armed when YouTube opens; fed the speed every second; at 8 km/h or more for 3 s, if YouTube still has a media session, it pauses it (notification access), brings the cockpit to the front, and, if it was playing, says "Video paused while we're moving." once a flight; YouTube closed meanwhile: nothing (without notification access the cockpit comes back anyway). A trip end disarms it unless Cinema was opened during that stop (it guards the next drive); car off always disarms it. Opening YouTube from the app drawer while moving isn't guarded.

**Smart destinations (1.0 B3).** Each trip of 200 m or more logs its end (wall time, last position) in prefs `trip_ends` (newest 200, private, never logged or sent), only with a real clock. The first two destination chips are `SmartDest.rank` for now (places reached most within 150 m, on this weekday, ±90 min, last 60 days; then Home, Office, the rest by name), refreshed at start, each minute and after a trip end or a saved place. Home and Office keep their icons; any other place shows its airport-style code (Galle Face → GLF). One tap plans the flight (briefing with Go). Fuel and Parked stay.

**Connected (1.0.0 final C1, car side; the wire is `docs/LINK.md` › 1.0.0 final).** Each part has its own switch in System › Features, on by default.
- **Fast link** (`link_fast`). A ping every 2 s with `ts`, the first 2 s after `ok`; `pong {ts, px}` gives the round trip and the clock offset (median of the last 8, `ClockSync`). Dead after 6 s without a line (read timeout; the pinger closes the socket as a backstop). Reconnect backoff 0.5, 1, 2 s, capped at 2 s (`Backoff`). Commands (`listen`, `ask`, `look`, `msg_read`, `msg_reply`, `crash_cancel`; `media` when Part 2 adds it) go through `PixelLink.command`: a random 16-hex `cid`, resent with the same cid at 1.25, 2.5 and 3.75 s until acked, none after 5 s, across a reconnect (`Resend`), and only to a Pixel that has shown it acks. A Pixel `act` with a cid is acked at once and runs once (`CidSet`, the last 64); the same act (a + q) from the Pixel, Telegram or the Mini App runs once within 3 s (`ActDedupe`, in `fromApp`; a repeat answers "Already done."). Off: the 10 s ping, 30 s and 0.5 to 4 s of before, no resends; acks and the cid set always run. Telegram's `/say` and `/go` text commands don't go through `fromApp` and aren't deduped.
- **Wi-Fi locks** (`wifi_lock`). Low latency (API 29+) and high perf, both taken while the cockpit is resumed with the screen on, released at ACC off, `onPause` and destroy. Logged `wifi lock: low latency + high perf (API 30)`; `isHeld` is all Android tells, so the radio's real mode is [UNVERIFIED] on the player.
- **Connections** (`conn_dot`). System › Diagnostics › Connections: Pixel round trip, Internet (validated), Telegram (last answer), Live (last broadcast and result), Bluetooth audio (the A2DP sink's device name, on screen only), Wi-Fi band and link speed, the lock. The link tile's dot is the one cockpit dot: grey (no Pixel paired), green (all up), amber (some down), red (the Pixel down). The Wi-Fi going while the car is on and another app is in front, with a phone-link app installed, sets "CarPlay has the Wi-Fi" on the link tile until the Wi-Fi returns [UNVERIFIED: CarPlay that starts by itself]; the Wi-Fi callback then wakes the link at once and logs `link: up N ms after the Wi-Fi came back` [UNVERIFIED on the player: the emulator's debug host skips the gateway].
- **Telegram outbox** (`tg_expire`). In order, as before; each line is stamped when the clock is trusted, and over an hour old is dropped at flush, except kept lines: the Alerts topic (safety) and the crash report. Unstamped lines always go. **Live** (`live_retry`): a failed broadcast is retried once after 1 to 3 s of jitter (the tick only, not the car-off send); Diagnostics shows "Live last sent".
- **Self-test** (`selftest_auto` for the automatic run). System › Diagnostics › Run self-test, and once after every car start, 30 s after link up, only if parked then. Lines: Pixel round trip (median of 10 pings, pass under 50 ms), reconnect after a forced close (pass under 3 s), Wi-Fi band, speed and lock, an H.264 hardware decoder and its low-latency feature, Bluetooth audio connected with now-playing metadata, audio focus at the last spoken line with the duck watch's last verdict, Telegram `getMe`, a Live broadcast's HTTP code, the Pixel's thermal status and vision fps (from `stat`). On a worker; a fail only reports. The lines go to Diagnostics and the log, one summary line to HQ › System.

**Music, Pixel and smooth (1.0.0 final C2, car side).** Each has its own switch in System › Features, on by default except the art crossfade.
- **Music commands:** car buttons and car voice use the player's active media session (`MediaSessionManager` through CarListener; the Bluetooth sink's, logged `media session: <package>` [UNVERIFIED that it is the A2DP sink app]). Telegram and Mini App acts `play`, `pause`, `next`, `previous` go to the Pixel as `media {cid, a}` (`music_pixel`; "Sent to the Pixel's music." or "The Pixel isn't linked."); the cid's resends never skip twice, and the 3 s same-act rule stops a double tap. A Pixel act of these is refused (its own music is its own).
- **Cover art** is set once per track (title, artist, album; not on every playback change), scaled once to the 120 dp box, and a new cover crossfades over the last in 200 ms (`art_fade`, off until seen on the player: the emulator has no media session). Parked only (fix round 2026-12-23: CLAUDE.md rule 5); while moving a new cover replaces the last at once. The brief allowed it at any speed (lessons.md 2026-12-23); which wins is Uvin's call.
- **Pixel alerts:** `test: true` → "Test." first (safety); `hot` (SEVERE) → "The Pixel is hot, vision paused." once a cockpit session (chat). `diag {line}` → one line "Pixel: …" to HQ › System (`pixel_diag`), never spoken or logged.
- **Exit reasons** (`exit_reasons`): at each process start, `getHistoricalProcessExitReasons` since the last start: a crash, native crash, ANR or low-memory kill, one plain line each to HQ › System ("Aqua One stopped with a crash at 23 Dec 09:12."), never the description or trace. The first start only sets the mark.
- **Jank meter** (`jank_watch`): a Choreographer FrameCallback while the cockpit is resumed; System › Diagnostics › Jank shows the share of frame callbacks over 34 ms in the last whole minute, all and while moving (idle vsyncs count too). Target under 1% driving [UNVERIFIED on the player].
- **Main thread only draws:** gps.log and the trip track are appended on Logbook's own worker (the trip end waits for it); the Mini App link (snapshot JSON + base64) is rebuilt for each 10 s Telegram round instead of every second; the speed gauge and the car stage allocate nothing per frame; the trip's prefs JSON is parsed once per write, not on each read of the tick (`Logbook.cached`). Still on the main thread, small: serialising that JSON once a second while driving (SharedPreferences `apply` writes it off the thread) and the cover's one scale per track.
- **Cold start:** tasks/coldstart.md items 1 (the first tick after the first frame behind the logo), 2 (the announcement background decoded at first use), 4 (no second window background on root) and 5 (no duplicate weather restore). The start marks are logged as before (`start …`); measure ×3 on the player [UNVERIFIED].
- **Release logs:** R8 strips `Log.d` and `Log.v` (`app/proguard-rules.pro`, `-assumenosideeffects`); `i`, `w` and `e` stay.
- **Gemini answer** (`Intents.reply`, pure, IntentsTest hostile corpus): only top-level string fields count (nested objects, numbers, arrays and duplicate keys pick nothing), unknown ids and `yes`, `save_home`, `reply`, `welcome` never run, parked intents are refused while moving, say ≤ 400 and arg ≤ 200 characters, plain text is only spoken. A look (sign) answer is only ever spoken (`Intents.look`).

**Pixel Vision on the car (1.0.0 final C3, car side; the wire is `docs/LINK.md` › Objects and Live camera view).** Each part has its own switch in System › Features.
- **Objects** (`vision_objs`, on). Each `objs` is parsed on the link's reader thread (at most 12), its `ts` moved to the car's clock with the pong offset (none used before the first pong), kept as the last two frames per id and projected to now along them (`VisionTrack`, Vision10Test); an object older than 300 ms (or over 50 ms in the car's future) is never used. 500 ms without an `objs`, once one came this link session: "Vision paused" on the link tile (boarding) and before the road name (in flight). `"o":[]` is a clear road, not a pause.
- **Captain Live** (`captain_live`, on; `CaptainLive`, Vision10Test), on the reader thread after each objs, the rare line posted to the main thread: under 1.0 s (distance / own speed) behind the nearest object in our lane (|x| < 1.75 m, not a traffic light) for 5 s while moving → "Keep your distance." (safety); stopped (under 1 km/h, GPS at rest is never a clean 0) for 3 s and that lane vehicle 3 m further than its nearest in the last 2 s → "The car ahead is moving." (chat); moving with a bicycle (`bike`; `moto` doesn't count) or a person under 15 m within 5.25 m of our lane's centre → "Bike close by." / "Person close by." (safety). Once per event (re-armed when it clears), never within 30 s of the last of its kind, the chat line never in a call (the tick's `inCall`); objs more than 300 ms apart restart the 5 s and 2 s. Silent while the speed shows "—" (a dropout holds the last reading, so neither moving nor stopped is known). The three safety lines have Sinhala (docs/SINHALA.md, for Uvin to check).
- **Live camera view** (`live_view`, on). Linked, parked (a known speed of 0, never "—") and on: the boarding screen's bottom card reads "Live camera: tap to view" (no Road View board exists in docs/design); a tap opens it full screen over the cockpit (a SurfaceView made on that tap), a tap closes it. `LiveCam` connects to the 7014 peer on port 7016 with the video roles and the `aqua-video-v1` key, asks for a keyframe on connect, feeds every frame (`VideoWire`) to a MediaCodec `video/avc` decoder and renders only the newest decoded frame; a decode error or a full decoder resets it and asks for a keyframe (at most one a second). The decoder: hardware first, software when there's none (`Decoders.order`), `KEY_LOW_LATENCY` only when it reports `FEATURE_LowLatency`, logged `video: decoder NAME (hardware|software), low latency yes|no`. Closed, socket and decoder, the moment the speed shown goes above 0 (just after that number draws) or the speed becomes unknown, at link down, when the cockpit pauses or the surface goes. [UNVERIFIED on the player and the Pixel: no 7016 server on the emulator; framing is unit-tested with the LINK.md vectors.]
- **Road View** (`road_view`, off): not built, as `docs/design/roadview-sprites/` has no images yet.

**Offline answers (0.11).** No Gemini answer within 3 s to a question the car can answer itself (`Offline.intent`: speed, ETA, where parked, today's fuel cost) → the local answer (`Offline.answer`), and a later Gemini answer is dropped. Any other question waits up to 15 s, then "No signal, ask again later." (429: "My flight computer is busy right now…").

**Sinhala (0.11).** System › Captain language: English / Sinhala. Sinhala needs the player's Sinhala TTS voice (`isLanguageAvailable(si-LK)`); without it the car says "Sinhala voice not installed on the player" and stays English. Only the fixed safety lines switch (`Sinhala.kt`, listed for Uvin to check in `docs/SINHALA.md`): fatigue, distraction, siren, collision, sign limit, pothole, flooding, the crash countdown and the seat belt (spoken as its own line in Sinhala). Everything else, and the captions, stay English. The `ask` to Gemini carries `lang`.

**Start-up voice (0.7.0).** Spoken 3 s after start once TTS is ready, under 8 s: "Good afternoon, Uvin. Aqua is ready." (always with the owner's name from setup, Uvin's rule since 2026-12-02; "Welcome aboard." only when no name is set), at most one useful line (a real problem, a Telegram voice note, a due reminder, or the weather), then "Where to?" only when the offline voice is ready (asked once it loads if it wasn't). GPS is mentioned only after 2 minutes without a fix. If the GPS has not reported once and the player has run a day or more without a restart, the line is "The GPS isn't responding. Restart the player to wake it." and System in HQ gets the same advice (a sleep-only uptime can wedge the GNSS driver, HARDWARE.md 2026-12-02). The name is spoken as "Name as spoken" from setup, else a U + consonant + vowel name gets "Oo" (Uvin → Oovin); IAMUVIN is "I am Oovin".

**From ACC on (0.7.9).**

| Time | What happens |
|---|---|
| 0 s | Cockpit starts (Home, BootReceiver or wake after 2+ min off). GPS, satellites, every speed source, Bluetooth proxies and the Telegram link start. If the player swaps in a second cockpit, it takes over a greeting not yet heard. |
| 0 to 2.3 s | IAMUVIN mark; the car spins in. |
| 3 s | TTS is ready (it retries every 3 s if not). The greeting waits for the owner's iPhone, up to 20 s (it reconnects 5 to 20 s after ACC on). |
| 3.5 s | The offline voice model loads (first run unpacks it once). |
| 3 to 23 s | **Pilot briefing:** "Good morning, Uvin. It's 7:41 AM. Aqua One systems check: GPS locked, voice control online, Telegram connected, your iPhone is connected." Then any real problem, Telegram voice notes, the weather (only if under 2 h old), today's distance and the next reminder, then "Please fasten your seat belt." (0.9.3). "All systems go. Where to?" asks only while stopped and only when the voice model is ready; otherwise it is asked once the model loads, after the briefing has finished. |
| 10 s, then every 10 s | Telegram poll; a round that brings messages is followed 1.5 s later by one that sends the replies. Back online: the card, the menu button and the keyboard refresh at once. |
| 2 min without any speed | "The GPS signal is very weak…" or "No GPS fix yet…", once. |

**Speech levels (1.0.0 final C2; was the 0.7.9 priorities).** One line at a time, never two voices (`SpeechRules`, `Speech10Test`; System › Features › Speech levels, `speech_levels`, on; off is the 0.7.9 order turn > safety > greeting > updates). While the mic is open only turn instructions speak. Lines other than turns wait 3 s after Google Maps changes its instruction.

| Level | Lines | Rule |
|---|---|---|
| Safety | "Speed." with the chime (limit+10, once a minute), "Hazard ahead.", "Pothole ahead.", "Flooding reported ahead.", the Crash Call countdown line, the Pixel's alerts (1.0), "Test." before a test alert | Cuts any chat or navigation line at once; waits for another safety line (fatigue, then the nearest stop); dropped after 10 s waiting |
| Navigation | Google Maps turn instructions, "You've arrived" | Cuts a chat line at once (a long answer must not hold a turn past the junction); waits for a safety line or another turn; never dropped by age (a cut one is said again), but a newer turn instruction replaces an older one still waiting |
| Chat | The start-up briefing and "Where to?" first (an interrupted briefing is said again in full, without a second bell), then updates: heavy traffic, traffic cleared, incidents ahead, rain, the break reminder, GPS warning, Telegram messages and destinations, replies, announcements | A chat line cut by a turn or a safety line is not said again, except the briefing; dropped after 8 s waiting, counted from the end of the start-up greeting at the earliest (while the greeting is owed, chat waits behind it as before); never starts during a phone call |

- **Phone call:** the hands-free client's current calls (`BluetoothHeadsetClient.getCurrentCalls`, a hidden API read by reflection) and the audio mode (`MODE_IN_CALL`, `MODE_IN_COMMUNICATION`); logged once as `in call: read from the HFP client's calls and the audio mode` or `in call: HFP client calls not readable (…); the audio mode only` [UNVERIFIED on the player]. Held chat is pumped again each second.
- **Audio focus once per burst** (`focus_burst`): `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` with the media speech attributes (lessons.md: USAGE_MEDIA) on the first line, given up 400 ms after the last line ends unless another starts.
- **Duck or pause** (`duck_watch`): when a burst takes focus with the music session playing, its PlaybackState is watched; paused during the speech and playing again within 4 s of the abandon is "music pauses during speech", playing throughout is "music ducks" (`DuckWatch`). Shown in System › Diagnostics (Music during speech) and the self-test's audio focus line; logged with the session's package. Nothing works around either.
- **No repeats** also spare a line that comes within 2 s of a touch on the cockpit (`touch_asks`; `dispatchTouchEvent` stamps it). The boarding pass keeps its `replying` too: that also lets the briefing speak when Captain is muted.

**Driving (0.7.0).** Speed colours against the limit (the road's mapped limit when known, else the chip) with a soft chime and "Speed." at limit+10, once a minute. Break reminder after 2 h without a 10-minute stop (spoken, Alerts). Rain warning when online and driving (Open-Meteo minutely_15, once an hour). Slow-traffic and closure callouts when a TomTom key is provisioned. Trip report: distance, time, top, average, minutes over the limit, harsh brakes and accelerations, and the GPX route in Trips.

**Road memory and Crash Call (0.9).** The Pixel side is in `docs/LINK.md` › 0.9 features; the car side:
- **Pothole Memory.** Every Pixel `imu bump` while moving is stored with a fresh satellite position (under 3 s) and the local day (prefs `potholes`, at most 400; the oldest unconfirmed go first). A pothole is confirmed by 2 hits within 15 m on different days. "Pothole ahead." once per pothole a trip, when it is 150–250 m ahead, within 30° of the heading, at 25 km/h or more. "That's a bump" relabels the nearest hit within 50 m behind as a speed bump: no hit within 15 m of it ever warns again. Pure rules: `RoadMemory.kt` › `Potholes`.
- **Monsoon Mode.** The weather call adds Open-Meteo `current.precipitation` (mm over the last `interval` s, 900, so mm/h = mm × 3600 / interval), every 10 min while driving. Heavy rain = 7.6 mm/h or more. "Flood here" saves a spot (prefs `floods`, the newest 50, one per 30 m). In heavy rain, "Flooding reported ahead." once per spot a trip when it is within 500 m ahead (within 30° of the heading, or under 30 m away). Weather data by Open-Meteo.com, non-commercial terms: selling Aqua One needs Open-Meteo's paid plan.
- **Crash Call.** On the Pixel's `crash` the cockpit shows a 60 s countdown over everything (the number, a 96 dp Cancel, "Call 1990 from the Pixel"), says one line, then listens offline for "cancel" until 0. Tap or voice sends `crash_cancel`; the Pixel's `crash_cancel` closes it. At 0 the screen says the Pixel is sending and Cancel becomes Close (it no longer cancels anything).
- **Trip report.** Adds "Smooth Landing N over S stops" (the average of the Pixel's `stop` scores), potholes hit (bumps not at a relabelled speed bump) and minutes driven with any precipitation. Harsh brakes were already in it.
- **Voice phrases** (offline grammar): "that's a bump", "that is a bump", "flood here", and "cancel" during a countdown.

**Engines.**
- **Text to speech:** Speech Services by Google, with an offline en-GB voice. It also has a Sinhala voice.
- **Speech recognition:** Vosk, fully offline, small en-US model in grammar mode (0.7.0). Google's offline recognizer is disabled below Android 12 on this player (HARDWARE.md › Results › 0.7.0). Sinhala and Tamil need another model.
- **Wake word:** none in M1. Picovoice's free tier keys stopped working on 30 June 2026. Use push-to-talk or the steering key. Evaluate an open-source wake word in M3. [UNVERIFIED: whether the RK3326 has enough CPU headroom]
- **Premium voice pack (M2):**
  - The server renders the fixed lines (greetings, callouts, landing phrases) to OGG.
  - The player plays the clip when it has one. Otherwise it falls back to Android TTS.
  - Numbers and names always use TTS.
  - Engine: Piper on the ThinkPad (free) or ElevenLabs (paid, best quality). **Open decision.**
