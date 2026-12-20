# ARCHITECTURE

```
 Player (Android 11)                    ThinkPad · aqua.uvin.dev (M3)         iPhone
 ┌──────────────────────────┐  HTTPS   ┌─────────────────────────┐ Telegram ┌───────┐
 │ MainActivity  cockpit    │ ──out──▶ │ FastAPI + SQLite        │ ───────▶ │ Bot   │
 │ CarListener   Maps/media │ ◀─cmds── │ Brain: Claude + tools   │ ◀─────── │       │
 │ SQLite        trips/out  │ ◀─pack── │ Voice pack renderer     │          └───────┘
 └──────────────────────────┘          └─────────────────────────┘
```

The player never needs the server. The server adds phone features when the player is online.

## Player components

| File | Job |
|---|---|
| `MainActivity` | HOME activity, `singleTask`, landscape. Runs the start-up sequence, the cockpit, every speed source (gps, passive, fused, NMEA, derived; network position as a fallback), glance, night from the headlight key, TTS, the offline command grammar, media controls, the dock and More, the owner's phone check, trip events and callouts. |
| `Ears` | Offline speech: Vosk with `vosk-model-small-en-us-0.15` in grammar mode (built per listen from the commands and saved places, plus `[unk]`). The model is unpacked once from assets to the app's external files dir. |
| `Roads` | Online only: road name and legal limit from OpenStreetMap (Overpass), live traffic from TomTom when a key is provisioned. 3 s timeouts, last answer kept. |
| `CarStage` (M2) | Custom `View` drawing the spin frames, with swipe, inertia and the lights state. |
| `CarListener` | `NotificationListenerService`. Reads the ongoing Google Maps notification (`android.title` / `android.text`) for the next turn and arrival time, and gives access to `MediaSessionManager` sessions. |
| `SystemActivity` | Setup actions, diagnostics log, PIN, hard reset. |
| `AppsActivity` | `GridView` of launchable apps. |
| `BootReceiver` | `BOOT_COMPLETED` → start `MainActivity` if `Settings.canDrawOverlays` is granted. Android 10+ blocks background activity starts unless the app has that permission. |
| `Db` (M2) | One `SQLiteOpenHelper`. |

## Map (removed in 0.7.0)

The cockpit map (0.6.0, `play-services-maps`) is gone, with its AndroidX flag, `MAPS_API_KEY` placeholder, `BuildConfig.MAPS` and `org.apache.http.legacy`. Navigation still opens Google Maps with `google.navigation:q=…`, and the next-turn card still reads its notification.

- **Gate:** `.claude/verify.sh` fails on a Telegram bot token in the repo or any APK, and on any Google API key in the repo.

## Recording (0.7.0)

- `files/gps.log`: speed sources accepted, first fix and its time, A-GPS assist results (under 200 KB). The last lines show in System › Diagnostics.
- `files/tracks/<t0>.csv`: a point every 5 s while a trip runs (time, lat, lng, km/h, accuracy, satellites). At the trip's end it becomes `aqua-trip-<date>.gpx` (a trip resumed after a short off keeps its t0, so its later part becomes `aqua-trip-<date>-2.gpx`, never over the first) and is sent to the Trips topic with `sendDocument`, queued in the outbox while offline; the 30 newest GPX files are kept.
- Trip JSON (prefs) adds `over` (seconds over the limit), `hb`/`ha` (harsh brakes/accelerations, from GPS speed, at most one per 3 s).

## Libraries

- `com.alphacephei:vosk-android` (Apache 2.0) + JNA, and the speech model (Apache 2.0, kept out of git, `tools/vosk/fetch.sh`). Reason in `tasks/lessons.md`.
- Nayuki QR Code generator (MIT), four Java files vendored under `io/nayuki/qrcodegen`.
- `junit` for JVM tests only (`app/src/test`), run by `verify.sh`; nothing ships.

## Car power lifecycle

- **ACC off:** the player sleeps and sends `SCREEN_OFF`. Store the time.
- **ACC on:** `SCREEN_ON`. If it was off for more than 2 min, run the start-up sequence.
- **Trip boundaries:** a trip starts at the first speed above 5 km/h. It ends at `SCREEN_OFF` or after 10 min stopped.

## Data (M2)

```sql
trips(id, start_ts, end_ts, start_lat, start_lng, end_lat, end_lng, km, max_kmh, harsh)
points(trip_id, ts, lat, lng, kmh, alt)            -- every 5 s while moving
fuel(id, ts, lkr, litres, odo_km)
reminders(id, kind, due_date, due_km, note)
hazards(id, lat, lng, ts)
outbox(id, ts, path, body)                         -- flushed to the server when online
```

SharedPreferences hold `name`, `home` (lat,lng), `call_sign`, `pin_hash`, `car_token`, `screen_off_at`.

## Offline rules

1. Write locally first. Every server call goes through `outbox`.
2. Flush the outbox every 60 s when a connection exists, with a 3 s timeout. Delete a row on HTTP 2xx.
3. Weather is the only call made directly (3 s timeout). On failure the pre-flight check skips the weather line.

## Server (M3)

- **Where:** one FastAPI container in `/srv/storage/apps/aqua` on the ThinkPad. Traefik labels route it as `aqua.uvin.dev` through the Cloudflare Tunnel. Data is a single SQLite file.
- **Auth:** each car gets a bearer token at pairing. The player can't do a Cloudflare Access login, so `/v1/*` needs a Cloudflare Access service token or a bypass rule. [UNVERIFIED which one fits your Access setup]

| Endpoint | Use |
|---|---|
| `POST /v1/pair` | One-time code → car token |
| `POST /v1/sync` | Outbox batch (points, trips, events, fuel) |
| `GET /v1/commands` | Send-to-car places, pending settings |
| `POST /v1/ask` | Ask the car: text in, reply text out |
| `GET /v1/voicepack` | Manifest `[{id, text, file}]` and OGG files |
| `DELETE /v1/car` | Full hard reset |
| `POST /tg` | Telegram webhook. Only Uvin's chat ID is allowed. |

**Brain:**
- Model: `claude-haiku-5-5`, for speed.
- Tools: `trips(range)`, `fuel(range)`, `reminders()`, `parked()`, `weather(lat,lng)`, `eta(dest)`.
- The system prompt holds the persona from `SPEC.md`. Replies are kept to 2 sentences for speech.

**Traffic (0.7.0, on the car, no server):** Google Routes API `computeRoutes` with `TRAFFIC_AWARE` (Pro SKU), at most one call every 5 minutes while driving to exact coordinates (Home, a saved place, a pinned spot): up to 12 an hour, typically 20 to 40 a day. The check stops at trip end, when Maps navigation stops, or within 300 m of the destination. Each SKU has a free monthly allowance [UNVERIFIED current numbers]; restrict the key to the app (package + SHA-1) and to the Routes API.

**Weather:** Open-Meteo, free for non-commercial use. A paid plan is needed before M5.

## Security and hard reset

| Level | What it does |
|---|---|
| PIN (M2) | System screen needs a 4-digit PIN (SHA-256 hash in prefs). |
| Valet mode (M2) | Hides history and home, locks System, and sends a trip report to Uvin (M3). |
| Hard reset, local (M1) | `ActivityManager.clearApplicationUserData()` erases prefs, SQLite, voice pack and cached frames, and kills the app. The app restarts as new. |
| Hard reset, full (M3) | Calls `DELETE /v1/car` first, which wipes the server rows and removes the Telegram link, then runs the local wipe. |
| Factory reset | Opens the player's Settings. Show the path: System › Reset options › Erase all data. |

### Skipped on purpose (security pass, 2026-12-20)

There is no backend that trusts the app, no user login and one owner per device. Each of these would add a library without protecting anything real.

- **Play Integrity:** no server checks the verdict, so nothing would act on it.
- **Root and emulator detection:** QA runs on an emulator, and anyone the check would stop can patch it out.
- **RASP:** nothing on the device needs guarding from its owner, and it costs start-up time on the RK3326.
- **String encryption:** the secrets are not in the APK (they arrive by adb extras or from the Pixel and sit Keystore-wrapped). Obfuscating public strings protects nothing.
- **Passkeys:** there is no account or server login to put a passkey on.
- **Biometric login:** there is no user account to unlock. Whether the player has a biometric sensor at all is [UNVERIFIED].

## Permissions

| Permission | Why |
|---|---|
| `ACCESS_FINE_LOCATION` | Speed, trips, weather, parked spot |
| `RECORD_AUDIO` | Voice commands |
| `INTERNET` | Weather, sync |
| `RECEIVE_BOOT_COMPLETED` + `SYSTEM_ALERT_WINDOW` | Auto-launch, CarPlay overlay (M3) |
| `QUERY_ALL_PACKAGES` | App drawer, CarPlay detection. The app is a launcher and isn't on Play. |
| `<queries>` `RecognitionService`, `TTS_SERVICE` | Declares the speech and TTS services Aqua One binds, so they stay visible on Android 11+ even without `QUERY_ALL_PACKAGES` (HARDWARE.md › Results › Speech) |
| `BLUETOOTH` (≤30) / `BLUETOOTH_CONNECT` | Diagnostics, phone greeting, OBD (M4) |
| `REQUEST_INSTALL_PACKAGES` | Self-update from car.uvin.dev |
| Notification access (user grant) | Next turn, media |

## Performance budget

| Metric | Target |
|---|---|
| Cold start to cockpit | under 1.5 s |
| RAM | under 120 MB |
| CPU at idle | under 3% |
| Main-thread work per frame | under 16 ms |

## Releases: GitHub (now)

Decision 2026-12-01: the repo is public, so releases live on GitHub and need no server.
- Download page: https://uvindev.github.io/aqua-one (`gh-pages` branch, one button).
- APK: `releases/latest/download/aqua-one.apk`. The updater reads `releases/latest/download/version.json`, then `aqua-one-<versionCode>.apk`.
- `tools/release.sh "notes"` builds, signs and runs `gh release create`. Bump `versionCode`/`versionName` first.
- Key: `~/.android/aqua-one.jks`, passwords in `~/.gradle/gradle.properties`. Back both up off the Mac.
- car.uvin.dev can later point at the Pages site with a CNAME. The ThinkPad plan below is no longer needed for releases.

## Release server: car.uvin.dev (superseded)

The player has no USB port. Every install and update comes from `car.uvin.dev`, served by the ThinkPad.

**Layout on the ThinkPad**

```
/srv/storage/apps/car/
  compose.yaml
  public/
    index.html        download page (Graphite & Champagne, one button)
    aqua-one.apk      latest signed release (download page)
    aqua-one-<code>.apk  same file, versioned, for the in-app updater (no stale CDN copy)
    version.json      {"versionCode": 3, "versionName": "0.1.2", "sha256": "…", "notes": "…"}
```

**compose.yaml.** Deploy it through Coolify. `*.uvin.dev` already routes through the Cloudflare Tunnel to Coolify's Traefik, so it needs no DNS change.

```yaml
services:
  car:
    image: nginx:alpine          # default mime.types serves .apk correctly
    restart: unless-stopped
    volumes:
      - /srv/storage/apps/car/public:/usr/share/nginx/html:ro
    networks: [coolify]
    labels:
      - traefik.enable=true
      - traefik.http.routers.car.rule=Host(`car.uvin.dev`)
      - traefik.http.routers.car.entrypoints=http      # [UNVERIFIED] copy the entrypoint from an existing app's labels
      - traefik.http.services.car.loadbalancer.server.port=80
networks:
  coolify:
    external: true
```

**Access.** The site is public, so the player can download the APK without signing in, and the in-app updater can reach it. That's why the APK holds no personal data: the name, plate and home are entered on first run. To make it private instead, put it behind Cloudflare Access with "Only Uvin". The cost is an email login in the player's browser and no auto-update.

**Release from the Mac.** Run this on the home LAN.

```bash
./gradlew assembleRelease
scp app/build/outputs/apk/release/app-release.apk iamuvin@<thinkpad-ip>:/srv/storage/apps/car/public/aqua-one.apk
```

`tools/release.sh` (M1) wraps these and writes `version.json` with the `versionCode` from `app/build.gradle.kts` and the APK's SHA-256.

**Signing.** Create one release keystore and never lose it. Android refuses an update signed with a different key.

```bash
keytool -genkeypair -v -keystore ~/.android/aqua-one.jks -alias aqua -keyalg RSA -keysize 4096 -validity 10000
```

The keystore path and passwords go in `~/.gradle/gradle.properties`, never in the repo.

**In-app update (M1).**
1. System › Check for update reads `version.json`. If `versionCode` is newer, it downloads `aqua-one-<versionCode>.apk` with `DownloadManager`, then checks the SHA-256, package name and version before opening the installer.
2. It opens the installer through `DownloadManager.getUriForDownloadedFile` with the type `application/vnd.android.package-archive`. This needs no FileProvider or AndroidX.
3. Permission: `REQUEST_INSTALL_PACKAGES`.

## Live Mini App (0.7.13)

The car broadcasts its snapshot to the Mini App while it is open, through Supabase Realtime Broadcast (project `zsyamtmlxhvgkeublkas`, Mumbai, no tables). `Live.kt` encrypts the snapshot JSON with AES-256-GCM (12-byte random IV, the channel id as associated data) and POSTs `{"c": base64url(iv‖ciphertext‖tag)}` to the public channel through `/realtime/v1/api/broadcast` with the publishable key, which is public by design. The channel id (16 random bytes) and the key (32 bytes) are made once on the car and kept in its prefs. They reach the Mini App only in the fragment of the bot's own button links (`#s=…&c=…&k=…`). Supabase, GitHub and the logs never see them or any plaintext. Unlinking Telegram makes new ones.

- **Cadence:** every 5 s while driving and every 60 s parked, only when online. It sends at once at a trip end or a hazard mark, and synchronously at car off. `t` rises strictly with each send.
- **Budget:** about 83,000 messages a month for 2 h of driving a day, plus one per message delivered to an open Mini App, against the free plan's 2M.
- **Mini App:** loads supabase-js 2.120.0 pinned with SRI and decrypts with WebCrypto. It shows only a message that is fresh (2 min) and newer than the one shown. It keeps the ids only in the bot's DeviceStorage and rejoins after a server close.
- **Pausing:** broadcast-only projects may pause after a quiet week, because Supabase counts database activity. After an hour of refused sends, the car posts one Telegram message a day to System.
