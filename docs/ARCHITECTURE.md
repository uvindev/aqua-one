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
| `MainActivity` | HOME activity, `singleTask`, landscape. Runs the start-up sequence, the cockpit, GPS at 1 Hz (network position as a fallback), glance, night from the headlight key, the map, TTS, `SpeechRecognizer`, the command grammar and media keys. |
| `CarStage` (M2) | Custom `View` drawing the spin frames, with swipe, inertia and the lights state. |
| `CarListener` | `NotificationListenerService`. Reads the ongoing Google Maps notification (`android.title` / `android.text`) for the next turn and arrival time, and gives access to `MediaSessionManager` sessions. |
| `SystemActivity` | Setup actions, diagnostics log, PIN, hard reset. |
| `AppsActivity` | `GridView` of launchable apps. |
| `BootReceiver` | `BOOT_COMPLETED` → start `MainActivity` if `Settings.canDrawOverlays` is granted. Android 10+ blocks background activity starts unless the app has that permission. |
| `Db` (M2) | One `SQLiteOpenHelper`. |

## Map (0.6.0)

- **Library:** `com.google.android.gms:play-services-maps`, the only dependency (reason in `tasks/lessons.md`). It brings AndroidX (fragment, collection) and play-services-base, so `gradle.properties` sets `android.useAndroidX=true`. Aqua One's own code still uses no AndroidX.
- **Cost:** Maps SDK for Android dynamic maps without a map ID [UNVERIFIED: Uvin's reading of Google's pricing that they are free and unlimited on mobile]. No map ID is used; the style is local JSON (`res/raw/map_style.json`, Graphite & Champagne).
- **View:** a `MapView` beside the car stage, built 3 s after start (after the start-up animation) so it never touches cold start. The lifecycle calls it missed are replayed (`onCreate`, then `onStart`/`onResume` if the activity is already there), and every later call is forwarded, including `onLowMemory` and `onSaveInstanceState`.
- **Behaviour:** traffic layer, my-location dot, gestures off, camera follows the car with `moveCamera` (never `animateCamera`, rule 5). A tap opens Google Maps. With Home saved, a "Home · Go" chip starts `google.navigation:q=lat,lng`.
- **Key:** `MAPS_API_KEY` in `~/.gradle/gradle.properties` (never in the repo) → `manifestPlaceholders` → `<meta-data android:name="com.google.android.geo.API_KEY">`. The key is restricted in Google Cloud to package `com.iamuvin.copilot` with the release SHA-1 (plus the debug SHA-1 for emulator builds) and to the Maps SDK for Android, so the copy every APK necessarily carries is useless elsewhere. `BuildConfig.MAPS` is false when the property is missing: the build still succeeds and the map stays hidden. The map also stays hidden when `GoogleApiAvailability` doesn't report SUCCESS (no or outdated Play services).
- **Older Play services:** the manifest declares `uses-library org.apache.http.legacy` (not required). Play services 20.18's maps module loads Apache HTTP and otherwise crashes the app on its own thread, which no try/catch can stop.
- **Gate:** `.claude/verify.sh` fails on a Telegram bot token in the repo or any APK, and on any Google API key in the repo. The Maps key in the APK is expected.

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

**Traffic:** Google Routes API with `TRAFFIC_AWARE`, billed as a Pro SKU. Each SKU includes some free usage every month, and one car making a few calls a day stays inside it. Cache results for 5 min.

**Weather:** Open-Meteo, free for non-commercial use. A paid plan is needed before M5.

## Security and hard reset

| Level | What it does |
|---|---|
| PIN (M2) | System screen needs a 4-digit PIN (SHA-256 hash in prefs). |
| Valet mode (M2) | Hides history and home, locks System, and sends a trip report to Uvin (M3). |
| Hard reset, local (M1) | `ActivityManager.clearApplicationUserData()` erases prefs, SQLite, voice pack and cached frames, and kills the app. The app restarts as new. |
| Hard reset, full (M3) | Calls `DELETE /v1/car` first, which wipes the server rows and removes the Telegram link, then runs the local wipe. |
| Factory reset | Opens the player's Settings. Show the path: System › Reset options › Erase all data. |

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
