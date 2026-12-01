# Master prompt: Aqua One Telegram Mini App

Paste everything below the line into a fresh Claude Code session opened in this repo on the Mac. It is written to be run end to end.

---

You are building the Aqua One Telegram Mini App and connecting it to the car. Read `CLAUDE.md`, `docs/DESIGN.md`, `docs/SPEC.md` (Voice, Telegram, Under CarPlay), `app/src/main/java/com/iamuvin/copilot/Telegram.kt` and `MainActivity.kt` first. Plan the work in `tasks/todo.md` before writing code. `.claude/verify.sh` defines done for the app.

## The design (decided, don't change it)

No server. The car already talks to the Bot API directly (`Telegram.kt`: getUpdates polling, prefs outbox, only the linked chat and user are obeyed). The Mini App is a static page on GitHub Pages. Data moves through Telegram itself:

- **Car → Mini App:** every message the car sends carries a persistent reply keyboard with one button, "Open Aqua One", of type `web_app`. Its URL is `https://uvindev.github.io/aqua-one/app/#s=<snapshot>`. The car also calls `setChatMenuButton` for the linked chat with the same URL, whenever the snapshot changes and at most once a minute. The snapshot lives in the URL fragment, so GitHub never sees it.
- **Mini App → car:** `Telegram.WebApp.sendData(json)`. This works only when the app was opened from the keyboard button, in a private chat, up to 4096 bytes, and the app closes afterwards. It reaches the car as a message with `web_app_data.data`, through the existing poll. The existing chat and user checks apply unchanged.
- When opened from the menu button, the app is read-only. It shows the snapshot plus a hint: "Actions: use the Open Aqua One button under the chat".

Sources: https://core.telegram.org/bots/webapps (sendData, keyboard-button-only, 4096 bytes), https://core.telegram.org/bots/api (KeyboardButton.web_app, setChatMenuButton, WebAppData). Re-read both before coding; tag anything they don't state `[UNVERIFIED]`. URL length is not documented: keep the encoded snapshot under 1,500 characters and test it.

## Part A: car side (Kotlin, this repo)

1. **Snapshot.** In `MainActivity`, `snapshot(): String` returns compact JSON, base64url without padding:
   `{v:1, t:unixSeconds, c:callSign, n:name, p:plate, s:"parked"|"driving", k:kmh, h:heading, la, lo (5 decimals), w:"31° · cloudy", tk:todayKm (1 decimal), td:todaySeconds, g:gpsOk, d:pendingDestLabel|null, nav:currentTurnText|null}`.
   Leave out any field without a value.
2. **Telegram.kt.**
   - Add `@Volatile var snapshotUrl: () -> String?`, set by `MainActivity`.
   - `flush()` attaches `reply_markup = {"keyboard":[[{"text":"Open Aqua One","web_app":{"url":…}}]],"resize_keyboard":true,"is_persistent":true}` to every `sendMessage`, using the freshest snapshot at send time.
   - Add `setMenu(url)`, which calls `setChatMenuButton` with `{"type":"web_app","text":"Aqua One","web_app":{"url":…}}`. Throttle it to one call a minute, and only when the snapshot changed. It runs on the poll thread.
3. **Commands from the app.** In `onTelegram`, handle `message.web_app_data.data` as JSON `{a: action, q?: text}`:
   - `go` + q → `setDestination(q, q)`
   - `home` → `handle("take me home")`
   - `say` + q → speak "Message from Telegram. q"
   - `spin` → `stage.spin()`
   - `status` → reply with the status text
   - `brief` → speak `preflight(ask = false)`

   Reject unknown actions. Cap q at 200 characters and strip control characters. Reply with a short confirmation; the reply carries the fresh keyboard.
4. **New `/app` command.** It replies "Here's your car." with the keyboard, so the button can always be summoned.
5. **Tests.**
   - Extend `tools/qa/fake_telegram.py`: record `reply_markup` and `setChatMenuButton`, and let `/push` send `web_app_data` messages.
   - On the emulator (debug build, `tg_api` pointing at the fake), prove:
     - the keyboard URL decodes to a correct snapshot under 1,500 characters
     - each action works
     - `web_app_data` from another user is ignored
     - the menu button is throttled
6. Bump `versionCode`/`versionName` to `6` / `0.4.0`. `bash .claude/verify.sh` must pass.

## Part B: the Mini App (static, `gh-pages` branch, folder `app/`)

- Plain HTML, CSS and one ES module. No framework and no build step. Load `https://telegram.org/js/telegram-web-app.js` as Telegram requires. Self-host Instrument Serif and Schibsted Grotesk (copy from `app/src/main/res/font/`). Copy the car frames from `app/src/main/assets/car/*.webp`.
- **Look.** Graphite & Champagne from `DESIGN.md`. Force the dark palette and ignore Telegram's theme. Orange `#F7931A` only for live, speaking and alerts. Tabular numbers everywhere. DESIGN.md's bans hold: no glassmorphism, no gradient orbs, no emoji. "Futuristic" means precision, depth and motion with purpose.
- **Screens, one page, thumb-first:**
  1. **Hero:** the car stage. Drag to turn through the angles with the same follow-the-finger dissolve as the player (slide 5%, smoothstep over the middle half), angle dots below, and `HapticFeedback.selectionChanged()` on each snap. Above it, the call sign in Instrument Serif and the plate chip.
  2. **Live strip:** state (Parked, or Driving 64 km/h), heading, weather, GPS, and "as of 10:31". If the snapshot is older than 10 minutes, the strip says so in text3.
  3. **Instrument card:** the 270° speed arc from the player, today's km and drive time.
  4. **Place:** a compass rose with the heading needle, coordinates, and an "Open in Google Maps" button (`Telegram.WebApp.openLink`). There is no map library.
  5. **Route:** the pending destination or the current turn, if any.
  6. **Actions** (keyboard launch only): Go to… (text field, then the MainButton "Send to car"), Take me home, Say… (text field), Spin the car, Read the briefing. Each one is `sendData(JSON)` with haptic `notificationOccurred('success')`.
- Call `ready()` and `expand()`. Request fullscreen if the client supports it, and read the safe-area insets (check the current Mini App API version first). Use the BackButton for the text fields. Respect `prefers-reduced-motion`.
- With no `#s=` fragment, show a calm empty state: "Open me from the Aqua One button in your chat with the bot."
- **Budget:** first paint under 1 s on 4G, JS under 30 KB, zero console errors. Test with Playwright at 390×844 using a stubbed `window.Telegram.WebApp` and a sample snapshot. Screenshot every screen and the empty state.
- Console ASCII signature, and the footer "Designed and built by IAMUVIN · iamuvin.com".

## Part C: ship and install

1. Commit to `main` (conventional commits) and push. Update the `gh-pages` branch: keep `index.html`, add `app/`. Push it, then confirm `https://uvindev.github.io/aqua-one/app/` returns 200.
2. `tools/release.sh "Telegram Mini App: …"`. Verify `releases/latest/download/version.json` shows 0.4.0, and that the downloaded APK's SHA-256 matches it.
3. Add a "Mini App" section to `docs/SPEC.md` and a line in `tasks/todo.md` Progress.
4. Hand Uvin these steps for the car and the phone:
   - Player: long-press the clock, then System › Check for update.
   - Telegram: if the bot isn't linked yet, System › Link Telegram, paste the token, send `/start <code>`.
   - Telegram: send `/app` and tap "Open Aqua One".
   - Optional: in @BotFather, `/setdomain` isn't needed for Mini Apps opened from buttons. `/newapp` is only for a t.me direct link, so skip it.
5. Report what was verified (with outputs) and what only the real phone and car can show. Never claim the real Telegram client was tested unless it was.

Rules that bind: no secrets in the repo or chat (the bot token stays in the player's prefs), no new Android libraries, nothing animates on the player while moving, `Telegram.kt` network calls stay off the main thread with 3 s timeouts, and run the `evaluator` agent on the Telegram changes before release.
