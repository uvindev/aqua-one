# lessons

Format: date · what happened · root cause · rule.

- 2026-12-01 · Planned APK install by USB stick, but the player has no USB port · Assumed standard head-unit I/O before seeing the player · Confirm the player's ports and settings from photos before planning install or hardware paths.
- 2026-12-01 · Wake word via Picovoice Porcupine was planned · Its free tier keys stopped working on 30 June 2026 · Check a vendor's current pricing before adding any SDK.
- 2026-12-01 · First build stalled: no SDK at `~/Library/Android/sdk`, and sdkmanager, Gradle and pip failed through the Claude Code sandbox proxy (it needs auth and its CA isn't in Java's truststore) · The SDK actually lives at `~/.cache/byd-toolchain/android-sdk` (`local.properties`) · Look for an existing SDK before downloading one. Run Gradle and sdkmanager outside the sandbox; Java tools can't reach the network through its proxy.
- 2026-12-01 · Every car frame failed to load (divide by zero) and only the emulator test with synthetic frames caught it · `BitmapFactory.Options.inSampleSize` defaults to 0, not 1 · Set it to 1 before any sizing loop, and test asset paths with real files before calling them done.
- 2026-12-01 · Asked for a woman's voice; Google TTS voice names don't say gender · Guessing from names is unreliable · Measure it: synthesise each voice to WAV and take the median pitch (female about 200 to 235 Hz, male about 115 to 155 Hz).
- 2026-12-01 · (Map removed in 0.7.0, so this library is gone.) First library: `com.google.android.gms:play-services-maps` for the cockpit map, approved by Uvin · No platform API draws a Google map in a View, and the Maps SDK for Android is free on mobile without a map ID · It pulls in AndroidX (fragment, collection) and play-services-base, so `gradle.properties` sets `android.useAndroidX=true`. It is the only library: the app's own code still uses no AndroidX. The MapView is built 3 s after start so it never lands on the cold-start path; re-measure cold start and PSS whenever its version changes.
- 2026-12-01 · Two co-pilot pills on the player at once · Two cockpits were alive: Android kept the Home instance of MainActivity and created a second, non-home one for an explicit-component launch (BootReceiver, screen-on, pill), despite singleTask; each instance owned a pill, GPS listener and Telegram poll. Reproduced on the emulator (force-stop, system restarts Home, then `am start -n`) · A launcher activity can exist twice: the newest cockpit finishes the older one in onCreate, and process-wide UI (the pill) lives in the companion, built from the application context only.
- 2026-12-01 · The map crashed the whole app 3 s after start on the emulator's 2020 Play services, although GoogleApiAvailability said SUCCESS · Old Maps modules load Apache HTTP, which targetSdk 28+ apps don't get unless they ask · Declare `uses-library org.apache.http.legacy` (not required) with any Play services map, and test the SDK on the oldest Play services you can find, not only a current one.
- 2026-12-01 · The spoken welcome never came on the player · TextToSpeech was created once and a failed init (engine not up yet at boot) was only logged, so every line waited forever; the language result was ignored too · Retry engine start, check setLanguage, and surface voice state on the Diagnostics card so a silent failure shows in one photo.
- 2026-12-01 · The bot looked dead: no reply to the Start button, a wrong code, or /start in a topic · Only the exact `/start <code>` and known topic commands were answered; everything else was dropped silently by design · Every command a person is likely to try first gets a reply, even if it's only a hint. Silence reads as broken. Health check: getMe, getWebhookInfo (empty url, so polling is the only consumer), never getUpdates from the Mac while the car polls.
- 2026-12-01 · Pairing needed a QR code (0.7.0) and no platform API draws one · Library reason (CLAUDE.md rule 2): Nayuki's QR Code generator, Java, MIT, vendored as four source files in `app/src/main/java/io/nayuki/qrcodegen/` with their licence headers · Plain `java.util` only (read before vendoring: no I/O, network or reflection), no Gradle dependency, no AndroidX. Update by copying the four files from the upstream repo.
- 2026-12-01 · Voice never worked on the player: "Speech services: none" · `com.google.android.tts` declares `GoogleTTSRecognitionService`, but `android:enabled=@bool/enable_tnt_components` is false below API 31, its force-enable activity only acts on `android.hardware.type.automotive` devices, and Android 11 refuses `pm enable` from the shell · Library reason (CLAUDE.md rule 2): Vosk (`com.alphacephei:vosk-android`, Apache 2.0, with JNA) and `vosk-model-small-en-us-0.15` (Apache 2.0) give offline recognition with a grammar. The model stays out of git (`tools/vosk/fetch.sh`, sha256 pinned); release builds ship armeabi-v7a only, because the player's userspace is 32-bit. Read a component's `android:enabled` resource before planning on a system service, and check `ro.product.cpu.abilist` before adding native code: the arm64 emulator hides a 32-bit player.
- 2026-12-01 · `adb connect` to the player failed with "No route to host" while `nc` reached the same port · The adb server had been started from inside the Claude sandbox, which blocks LAN connections · Restart the adb server outside the sandbox (`adb kill-server; adb start-server`) before any Wi-Fi adb work.
- 2026-12-01 · The adb Wi-Fi link to the player dropped in the middle of a test · The test tapped CarPlay: wireless CarPlay (`com.imotor.phoneconnect/.Carplay`) turns the player's Wi-Fi into a hotspot for the iPhone, which cuts the home Wi-Fi and with it adb · Over Wi-Fi adb, never launch CarPlay, AirPlay or Android Auto; check that the CarPlay tile resolves (`cmd package resolve-activity`) instead, and test the launch by hand.
- 2026-12-01 · "Speedometer not working" while the stock software shows a moving speed · I first blamed the antenna from indoor readings (0 used, 21 dB-Hz) without a drive test. Uvin's observation that the stock software works while driving ruled that out. Two code-side gaps followed: duplicate-fix filtering keyed on the chip's timestamp (some head-unit chips repeat it, dropping every fix after the first), and only Android's location service was read, while the head unit also publishes its own speed (vehicle service SIGNAL_GPS_SPEED, navigation broadcast) · Never conclude "hardware" from indoor data when the owner reports the stock app working. Key on Android's monotonic arrival clock, read every source the stock software can use, and count readings per source in Diagnostics so a drive shows the answer.
- 2026-12-02 · GPS HAL crashed during a live check · I ran `adb shell dumpsys location` to read GPS state; on this player it calls IGnssDebug::getDebugData, the HAL aborts (SIGABRT, tombstone) and restarts, and the smoke test did the same on every run. Rule: never run `dumpsys location` on the player; read GPS state from Aqua One's 10 s log line and System › Diagnostics. Also: don't toggle location to "reset" GPS, each toggle is a cold start.
- 2026-12-02 · "Speed is wrong" on the drive · Root cause measured, not guessed: the player's GPS reported nothing at all and the CAN speed signal was 0, so the only speed was Wi-Fi positioning about every 10 s, which our 3 s freshness rule mostly showed as "—". A Wi-Fi estimate can't match the dashboard; the screen now says ESTIMATE and speeding alerts ignore it. The fix is hardware (GPS antenna lead or an OBD-II adapter). The briefing text is now logged (`say [...]`), since nobody can hear the car from the Mac.
- 2026-12-02 · ship-gate blocked the Mini App commit on the Supabase publishable key · gitleaks' generic-api-key rule can't tell a public-by-design client key from a secret. Fix used: the scanner's own per-line `gitleaks:allow` marker with the reason on that line (app.js, Live.kt), never `--no-verify` and never splitting the string. Only publishable/anon keys qualify; a secret key never goes in the repo.
- 2026-12-02 · I reported "31" Mini App scenarios when the suite had 28 · I counted from memory instead of from the runner's output. Count PASS/FAIL lines (`grep -c`) before stating a number.
- 2026-12-20 · Look changed from Graphite & Champagne to IAMUVIN Airlines (Uvin's decision, design canvas in docs/design) · Not a correction, a direction change: CLAUDE.md rule 6 and DESIGN.md now name the blue glass cockpit, Exo 2 and the airline layer. Map card back (Uvin: yes, after removing it on 1 Dec), on the parked screen only. Boarding music is YouTube Music on the Pixel over Bluetooth, not a bundled track: Android Auto projection would turn the player's Wi-Fi into an access point and drop the hotspot, like CarPlay. Two build-side facts learned: Android 11's XML gradients take only multiples of 45° (the 155° background is a pre-rendered WebP), and its vector parser rejects SVG's packed arc flags ("0 00-9 9"), so tools/design/icons.py spells them out.

## 2026-12-20 security gate triage

Gate: `.claude/verify.sh` now runs Android lint with six security checks as errors (both apps), gitleaks on the working tree, the history and every built APK (dex strings extracted, since gitleaks skips binaries), and MobSF on the release APK (`tools/qa/mobsf.sh`, cached by sha256 in `app/build/mobsf/`; accepted highs in `tools/qa/mobsf_triage.txt`). Finding values are never copied here; titles only.

- Lint (ExportedService, SetJavaScriptEnabled, TrustAllX509TrustManager, BadHostnameVerifier, HardcodedDebugMode, UnsafeProtectedBroadcastReceiver) · none fired in the car app (AGP 8.7.3) or the Pixel app (AGP 9.5.3), no UnknownIssueId · nothing to fix.
- gitleaks 8.30.1 · working tree, 153 commits of history and the car debug, car release and Pixel debug APKs: no findings. The Supabase publishable key's `gitleaks:allow` lines still hold. No Maps key in any APK (it left with the map in 0.7.0), so no allowlist for it. One false positive: once MobSF ran, `gitleaks dir .` flagged 2 generic-api-key hits in `app/build/mobsf/report.json`, two adjacent Kaldi strings from libvosk.so ("key-scale" next to a value). Accepted: `.gitleaks.toml` (default rules extended) mutes only generic-api-key, only on that one gitignored file; every other rule still runs on it, which matters because gitleaks skips the APK's native libraries as binary.
- MobSF v4.7.2 on the signed app-release.apk 0.8.1 (26): score 69. Scorecard: 0 high, 8 warning, 1 info, 1 hotspot (6 dangerous permissions), no trackers. Native libraries (outside the scorecard; verify.sh adds them): 2 high, 3 warning.
- High · `libvosk.so: stack_canary` · accepted: prebuilt by vosk-android, no `__stack_chk_fail` import (llvm-nm); fix is rebuilding Vosk; input is local mic audio. In mobsf_triage.txt. Recheck on each vosk bump.
- High · `libjnidispatch.so: stack_canary` · accepted: prebuilt JNA 5.18.1 via Vosk, same check, no external input. In mobsf_triage.txt.
- Warning · `libvosk.so: fortify`, `libjnidispatch.so: fortify` (no fortified libc calls) · accepted: prebuilt third-party binaries, same reason as the canaries.
- Warning · `libjnidispatch.so: symbol` (symbols not stripped) · accepted: prebuilt JNA; JNA is open source, so symbols reveal nothing new.
- Warning · minSdk 26 installable on vulnerable Android · accepted: one player, Android 11 (API 30); raising minSdk is Uvin's product call, not a fix.
- Warning · SystemActivity exported behind `android.permission.DUMP` · accepted: deliberate, so `adb shell am start` can provision the bot token; DUMP is not grantable to third-party apps.
- Warning · CarListener exported behind `BIND_NOTIFICATION_LISTENER_SERVICE` · accepted: the platform requires it; only the system holds that permission.
- Warning · BootReceiver exported, unprotected · accepted: it acts only on `BOOT_COMPLETED`, a protected broadcast other apps can't send, and at most opens the launcher. Not a one-liner in scope (manifest).
- Warning · external storage read/write (updater APK in `getExternalFilesDir`, Vosk `StorageService` model unpack) · accepted: app-specific dir, closed to other apps on Android 11; the updater checks sha256, package name and versionCode before install.
- Warning · temp file created (`com.sun.jna.Native`) · accepted: JNA library code, no app data written.
- Warning · SHA-1 weak hash · accepted: used only to form the signing-certificate fingerprint Google's `X-Android-Cert` key restriction requires, not for integrity.
- Warning · possible hardcoded secrets (49 strings) · accepted: 47 are strings in `libvosk.so`, 1 in `libjnidispatch.so`, 1 in dex is the release certificate's public SHA-1 fingerprint. No credential.
- Info · app logs information · accepted: a grep of `Log.` calls naming token, secret, key or PIN finds four, each logging an event or HTTP code with a "never the token/secret/key" comment. Not a full log audit.

Dependency security check (no versions bumped; each bump is Uvin's call):

| Component | In use | Latest | Security | Recommendation | Source |
|---|---|---|---|---|---|
| vosk-android | 0.3.75 | 0.3.75 (2025-12-08) | No OSV or GitHub advisory | Keep | https://repo1.maven.org/maven2/com/alphacephei/vosk-android/maven-metadata.xml, https://api.osv.dev/v1/query |
| JNA (via vosk) | 5.18.1 | 5.19.1 | No OSV advisory | Keep; follows vosk | https://repo1.maven.org/maven2/net/java/dev/jna/jna/maven-metadata.xml |
| AGP (car) | 8.7.3 | 8.7.3 in 8.7.x; 8.13.2 in 8.x; 9.5.3 stable | No OSV advisory; release notes list no security fix | Keep | https://dl.google.com/android/maven2/com/android/tools/build/gradle/maven-metadata.xml, https://developer.android.com/build/releases/gradle-plugin |
| Kotlin (car) | 2.0.21 | 2.5.0 | CVE-2026-53914 (GHSA-r937-wjx7-w2jp, moderate): unsafe deserialization in build cache metadata, build-time code execution, fixed in 2.4.20 | Bump to 2.4.20+ when convenient; build machine only, nothing ships in the APK. AGP 8.7.3 compatibility with Kotlin 2.4 [UNVERIFIED] | https://osv.dev/vulnerability/GHSA-r937-wjx7-w2jp, https://nvd.nist.gov/vuln/detail/CVE-2026-53914 |
| AGP (Pixel) | 9.5.3 | 9.5.3 (9.6.0-rc01 pre-release) | No OSV advisory; 9.5.3 notes list no fixes. Its built-in Kotlin, kotlin-gradle-plugin 2.2.10 (AGP POM, confirmed by `./gradlew buildEnvironment`), is in the CVE-2026-53914 range | Keep AGP; recheck when an AGP release ships Kotlin 2.4.20+ | https://dl.google.com/android/maven2/com/android/tools/build/gradle/9.5.3/gradle-9.5.3.pom |
| Gradle wrapper (car, extra) | 8.11.1 | 8.14.x / 9.x | CVE-2026-22865: failing repositories not disabled during resolution, fixed in 8.14.4 and 9.3.0. Pixel's 9.9.4 is fixed | Bump the car wrapper to 8.14.4+; AGP 8.7.3 on Gradle 8.14 [UNVERIFIED] | https://osv.dev/vulnerability/CVE-2026-22865 |

## 2026-12-20 Vault: a Keystore error never proves the key is dead

- **What went wrong:** the first car Vault deleted and regenerated its single key when `put` hit InvalidKeyException or UnrecoverableKeyException. The evaluator and three verifiers failed it.
- **Root cause:** on Android 11 (AOSP android11-release), `KeyStore.getInvalidKeyException` turns any unrecognised begin error into a plain InvalidKeyException, and `getKeyCharacteristics` turns SYSTEM_ERROR (binder death, daemon restart) into UnrecoverableKeyException. `getKey` returns null when the `contains()` binder call fails, and KeyGenerator deletes any existing entry under the alias before it generates. None of these tells a passing TEE hiccup from a dead key. Replacing the key on one of them destroys four good secrets.
- **Rule:** never replace a key automatically. Generate only when nothing is sealed yet (no `<name>_w` in prefs). Any other failure costs one write and reads as absent. A key that is really dead is fixed by System › Hard reset (clearApplicationUserData), and Diagnostics › Secure store shows "can't read it". Main thread: cached reads only, lock-free; every put runs on a worker.
- **QA flake (pre-existing):** hq_e2e "right code erases the app" sometimes misses its fixed 16 s window when a Telegram long poll to the fake server times out first. The erase still happens. A rerun passes.
- **Second slip, same day:** a re-check `secret(c) != secret` dropped every Pixel handshake. Kotlin `==`/`!=` on ByteArray compares identity, not contents, and `secret()` decodes a new array each call. Use `contentEquals` for arrays. link_e2e caught it (6/16); run it before sending a fix to review.

## 2026-12-20 Keys exposed through the Pixel's logcat

- **What happened:** after sending the three keys to the Pixel with `adb shell am start --es <key> "$(security ...)"`, a diagnostic `logcat | grep copilot.link` printed adbd's own lines, which carry the full command, so all three key values landed in the session transcript.
- **Root cause:** on Android 17, `adbd` logs `service requested 'shell,v2,raw:<command>'` with the whole command line. Any secret passed as an adb shell argument ends up in logcat, readable over adb by anyone and by every later diagnostic grep. The documented method was unsafe, and I grepped an unfiltered log after a key operation.
- **Rule:** secrets go to a device over adb's stdin, never as arguments (a probe proved it: the argument form logged the value, stdin didn't). After any key operation, clear the device's log buffers (`logcat -b all -c`) before reading logs, and filter on the app's own tag only. Exposed keys get rotated.

## 2026-12-20 Bracket guard counts text, not just structure

- **What went wrong:** 0.8.3 cleaned brackets out of place names but not out of the snap. A road name, `nav` turn text or `/go` label holding more than ~27 `[`/`{` would push the line past the 32-bracket guard, and the Pixel would drop every snap silently. The evaluator caught it.
- **Root cause:** both `PixelLink.parse` and `Wire.shallow` count brackets anywhere in the line, inside strings too. Cleaning one message type treated the symptom; every car → Pixel line can carry outside text.
- **Rule:** clean at the single choke point (`PixelLink.send` → `unbracket`, strings only), not per message. Size and bracket tests use worst-case text (brackets, 4-byte scripts), not filler. Open: the Pixel → car direction (Gemini `answer`) is not cleaned yet.
- **Also:** a resumed trip reused its GPX filename and overwrote the first part. Any file named from a start time needs a collision suffix once a record can be reopened.

## 2026-12-20 pixel_setup.sh would have installed the old Link APK

- **What went wrong:** the script took `app/build/release/aqua-one-link.apk` (the last release's copy) whenever it existed, so a fresh `assembleRelease` with a bumped versionCode would have been skipped and the 0.8.3 APK reinstalled without any error.
- **Root cause:** "release copy first" assumed every Pixel install follows `tools/release.sh`. A between-release build (new icon, versionCode 3) breaks that.
- **Rule:** pick the newer of the two files (`-nt`) and print the path being installed.
- **Stall:** the Pixel showed as `offline` on USB; `adb reconnect offline` dropped it from the list entirely. The phone was on the USB bus all along (`system_profiler` showed 18d1:4ee7); the adb server held a stale transport. `adb kill-server` fixed it (the emulator reattaches; any `adb forward` for e2e runs has to be set up again). Then the run needs the phone unlocked: on a secure keyguard the tab screenshots are skipped, not failed.

## 2026-12-21 The Pixel never listened for the car (0.8.x to 0.9.0)

- **What went wrong:** on the Pixel 8a (Android 17) the Link app never opened port 7014: Settings read "Pixel hotspot: Off" with the hotspot on, and no "listening on" line was logged. The car could never have linked. No emulator suite could catch it: they run the car against fake_pixel.py, never the real Link app's server.
- **Root cause:** `hotspotAddress()` excluded the addresses of every ConnectivityManager network as "the phone's own". From Android 16 the tethered hotspot is itself one of those networks (`wlan1`, capability `LOCAL_NETWORK`), so the one interface it looked for was always excluded. The comment had it as [UNVERIFIED on the 8a] since 0.8.0 and the Pixel was never linked to the player to verify it.
- **Rule:** an [UNVERIFIED] hardware assumption on a path the whole feature depends on gets checked on the device before the release that ships it (here: `netstat -ltn | grep 7014` on the Pixel with the hotspot on). Fixed in 0.9.1 by not counting LOCAL_NETWORK networks as own; checked on the Pixel: "listening on wlan1", LISTEN on the hotspot address only.

## 2026-12-21 `dumpsys location` on the player again

- **What happened:** in the in-car session I ran `adb shell dumpsys location` on the player twice to see whether the Pixel's fixes reached its GPS provider (they did: `gps provider [mock]`).
- **Root cause:** the rule (lessons 2026-12-02, and the header of tools/qa/player_smoke.sh) says never to: it calls IGnssDebug::getDebugData, which this GNSS HAL doesn't implement, so the HAL aborts and restarts. I wrote an ad-hoc diagnostic without reading the script header first. No lasting harm this time (the player's own GPS had no satellites; the Pixel is the source), but on a drive it would drop the player's fix.
- **Rule:** on the player, read the mock provider from the app's own log line ("link: Pixel fixes go to Android's GPS provider") or `appops get com.iamuvin.copilot android:mock_location`, never `dumpsys location`. Before any ad-hoc adb diagnostic on the player, grep lessons.md for the command.


## 2026-12-22 Three rule changes for 1.0 (Uvin, after driving 0.9.3)

- **Rule 5, map exception.** While moving, the live map may redraw once per fix (1 Hz) with `moveCamera`; never `animateCamera` tweens. Everything else stays still. Reason: a map that follows the car is the point of the map card; one redraw a second is the same rate as the speed number, and no tween means no motion between fixes.
- **Library: Maps SDK for Android (`com.google.android.gms:play-services-maps`) in both apps.** Reason: mobile use of the Maps SDK is free and unlimited (Mobile Native Dynamic Maps: $0.00 per load, Google's Maps SDK usage and billing page [UNVERIFIED against today's price list]); it gives a live, following map without hand-written tile code. Cost: it brings AndroidX in transitively (why maps were dropped in 0.7.0) and Play services work on the 2 GB player. Gate before release: player PSS with the map and Vosk ≤ 300 MB, cold start < 1.5 s ×3, a 20-min drive with no lowmemorykiller kill of Google Maps; if it fails: buildings off, indoor off, map type Normal, measure again. The MapView is created in code about 2 s after the first frame, never in the layout (inflating it starts Play services at cold start). Its key is SDK-only, restricted to both packages + the release SHA-1, read from `~/.gradle/gradle.properties` (`MAPS_SDK_KEY`): an extracted SDK-only key can't call Routes or Static Maps, so it can't cost money.
- **Video parked only.** YouTube runs in the official YouTube app, never in a view of ours, and only under 5 km/h; the car pauses it and brings the cockpit back if the speed stays at 8 km/h or more for 3 s. Reason: the rule car makers use; music while driving stays YouTube Music on the Pixel over Bluetooth.
- **No Android Auto (decided 2026-12-22).** Projection would hide the cockpit and take the player's only Wi-Fi radio, as CarPlay does; and Android Auto runs a sideloaded Car App Library app only from a trusted source such as Play (its "unknown sources" option doesn't cover those). Its main extra, messages read aloud and answered by voice, comes into Aqua One instead (1.0 Part I).
- **Maps SDK key in the APK (Uvin, 2026-12-22).** The key is the existing "Maps Platform API Key" (Maps SDK for Android only; com.iamuvin.copilot and com.iamuvin.copilot.link with the release SHA-1), Keychain item aqua-one-maps-sdk, written to ~/.gradle/gradle.properties without printing it. It ships in each release APK's manifest by design, so verify.sh blanks exactly that value, read from gradle.properties at scan time, in the decoded manifest only; any other AIza key, or this one elsewhere in an APK, still fails. The value never goes into the repo.
- **Guest welcome: one welcome only (Uvin, 2026-12-22).** The name is typed in the Pixel app while parked and arrives as act welcome; it is used for that one announcement and dropped: no prefs, no list, no "welcome back", nothing across trips (CLAUDE.md's passenger rule holds). The car's keyboard, voice and Telegram /welcome ways in are not built.
- **Libraries: CameraX, ML Kit and MediaPipe in the Link app only (0.10 Full Power, from the 2026-12-21 brief).**
  - What: CameraX 1.7.0 (camera2, lifecycle, view), ML Kit face 16.1.7, object 17.0.2 and text 16.0.1 (the bundled models, no Play download), and MediaPipe tasks-audio 1.5.0 with `assets/yamnet.tflite`.
  - Reason: on-device face, object, text and sound models, offline, with no network or per-call cost. The platform has no equivalent.
  - The car app stays platform-only.
  - Cost:
    - The Link release APK grows from 600,203 B to 79,113,093 B. Almost all of it is native libraries, stored uncompressed at minSdk 34 (`jniLibs.useLegacyPackaging = true` would compress them; Uvin's call), plus about 9 MB of models.
    - AndroidX lifecycle 2.5.1 now comes in transitively, so `getLifecycle()` is a Java method there.
  - R8 needs two app rules (`link/app/proguard-rules.pro`): keep `com.google.mediapipe.**`, whose native graph calls Java by name, and keep the fields of protobuf-lite messages; plus R8's two generated `-dontwarn` lines for protos tasks-audio doesn't ship.
  - A green `assembleRelease` doesn't prove the keep rules hold at runtime. The log line `siren: listening` on the Pixel does, and `siren: no classifier (…)` means the rules are short.

## 2026-12-23 Rule 5, cover art exception (1.0.0 final brief)

- **Rule 5, cover art.** The brief: "cover art crossfades over 200 ms (the only animation; none other while moving)". So a new track's cover may crossfade over the last one in 200 ms at any speed; everything else stays still while moving. Reason: it happens once per track, like the 1 Hz map redraw once per fix. It ships off (`art_fade`) until it is seen on the player, because the emulator has no media session to test it with.
- **Speech levels and once-only lines.** Several lines set their once-flag when queued (the Pixel battery, turbulence, cruising altitude, the GPS warning). An 8 s chat drop behind the ~20 s start-up briefing would lose them for good. Rule: chat ages from the end of the start-up greeting at the earliest, and e2e speech checks that matter read the play-time `say [id]` line, not the enqueue-time `say:` debug line.

## 2026-12-22 CameraX unbind(UseCase) in concurrent mode

- **What went wrong (review, before any device run):** leaving Full Power with both cameras bound would have crashed the Link app at the end of every drive (and with it crash detection), on a Pixel with a concurrent front+back pair.
- **Root cause:** CameraX 1.7.0 throws UnsupportedOperationException on `unbind(UseCase)` while the camera mode is concurrent, and only `unbindAll()` resets the mode; a single-camera bind also leaves the mode stuck, so the pair never came back.
- **Rule:** with CameraX, always `unbindAll()` and rebind the wanted set; never unbind a single use case. Read the library's behaviour (javap on the jar) before trusting an API on a device we can't test on yet.

## 2026-12-22 Production guide: not adopted

- **Compose, Material 3, Navigation Compose:** not adopted. Rule 2 allows platform APIs only, and the RK3326 must cold-start in under 1.5 s. The car is one activity of Views.
- **Hilt, Koin:** not adopted. Rule 1 (no DI), rule 2, and the 1.5 s cold start.
- **Room, DataStore:** not adopted by our code. Prefs and `filesDir` cover the data (docs/PRODUCTION.md §3). Room and WorkManager are already in the Link APK, but only transitively (merged manifest).
- **MVVM/MVI layers:** not adopted. Rule 1, and one activity of Views needs no layer between the view and its data.
- **Multiple modules:** not adopted. Two apps with one module each. More modules mean more build and startup cost for no reuse.
- **Ktor, Retrofit:** not adopted. Rule 2 says `HttpURLConnection` with 3 s timeouts, and the 1.5 s cold start.
- **Baseline and startup profiles:** not adopted. A sideloaded app needs androidx.profileinstaller and a macrobenchmark module. The car app has neither. The Link APK already has profileinstaller transitively. Measure only if the car's cold start goes over 1.5 s after the Maps SDK.
- **Passkeys, OAuth, token rotation:** not adopted. There are no user accounts; keys are QR-paired (link v3) or provisioned over adb.
- **Play Integrity:** not adopted. Neither app is on Play.
- **SQLCipher:** not adopted. There is no database. Trip files are covered by the data-at-rest item (docs/PRODUCTION.md §3).
- **Crashlytics, OpenTelemetry:** not adopted. No crash or analytics SDK. ML Kit's own usage metrics to Google are the one exception (docs/PRODUCTION.md §1 PRIVACY). Crash capture replaces them: the car's uncaught-exception handler goes to Telegram today. Exit-reason capture is not committed yet.
- **Gemini Nano:** not adopted. It is not on the Pixel 8a.
- **Library: MediaPipe Tasks Vision 1.5.0 + EfficientDet-Lite0 int8 (Link app, 1.0.0 final).** Reason: ML Kit's object detector has only coarse categories (no car, bus, truck, motorcycle), so the collision warning and the objs stream need a COCO model; MediaPipe's ObjectDetector runs it on-device and shares the native framework with tasks-audio (YAMNet) already in the app. ML Kit object detection is removed; ML Kit face detection and text recognition stay. The release APK went from 79.1 MB to 69.2 MB.


## 2026-12-23 Rule 5, Road View exception (Pixel Vision Live brief)
- **Rule 5, Road View.** The brief: "The player draws at its display rate", positions "predicted forward to the moment of drawing", "Never snap", fades of 150 and 200 ms. So Road View animates while moving, as the map redraw and the cover art crossfade are allowed to; everything else stays still. Reason: Road View is a live picture of the traffic around the car, and a still or 1 Hz picture of moving traffic is wrong by up to 20 m at 20 m/s. Limits that keep it inside rule 5's purpose: it draws nothing when parked and still, it ships off (`road_view`) until its tests, the self-test and the jank check pass, and the jank guard switches it off if it costs the speed number frames.
- Before this brief I had planned a 1 Hz Road View while moving; the brief replaced that plan before any code was written.

## 2026-12-23 adb server restarted under a running e2e
- **What happened.** Looking for the Pixel on USB, I ran `adb kill-server` while the fix round's final gate was running e2e suites on emulator-5600. Every adb call in flight failed, so that suite's result can't be trusted and is re-run.
- **Root cause.** I treated adb as mine alone; background agents share the one adb server.
- **Rule.** Never restart or kill the adb server while any workflow or agent may be using a device. To find a new device, read `adb devices -l` and the USB tree (`ioreg -p IOUSB`) only.

## 2026-12-23 Real plate and maker name were public
- **What happened.** The rule "No 'Toyota' in anything public" stood, yet the maker's name sat in the README, CLAUDE.md, docs, the car app's plate line and the Link pair screen, and the real plate was in the repo text, the e2e fixtures, the car APK's 10 studio frames, the reference photo, and on the gh-pages hero and Mini App frames. My first privacy commit message also named the maker.
- **Root cause.** The rule was checked against new code only, never swept across the repo, the bundled images and the pages; and images were never treated as text that can leak.
- **Rule.** A privacy rule gets a sweep of every public surface: tracked text (`git grep -i`), commit messages, images (look at them), the pages branch and the APK assets. Test fixtures use a dummy plate (ABC 1234). Renders keep a blank plate.

## 2026-12-23 Bringing the cockpit back over Google Maps
- **What happened.** R1 needed Aqua One back in front while Google Maps keeps routing. On the Android 11 emulator, being the default Home app did not exempt a background `startActivity` (ActivityTaskManager logged "Background activity start" and blocked it), and neither did the bound notification listener. With "display over other apps" granted it went through.
- **Root cause.** I had assumed the Home app was exempt. On Android 11 the trials showed the overlay permission is the exemption that works (possibly through the pill's visible overlay window that comes with it).
- **Rule.** Test a background start on the emulator with one condition switched at a time, starting with a case that should fail so you know what the block looks like. Don't rely on Home status for background starts on the player. They depend on the overlay permission, which BootReceiver already needs.

## 2026-12-23 Home and places couldn't be saved from the Pixel
- **What happened.** Uvin couldn't save Home from the Pixel, and right after the 14:32 install no place saved at all. Link refused the name Home by design. For a while after start the car had no position, so Link said "The car has no position yet".
- **Root cause.** The Home refusal came from a wrong premise: LINK.md said a Pixel `sp` is unconfirmed on the car, but the car runs every Pixel act as confirmed. The position gap had two causes:
  - The snap key had no position in it, so a first position waited for the 60 s parked snap (in the code).
  - `onFix` dropped every Pixel fix coarser than 50 m and kept none of them as a position, so the car waited for the player's own GPS chip (mean first fix 175 s). The emulator repro (fake Pixel at ±80 m) showed no `la` in the snaps after 40 s on the old build. Whether the Pixel's fixes at 14:32 were coarser than 50 m is [UNVERIFIED] until the player logs `gps: first pixel fix rejected, ±N m`.
- **Rule.** Check the doc's stated reason against the code before keeping a refusal. A coarse fix may be a position, as `net`'s are, but never speed or a saved place: a save uses the car's own fresh satellite fix, where the state lives, never the coordinates an older snap gave the Pixel.

## 2026-12-23 Bring-back and End trip review (1.0.4)
- **What happened.** A review of the 1.0.4 bring-back and End trip found four gaps. The 3 s and 8 s bring-back checks only looked at `resumed`. They would have closed System or Apps, covered a call, or pulled the driver out of an app he had just opened. End trip said "Trip ended." even when Google Maps had no Exit action and kept routing. One `exit` and one `turn` were shared by every ongoing Maps notification, so a location-sharing notification could clear them. And the Pixel hid End trip for a route that Google Maps alone was running.
- **Root cause.**
  - A `startActivity` of the singleTask cockpit clears every activity above it in its task, and System and Apps run in that task. Being in the background therefore did not mean "Maps is in front".
  - `exitMaps()`'s false result was ignored.
  - The notification state wasn't keyed to the notification that carried it.
- **Rule.**
  - Before an automatic front start, check that no own screen is started (`ownScreens`) and no call is on.
  - Any start the driver makes cancels a pending one.
  - A confirmation spoken to the driver must come from the result of the action, not from the fact that we tried.
  - Keep listener state per `sbn.key`.
  - The emulator check with Aqua One as default Home (5600) showed that the explicit bring-back reuses the home-type cockpit: the same ActivityRecord, with the flight kept.

## 2026-12-24 Songs paused by every Captain line, then every play paused again
- **What happened.** A message read aloud stopped the Pixel's Spotify for good; later every play paused itself within a second.
- **Root cause.** This head unit's audio policy (AudioConflictManager) answers any audio-focus request, even AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, with a permanent LOSS for Bluetooth and pops it from its focus stack. The A2DP sink then has no focus (A2dpSinkStreamHandler mAudioFocus 0) and pauses the phone whenever it starts playing; MediaSessionService also drops media keys for a sink without focus. Nothing gives the focus back. The duck watch had flagged pause-not-duck, but the cause was never traced into the system log.
- **Rule.** On this head unit, never take audio focus while the phone is the music source (Bluetooth sink session present, or the Pixel's np): speak over the music and let the Pixel fade its own volume (car 1.1.5–1.1.6, `blend`, `blend_duck`). A play always also goes to the sink's own session (transportControls.play), which makes the sink request focus again. Read `AudioConflictManager` and `A2dpSinkStreamHandler` in logcat before changing anything audio on the player.
