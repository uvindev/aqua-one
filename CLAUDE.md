# CLAUDE.md: Aqua One

Read this before writing code. Then read the current milestone in `docs/SPEC.md`, and check `docs/HARDWARE.md` for what the player can and can't do.

## What this is

Aqua One is an Android home-screen app (launcher) and talking co-pilot for one car:

- **Car:** Uvin's white Aqua NHP10 hybrid. The plate never goes in the repo or the APK: it comes from first-run setup.
- **Player:** Nakamichi, Android 11, Rockchip RK3326, 2 GB RAM, 9" screen at 1280×720.
- **Owner:** Uvin Vindula (IAMUVIN).

It becomes a product in M5. Until then, every decision serves this one car.

## Hard rules

1. **KISS and YAGNI.** Write the minimum code that ships the current task. Don't add base classes, DI, repositories, "managers", config systems, or interfaces with one implementation. State the simplest approach in one sentence before writing code.
2. **Platform APIs only.**
   - Use these: `android.app.Activity`, Views, `org.json`, `HttpURLConnection`, `SQLiteDatabase`, `TextToSpeech`, `SpeechRecognizer`, `MediaSessionManager`.
   - Don't use AndroidX, Compose or third-party libraries. A library needs a written reason in `tasks/lessons.md` first.
   - Why: on the RK3326 with 2 GB RAM, cold start has to stay under 1.5 s.
3. **Offline first.** Every feature marked *core* in SPEC works with no internet. A network call has a 3 s timeout and failures go to the outbox. A network failure never shows as an error on screen.
4. **Read-only toward the car.** Never write to the CAN bus or the OBD port, and never clear fault codes.
5. **The driver comes first.**
   - While the car moves, nothing animates except the speed number.
   - Nothing speaks except the callouts listed in SPEC › Voice.
   - No keyboard input above 5 km/h.
6. **Brand constants** (see `docs/DESIGN.md`):
   - Use the IAMUVIN Airlines look: the deep-blue gradient cockpit, glass cards, white and `#C9D5EE` text, cyan `#45C8F5`, selected `#4C6FFF`, the `#2FE6A0` → `#45C8F5` → `#9180FF` gauge gradient, amber `#F5C76B`, red `#F0506E`. IAMUVIN orange `#F7931A` is only for the IAMUVIN mark, speaking or listening, and alerts.
   - The font is Exo 2 (400, 500, 600, 700), bundled as TTF files and never downloaded.
   - Airline sounds and music are original (our own chime, music Uvin supplies or plays from his phone); no airline's chime, music or livery.
   - Banned fonts: Inter, Poppins, Manrope, Space Grotesk, Plus Jakarta Sans, DM Sans, Outfit, Nunito, Raleway, Rubik.
   - Log the IAMUVIN ASCII signature at start-up.
   - The System screen footer reads: `Designed and built by IAMUVIN · iamuvin.com`.
7. **Touch and numbers.** Touch targets are at least 44 dp. Every number that changes uses tabular figures (`'tnum'`).
8. **No secrets or personal data in the APK.** The name, plate and home come from first-run setup, because the APK is publicly downloadable at `car.uvin.dev`. The car token is written to SharedPreferences during pairing (M3).
9. **Our own co-pilot.** Don't use KITT's name, voice or red scanner bar. The look and voice are original IAMUVIN work.

## Workflow

- Any task with 3 or more steps: update `tasks/todo.md` first.
- After every correction, add the root cause to `tasks/lessons.md`, not just the fix.
- A task is done when all four of these are true:
  - `./gradlew assembleDebug` builds without warnings you introduced.
  - It's installed on the player.
  - The milestone's acceptance checks in SPEC pass.
  - There's a photo of the result on the real screen.
- Tag anything unconfirmed `[UNVERIFIED]`. Don't build on an unverified hardware assumption. Run the diagnostics in `docs/HARDWARE.md` first.

## Git

- Author: `Uvin Vindula <uvin95dev@gmail.com>`.
- Use Conventional Commits, for example `feat(voice): add pre-flight check`.
- One logical change per commit, with the subject under 72 characters.

## Layout

```
app/src/main/java/com/iamuvin/copilot/
  MainActivity.kt     cockpit, start-up sequence, voice in/out, GPS, glance, night
  CarStage.kt         car stage: 8 angles, swipe crossfade, lights state
  SystemActivity.kt   setup actions, diagnostics log, PIN, hard reset
  AppsActivity.kt     app drawer
  CarListener.kt      notification listener: Google Maps next turn, media sessions
  BootReceiver.kt     auto-launch after boot
  Db.kt               SQLite (M2): trips, points, fuel, reminders, hazards, outbox
app/src/main/res/     layouts, drawables, fonts, values
app/src/main/assets/car/  car_000…car_315 (+ _lights) frames
server/               FastAPI service for aqua.uvin.dev (M3)
tools/spin/prepare.sh Nano Banana PNG → 960 px WebP frames
```

- Package: `com.iamuvin.copilot`.
- App label: `Aqua One`. This is the call sign, and the owner can rename it.
- Log tag: `AquaOne`.

## Commands

```bash
./gradlew assembleDebug
./gradlew installDebug          # player connected over adb Wi-Fi
adb logcat -s AquaOne IAMUVIN
adb shell am start -n com.iamuvin.copilot/.MainActivity
tools/release.sh                # build, sign, upload to car.uvin.dev, write version.json
```

## Don'ts

- Don't add a feature that isn't in SPEC for the current milestone.
- Don't guess vendor broadcast names, system settings keys or system properties. Read them from a diagnostics run.
- Don't store anything about passengers beyond the first name spoken aloud, and only for the current trip.
- Don't run work longer than 16 ms on the main thread. The diagnostics screen is the only exception.
