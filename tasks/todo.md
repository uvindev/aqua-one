# todo

Work top to bottom. Each milestone ends with its Verify box.

## Now: 1.0.4 nav fixes (Uvin, 2026-12-23 afternoon; car 1.0.4 (37), Link 1.0.4 (12), branch fix/link-r8-2)
- [x] R1 build: after a go, Google Maps routes behind and the cockpit comes back once (Maps' navigation notification at 3 s+, else 8 s; never after openMaps or a Maps search). Satellite map, destination marker and Captain's turn calls were already ours.
- [x] R2 build: End trip on the boarding pass and the flight card, the map's Clear, "end trip" / "cancel navigation", Pixel act `end` (Map sheet and Drive tab while `d`); Google Maps' Exit action sent when its notification has one.
- [x] Emulator 5602, release-test build: bring-back blocked as default Home alone, works with "display over other apps" (the player has it: the pill shows over other apps); one cockpit instance, flight kept. Act end and voice "end the trip" over the fake Pixel.
- [ ] Player: the bring-back needs "display over other apps" granted [UNVERIFIED for 1.0.4: last seen in the 0.6 smoke, pill over Radio]; the `maps: cockpit back` log line says `overlay true|false`.
- [ ] Player: turn Google Maps' own voice off once (Maps › Settings › Navigation › Mute) and its picture-in-picture off (Maps › Settings › Navigation › Show picture-in-picture; the bring-back already sends no user-leave hint); check the Exit action's title in the `maps actions:` log line on the first real route.
- [ ] R3 (Home and places don't save): not started.

## Now: 1.1 additions F–I (brief 2026-12-24: night map, satellite, Pixel music, My Roads)

Uvin added F–I to 1.1 (widens the scope freeze, his call). Branch `feat/1.1-fghi` from `fix/link-r8-2` (car and Link 1.0.4) with the A–E pure files (06d9208) applied; worktree in the session scratchpad. Commits wait for Uvin: the sandbox can't read the SSH signing key. Contract: docs/LINK.md › 1.1 additions. Each item behind its own switch, off unless green (unit tests + emulator check).
- [ ] F night map: `night_map` (off: debug builds load no tiles, so the dark scheme can't be seen before the car). Pure NightMap look (night, day choice, night choice) → type, scheme, scrim; applied in applyNight and getMapAsync; 35% scrim over the map in the card and full screen; Link map tab FOLLOW_SYSTEM.
- [ ] G satellite: `map_memory`: day and night choices kept separately in prefs.
- [ ] H Pixel music: Link np/npa (art chunked: 4 KB cap) + mc in the command set; car `pixel_music`: music card + Now Playing panel (cover, title, artist, app, 1 Hz progress, 64 px buttons, Player app button), Music tile opens the panel, pure route Pixel vs AVRCP; Link music line about YouTube Premium.
- [ ] I My Roads (car): voice marks (pothole, bump, flood, rough road, dog here; remove that), 50 m cell index by day (3 days in 30), spot warnings in driving order once per trip, bends with usual speed (+15 km/h warns), animal-spot rule (pure, wired with B); Link › My Roads (roads, spots on the map, delete, parked only) over act roads/spots/spot_del.
- [ ] I.6 wiring rides on C and D: every My Roads warning goes through one car function C will log; D reads `spots` with q empty.
- [ ] Tests in the brief; review (adversarial, per item) and fix round; verify.sh; emulator check (fake_pixel np injection).

### 1.1.0 cut at 08:12 (Uvin, 2026-12-24: deadline 08:20, cut, don't add)
Shipped in car 1.1.0 (38) and Link 1.1.0 (13), verify.sh ok 08:12:44. All new switches OFF: night_map, map_memory (car); now_playing, my_roads (Link). A–E pure files ride along unwired.
Left for after 1.1.0 (the review loop was stopped before it ran):
- [ ] F rework (Uvin 2026-12-24): drop setMapColorScheme on the car map (dark scheme does nothing with JSON styling); add res/raw/map_night.json (dark, POIs and transit hidden; draft in the session scratchpad) and swap it with the day style in applyNight(). Link map has no JSON style: FOLLOW_SYSTEM stays.
- [ ] F/G review (never ran), then switch night_map on in the car (Uvin).
- [ ] H car side not built: np/npa parsing, Now Playing panel, Music tile, mc routing with AVRCP fallback. Link side built (off). npa: drop an incomplete set when the tid changes (Uvin).
- [ ] I car side not built: voice marks, cell index, warnings, bends, animal rule, act roads/spots/spot_del. Link › My Roads built (off). My Roads cell history stays on the player only: never in the snapshot, Telegram, the Mini App or logs (Uvin).
- [ ] Review of the Link H and I.5 code (never ran).
- [ ] Commits wait for Uvin's Terminal (signing key).

- [x] Installed 2026-12-24 10:17 over adb (install -r, same signer 7878bb1c…, data kept): player car 1.1.1 (39), Pixel Link from the 1.1.1 tree (1.1.0 (13), My Roads hidden). Both start, link up, self-test 7 passed / 1 failed (Bluetooth audio: no phone), voice loaded 29.3 s, no crash. Mini App: nothing to update (gh-pages at eacd4ec, 31 fields rendered, 1.1 adds no keys).

### Car 1.1.7 (45) + Link 1.1.4 (17), 2026-12-24 (route, road name and self-learning; install when the player and Pixel are back)
- [x] Route line follows the road taken: off the drawn line (100 m, 3 fixes, moving) the car asks Google for a new route and redraws; the 5-min traffic check refreshes it too (Rules10Test offRouteRedraw).
- [x] Road name while driving: the public Overpass server times out / 502s (3 of 3 tries), so the Pixel sends the Geocoder's street name (`road`); the road line and "What road is this" fall back to it.
- [x] Self-learning, all four (Uvin: "all"), each behind its own car switch, OFF until seen in the car (LearnTest, ReviewTest):
  - A `learn_bumps`: after each trip, the jolts within 15 m of Uvin's own bump marks (voice "bump here" or "that's a bump") set the cut (g from the 25th percentile, km/h up to the 75th + 5; 5 samples or nothing). Jolts inside it at one spot on 2 different days become a learned speed bump (`jolt` kind: "Speed bump ahead."). Fixed on the way: a "bump here" mark now stops hard hits there confirming a pothole (bumpNear).
  - B `usual_speed`: usual speed per 50 m cell and direction (usual.json, player only, 90 days), one pass per trip, rising fast and falling slowly so queues don't count. "You usually slow down ahead, to about N." 150–250 m ahead at 25 km/h or more over it (4+ trips); "You're faster than usual here." at 1.25× and +15 km/h. Not called a bend: a junction or a school drops the speed too.
  - C `dest_guess`: the start-up "Where to?" becomes "Office?" when one place had 3+ trip ends at this weekday and time (±90 min, 60 days); "yes" sets the course, a waiting message reply keeps its own "yes".
  - D `trip_review`: every road warning logged (warns.json, player only, 200); the Pixel's Map tab › Trip review (parked) shows the newest 30 with Right / Wrong (LINK.md › Trip review). 2 Wrongs drop a spot; a rule wrong half the time over 10+ marks gets a higher bar. Pixel AI alerts are not tuned by taps.
- [ ] In the car: turn on the four switches, drive, check "learn:" in logcat after a trip end, a start-up guess, a Trip review list on the Pixel.

### Car 1.1.6 (44) + Link 1.1.3 (16), 2026-12-24 (installed 13:31)
- [x] Blend: Captain speaks over the music without audio focus while the phone is the source; the Pixel fades 21 → 7 and back (seen 13:32, Spotify kept playing). Root cause in lessons.md.
- [x] Play also through the Bluetooth sink session (it takes focus back); a play on the phone itself gets one Bluetooth play after 0.8 s if the car's player stays stopped.
- [x] Link "Now playing to the car" switched on; Link notification access on; Testspot removed; all car features on.
- [ ] Uvin's ear: does Captain's voice stay at full volume while the Pixel fades (AVRCP absolute volume could lower the whole media stream)? If it dips too: blend_duck off, keep blend.

### Car 1.1.4 (42), 2026-12-24
- [x] Bell only at the start (Uvin): greeting, boarding (FLIGHT), guest welcome. Cabin calls (turbulence, cruising altitude, arrival) and every warning: no bell. A bell before every alert was asked for, built, and dropped by Uvin before release.
- [ ] Music blend under speech: read the player's duck watch verdict (duck_watch: does the Bluetooth music app duck or pause?) before choosing a fix; a volume ramp on the music stream is the fallback. Needs the player on adb.
- [ ] Link Drive tab Previous / Play-Pause / Next "not working" (Uvin): LinkService.media() is unchanged since 1.0.0 final; check on the Pixel: notification access for MsgListener (Settings › Messages to the car), the note under the buttons, logcat "media:". Needs the Pixel on USB.
- [ ] Testspot: remove with the Link 1.1.1 long-press once Link 1.1.1 is on the Pixel.

### Car 1.1.3 (41) + Link 1.1.1 (14), 2026-12-24 (verify.sh ok 11:11; car 1.1.2 (40) installed on the player 10:41)
- [x] Walk to car: the car sends one last snap (pt, la, lo) at car off before the bye; before, no parked snap went after a trip, so the Pixel kept the spot from before the drive.
- [x] Speed alert from the Pixel: a limit Uvin sets (Pixel, chip, voice, Telegram) wins on its OSM way over the mapped limit (SpeedLimit, RoadMemoryTest); the mapped limit returns on the next way.
- [x] Link: long-press a Drive place tile → Remove (parked only, act dp). Testspot still to remove on the Pixel.
- [x] road_marks on by default; jolt_log on: Pixel jolts 0.25–0.5 g as imu "jolt", the car logs bump + jolt (time, place, km/h, g) to jolts.csv, sent with the trip GPX to Telegram › Trips. Next: set the speed bump threshold from a drive with "bump here" marks.
- [ ] Install car 1.1.3 on the player and Link 1.1.1 on the Pixel (both went off adb at 11:11).

### Car 1.1.1 (39), 2026-12-24 (Link stays 1.1.0 (13): no Link change)
New car switches, all OFF: pixel_music (H), road_marks (I.1), my_roads (I.2); night_map now swaps res/raw/map_night.json (no colour scheme).
Left:
- [ ] I.3 bends (left out for time).
- [ ] Car answers to act roads / spots / spot_del (Link › My Roads), I.4 animal spots (needs B), I.6 hooks into C and D (roadWarn is the one place).
- [x] New warning lines are English only (Uvin, 2026-12-24: no Sinhala needed); Sinhala.pick speaks English for any line without a Sinhala version, never silence (SinhalaTest).
- [x] Link hides My Roads until a car has sent a roads line (roads_car).
- [ ] SPEC › Voice entries for "Speed bump ahead.", "Rough road ahead.", "Dogs often here.".
- [ ] My Roads floods: still Monsoon's heavy-rain rule, not "every spot".
- [ ] See the panel, voice marks and night style in the car before switching them on.

## Now: resume after the RCs (Uvin, 2026-12-23 12:22)
- [x] RCs copied to ../rc/1.0.0/ (outside build/), checksums OK; session sheet points there (2287713).
- [ ] Vision Live reviews (3 lenses + skeptics), fix round with Uvin's self-test bar in the car code, final gate incl. buttons_e2e (workflow running).
- [x] Privacy: no plate or maker name in the repo or the APKs (5d4a802): 10 car frames and front.jpg get a blank plate, fixtures use ABC 1234, text and design alts cleaned.
- [ ] gh-pages privacy commit eacd4ec on local branch privacy-gh-pages (hero + 5 Mini App frames blanked, 5 strings); push waits for Uvin.
- [ ] Old public copies still hold the plate and name: git history of main and gh-pages, the published release APKs (0.x, car.uvin.dev). Uvin decides: history rewrite + force-push, and/or replacing release assets.
- [ ] GPU + stage-timing probe: blocked 12:28, the Pixel is on its PIN lock screen (on USB, thermal 0). Reruns unchanged once unlocked.
- [ ] 1.1 A–E, then MobSF, push, release.sh 1.1.0, Check for update; Pixel over USB.

## Now: 1.0.0 install in the car at 09:30 (Uvin, 2026-12-23 08:31)

- [x] Release candidates by 09:15 from what is green: commit 8108684, car 1.0.0 (33) and Link 1.0.0 (8), in ../rc/1.0.0/ (copied out of build/ at 12:22, checksums re-verified) with SHA256SUMS. Vision Live and Road View were green by 09:00 (car gate, link 129/0, live 10/0, wake 15/0, hq 45/0) and ship switched OFF; buttons_e2e was still running and the workflow was stopped (reviews paused).
- [x] verify.sh: ok (gradle both apps, secrets grep, gitleaks tree/history/APKs, APK token scan, snapshot keys); MobSF paused by Uvin (Docker pointed at a dead socket for that run).
- [x] Session sheet: tasks/session-1.0.0.md (pair, install -r, self-test, end).
- [ ] Parked session: link and music, Telegram, speech queue, self-test. Vision Live and Road View stay off.
- Paused until after the session: the GPU and stage-timing probe, the Vision Live reviews (and the buttons_e2e rerun), 1.1, MobSF, the release push. Then the plan as before; 1.1.0 ships to the player through release.sh and Check for update, to the Pixel over USB. No second car session with the Mac.

## Uvin's answers (2026-12-23) and scope freeze

Scope freeze: nothing new goes in beyond 1.1 as briefed. New ideas go under "After 1.1" at the end of this file. Finish, test, release.
- [ ] 1. Live view close: torn down in the background; nothing may freeze the screen as the car pulls away (Surface contract still kept).
- [ ] 2. Crash cancel: retried until the countdown ends; if the alert already went out, the car keeps delivering the cancel and the Pixel keeps trying to post "False alarm, I'm OK" for 10 minutes. Crash id on `crash` and `crash_cancel` so a late cancel never touches a newer countdown.
- [ ] 3. Album art: the 200 ms crossfade at any speed (one change per track).
- [x] 4. A chat line cut by a turn instruction: dropped (as built in the fix round).
- [ ] 5. The start-up briefing cut by a turn instruction: said again once after the turn, without the bell.
- [ ] 6. Self-test with unknown speed: runs, without the forced reconnect.
- [ ] 7. Live camera offer: on the Pixel tile; the bottom card goes back to "Connect the Pixel" only.
- [ ] 8. Telegram queue: trip reports and GPX files are kept past the 1 h limit until sent, newest 10.
- [ ] 9. Road View: the full main area as board 11 (right of the nav rail, 1156x684), with a Road/Map switch; Map when Vision pauses. Board picture expected at docs/design/roadview-board.png (not in the repo or Downloads yet).
- [x] 10. (1a1674b) Mini App PR #3 merged (gh-pages 3bc8c31, assets ?v=1.0.0): remove PENDING from tools/qa/snapshot_keys.py; append tr[8..10] (Smooth Landing 0-100 or -1, potholes hit, minutes of rain), which app.js tripOk already reads.

## Next: 1.1 road intelligence (brief 2026-12-23, docs/ROAD-INTELLIGENCE-1.1-PROMPT.md)

Plan changed 2026-12-23 (Uvin): finish everything first (car fix round, Vision Live, Road View, all of 1.1), then ONE install of car and Link 1.1.0 and ONE parked session. 1.1's gate is unit tests + emulator checks green. Every feature ships behind its switch, off unless green. In the session, switch on one at a time with the self-test after each: link and music, Vision Live, Road View, dashcam, animals, trip review. Animals stay off until Vision Live passes on the device. One release: 1.1.0. Report at the end: what is on, what is off and why, the Pixel check numbers.
Pixel checks first, over USB, before 1.1 camera work (tools/camprobe, its own package, never replaces Link): stream combinations; dashcam encoder + Vision analysis together at 30 fps; inference ms and fps; thermal over 10 min. The stream plan comes from those numbers; the parked live view shares the dashcam encoder. If the 8a can't run Guardian Eye's front camera beside the back camera: STOP and give Uvin the options, don't choose. Boards: docs/design/board-12-pixel-dashcam.png, board-13-pixel-trip-review.png. Parts: A dashcam (45 s RAM ring, triggers, MP4 + sidecar, 4 GB / 200 clips, star, share sheet only), B animals (dog, cow, elephant; ground distance only; two Captain lines; amber tags in Road View), C trip review (warning log, Right/Wrong, parked only, wrong rate per rule), D GeoJSON export, E frame export + docs/THREEWHEELER.md. Car and Link 1.1.0.
To settle before building (from reading the brief against 1.0.0):
- Camera streams: the dashcam's hidden Preview, Vision's ImageAnalysis, the parked live view's Preview and Guardian Eye's front camera may exceed what one back camera binds at once; the live view could reuse the dashcam encoder's stream instead of a second encoder. Read the 8a's supported combinations at runtime first.
- Animals need the ground method, which needs Vision Live's gravity pitch and intrinsics: B depends on Vision Live passing.

## Pixel checks (camprobe, 2026-12-23 06:27-06:49, raw data in the session scratchpad probe/)

- Cameras: main back = logical 0 (physical 2), 5.43 mm, dfov 80.9°; ultrawide id 3 (dfov 116°); id 4 is a 2x crop of the main; front id 1, 2.74 mm, fixed focus. Concurrent set {0, 1} in Camera2 and CameraX.
- Front + back together: YES. Back Preview 720p (→ encoder) + back Analysis 720p + front Analysis 640x480 bound on the first try, frames on all three. No options needed from Uvin on that point.
- Intrinsics at 1280x720: static calibration fx = fy 910.15, cx 636.75, cy 363.21; per-frame calibration moves with AF (fx 934-974), so Vision Live's AF off at infinity matters (manual focus is supported: AF OFF listed, min focus 10.2 dpt).
- Timestamps: REALTIME (elapsedRealtimeNanos), lag 73-118 ms at arrival.
- AE ranges: [15,15] [15,24] [24,24] [15,30] [24,30] [30,30] [15,60] [60,60]; Link's current rule picks [15,30], which drops to 15 fps indoors / at night; [30,30] is listed.
- Inference (EfficientDet-Lite0 int8, MediaPipe LIVE_STREAM, CPU better than GPU): pair 78-93 ms p50 (crop / whole), trio 137-161 ms p50; 4.3-7.8 passes/s against the brief's 30 and the self-test's 20. Isolated benchmark, no camera (07:20, warm start 39.1 °C): CPU 62 / 69 / 84 ms p50 at 320 / 640 / 1280 input, GPU 140-148 ms at every size. The model itself is the cost: about 16 passes/s at best, idle; 30/s is not reachable with EfficientDet-Lite0 int8 on this phone. Model bench (08:00, 38.3 °C, status 1, CPU means): EfficientDet-Lite0 int8 64.6 ms (15.4/s, 9 objects on the CC0 street photo), fp16 72.3, fp32 73.4; SSD MobileNetV2 fp16 55.5 ms (17.9/s, 2 objects), fp32 56.8. GPU: Lite0 int8 gives no output, Lite0 float ~123 ms, SSD ~51 ms (19/s) but SSD on GPU aborts natively with a class allowlist. SSD int8 doesn't exist. No model reaches ~33 ms; our CPU numbers are 1.3-2.2x Google's Pixel 6 figures (cause [UNVERIFIED]). DECIDED (Uvin, 2026-12-23): keep EfficientDet-Lite0 int8 on CPU with both alternating passes; Road View drawn smoothly from the Kalman prediction; the self-test bar tests the link and drawing against the Pixel's own rate (objs/s >= 90% of stat.pps; age p50 <= i50 + 120 ms; UDP or logged TCP fallback), recorded in LINK.md. Apply to the car self-test after the Vision Live workflow (it was built against 20/s and 150 ms).
- Heat, 10 min trio on charge, warm start (41.6 °C): MODERATE at 1:41, SEVERE at 7:44, end 42.7 °C. A cooler start (38.3 °C, older build) peaked at MODERATE from 7:33.
- Stream plan (from these numbers): back camera 0 runs one Preview → one H.264 encoder (dashcam ring buffer, 4 Mbps; the parked live view sends the same encoded stream on 7016) + one ImageAnalysis 1280x720 for Vision Live; front camera 1 runs Guardian Eye's 640x480 analysis concurrently. The back session uses [30,30] and stabilisation off (Vision Live brief), which applies to the dashcam stream too. Detector on CPU. Heat order per the 1.1 brief: live view, then Vision passes, then the dashcam at SEVERE.
- Pixel setting changed for the checks (stay awake while plugged in) was set back to 0 at the end. Probe uninstalled; Link 0.9.3 (versionCode 7) unchanged throughout.

- [ ] GPU fp16 probe (Uvin, 2026-12-23), after the Vision Live workflow, not under it: Lite0 fp16 on GPU must match CPU int8's 9 objects on the street photo at IoU >= 0.7, then live trio with the REAL Guardian Eye (ML Kit face) vs CPU int8: passes/s, inference p50/p95, CPU load; Guardian Eye's per-frame time and delegate. Ship GPU fp16 with CPU int8 as runtime fallback (on load failure, nothing found on a bundled check photo at start, or slower than CPU; log which runs) only if faster live AND matching; else keep CPU int8 and stop. Script ready: scratchpad wf_gpu_probe.js. Known before it runs: idle, fp16 GPU 123 ms vs int8 CPU 65 ms, and 7 objects vs 9.

## Now: Pixel Vision Live + Road View (brief 2026-12-23 morning)

Goal: camera frame to car screen as fast as the hardware allows; Road View drawn from it. Contract: docs/LINK.md › Pixel Vision Live. Sprites and README: docs/design/roadview-sprites/ (road layer added 2026-12-23). Both `vision_live` switches and `road_view` ship OFF until green; the 15 Hz objs on 7014 stay as the fallback.

Done when (each a check):
- [ ] Link: main rear camera, ImageAnalysis 1280x720 KEEP_ONLY_LATEST, fixed 30 fps (range logged), stabilisation off, focus logged, intrinsics logged (fx ~875 sanity), sensor clock detected and logged, gravity pitch/roll and horizon row.
- [ ] Link: two alternating passes (full frame padded to 1280x1280; 640x640 horizon crop), boxes mapped back, adaptive 30 → 20 passes/s over 30 ms mean, heat ladder on top.
- [ ] Link: ground + width distance blend, roll undone, bumper/offset settings (Settings › Vision), Kalman (x, Z, vx, vZ), IoU then road matching, 3 of 5 to show, 0.6 s coast, class = mode of last 10.
- [ ] Link: UDP 7017 sender (K_objs, seq iv, LINK.md vector passes), objv on 7014 when asked, stat cf/i50/i95/pps.
- [ ] Car: UDP 7017 receiver (source, size, seq, open, s checks; vector passes), TCP fallback after 2 s and back, transport logged; ClockSync min-RTT over 20 s.
- [ ] Car: Road View SurfaceView render thread, Choreographer-paced, lockHardwareCanvas; layers road-bg → dashes (scroll with distance) → green band to lead → sprites far to near → ego → overlays; predict to draw time, smoothing min(1, dt/0.08), fade in 150 ms / out 200 ms; lead hysteresis 1.6/1.9 m; no frames when parked and still; jank guard.
- [ ] Car: Diagnostics Vision line (camera fps, inference p50/p95, passes/s, objs/s, transport, age p50/p95, tracks); self-test Vision Live line (≥ 20 objs/s, age p50 < 150 ms, UDP or logged TCP fallback).
- [ ] Tests: geometry within 1%; Kalman converge/coast/drop at 0.6 s; clock offset with asymmetric fake link; 30 Hz with 10% drops gives no per-frame step over 0.5 m at 20 m/s; UDP replay/old/tampered rejected; replay harness ready (recording in parked test mode happens in the car session).
- [ ] Emulator: all e2e suites green, a Vision Live e2e through fake_pixel UDP (and the TCP fallback), Road View jank under 1% over 60 s, monkey clean.
- [ ] Review: protocol/security, geometry/tracking maths, render/perf; findings fixed.
- [ ] Car session (parked): self-test Vision Live line passes on the player and the Pixel; replay log recorded in test mode; then the switches may go on.

## Now: 1.0.0 final (brief 2026-12-22 night: smooth, connected, Pixel Vision)

Contract: docs/LINK.md › "1.0.0 final". Anything not green by morning ships switched off (default off in System). Car 1.0.0 (33), Link 1.0.0 (8).
- [ ] Part 1 link: ping 2 s / dead 6 s, backoff 0.5-1-2 s cap 2, Wi-Fi locks (LOW_LATENCY + HIGH_PERF fallback, released at ACC off), command ids (cid, last 64, ack, 3 retries in 5 s) + same act within 3 s runs once, "CarPlay has the Wi-Fi" + reconnect ≤ 2 s after, Connections row + cockpit dot (Pixel ms, Internet, Telegram, Live, BT audio, Wi-Fi band + speed)
  - C1 (car, 2026-12-23): Parts 1, 5, 6 built (Link10.kt + Link10Test, PixelLink, MainActivity, SystemActivity › Features, Telegram, Live); unit tests and link_e2e green on emulator-5600; all switches default on. Not committed. Open on the player [UNVERIFIED]: Wi-Fi lock real mode, CarPlay detection, reconnect ≤ 2 s after CarPlay, A2DP sink profile 11, H.264 decoder, round trip < 50 ms on the hotspot.
- [ ] Part 2 music + Captain: speech levels safety (interrupts) / navigation (waits, never dropped) / chat (dropped after 8 s, never in a call); focus once per burst, abandoned 400 ms after the last line; record "music ducks" vs "music pauses during speech"; music command paths (car → AVRCP sink, Link/Telegram → Pixel session via media); art crossfade 200 ms only
- [ ] Part 3 smooth: main thread only draws; Choreographer jank % (> 34 ms frames) per minute in Diagnostics, target < 1% driving; no per-frame allocations; cold start < 1.5 s (tasks/coldstart.md)
  - C2 (car, 2026-12-23): Parts 2 and 3 built with the carry-overs (Speech10.kt SpeechRules/DuckWatch/Jank + Speech10Test; Intents.reply/look + hostile corpus in IntentsTest; Exits; MainActivity speech queue, focus burst, duck watch, music paths, art crossfade, touch stamp, jank meter, alert test/hot, diag, exit reasons; Logbook file appends on a worker; SpeedGauge/CarStage no per-frame allocations; coldstart.md 1, 2, 4, 5; R8 strips Log.d/v). Switches in System › Features, default on except art_fade (no media session on the emulator to test it). Unit tests 92/92, link_e2e 103/103 on emulator-5600. Not committed. Open on the player [UNVERIFIED]: HFP client call state by reflection, which package holds the media session, duck vs pause verdict, the crossfade, jank % driving, cold start ×3.
- [x] Car live view fails closed on a speed dropout: liveOffer and openLive need speedKnown; speedUnknown() calls closeLive("speed unknown"); the snap key carries speedKnown (fix round 2, 2026-12-23).
- [x] Car 7016 client: proofs use roles `video-pixel` / `video-player` (Link 678ef33; LINK.md 7016). C3's LiveCam uses them and the K vector passes (Vision10Test).
- [ ] Part 4 Pixel Vision: camera started from the Link screen (notification opens it); MediaPipe ObjectDetector EfficientDet-Lite0 int8 (car, bus, truck, motorcycle, bicycle, person, traffic light); IoU tracker, distance by class width, lane, closing speed; objs 15 Hz latest-wins; Captain Live rules (gap < 1.0 s for 5 s; car ahead pulls away while stopped; bike/person < 15 m; once per event, 30 s, silent in a call except safety); thermal MODERATE → no video + 10 Hz, SEVERE → vision off + "The Pixel is hot, vision paused"; live view parked only on 7016 (H.264 1280x720 30 fps 2.5 Mbps, KEY_LOW_LATENCY only if supported); Road View (board 11) only if docs/design/roadview-sprites/ arrives, else off
  - C3 (car, 2026-12-23): objs on the car's clock (VisionTrack: 12 max, last two frames per id, projected to now, 300 ms stale, Vision paused after 500 ms); Captain Live rules (CaptainLive); live view client on 7016 (LiveCam, VideoWire framing, decoder pick with FEATURE_LowLatency read at runtime); Road View off (no docs/design/roadview-sprites/); fake_pixel <log>.objs stream; link_e2e gap line and Vision paused. Checks: Vision10Test green, build zero new w:, link_e2e green.
- [ ] Part 5: Telegram outbox in order, items over 1 h dropped (except crash and safety); Live retry with 1-3 s jitter, "last sent" in Diagnostics; snapshot_keys PENDING removed only after Mini App PR #3 merges (Uvin's yes)
- [ ] Part 6 self-test: System › Diagnostics › Run self-test + once after each car start parked; pass/fail with numbers; never blocks the cockpit
- [ ] Part 7: unit tests (command ids, speech queue, objs staleness/interpolation, backoff, decoder fallback); fault drills (force-stop Link, hotspot off/on, Pixel airplane 10 s, force-stop car → link 5 s; BT off/on → music 10 s; internet back → Telegram 30 s); verify.sh green; release.sh 1.0.0; install tomorrow; report

## Now: 1.0.0 (brief 2026-12-22, from main f1a2a92 / 0.9.3)

One public release: car vc 33, Link vc 8. Not published until every part passes. Rule changes (map 1 Hz moveCamera, Maps SDK library, video parked only): lessons.md 2026-12-22.

Needs Uvin before the parts that use them:
- [x] Maps SDK key: the existing "Maps Platform API Key" (Maps SDK for Android only, both packages + release SHA-1), Keychain aqua-one-maps-sdk → ~/.gradle/gradle.properties MAPS_SDK_KEY (2026-12-22, not printed)
- [x] verify.sh: that exact key (from gradle.properties at scan time) is blanked in the decoded manifest only; any other AIza key still fails (Uvin's yes, 2026-12-22)
- [ ] Supabase project restored (Part E)
- [ ] One in-car session, after the build (list under Part F)

Order (each line done = its checks pass):
- [ ] Cold start first (it fails today, 1.54 s): tasks/coldstart.md, one change at a time, measured on the player ×3, < 1.5 s
- [ ] A1 `setFlight(label, at)` called from every path (chips, Navigate list, voice goTo, route card, Pixel go, Telegram/Mini App go); unit test per path; snap `d` at once; Routes field mask + polyline; chip = one tap + Go
- [ ] Pure objects + JVM tests (fan-out): act split (C1), share parsing (C4), zoom by speed (B1), Cinema guard (B2), smart destination ranking (B3), fatigue, siren gate, time to contact, sign accept, leave-by time, thermal step-down, offline answers
- [ ] Car integration (one thread): B1 live map (code-created MapView ~2 s after first frame, full screen by resizing, Re-centre, controls 64 dp, long-press pin parked), B2 Cinema + PiP off + moving guard, B3 smart chips, A2 removed static map, C1 car side (two act sets, 1/s), C2 talk/mute (talk gets the in-car moving gates), C7 eta/dm/dla/dlo/mu snap keys (PENDING in snapshot_keys.py), 0.11 Sinhala + offline answers, 0.10 alert/look handling
  - [x] Car step B (2026-12-22, built and unit-tested, not on a device): B1 live map (one MapView in a box over the card / in-flight slot / full screen, 1 Hz moveCamera, Re-centre, 64 dp controls, destination sheet, parked pin), B2 Cinema + CinemaGuard, B3 smart chips (trip_ends), C7 eta/dm/dla/dlo, 0.10 alert chime / nearest stop / sign limit by OSM way id; Maps Static removed. Device checks: the [UNVERIFIED] list in the step report
- [ ] Link integration (one thread): one microphone owner (crash > talk/listen > siren), C1 Drive tab, C2 Talk, C3 Maps SDK map tab + search + recents, C4 share to car (redirects only for maps.app.goo.gl/goo.gl/google.com), C5 car-on notification actions (Talk opens the app if the service has no mic type), C6 Walk to car, C7 Live Update ETA, 0.10 Full Power + Guardian Eye + Siren + Vision + switches, 0.11 Leave-by
  - [x] Link step 1 (2026-12-22, built and unit-tested, not on a device): mic owner, C1–C7, 1 s act gate, ask ids/lang, Maps Static removed; Link release APK 600,203 B (Maps SDK, arm64 only). Device checks: the [UNVERIFIED] list in the step report
  - [x] Link step 2a (2026-12-22, built and unit-tested, not on a device): 0.10 Full Power (Ai.kt), Guardian Eye, Siren Alert, Pixel Vision + look, Camera check, AI switches, 10 s alert gate, debug-only speed override (.debug package). Link release APK 79,113,093 B (was 600,203 B: ML Kit, MediaPipe and LiteRT native libraries, stored uncompressed). Device checks: [UNVERIFIED] list in the step report and LINK.md › 0.10
  - [x] Link step 3 (2026-12-22, built and unit-tested, not on a device): 0.11 Leave-by (LeaveByReceiver: own alarm, LeaveBy.wake/due, one location, Routes TRAFFIC_AWARE with the Vault maps_key, Telegram + notification, done checks in prefs), Part I Pixel side (MsgListener: msg, msg_read → msg_text, msg_reply → RemoteInput → msg_sent, 30 min in memory), Settings › Messages and Leave-by. Device checks: [UNVERIFIED] list in the step report
- [ ] Uvin's additions (2026-12-22): (1) cabin bell: an original synthesised "ding" (bell partials, exponential decay; no airline's real chime, CLAUDE.md rule 6) before the seat-belt line and the cabin announcements; (2) talk with Captain by voice from the player and the Pixel: open-vocabulary through the Pixel recognizer, commands first, else Gemini; (3) "take me to <any road or place>": not a saved place → setFlight with the spoken text as the destination (Routes with an address destination, the map pin from the route's end), then Google Maps directions; parked: at once; moving: from the voice pill only (the driver's own words, one tap), never typed
- [x] Cabin bell: synthesised struck "bing" (932 Hz + 3 partials, 1.4 s) before every captain's announcement; the voice starts 700 ms in
- [ ] Part G intent table: one table (id, fixed phrases → Vosk grammar via distinct(), keyword rules for free speech, action, moving rule); normalise (lowercase, punctuation, filler: please/captain/hey/can you/could you/the/my); exact → keywords → saved place; Gemini fallback with intent ids → JSON {intent, arg, say}; every action ends in a spoken reply; no duplicate non-safety line within 60 s; a new greeting replaces a queued one. Tests: every phrase → exactly one intent, every intent has a reply, Vosk unknownWords empty, link_e2e talks each intent's first phrase
- [ ] Part H guest welcome (Uvin, 2026-12-22): one way in only, the Pixel's typed box while parked → act welcome; the name is used for that one announcement and dropped (no prefs, no list, no welcome back); no car keyboard, voice or Telegram /welcome. Script: bell + card when parked, parts dropped when data is missing, offline only; script builder unit test
- [ ] Part I messages: Pixel NotificationListenerService (WhatsApp, Google Messages, Telegram) → msg {id, from, app} while linked; car chip + "Message from X on WhatsApp." once per sender per 2 min (muted with Captain except the chip); "read it" / chip tap → msg_text {id, text ≤ 300}; "reply on my way" → "Send 'on my way' to X?" → "yes" → RemoteInput on the Pixel; text only on the sealed link, never logged/stored/snap/Telegram/Supabase; parser unit tests per app; link_e2e msg → chip → read → reply only after yes
- [ ] 0.10 test mode (Uvin, 2026-12-22): Link Settings › "Test mode (parked)" + one adb command; Guardian Eye, Siren and Vision with speed gates at 0; refused while moving; off at car off or after 15 min; alerts carry test:true and the car says "Test." first; in the release build (the debug build is a separate app without the pairing and keys)
- Order (Uvin, 2026-12-22): e2e tests green → production-grade pass → car session on release candidates over adb → release.sh 1.0.0 → Uvin runs Check for update on the player
- [x] Supabase restored by Uvin (22 Dec 11:17); Realtime broadcast to a throwaway channel: HTTP 202 (2026-12-22)
- [ ] A4 tools/qa/buttons_e2e.sh: every control on both apps on the emulator; failures listed here and fixed; then on the real player and Pixel with screenshots
- [ ] Reviews: multi-lens adversarial pass on the whole diff (correctness, driver safety, privacy/security, performance on the RK3326)
- [ ] Emulator: link_e2e + new checks (go moving sets d + acted ok, say moving refused, talk handled, talk "show me the car" moving doesn't spin, mute sets mu, yt parked opens YouTube / moving refused), buttons, wake, live, hq
  - [x] 2026-12-22: link_e2e § "1.0: remote, talk, messages" (44 new checks: go/say/yt/welcome by speed, talk said echo, mute mu + muted chip, yt intent and URL refusal, welcome privacy, Part G intent suite parsed from Intents.kt, Part I msg → read → reply → yes → sent, 2 min gate). link_e2e 85/85, live 10/10, hq 45/45 (no /welcome in it), wake 15/15. Buttons still open
- [ ] Part F in-car session (Uvin): memory gate + cold start ×3; 10-min drive map follows; full screen; long-press pin; Cinema parked then auto-pause; Pixel Drive controls, Talk, share to car, Walk to car; 10 starts (link within 3 s of Wi-Fi, car-on notification within 5 s); Pixel 0.10 session (face, siren, camera check, 20-min thermal)
- [ ] Final QA gate (Uvin's QA checklist, 2026-12-22), before release.sh:
  - [ ] Prompt injection: hostile corpus against the car's Gemini reply parser (only allowed intent ids run; never yes, save_home, reply, welcome; parked rules hold; length caps) and the look path (a sign's text is only spoken, never run as an intent)
  - [ ] Statistical gates in the car session (counts fixed before testing): Guardian Eye ≥ 9/10 eye closures alerted and 0 alerts in 10 min of normal sitting; Siren ≥ 4/5 plays; signs ≥ 8/10 readings right; below a bar blocks the release
  - [ ] Exploratory: adb shell monkey -p com.iamuvin.copilot (a few thousand events, emulator); every crash becomes a fix + a test
  - [ ] Independent sign-off: the evaluator agent on the whole 1.0 diff (keys, agent-like Gemini intents)
- [ ] Release 1.0.0: verify.sh + MobSF no new highs; release.sh asserts MAPS_SDK_KEY; pixel_setup.sh; player Check for update; report with every check and APK sizes before (car 51,162,313 B at 0.9.2; Link 279,907 B at 0.9.0) and after

## Now: 0.9 → 0.11, eight new features (brief 2026-12-21)

Rules: no hardware, no OBD, free services only (Gemini free tier, Routes and Maps Static in the free calls, Open-Meteo non-commercial, Telegram, on-device ML). New libraries only in the Link app (CameraX 1.7.0, ML Kit face 16.1.7, object 17.0.2, text 16.0.1, MediaPipe tasks-audio 1.5.0 + bundled yamnet.tflite); the car app stays platform-only. LINK.md first, then pure rule objects with JVM tests, then wiring. One release per version through tools/release.sh after verify.sh and MobSF. APK sizes before: Link 261,635 B, car 51,142,033 B.

Design decisions (from the code map, 2026-12-21):
- Pure rule objects take primitives only (org.json is a stub in JVM tests): car `Hazards.kt`-style objects next to Logbook, Pixel objects next to Imu/Rules.
- Storage stays prefs JSON (there is no SQLite): pothole hits capped (oldest unconfirmed dropped first), confirmed potholes and flood spots kept.
- New voice phrases go into `COMMANDS` (Vosk grammar, else they reach Gemini): "that's a bump", "flood here", "cancel", "what does that sign say". Check each with `Ears.unknownWords`.
- Crash: the countdown and the Telegram send run on the Pixel with their own wake lock and never depend on the link (the player may die in the crash). `crash_cancel` goes both ways. The cockpit countdown opens a Vosk "cancel" listener by itself.
- Leave-by runs while the car is off: its own alarm schedule and a one-shot location, not `calendarTick`.
- Full Power calls startForeground again from the visible app with camera|microphone added; manifest gets CAMERA + FOREGROUND_SERVICE_CAMERA. CameraX binds to a LifecycleRegistry owner in the service.
- The siren classifier and the Pixel SpeechRecognizer never share the mic: the classifier pauses for `listen`.
- Rain: `fetchWeather` adds `precipitation` to `current`; Open-Meteo's value is mm over `interval` s (900), so mm/h = mm × 3600 / interval; heavy = 7.6 mm/h. Driving cadence 10 min.
- Sign limit "until the road changes": `Roads.osm` keeps the way id, and the sign limit clears when the id changes.
- Guardian Eye test build: debug Link app with applicationIdSuffix ".debug" installs beside the release (no uninstall, no lost keys); the speed override exists in the debug source set only.
- Privacy in LINK.md: leave-by puts the event title in Telegram and a notification; "ask the road" sends one rear-camera frame to the Gemini free tier; `ask` gets `lang`.

Needs Uvin (raised 2026-12-21):
- [ ] One Pixel session per release, phone unlocked: face in front of the front camera (Guardian Eye), a siren sound, the Camera check "Road visible" tick, 20-min thermal run on the charger
- [ ] Player over adb Wi-Fi once before 0.11: `tts.isLanguageAvailable(si-LK)` result

0.9 data we already have:
- [x] LINK.md: alert, stop, crash (Pixel → car); look, crash_cancel, tg (car → Pixel); crash_cancel also Pixel → car; alert rate rule
- [x] Pothole Memory (car): hits, 2 hits within 15 m on different days, "Pothole ahead" 150–250 m, ±30°, ≥ 25 km/h, once per pothole per trip; "that's a bump" relabels the nearest point within 50 m behind
- [x] Smooth Landing (Pixel): stop = 15+ km/h down to < 2; peak forward jerk over the last 3 s; score = 100 − 8 × jerk, clamped; send stop {score}; trip score = average
- [x] Black Box + Crash Call (Pixel + cockpit): 60 s ring at 10 Hz; crash = ≥ 4 g at ≥ 15 km/h, then ≤ 3 km/h within 5 s, then still 10 s; 60 s countdown both sides; cancel by tap or "cancel"; no cancel → Pixel Telegram to the owner chat + buffer file; never calls
- [x] Monsoon Mode (car): precipitation every 10 min driving; "flood here" saves a spot; heavy rain → warn once per spot within 500 m ahead
- [x] Flight report: landing score, potholes hit, hard brakes, minutes of rain
- [x] Unit tests: pothole confirm/ahead/relabel, landing score, crash machine, rain threshold, alert rate limit
- [x] Emulator: link 41/41 (12 new: tg, pothole ahead once and not at a speed bump, bump stored + counted, "that's a bump", "flood here", stop scores, crash countdown shows, Cancel tells the Pixel, Pixel cancel, report), live 10/10, wake 15/15, hq 45/45 (rerun on the 0.9.0 build; the first run read 0.9.0 from gradle against a 0.8.3 APK)
- Unit: car 28 (RoadMemoryTest 12), Link 50 (LandingTest 10, CrashTest 13). Two review rounds (spec, 3 lenses) fixed: Pixel heard the car's "cancel" line and cancelled itself; black box copied at the rule, not after the countdown; car cancel with no link now kept and resent; countdown synced by `ms`; cockpit brought to the front; never full screen while moving; Pixel forgets a dropped chat; day from the corrected clock; bump labels survive the cap; NaN guards
- Open for Uvin: a countdown that starts while the car is moving (a false positive) only hides on the car; should moving off cancel it on both sides? The crash rule reads the fused 50 Hz linear acceleration [UNVERIFIED for short impacts, HARDWARE.md]
- [ ] Release 0.9 (car vc 29, Link vc 4); the new icon ships here; Pixel install -r; in-car checks list
- Maps key done by Uvin (2026-12-21): com.iamuvin.copilot.link + release SHA-1 on the "Aqua One Routes" key, Maps Static API enabled
- [x] Released v0.9.0 (car vc 29, sha256 c4dfc488…; Link vc 4, sha256 29cb5d4e…). APK sizes: Link 261,635 → 279,907 B, car 51,142,033 → 51,162,313 B. Pixel: install -r over 0.8.3 at home, keys stored, screens fine at 1.0 and 1.5; it shows "Paired car: Not paired"
- [x] Released v0.9.1 (car vc 30, unchanged code; Link vc 5): the Link app never found the hotspot on Android 17 (it is a LOCAL_NETWORK there), so the car could not link (lessons.md). Pixel on 0.9.1: "listening on wlan1", LISTEN on the hotspot address only
- [x] In-car session 2026-12-21: player was still on 0.7.14 (no 0.8 had reached it): installed 0.9.1 over adb (release APK, sha checked). Pixel hotspot fixed and paired by QR: link up both sides, speed from the Pixel, Google Maps on the player fed by the Pixel (mock location app set). The voice was silent because the player was in silent ringer mode (it mutes media and speech on this unit): volume up fixed it; greeting and "Where to?" heard by Uvin. Supabase project paused (NXDOMAIN): Mini App live view down until Uvin restores it
- [x] 0.9.2: "Sound off: press volume up" on the pill and in Diagnostics; mock location retried at link up; speed review (5 defects: Pixel burst kept the oldest fix, speed made up from Pixel positions, head unit GPS above the Pixel, NMEA above the Pixel, a rejected fix blanking others); satellite map with road names on the car and the Pixel. link_e2e 41/41
- [ ] Cold start 1.54 s vs 1.5 s since the 0.8 redesign: the change list is in tasks/coldstart.md; apply one at a time and measure on the player (0.10 week)
- [x] Released v0.9.2 (car 31, sha256 1101d18e…; Link 6, sha256 cd28fbe8…); Pixel on Link 0.9.2, listening on wlan1, the player relinked at once
- [x] Player on 0.9.2 (31) over adb (release APK, sha checked, 11:57): link up 1.8 s after start, greeting played, mock location allowed
- [x] Released v0.9.3 (car 32, sha256 20e111ce…; Link 7, sha256 dd116c91…): "Please fasten your seat belt." in every start-up briefing. Player and Pixel on 0.9.3 over adb (12:07); greeting 287 chars heard with sound on, link up 1.8 s after start
- [x] Player Wi-Fi: Galaxy S22+, SLT FIBER and both iPhone hotspots forgotten (Uvin's go-ahead, 12:06); "Uvin's Pixel 8a" is the only saved network
- [ ] Uvin: restore the Supabase project (Mini App live view)
- In-car session: the car in READY (not ACC), CarPlay off; Pixel on USB to the Mac, player over adb Wi-Fi on the Pixel hotspot

0.9 in-car checks (Uvin, with the Mac):
- [x] Pixel hotspot always on, "Turn off hotspot automatically" off (Uvin, 2026-12-21)
- [ ] The player joins the Pixel hotspot; the Mac joins it too
- [ ] Player: System › Check for update → 0.9.1 (30); the new icon in the drawer; System footer shows "Weather data by Open-Meteo.com"
- [ ] Pair: player System › Pixel shows the QR; the Pixel's camera opens it; the car code matches on both screens; tap Pair. Then the car's Link tile is green and the Pixel's Car tab says Player: linked
- [ ] Telegram: /version in HQ › System answers "… 0.9.1 (30)."; /status answers; the Pixel's bot row says "Sent to the car" only if the car had no token
- [ ] Drive: speed from the Pixel; a stop from 15+ km/h; a bump says the turbulence line (once a trip)
- [ ] Right after a speed bump: "that's a bump" → "Got it, a speed bump. I won't warn you there."
- [ ] Parked or slow, with GPS: "flood here" → "Flood spot saved. I'll warn you here in heavy rain."
- [ ] Trip end (READY off, or 10 min stopped): the Trips report ends with "Smooth Landing N over S stops, P potholes hit, R min of rain."
- [ ] Next days, same road: "Pothole ahead." 150–250 m before a pothole hit on two days, at 25 km/h or more; never at the relabelled bump
- [ ] In heavy rain only: "Flooding reported ahead." within 500 m of a saved spot
- Not testable on purpose: the crash rule needs a real 4 g impact. The countdown, cancel both ways and the report were checked on the emulator; never test it by dropping or striking the phone

0.10 Pixel full power:
- [ ] Full Power (charging, thermal < SEVERE, from the foreground); step down at MODERATE (Vision off) and SEVERE (camera and sound AI off); crash never steps down
- [ ] Guardian Eye: front camera 640×480 ~5 fps, ML Kit face FAST + classification; yaw baseline = median of the first 30 s; fatigue 2 / fatigue 1 / distract at ≥ 20 km/h; no face 30 s = silent; no frame stored or sent
- [ ] Siren Alert: YAMNet AUDIO_STREAM, siren classes, ≥ 0.5 in 2 windows in a row at ≥ 10 km/h, 60 s cooldown; car ducks the music; paused while Captain listens
- [ ] Pixel Vision: parked Camera check, "Road visible"; FCW by box-height time to contact; speed signs twice in 3 s; "what does that sign say" → look → Gemini → spoken; camera time-sharing when no concurrent pair
- [ ] AI switches in Link Settings (all on, Vision off until the camera check)
- [ ] Unit tests: fatigue counters, siren gate, time to contact, sign accept, thermal step-down
- [ ] Real Pixel: install, Full Power start, camera check preview, siren test, Guardian Eye with the debug speed override, thermal log 20 min
- [ ] Release 0.10; in-car checks list

0.11 Captain, proactive:
- [ ] Leave-by: calendar events in 3 h with a location; Routes at 60 and 20 min before; leave-by = start − drive − 5 min; Telegram from the Pixel + notification
- [ ] Sinhala voice: Settings › Captain language; fall back with "Sinhala voice not installed on the player"; Sinhala fixed lines listed in docs for Uvin; Gemini answers in the chosen language
- [ ] Offline answers: Gemini > 3 s → speed, time to destination, where parked, today's cost from local data; else "No signal, ask again later."
- [ ] Unit tests: leave-by time
- [ ] Release 0.11; in-car checks list

## Progress (2026-12-01)

Code for M0 + M1 and the 8-angle car stage is written, builds clean (`assembleDebug`, no Kotlin warnings, lint 0 errors), and runs on an Android 11 emulator at 1280×720 (160 and 240 dpi): cold start 648 ms, 64 MB PSS with 12 frames, no crashes. Nothing below is ticked until it passes on the real player, per CLAUDE.md › done.
- Emulator: `ANDROID_AVD_HOME=~/.cache/aqua-avd emulator -avd aqua` (SDK in `~/.cache/byd-toolchain/android-sdk`).
- Released v0.1.0 (release-signed, R8, 408 KB) at https://github.com/uvindev/aqua-one/releases. Download page: https://uvindev.github.io/aqua-one.
- Added on request: female en-GB voice (measured pitch), Google Maps driving guidance, follow-the-finger car stage. Car frames: 7 of 8 views (`car_270` missing), lights for 000 and 045.
- Key: `~/.android/aqua-one.jks` + `~/.gradle/gradle.properties`. Back both up off the Mac.
- v0.2.2: System › Offline (voice ready check, Maps and speech shortcuts). v0.2.1: welcome briefing + destination question, direct Telegram link (code-based linking), speed gauge, today stats, status line. QA on emulator: briefing in en-gb-x-gba, auto-listen, Telegram commands and attack cases (`tools/qa/fake_telegram.py`), guidance, route-card navigation, self-update 0.1.0 → 0.2.0 through GitHub.
- Not done here: player install and photo, in-car diagnostics, real mic recognition, real bot token, night/lights check at 18:15. M3 plan: `docs/M3-GUIDE.md`.

## Now: IAMUVIN Airlines redesign + Pixel 8a hub (0.8.0 → 0.9, from 2026-12-20)

Source of truth: the design canvas (3 screens), copied to `docs/design/*.dc.html`. Uvin's decisions: map card YES; boarding music = YouTube Music on the Pixel over Bluetooth (AVRCP), not a bundled track. Mini App PR #1 is open: gh-pages `app/` untouched until it merges.

0.8.0 car screen (done = builds, on the player, a photo of the real screen):
- [ ] DESIGN.md + CLAUDE.md rule 6 → IAMUVIN Airlines; decision in lessons.md
- [ ] Exo 2 400/500/600/700 TTF from @fontsource/exo-2 (fonttools); Instrument Serif and Schibsted removed
- [ ] Static background (155° gradient + soft top-right light), glass card drawable, colours
- [ ] Boarding screen: rail 76, top bar 56, grid 320 | rest | 320 × 220 | rest; every card per the design
- [ ] Announcement overlay: seat-belt sign, captain line, transcript, orange bars, Skip / Cleared for take-off
- [ ] In-flight screen: 240° gauge, limit sign, road, flight progress, cabin card, media; only the speed animates
- [ ] Map card: Maps Static image, 30 s / 200 m, tap opens Google Maps. Blocked: Maps Static API not enabled on the Cloud project (403, 2026-12-20); Android-key restriction for it [UNVERIFIED]
- [ ] Car frames: `_lights` + `car_270` cut with rembg isnet-general-use (960×540 canvas, holes filled, largest blob); `tools/spin` cut step; 7 day frames from PR #1 after it merges

0.8.1 (released 2026-12-20, v0.8.1, versionCode 26; emulator: unit 12/12, live 10/10, hq 45/45, link 15/15):
- [x] 7 cut-out day frames from origin/gh-pages app/car; car_090_lights, car_225_lights, car_270 padded 960×536 → 960×540; all 12 frames RGBA 960×540
- [x] CarStage: no saveLayer / DST_IN feather; carWidth from alpha > 128; decode inSampleSize 2 (~480 px)
- [x] SpeedGauge: hidden → value set directly, no animator
- [ ] On the player (needs it on adb): `tools/qa/player_smoke.sh` cold start ×3 < 1.5 s (else ViewStubs for in-flight + announcement): __ / __ / __ s
- [ ] `dumpsys meminfo com.iamuvin.copilot` TOTAL PSS / Native Heap / Graphics ≤ 172 MB: __ / __ / __ MB
- [ ] `dumpsys gfxinfo com.iamuvin.copilot reset`, spin the car 3× → janky frames __, p90 __ ms (< 16 ms); again at simulated 60 km/h in-flight: __, __ ms
- [ ] Car posts to Telegram HQ again (last post 2 Dec)
- [ ] Photos: 4 day angles + 1 night, no backdrop, full tyres

0.8.2 security pass (released 2026-12-20, v0.8.2, versionCode 27; emulator: unit 13/13, live 10/10, hq 45/45, link 16/16; MobSF 62, 2 highs triaged):
- [x] Vault.kt: tg_token, google_key, tomtom_key, link_secret wrapped with an AndroidKeyStore AES-256-GCM key; plain values migrated at start, then deleted
- [x] network_security_config: no cleartext, system CAs, pins for api.telegram.org (tested on the emulator against the real host) and supabase.co (not tested: the project host is NXDOMAIN)
- [x] verify.sh gate: 6 lint checks as errors, gitleaks on the repo, history and APKs, MobSF on the release APK against tools/qa/mobsf_triage.txt; release.sh runs it before publishing
- [x] Skipped items listed in ARCHITECTURE.md › Security
- [ ] Supabase project host in Live.kt returns NXDOMAIN: Uvin decides (restore the project or give the new ref)
- [ ] Kotlin 2.0.21 has CVE-2026-53914 (build-cache deserialization, build machine only; fixed in 2.4.20); Gradle 8.11.1 has CVE-2026-22865 (fixed in 8.14.4). Bumping needs Uvin's OK, and compatibility with AGP 8.7.3 is [UNVERIFIED]
- [ ] On the player: `getprop ro.adb.secure` __, `ro.debuggable` __ (if adb.secure is 0: wireless debugging off when not developing)

0.8.3 Pixel app day look + car sync (released 2026-12-20, v0.8.3, versionCode 28; car APK sha256 50730b42…9283, aqua-one-link.apk sha256 c9db82e9…74bd; emulator: unit car 16/16 + link 27/27, link_e2e 29/29, live 10/10, hq 45/45, wake 15/15; verify.sh green, MobSF car 62 with 2 highs triaged, Link 78 with 0 highs; evaluator PASS on `act`):
- [x] docs/design/Link{Home,Map,Car,Setup,Pair,Live}.dc.html copied from the canvas, plate replaced with a placeholder
- [x] LINK.md: snap, places, act, acted, bye; cadence; moving refusal; allowlist; size and bracket limits; maps_key over adb stdin
- [x] Car: fromApp takes a reply sink (Telegram default unchanged); Pixel act → same handler, confirmed, refused with why "moving" at 5 km/h+ before the action is read; allowlist only, nothing reaches OBD/CAN
- [x] Car: snap on connect, every 5 s driving / 60 s parked, at once on s, sl, d, tf, places, vo change or after an act; places [{n,la,lo}] on connect and on change, at most 18 (40-char names, brackets to ( ), fits 4 KB)
- [x] Every line both ways maps [ { ] } inside strings to ( ) (car PixelLink.send → unbracket, Pixel Wire.value), so free text can't trip the 32-bracket guard
- [x] Unit tests: worst-case places (Sinhala and bracket names) and an all-bracket snap stay under 4 KB sealed and 32 brackets; Pixel free text likewise
- [x] fake_pixel + link_e2e: snap, places, moving refusal, parked lim acted ok and sl changes, q cleaned, unknown act refused, 31-bracket go label, vo/ob in the first snap
- [x] Pixel: 4 tabs (Home, Map, Car, Settings) + Pair in the day look, Exo 2 bundled, 48 dp targets, edge to edge; name and plate only from snap
- [x] Pixel: controls grey while snap.s is driving or unlinked; speed alert steps 50/70/120/150 with lim
- [x] Pixel Map: Maps Static only while visible, cached, ≤ 50 a day, 403 = not again today; maps_key by adb extra into the Vault; markers from places, car from snap; sheet d and tf
- [x] Pixel Car: dots from g, gs, ss, vo, ob and the link state. vo = Ears.ready, ob = "none" (CarSpeed has a read-only ELM327/CAN reader; "linked" once an adapter is paired). Mini App rows for vo/ob come after 0.8.3 (snapshot_keys PENDING)
- [x] Pixel power: pressure 1 Hz, gravity UI, linear acceleration GAME; car off 60 s → sensors, GNSS and wake lock stop; tether broadcast instead of polling; UI tick only while visible; no KEEP_SCREEN_ON
- [x] Live Update phase 1 (promoted ongoing chip, no ETA)
- [x] Link app release-signed with the AQUA_* keystore, minified; versionCode 2, 0.8.3. Certificate SHA-1 E4:56:AA:B6:FA:FA:11:88:72:0B:3E:65:D5:19:23:86:43:10:F2:AF
- [x] verify.sh: link assembleRelease + lintRelease, MobSF on the Link APK; release.sh attaches aqua-one-link.apk with its SHA-256 and both R8 maps, tags the pushed HEAD, refuses a dirty tree
- [x] DESIGN.md "Phone look (day)"
- [x] tools/qa/pixel_setup.sh: install -r (stops on a signature mismatch, never uninstalls), grants, deviceidle, keys over adb stdin, screencaps at 1.0 and 1.5 font scale

0.8.3 needs Uvin's hands:
- [ ] Pixel on USB: `bash tools/qa/pixel_setup.sh` (install -r over the release build already there, grants, current keys over stdin, set / not set lines only, screencaps); run done 2026-12-20 (versionCode 3); still to do: compare with canvas boards 4–9; verify the SetupActivity taskAffinity fix (Settings tab returns to the app)
- [x] New icon "road to the horizon" (canvas board 10) in both apps: background, foreground, monochrome; car icon ships with 0.8.4, no release for it. Link versionCode 3, release built and signed
- [x] Pixel (2026-12-20): versionCode 3 installed by `tools/qa/pixel_setup.sh`; grants; Gemini key, bot token, maps key stored; tabs, Pair and status bar at 1.0 and 1.5; new icon seen in the app drawer (it isn't on a home-screen page). Root cause of the earlier offline: a stale adb server transport; `adb kill-server` cleared it
- [ ] Pair the Pixel with the car (QR); check snap, places, Map tab, Car tab dots, a parked lim step, and a refusal while moving
- [ ] Player: System › Check for update → 0.8.3 (the updater asks before installing). Rollback = 0.8.4 with a higher versionCode, never a downgrade
- [ ] Power targets on the Pixel: 1-hour drive ≤ 5 %, parked overnight ≤ 1 %
- [ ] Decide: hold the trip end 2 min after ACC off (one report and one GPX per flight) or keep two reports
- [ ] Decide: Live Update ETA (needs new snap fields); promote the chip on every drive or only with a destination
- [ ] Optional: the real plate and home coordinate are in already-pushed files (CLAUDE.md, link_e2e.sh, live_e2e.sh, hq_e2e.sh, fake_pixel.py, docs/design/Main.dc.html); scrubbing them means a history rewrite

0.8.3 car start and stop (car side, emulator-verified 2026-12-20; nothing on the player or Pixel yet):
- [x] Start log: t0 = SCREEN_ON or process start (elapsedRealtime); cockpit, wifi, gateway, link, pixel, fix, online, telegram, phone, tts, voice, greeting, logo; last 20 in filesDir/starts.log, System › Diagnostics; one "Start: …" line to HQ › System (missing items left out); "last stop: sent in N s / didn't finish"
- [x] Wake: PixelLink resume (kick + wake), Wi-Fi onAvailable/onLinkPropertiesChanged wake it, backoff 0.5/1/2/4 s (60 s holds kept only for a wrong or refusing Pixel), sealed bye + pause at SCREEN_OFF, socket bound to the Wi-Fi network; writer thread quit on stop
- [x] Cockpit from cache at once (parked spot, weather, today, 0 km/h for 10 s); tiles = Link, GPS, Internet, Phone lights + voice dot; logo 1.2 s, long wakes only, tap skips; start-up greeting no longer under the full-screen announcement
- [x] Voice model after the greeting or at 8 s on a background-priority thread; GPS wedge: never spoken while Pixel fixes flow, HQ note weekly
- [x] Stop: PARTIAL_WAKE_LOCK ≤ 10 s, released in finally; commit() before the network work; WAKE_LOCK permission; the restored parked spot is never re-posted as a new one
- [x] Flap < 2 min: same flight, trip resumed, no logo, greeting or "is on"; a resumed trip's GPX gets a -2 suffix instead of overwriting the first part
- [x] Clock before BUILD_TIME: trips and snapshots wait; a GNSS fix time stands in until network time
- Results (emulator-5600, fake_pixel): `tools/qa/wake_e2e.sh` 15/15 (3 × 180 s off, 2 × 30 s off). Long wakes: link 0.0 s after Wi-Fi (the emulator doesn't suspend), greeting 43–49 s = 3 s + up to 20 s phone wait + the briefing's own length (the mark is at the end of speech; nothing waits on it). Cold boot (adb reboot): cockpit 0.4 s, link 0.5 s, fix 0.5 s, wifi 3.6 s, voice 8.6 s. Clock set to 2020: trip and snap stamps came from the fake Pixel's fix time
- [ ] On the player: 10 cycles (KEYCODE_SLEEP, 3 min, KEYCODE_WAKEUP) from starts.log; then in the car: 5 key cycles with the Pixel (each shows its Start line in HQ), 1 cycle with 30 s off
- [ ] Known: a flap after a trip end sends the trip report at ACC off, and a second, whole-trip report when the resumed trip ends (decision above)

0.8.x Pixel 8a "Aqua One Link" (com.iamuvin.copilot.link): hotspot-only bind, foreground service, socket 7014, v3 handshake (HMAC + AES-GCM, docs/LINK.md), QR pairing with car code, Pixel fix as the speed source, Geocoder place names, battery, secrets by adb extra, Keystore-wrapped.
0.9 airline layer: flight phases (fp in the snapshot), original chime, offline announcement templates, Gemini on the Pixel (free tier, no billing; prompts carry a place name at most; no Maps grounding), Ask Captain Aqua.

## Now: speed, live Mini App (0.7.10–0.7.14, 2026-12-02)

Root cause of "speed wrong" (measured on the player, drive 08:41–09:06): the GNSS driver was wedged after 6.6 days of sleep-only uptime (no GnssStatus at all), the CAN speed signal is 0 (no CAN box), so only Wi-Fi fused speed came through, about every 10 s. A reboot woke the driver; the signal is still 1 satellite at 13–21 dB-Hz beside the house.

- [x] Fused speed labelled ESTIMATE, held 20 s, never chimes or alerts (0.7.10)
- [x] iPhone GPS through Telegram live location: provider "iphone", long-poll only while points flow, car-off reminder to stop sharing (0.7.11, `tools/qa/live_e2e.sh` 10/10)
- [x] 27 speed-pipeline defects from the audit and two reviews (0.7.12); greeting always says the name
- [x] Mini App renders speed source, real GPS state, traffic delay; `tools/qa/snapshot_keys.py` in verify.sh keeps the car and the Mini App in step
- [x] Live Mini App over Supabase Realtime, AES-256-GCM end to end, ids only in the link fragment and per-bot DeviceStorage (0.7.13; Playwright 28/28 incl. real Supabase)
- [x] Released v0.7.13 on GitHub; installed on the player; player rebooted; GPS woke (1 satellite)
- [x] Stuck-GPS advice: no GNSS status after 2 min with a day or more of uptime → "Restart the player" (0.7.14)
- [ ] Open-sky GPS test: ≥ 8 satellites at 30+ dB-Hz means the antenna is fine; ≤ 2 under 25 means the antenna or its lead (Uvin, in the car)
- [ ] Exact speed hardware, if wanted: Bluetooth OBD-II adapter (Classic SPP works today), or GPS2IP on the iPhone (≈50 lines on the player)
- [ ] Supabase free project may pause after a quiet week (broadcast isn't activity); the car warns in HQ › System after an hour of refusals
- [ ] Live Mini App on the iPhone: open from the bot's menu button once, then check "Live · N s ago" while the car is on

## Now: 0.7.0, fix everything on the real player, bigger and richer home (2026-12-01)

Every new feature ships in 0.7.0. One commit per item. Player commands go through a guarded adb wrapper that refuses anything that isn't `auto_rk_t20`. Only a release-signed APK goes on the player (`adb install -r`), never `installDebug`: 0.6.1 there is release-signed and its prefs hold the Telegram link.

Layout arithmetic (1280×720, density 1.0): 24 px padding leaves 1232×672. Top strip 56 + gap 12 + middle 480 + gap 12 + dock 112 = 672. Middle: left 60% (about 740 px, the car at 95% is about 700 px wide and 390 px tall, plus the plate), right 40% (about 480 px: gauge card with 64 px limit chips, then the now-playing card with 64 px buttons). Glance mode hides only the date, weather and caption. The dock stays, because Voice lives there.

- [x] 0 Player on adb Wi-Fi, model guard (`padb`); paired, port changes after sleep or CarPlay
- [x] 1 Audit of the installed 0.6.1 before any install: crash buffer, warnings, location/GNSS, media session, audio while speaking, meminfo, cold start, a screenshot of every screen. Each problem goes below with its evidence
- [x] 2 Speed source: the stock HOME app and carletter/nakamichi packages pulled and decompiled with jadx; settings grep; source → HARDWARE.md with evidence. UI: "--" and "No GPS · N sats" until a real speed, never 0 when unknown
- [x] 3 Speech offline: GoogleTTSRecognitionService if declared, else Vosk (abiFilters from the player, R8 keep rules, lessons.md reason, PSS measured). Grammar from the handler and saved places, `[unk]` for the rest; unknown place → "Open Google Maps to search". No spoken question while recognition is unavailable
- [x] 4 Remove the map: MapView code, mapBox/mapHome, play-services-maps, MAPS_API_KEY placeholder, BuildConfig.MAPS, android.useAndroidX, http.legacy; keep the navigation intent and turn card. `~/.gradle/gradle.properties` MAPS_API_KEY line (outside the repo, needs permission)
- [x] 5 Home: 56 px top strip (time, date, weather, GPS sats, phone, Telegram, offline, headlights); left 60% car stage at 95% width with the plate; right 40% gauge (clock 64, speed 120) with 50/70/100 chips and now-playing (MediaController prev/play/next); 112 px dock: Navigate, Voice, Phone, Radio, Music, More; More → full-screen grid (Trips, Fuel, Reminders, Parked car, Weather, Telegram, Stock apps, System). Phone/Radio/Music → the player's own apps, a tile is hidden when its app is missing. Touch ≥ 64 px
- [x] 6 Car frames: all 8 angles and the 4 planned `_lights` frames exist now (`car_270`, `car_090_lights`, `car_225_lights` added 16:31 by another session, committed in 0.7.0). No mirror stopgap needed: a mirrored `car_090` gives the `car_000` view, not `car_270`. Existing 960 px q85 WebPs are wider than the 700 px stage, so no re-encode. `docs/RENDER-PROMPT.md` for optional extra `_lights` frames
- [x] 7 Start-up voice under 8 s: greeting + at most one useful line; name only when the owner's phone is the connected Bluetooth device (address saved in prefs, not in the APK), else "Welcome"; GPS mentioned only after 2 min without a fix; 3 s after boot once TTS is ready; usage from dumpsys audio → HARDWARE.md
- [x] 8 Speed colours: champagne < limit, amber limit+1…+9, red ≥ limit+10, 3 km/h hysteresis; red → chime + "Speed", once per 60 s, never with unknown speed; chips saved; "limit fifty/seventy/hundred"
- [x] 9 Driving extras: break reminder after 2 h without a 10 min stop (spoken + Alerts); trip report (distance, time, top, average, minutes over the limit, harsh brakes/accels from speed, ≤1 per 3 s) + snapshot keys; rain warning (Open-Meteo minutely_15, online and driving, ≤1 per hour)
- [ ] 10 Offline first: everything in step 10 works with no internet; weather shows its age; offline icon. Tested with the internet off and Wi-Fi up, or on the emulator
- [x] 11 Telegram: health check (token never printed), deleteWebhook if set, token to the player by `am start --es bot_token`, pairing dialog with a "Pair in Telegram" button and a QR code for `t.me/<bot>?start=<code>`, getMe/link timeouts 10 s. Done when the bot answers /start in Launcher and the Mini App opens with live data
- [ ] 12 verify.sh green (still fails on a token pattern), 0.7.0 (10), GitHub release, `adb install -r` on the player, audit again: no crashes, cold start < 1.5 s, screenshots

### Verified on the player (0.7.0 release build, 2026-12-01)

- `tools/qa/player_smoke.sh <player-lan-ip>:<port>`: 17/17. Cold start 992, 1144, 1065 ms. Phone → `com.imotor.contacts`, Radio → `com.imotor.fmam`, Music → `com.imotor.btmusic`, pill over Radio, CarPlay resolves (not launched), clock long-press → System, Stock apps → drawer, listeners gps/network/passive/fused + GnssStatus, no crash. 172 MB PSS (Vosk model; over the 120 MB budget, about 700 MB free on the player).
- Speed sources accepted: gps, network, passive, fused, nmea. A-GPS assist accepted: force_time_injection, force_psds_injection, force_xtra_injection.
- Greeting by name with the iPhone connected; "Where to?" once the model loads; "—" and "No GPS · N sats" with no fix; limit chip persists; swipe turns the car; now playing shows the iPhone's song with working controls; Telegram linked to @iamuvin (QR verified with zbarimg).
- Still needs Uvin in the car: voice commands by ear, "Oovin", speech loudness through the amplifier (USAGE_ASSISTANT), bot admin + /link in HQ topics, /start in Launcher, Mini App on the iPhone (compass sign, location, DeviceStorage), a drive with a real GPS fix, TomTom key (optional).

### Problems found on the player (step 1, 0.6.1, 2026-12-01 17:00)

Player: `<player-lan-ip>`, rockchip `auto_rk_t20`, Android 11, **32-bit userspace (`armeabi-v7a,armeabi`)**, 1280×720 @160. Paired over Wi-Fi; the adb server must run outside the Claude sandbox, or `adb connect` fails with "No route to host".

- [ ] Speed shows `0` with no GPS fix (screenshot 061_cockpit). Fix: `--` and "No GPS · N sats" until a real speed (step 2)
- [ ] GPS: 17 min running, `last location=null`; KPI over 5 days: 9104 fixes, mean CN0 21 dB-Hz (weak antenna), mean TTFF 175 s, used constellations GPS, QZSS, BeiDou. Network position works
- [ ] Stock launcher speed (`com.android.launcher3`, `model/NaviModel.java`, jadx): `LocationManager` `gps` provider at 1 s, speed ≤ 1 m/s → 0, `notifySpeedChanged(0)` on attach, so it shows 0 when unknown. Second source: broadcast `AUTONAVI_STANDARD_EDIT_SPEED_IMOTOR` with int extra `AUTONAVI_STANDARD_SPEED_IMOTOR`. `im_vehicle_service` (`com.clw.vehicleinfos`) carries CAN speed codecs, but there is no CAN box. → same GPS source as ours, plus that broadcast
- [ ] Speech: "Install Google voice", Diagnostics "Speech services: none". `com.google.android.tts` declares `GoogleTTSRecognitionService`, but `android:enabled=@bool/enable_tnt_components` is false below API 31; its `FORCE_ENABLE_TNT` activity only enables it on `android.hardware.type.automotive` devices (not this one), and `pm enable` from the shell is refused. → Vosk (step 3)
- [ ] Memory 159 MB PSS (budget 120), native heap 67 MB: the map. Removed in 0.7.0; measure again
- [ ] Cold start 918, 937, 1062 ms (`am start -W`, 3 runs): within 1.5 s
- [ ] Car is about 360 px wide in a 780 px column next to the map
- [ ] Caption cut off: the briefing is too long for 2 lines ("GPS is se…"); step 7 shortens it
- [ ] Status line `NO GPS · ONLINE` at 11 sp, too small to read while driving
- [ ] Crash buffer: one native crash in the system's `omx@1.0-service` (`libomxvpu_dec.so`, video decoder), not Aqua One. Aqua One: no crash, no warnings
- [ ] Bluetooth: Android stack, iPhone `<iphone-bt-address>` "Uvin's iPhone 17 Pro Max" connected as A2DP sink + HFP client; media session `com.android.bluetooth` active
- [ ] Player apps for the dock: Phone `com.imotor.dialer`, Radio `com.imotor.fmam`, Music `com.imotor.music` (BT music `com.imotor.btmusic`), phone link `com.imotor.phoneconnect` (0.6.1's label search missed it: "Phone link app: none found")
- [ ] The grey floating circle is the player's own `com.clw.point` touch button, not Aqua One

## Done: master fix list for 0.6.0 (2026-12-01)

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
| `pt` | int | unix seconds parked since (only when parked) |
| `tr` | array | last trip [km×10, min, top, avg, min over limit, harsh brakes, harsh accels, end unix s] |
| `fu` | array | [Rs/km ×10, km/l ×10], 0 when unknown |
| `rm` `rk` | string ≤ 40 / ≤ 24 | next reminder as text, and its key for Mark done |
| `pl` | array ≤ 8 | saved place names (≤ 16 chars), never coordinates |
| `sl` | int | limit in use (road's mapped limit, else the chip) |
| `rd` `lm` | string ≤ 40 / int | current road name (OSM) and its mapped limit |
| `x` `b` | string | group card only: nonce, bot username |

Action back: `{"a":"go"|"home"|"say"|"spin"|"status"|"brief"|"fuel"|"done"|"lim"|"sp","q"?:"text"}`, at most 200 characters of `q`, control and format characters stripped. `go` takes a saved name or `@lat,lng Name`; `sp` is `lat,lng,Name`. From the HQ card (`/start <a>_<nonce>_<b64 q>`, ≤ 64 chars) every action that changes the car waits for Uvin's Confirm. Group card drop order to fit 512: pl, nav, d, rm, rk, rd, w, tr, n, c, fu, p.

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
- [ ] Cockpit layout (`DESIGN.md` › Layout) with a static car cutout and the plate chip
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

## After 1.1

Ideas that arrive during the freeze go here, not into 1.1.
