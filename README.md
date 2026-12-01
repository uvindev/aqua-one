# Aqua One

A co-pilot home screen for the Android player in Uvin's Toyota Aqua (CAC 7014). It greets the driver by name, talks, listens, logs every trip and turns the 9" screen into a calm, premium cockpit. It's built for one car first, then sold as a product.

Designed and built by IAMUVIN · iamuvin.com

## Status

M0 and M1 code builds and runs on the emulator; nothing is verified on the player yet. See `tasks/todo.md` › Progress.

## Docs

| File | Contents |
|---|---|
| `CLAUDE.md` | Rules for anyone writing code here, human or agent. Read it first. |
| `docs/SPEC.md` | Every feature by milestone, with acceptance checks. Voice persona, scripts and command grammar. |
| `docs/HARDWARE.md` | The player, the car, available signals, CarPlay, doors, OBD. The in-car diagnostics test. |
| `docs/ARCHITECTURE.md` | App structure, data, offline rules, the ThinkPad server, security, hard reset. |
| `docs/DESIGN.md` | Palette, type, 1280×720 layout, motion, the 360° car stage, photo guide. |
| `docs/M3-GUIDE.md` | Build guide for the ThinkPad server, Telegram bot and Mini App. |
| `docs/MINIAPP-PROMPT.md` | Master prompt: serverless Telegram Mini App connected to the car. |
| `tasks/todo.md` | Build plan. Work through it top to bottom. |
| `tasks/lessons.md` | Root causes of mistakes. Add one after every correction. |
| `docs/assets/` | Car photos, placeholder line art. |

## Stack

- **App:** Kotlin with plain Android Views. No AndroidX, no Compose, no libraries.
- **SDK levels:** minSdk 26, targetSdk 34, compileSdk 35.
- **Build:** AGP 8.7.3, Kotlin 2.0.21, Gradle 8.11.1, JDK 17+.
- **Server:** `car.uvin.dev` serves the APK (nginx, M0). From M3, FastAPI on the ThinkPad serves the phone link at `aqua.uvin.dev`.

## Build in VS Code

VS Code only edits the code. Gradle and the Android SDK do the build.

```bash
# once per machine: point Gradle at a JDK and the Android SDK
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"   # any JDK 17+ works
echo "sdk.dir=$HOME/Library/Android/sdk" > local.properties   # this Mac: ~/.cache/byd-toolchain/android-sdk

./gradlew assembleDebug
```

Both paths are the Android Studio defaults on macOS. Change them if your SDK lives somewhere else.

## Install on the player

**Normal path:** open `uvindev.github.io/aqua-one` in the player's browser, tap Download and allow "Install unknown apps" once. After that, updates install from System › Check for update. Publish a release with `tools/release.sh "notes"` (see `docs/ARCHITECTURE.md` › Releases).

**Developer path, ADB over Wi-Fi.** Use this for fast iteration while building.

The player has no USB port, so install over Wi-Fi with ADB.

1. On the player, go to Settings › About device and tap Build number 7 times. Then open Developer options and turn on Wireless debugging. [UNVERIFIED: some vendors hide Developer options behind a factory password.]
2. Put the Mac and the player on the same network. The iPhone hotspot works.
3. On the player, open Wireless debugging › Pair device with pairing code. Then run this on the Mac:

```bash
adb pair <player-ip>:<pair-port>      # enter the 6-digit code shown on the player
adb connect <player-ip>:<debug-port>
./gradlew installDebug
adb logcat -s AquaOne IAMUVIN
```


## First run on the player

1. Press Home, choose Aqua One, then tap Always.
2. Allow location and microphone access.
3. Long-press the clock to open System, then:
   - **Allow music and next-turn access.** This turns on notification access.
   - **Auto-launch on start-up.** This allows display over other apps.
4. In the Play Store, update the Google app and Speech Services by Google. Then download the English (UK) voice and English offline speech recognition.
