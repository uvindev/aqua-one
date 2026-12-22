# Production: security and operations

The car app (`com.iamuvin.copilot`, the player) and the Link app (`com.iamuvin.copilot.link`, the Pixel 8a): what protects them, where the evidence is, and what to do around every car session. Written 2026-12-22 from the code at commit 3db51eb. **Update every release.**

## 1. MASVS map

| MASVS | What holds it | Evidence |
|---|---|---|
| STORAGE | Secrets are sealed with an Android Keystore AES-256-GCM key: TEE on the player, StrongBox on the Pixel if it has one (else TEE). Everything else lives in app-private prefs and `filesDir`. No backup and no device transfer. | `app/.../Vault.kt:23` (names: tg_token, google_key, tomtom_key, link_secret), `link/.../Vault.kt:65-69`; `android:allowBackup="false"` and `@xml/no_backup` in both manifests; `app/src/main/res/xml/no_backup.xml`, `link/app/src/main/res/xml/no_backup.xml`; §3 below |
| CRYPTO | Platform JCA only: AES-256-GCM with a 12-byte random IV and the value name (or channel id) as AAD; HMAC-SHA256; `SecureRandom`. No home-made ciphers. | `Vault.kt` (both apps), `Live.kt:113` (`seal`), `PixelLink.kt:296-321`, `link/.../Wire.kt:68-112`; round-trip test `LogicTest.kt:95-97`; `LinkTest.kt` |
| AUTH | No user accounts. Trust comes from a QR pairing secret, a car code the Pixel shows back, and a mutual HMAC challenge on every connection. Secrets are provisioned over adb stdin into DUMP-guarded activities. Telegram HQ is bound to one chat and one user. | `docs/LINK.md` › Protocol (v3) and › Secrets on the Pixel; `SystemActivity` and `SetupActivity` behind `android.permission.DUMP`; `tools/qa/link_e2e.sh` |
| NETWORK | Car: HTTPS only, system CAs only. Telegram is pinned to 2 roots, `*.supabase.co` to 3; the pins expire 2027-12-20. Link: no `network_security_config`, so it gets the platform default for targetSdk 37 (no cleartext, system CAs, no pins). Car ↔ Pixel traffic is sealed per session (link v3: an HMAC handshake, then AES-GCM with direction and counter). Network calls time out after 3 s. | `app/src/main/res/xml/network_security_config.xml`; `docs/LINK.md` › Protocol (v3); `Live.kt` (3 s timeouts) |
| PLATFORM | Exported components are guarded (§2). The pairing QR dialog uses `FLAG_SECURE`. The Live Mini App's ids arrive only in the URL fragment. Six lint security checks are errors in both apps. | `SystemActivity.kt:278` (FLAG_SECURE; the only use in either app); `app/build.gradle.kts` and `link/app/build.gradle.kts` `lint { error += … }`; merged manifests (`aapt2 dump xmltree`) |
| CODE | R8 minify and resource shrinking on both release builds, with keep rules only for JNA/Vosk, the vehicle stubs and MediaPipe/protobuf. No hard-coded secrets: `verify.sh` greps the tree, runs gitleaks on the tree, the history and every APK, and runs MobSF on both release APKs. CI runs the same tests, lint, builds and secret scans. | `app/build.gradle.kts:41`, `link/app/build.gradle.kts:45`; `app/proguard-rules.pro`, `link/app/proguard-rules.pro`; `.claude/verify.sh`; `.github/workflows/verify.yml`; `tools/qa/mobsf.sh`, `tools/qa/mobsf_triage.txt`; 70 car + 124 Link `@Test` annotations at 3db51eb (`git grep -c '@Test' 3db51eb`, a count, not a pass count) |
| RESILIENCE | Sideloaded, not on Play, so there is no Play Integrity. A Keystore error never replaces the key. The car records any uncaught exception and reports it on the next start. The Telegram outbox survives offline periods. The Link app keeps a crash black box. | `tasks/lessons.md` 2026-12-20 (Vault rule); `MainActivity.kt:3633` (`recordCrashes` → `last_crash` → Telegram); `Telegram.kt:112` (`tg_out` outbox); `LinkService.kt:934` (blackbox); e2e: `tools/qa/hq_e2e.sh`, `link_e2e.sh`, `live_e2e.sh`, `wake_e2e.sh`, `player_smoke.sh` |
| PRIVACY | No analytics or crash SDK and no ads. Data leaves the device to the services the owner set up: Telegram (bot messages, GPX), Google Routes/Maps and TomTom (positions), Gemini (Link, questions), and Supabase (ciphertext only, §5). One exception: the ML Kit SDK in the Link app sends Google device info, package name and version, and performance metrics for "diagnostics and usage analytics", through the `com.google.android.datatransport` components in its merged manifest (Google's ML Kit Android data-disclosure page). Images and text stay on the device. Passenger names are held for one announcement only. | `CLAUDE.md` › Don'ts; `tasks/lessons.md` 2026-12-22 (guest welcome); §5 |

Not present at 3db51eb: exit-reason capture (`ActivityManager.getHistoricalProcessExitReasons`) is in neither app. The car has only the uncaught-exception handler above, and the Link app has none. Two changes are in progress, uncommitted on 2026-12-22:
- `link/.../LinkApp.kt`: an uncaught-exception handler plus `ApplicationExitInfo`.
- `link/app/src/main/res/xml/network_security_config.xml`: HTTPS only, Telegram pinned.

*Main session: update the NETWORK and RESILIENCE rows, and the car's exit-reason line, when they are committed.*

## 2. Exported components

Read from the merged manifests of the built APKs (`aapt2 dump xmltree --file AndroidManifest.xml`), so library components are included.

**Car app** (`app/src/main/AndroidManifest.xml`)

| Component | Guard | Why exported |
|---|---|---|
| `.MainActivity` | none; MAIN/LAUNCHER and MAIN/HOME filters | It is the launcher and the Home app |
| `.SystemActivity` | `android.permission.DUMP` | So `adb shell am start` can provision the bot token. Third-party apps can't hold DUMP |
| `.CarListener` (service) | `BIND_NOTIFICATION_LISTENER_SERVICE` | The platform binds it. Only the system holds the permission |
| `.BootReceiver` | none; `BOOT_COMPLETED` | A protected broadcast that only the system sends. It at most opens the launcher |

Not exported: `.AppsActivity`, `.CopilotService`, Play services' `GoogleApiActivity`.

**Link app** (`link/app/src/main/AndroidManifest.xml`)

| Component | Guard | Why exported |
|---|---|---|
| `.MainActivity` | none; MAIN/LAUNCHER | Launcher icon. Ignores extras |
| `.PairActivity` | none; VIEW `aquaone-link://pair` (BROWSABLE) | The car's pairing QR. Any page can fire it, so it stores nothing until Pair is tapped |
| `.ShareActivity` | none; SEND `text/plain` | Share to car. Input only becomes a `go` or `yt` act, which the car checks again (moving, allowlist) |
| `.SetupActivity` | `android.permission.DUMP` | Key provisioning over adb (gemini_key, maps_key, bot_token) |
| `.MsgListener` (service) | `BIND_NOTIFICATION_LISTENER_SERVICE` | Messages read aloud. The system binds it after the user grants access |
| `.BootReceiver` | none; `BOOT_COMPLETED` | Protected broadcast, starts the link service |
| `.SpeedOverrideReceiver` (debug build only) | `android.permission.DUMP` | Guardian Eye bench test, from `src/debug` |
| `com.google.android.play.core.assetpacks.AssetPackExtractionService` (library) | **none**, no intent filter | From Play Core, which comes in transitively (which library pulls it in was not checked). MobSF warning "not Protected". Not triaged yet |
| `...assetpacks.SessionStateBroadcastReceiver` (library) | `INSTALL_PACKAGES` | Play Core |
| `androidx.work...SystemJobService` (library) | `BIND_JOB_SERVICE` | WorkManager, system only |
| `androidx.work...DiagnosticsReceiver`, `androidx.profileinstaller.ProfileInstallReceiver` (library) | `DUMP` | adb only |

Not exported: `CameraCheckActivity`, `LinkService`, `LeaveByReceiver`, and the remaining library components (ML Kit, CameraX, WorkManager, Room, datatransport).

## 3. Data at rest

All of it is app-private. A grep of both apps' `src/main` for `getExternal*`, `MODE_WORLD_*`, `openFileOutput` and `MediaStore` finds one use: `getExternalFilesDir` in `SystemActivity.kt:720`. Separately, Vosk's `StorageService.sync` (Ears.kt:40) unpacks to `getExternalFilesDir` (javap on vosk-android 0.3.75). Both write to the car's app-specific external directory (`Android/data/com.iamuvin.copilot/files`). On Android 11 other apps can't read it, but adb can. It holds only the downloaded update APK and the public speech model, never personal data.

**Car (player), prefs file `aqua` (MODE_PRIVATE)**
- Vault-sealed (`<name>_w`, Keystore alias `aqua_vault`): `tg_token`, `google_key`, `tomtom_key`, `link_secret`.
- Plain, personal or sensitive:
  - Owner profile: `name`, `name_say`, `plate`, `home`, `call_sign`.
  - Places and hazards: `places`, `potholes`, `floods`, `hazards`, `parked`, `parked_at`.
  - Notes and devices: `notes`, `reminders`, `owner_bt`.
  - Telegram: `tg_chat`, `tg_user`, `tg_user_name`, `hq_chat`, and `tg_out` (the outbox: queued messages and file paths).
  - Supabase Live: `live_ch` and `live_k`, the Live channel id and its AES key (`Live.kt:40`). Not in the Vault.
  - `last_crash`.
- Plain, operational: trip and odometer counters, weather cache, update ids.
- `filesDir/tracks/<t0>.csv` and `<name>.gpx`: trip tracks. The newest 30 GPX are kept (`Logbook.kt:185-208`).
- `filesDir/gps.log`, `filesDir/starts.log` (the last key-ons), and `cacheDir/voice-*.wav` (Diagnostics voice test).
- App-specific external storage: `model/` (the Vosk model) and `aqua-one-<code>.apk` (the update download).

**Link (Pixel), prefs file `link` (MODE_PRIVATE)**
- Vault-sealed (`w_<name>`, alias `link-vault`): `pair_secret`, `gemini_key`, `bot_token`, `maps_key`.
- Plain:
  - Places and chat: `car_at` (where the car last parked), `recent` (the last 10 pinned places), `tg_chat`.
  - Feature toggles: `ai_eye`, `ai_siren`, `ai_vision`, `road_ok`, `leave_by`.
  - State: `leave_done`, `bot_sent`, `tab`.
- `filesDir/blackbox/<ts>.csv`: crash black boxes, the newest 10 kept (`LinkService.kt:934`). `cacheDir/map.png` is deleted at start.

**Player check, TODO (main session):**
`adb shell 'which su; getprop ro.debuggable; getprop ro.crypto.state'` → su: ___, ro.debuggable: ___, ro.crypto.state: ___ (date ___). If the player is rooted or debuggable, app-private data and the TEE-wrapped secrets are readable by anyone with adb.

## 4. Dependency check (OSV, 2026-12-22)

`POST https://api.osv.dev/v1/query`, ecosystem Maven, one query per exact version. These are direct dependencies plus JNA (resolved through vosk-android's POM). Transitive dependencies such as AndroidX lifecycle, WorkManager, Room and protobuf-javalite were not queried.

| Package | Version | App | OSV |
|---|---|---|---|
| com.alphacephei:vosk-android | 0.3.75 | car | none |
| net.java.dev.jna:jna | 5.18.1 | car (via Vosk) | none |
| com.google.android.gms:play-services-maps | 20.1.0 | both | none |
| androidx.camera:camera-camera2 / camera-lifecycle / camera-view | 1.7.0 | Link | none |
| com.google.mlkit:face-detection | 16.1.7 | Link | none |
| com.google.mlkit:object-detection | 17.0.2 | Link | none |
| com.google.mlkit:text-recognition | 16.0.1 | Link | none |
| com.google.mediapipe:tasks-audio | 1.5.0 | Link | none |
| junit:junit (tests only) | 4.13.2 | both | none |

Controls, to show the endpoint answers: `junit:junit 4.12` → GHSA-269g-pwp5-87pp, and `org.jetbrains.kotlin:kotlin-gradle-plugin 2.0.21` → GHSA-r937-wjx7-w2jp. The second is the car's build plugin, still on 2.0.21. It is a build-machine risk (CVE-2026-53914, fixed in 2.4.20) and nothing ships in the APK (lessons 2026-12-20). The Gradle wrapper finding from that day (car 8.11.1, CVE-2026-22865) also still stands.

## 5. Supabase Realtime (Live Mini App)

How it works:
- **Car side** (`Live.kt`): the car posts to `/realtime/v1/api/broadcast` with the publishable key and `"private": false`.
- **Topic:** 16 random bytes (128 bits, 22 base64url characters).
- **Payload:** `{"c": base64url(iv ‖ AES-256-GCM(snapshot) ‖ tag)}`, sealed with a 32-byte per-car key and the topic as AAD.
- **Mini App side** (gh-pages `app/app.js`, lines 744-805): joins the topic over the websocket with supabase-js 2.120.0, loaded with SRI. It only listens and never sends.
- **Checks on each message:** it decrypts with WebCrypto, which fails closed on a bad tag, then accepts the snapshot only if it is valid, at most 2 minutes old, and newer than the one shown.

| Question | Answer |
|---|---|
| What the publishable key allows | Join, receive and broadcast on any public topic, over both the websocket and REST. Supabase's docs say public topics can be subscribed to "without authentication". Private channels need RLS policies on `realtime.messages` plus an authenticated JWT, and are enforced only with "Allow public access" turned off. |
| Is the channel name secret? | Yes, from Supabase and GitHub Pages: 128 random bits, carried only in the URL fragment, never logged. Not from Telegram: the full URL, fragment included, goes to the Bot API as the per-chat menu button and keyboard `web_app` URL (`Telegram.kt:201-217`). Telegram, and anyone holding the bot token, can read the id and the key. The plaintext snapshot is in that same URL (`#s=`), so the live channel adds no new exposure there. |
| (a) Discover the channel | No. Nothing in Supabase's docs lets a client list topics [UNVERIFIED: no live test], and guessing 128 bits is infeasible. |
| (b) Read plaintext | No. Supabase relays only ciphertext; the key never reaches Supabase. |
| (c) Inject a message the Mini App accepts | No. Without the key, the GCM tag fails. A replayed genuine message (which needs the topic) is dropped by the 2-minute freshness check and the strictly-newer `t` check. |
| (d) Flood or deny service | Yes, project-wide, not per channel. Anyone with the publishable key can use up the project's Realtime limits: on Free, 200 concurrent connections, 100 messages/s and 100 joins/s. Over the message rate, Supabase disconnects clients (`tenant_events`). Effect: the Mini App stops getting live updates and keeps the link's snapshot. The car's POSTs fail quietly and fall under its one-hour Telegram notice. |

Not tested live: the Supabase project is paused. These answers are from the code and Supabase's Realtime docs (authorization, broadcast, limits), read 2026-12-22.

**Conclusion: safe as is for confidentiality and integrity. Availability is best-effort.** The live view is a convenience on top of the snapshot in the link, which stays as the fallback.

Private channels with RLS would not be a minimal fix. Both the car and the Mini App would need an authenticated JWT: Supabase Auth (anonymous sign-in, which an attacker can also do) or a JWT signing secret on the car. It still would not stop connection-count exhaustion. If the DoS ever matters, the fix is a paid plan's higher limits or moving the relay off a shared project, not RLS.

One cheap hardening is open: `live_k` and `live_ch` could move into the car's Vault like the other secrets (Uvin's call). Anyone who can read the car's prefs can already read everything the snapshot holds.

## 6. Operations

- **After every car session, turn Wireless debugging off on the player.** adb over Wi-Fi gives a shell that can start the DUMP-guarded activities and read logs.
- **Release keystore:** `~/.android/aqua-one.jks` (present, mode `-rw-------`; tasks/todo.md:119, :355). Offline backup: Uvin keeps one off the Mac. *Main session: confirm where and when it was last checked.*
- **Signing passwords:** `~/.gradle/gradle.properties` (mode `-rw-------`) holds `AQUA_STORE_FILE`, `AQUA_STORE_PASSWORD`, `AQUA_KEY_ALIAS`, `AQUA_KEY_PASSWORD` and `MAPS_SDK_KEY` (names checked, values not read). The passwords are not in the Keychain under `aqua-one-store`, `aqua-one-keystore` or `aqua-one-jks` (`security find-generic-password -s`, existence only, 2026-12-22).
- **Keys.** Keychain items marked present were checked by existence only (`security find-generic-password -s <name>`, exit 0), never by value.

| Key | Can do | Mac | Device |
|---|---|---|---|
| Telegram bot token | Everything the bot can: read and send in the owner's chat and HQ, set menu buttons. Holding it also reveals the Live ids (§5) | Keychain `aqua-one-bot` (present) | Car Vault `tg_token`; Pixel Vault `bot_token` |
| Google Routes/Maps web-service key | Routes and other Google web APIs it is enabled for: costs money if extracted. Never in an APK | Keychain `aqua-one-google` (present) | Car Vault `google_key`; Pixel Vault `maps_key` (Leave-by Routes only) |
| Maps SDK key | Maps SDK for Android only, restricted to both packages and the release SHA-1. Ships in each release manifest by design | Keychain `aqua-one-maps-sdk` (present); `~/.gradle/gradle.properties` `MAPS_SDK_KEY` | Both APKs' manifests |
| Gemini key | Gemini API calls on Uvin's account (free tier) | Keychain `aqua-one-gemini` (present) | Pixel Vault `gemini_key` |
| TomTom key | TomTom traffic and road calls on Uvin's account | Keychain `aqua-one-tomtom` (present) | Car Vault `tomtom_key` |
| Link pairing secret | Authenticates car ↔ Pixel and derives each session's key. With it and the hotspot, a device can pose as either side | Not on the Mac: made on the car, carried by QR | Car Vault `link_secret`; Pixel Vault `pair_secret` |
| Supabase publishable key | Public Realtime channels (§5). Public by design, in the repo with `gitleaks:allow` | n/a | `Live.kt`, gh-pages `app.js` |
| Release keystore | Signs both apps; the Maps SDK key restriction depends on its SHA-1 | `~/.android/aqua-one.jks` + `AQUA_*` | n/a |

- A key that has been in a log, a transcript or an adb argument gets rotated (lessons 2026-12-20). Send secrets to devices over adb stdin only.

Update every release.
