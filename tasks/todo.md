# todo

Work top to bottom. Each milestone ends with its Verify box.

## Progress (2026-12-01)

Code for M0 + M1 and the 8-angle car stage is written, builds clean (`assembleDebug`, no Kotlin warnings, lint 0 errors), and runs on an Android 11 emulator at 1280×720 (160 and 240 dpi): cold start 648 ms, 64 MB PSS with 12 frames, no crashes. Nothing below is ticked until it passes on the real player, per CLAUDE.md › done.
- Emulator: `ANDROID_AVD_HOME=~/.cache/aqua-avd emulator -avd aqua` (SDK in `~/.cache/byd-toolchain/android-sdk`).
- Released v0.1.0 (release-signed, R8, 408 KB) at https://github.com/uvindev/aqua-one/releases. Download page: https://uvindev.github.io/aqua-one.
- Added on request: female en-GB voice (measured pitch), Google Maps driving guidance, follow-the-finger car stage. Car frames: 7 of 8 views (`car_270` missing), lights for 000 and 045.
- Key: `~/.android/aqua-one.jks` + `~/.gradle/gradle.properties`. Back both up off the Mac.
- v0.2.2: System › Offline (voice ready check, Maps and speech shortcuts). v0.2.1: welcome briefing + destination question, direct Telegram link (code-based linking), speed gauge, today stats, status line. QA on emulator: briefing in en-gb-x-gba, auto-listen, Telegram commands and attack cases (`tools/qa/fake_telegram.py`), guidance, route-card navigation, self-update 0.1.0 → 0.2.0 through GitHub.
- Not done here: player install and photo, in-car diagnostics, real mic recognition, real bot token, night/lights check at 18:15. M3 plan: `docs/M3-GUIDE.md`.

## Now: master fix list for 0.6.0 (2026-12-01)

Player: Nakamichi `auto_rk_t20`, RK3326, Android 11, 1280×720 @160 dpi, Play Store present. One commit per item.

- [x] 1 Headlights: `Settings.System carletter_night_mode` (1 on, 0 off) via ContentObserver; clock rule only when the key is missing. Emulator: `settings put system carletter_night_mode 1/0`, then delete
- [x] 2 Speech: `<queries>` for RecognitionService + TTS_SERVICE; no RecognitionService → voice bar says "Install Google voice" and opens the Play listing
- [x] 3 GPS: NETWORK_PROVIDER for position only after 10 s without a GPS fix; speed, distance and trips from GPS only
- [x] 4 Map: play-services-maps, MapView in the cockpit after start-up, dark style, traffic, my-location dot, follows the car; tap → Google Maps; Home "Go" chip; key from `MAPS_API_KEY`, map hidden without it
- [x] 5 System: Developer options button; notification access row shows granted or missing
- [x] 6 Diagnostics summary block: GPS providers, satellites in view/used, fix age; recognition services, `voice_recognition_service`, mic; headlight key; notification access, Play services and app versions
- [x] 7 Telegram HQ: run `tools/qa/hq_e2e.sh`, fix the failures, `/link` works in every topic (renamed or emoji names, `/link <topic>`)
- [x] 8 Docs: HARDWARE › Results, ARCHITECTURE (maps, queries, key), lessons
- [x] Added on request: one co-pilot pill per process (two showed on the player); bot token pre-filled from the clipboard plus a @BotFather / install-Telegram row in System
- [x] Welcome briefing silent on the player: TTS init now retries at boot, language falls back en-GB → en-US → device, errors show as Voice in Diagnostics
- [x] Map crash on old Play services (emulator GMS 20.18): `uses-library org.apache.http.legacy`
- [x] 9 `verify.sh` fails on a bot token in the repo or APK (proved with a planted token); bump to 0.6.0 (8); push main; GitHub release
- [x] Released 0.6.0 (8): sha256 3a17a4f4…3bd0 matches `version.json`, no bot token in the published APK. HQ QA 42/44 (2 test-timing cases, fixed in the script)
- [x] Released 0.6.1 (9): bot answers the Start button, wrong or expired codes and /start in topics; sha256 063e0031…0a7a matches `version.json`, no bot token in the APK. HQ QA 44/44, link QA 10/10. Health check: getMe ok, no webhook, privacy mode on (make the bot an admin)
- [ ] On the player: install 0.6.1, photo of System › Diagnostics, check headlights, map, voice bar, welcome voice, one pill under CarPlay
- [ ] Cold start with the map on the RK3326 [UNVERIFIED]; the map is built at 5.5 s

## Telegram Mini App (v0.4.0, `docs/MINIAPP-PROMPT.md`)

Goal: the car sends a snapshot in a `web_app` button URL; a static Mini App on GitHub Pages shows it and sends actions back with `sendData`. No server.

**Snapshot contract (car and Mini App both code against this).** UTF-8 JSON, base64url, no padding, no line wraps, in `https://uvindev.github.io/aqua-one/app/#s=<b64>`. Fields missing when unknown.

| Key | Type | Meaning |
|---|---|---|
| `v` | int | always 1 |
| `t` | int | unix seconds when built |
| `c` `n` `p` | string | call sign, driver name, plate |
| `s` | `"parked"` \| `"driving"` | driving at 5 km/h or more |
| `k` | int | km/h, rounded (only with a GPS fix) |
| `h` | int 0–359 | last GPS bearing in degrees; only set once the car has moved above 3 km/h |
| `la` `lo` | number, 5 decimals | last position |
| `w` | string | weather line as on screen, e.g. `31° · cloudy` |
| `tk` | number, 1 decimal | km today |
| `td` | int | seconds driven today |
| `g` | bool | GPS fix in the last 10 s |
| `d` | string ≤ 80 | destination waiting on the route card |
| `nav` | string ≤ 80 | Google Maps next turn |

Action back: `{"a":"go"|"home"|"say"|"spin"|"status"|"brief","q"?:"text"}`, at most 200 characters of `q`, control characters stripped.

Done when:
- [ ] Car: `snapshot()`, keyboard on every message, throttled `setChatMenuButton`, `web_app_data` actions, `/app`; 6 / 0.4.0
- [ ] `fake_telegram.py` records `reply_markup` and menu calls
- [ ] Emulator: keyboard URL decodes, under 1,500 chars; every action works; other user's `web_app_data` ignored; menu throttled
- [ ] Mini App on `gh-pages/app/`: all screens, empty state, read-only from the menu; JS < 30 KB; no console errors; Playwright screenshots at 390×844
- [ ] Evaluator PASS on the Telegram diff; `verify.sh` green
- [ ] Pushed main + gh-pages, `/aqua-one/app/` 200; released 0.4.0, `version.json` SHA matches the APK
- [ ] SPEC › Mini App section; Progress line

## Inputs needed from Uvin

- [ ] CarPlay check: any ZLINK / CarbitLink / Phone Link / TLink / AutoKit app on the player?
- [ ] Colour code from the door pillar plate
- [ ] Car stage images: 8 Nano Banana angles `car_000.png`…`car_315.png` + `_lights` for 000, 045, 090, 225 (`DESIGN.md` › Car stage). Walk-around video stays the smooth-spin upgrade.
- [ ] Call sign: keep "Aqua One"?
- [ ] Voice pack engine: Piper (free, ThinkPad) or ElevenLabs (paid)
- [ ] OBD and CAN box: decide after the diagnostics results

## Now: Aqua One HQ (Telegram group with topics), 2026-12-01

Goal: wire the car to @AquaOneHQ_bot and the "Aqua One HQ" forum group. Private chat stays as it is. No push until Uvin says so.

- [x] First-run setup takes the bot token (optional field, never committed)
- [x] `/link` in a topic: store chat_id + message_thread_id per topic name (from `reply_to_message.forum_topic_created.name`); only Uvin's user id (from the private link)
- [x] Outbox routes by topic; falls back to the private chat when a topic isn't linked
- [x] Launcher: car posts and pins a dashboard card (fuel estimate, parked spot, last trip, next reminder) with an inline URL button `t.me/AquaOneHQ_bot?startapp=<snapshot ≤512 chars>`; edits at most once a minute
- [x] Group actions: `/start <action>` in the private chat (home, spin, brief, status, where, go_/say_ + base64url) through the existing checks
- [x] Parked: live location while driving (sendLocation live_period → editMessageLiveLocation), stop at park, final pin
- [x] Routing: landing report → Trips; night start, speeding, hazard → Alerts; `/fuel 5000 [litres]` in Fuel & Costs; `/remind`, `/done oil` in Service & Reminders; version, update, error → System
- [x] Voice Notes: text posted there is spoken at the next start
- [x] System: `/wipe` → car shows a code → `/wipe <code>` within 2 min erases the app
- [x] Mini App (gh-pages, local commit only): read `start_param`; outside keyboard launch, actions via `openTelegramLink(...?start=...)`
- [x] Checks (33/33 on the emulator, `bash tools/qa/hq_e2e.sh`): `bash .claude/verify.sh` green; emulator + `tools/qa/fake_telegram.py` prove linking, routing, card edits throttle, live location start/stop, `/fuel`, `/done`, voice notes, `/wipe` two-step, and that other users are ignored; evaluator pass on the Telegram changes



- [x] Private repo `uvindev/aqua-one`. Commit these docs.
- [x] Gradle project: AGP 8.7.3, Kotlin 2.0.21, Gradle 8.11.1, no dependencies
- [x] Bundle fonts (`DESIGN.md` › Type) and `LICENSE-FONTS.txt`
- [x] `SystemActivity` with the diagnostics log (`HARDWARE.md` › Diagnostics)
- [x] Release keystore `~/.android/aqua-one.jks`, backed up off the Mac
- [x] `car.uvin.dev` on the ThinkPad: nginx compose via Coolify + download page (`ARCHITECTURE.md` › Release server)
- [x] First install: player browser → car.uvin.dev → Download
- [x] ADB over Wi-Fi for development (`README.md`)
- [x] Run the in-car test and fill in `HARDWARE.md` › Results
- [x] Verify: log photo saved, and headlight, reverse, steering and Bluetooth findings recorded
- [ ] On the real group: link the 9 topics, check the pinned card opens the Main Mini App, take one real drive
- [x] Released 0.5.0 (7) on GitHub; `main` and `gh-pages` pushed; HQ QA 39/39, token scan clean (repo, history, APK)

## M1: First Light

- [ ] HOME launcher + `BootReceiver` + overlay permission
- [ ] Start-up sequence and spoken pre-flight check
- [ ] Cockpit layout (`DESIGN.md` › Layout) with a static car cutout and the `CAC 7014` plate chip
- [ ] GPS speed and heading, glance mode
- [ ] Night cockpit by time
- [ ] `CarListener`: Google Maps next turn and media card
- [ ] Voice: TTS with ducking, `SpeechRecognizer`, M1 grammar, passenger welcome
- [ ] CarPlay tile and command, apps drawer
- [ ] First-run setup (name, plate, call sign); `tools/release.sh`; System › Check for update
- [ ] System: setup actions, local hard reset, factory reset path, footer
- [ ] Verify: every M1 acceptance check in SPEC, one real drive, cold start under 1.5 s

## M2: Senses and the real car

- [ ] `tools/spin/prepare.sh` → WebP frames in `assets/car/` (8 angles, decision 2026-12-01)
- [ ] `CarStage` view: 8 angles, swipe with crossfade, start-up spin, lights state
- [ ] Headlight signal from the M0 result
- [ ] SQLite `Db`, trip log, landing report
- [ ] Callouts: speed chime, B on descent, rain, arrival time slip, night check-in
- [ ] Fuel by voice, km/l, range; reminders
- [ ] Hazard memory; PIN and valet mode
- [ ] Sinhala TTS and commands; premium voice pack playback
- [ ] Verify: a week of daily drives, trips match the odometer within 3%

## M3: Phone link and brain

- [ ] FastAPI service, deployed on the ThinkPad as `aqua.uvin.dev`
- [ ] Pairing, outbox sync, Telegram bot
- [ ] Parked spot, send to car, live share, driver report, arrival ping, departure advisor
- [ ] Ask the car (Claude Haiku + tools), voice notes
- [ ] CarPlay overlay bubble, expressway mode, Aqua Wrapped, trip replay, eco ghost, range planner
- [ ] Full hard reset (server + Telegram)
- [ ] Verify: works with the player offline for a full day, then syncs

## M4: Car data (hardware)

- [ ] Bluetooth OBD → battery doctor, fuel, temperatures, EV mode, 12V, fault codes
- [ ] Door signal → passenger greeting
- [ ] Security box, TPMS

## M5: Product

- [ ] 3D car catalogue, licences, payments, three languages, ride-hailing mode, shared hazard map
