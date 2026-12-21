# Cold start: 1.54 s on 0.9.1 (target under 1.5 s)

Measured on the player 2026-12-21 with `am start -W` TotalTime: 0.7.14 = 1142, 1035, 1003 ms; 0.9.1 = 1535, 1561, 1541 ms. Below: a code-only review (3 agents, 2026-12-21). Every ms figure is an estimate [UNVERIFIED]: apply one change at a time and measure on the player with tools/qa/player_smoke.sh.

## Cold start review: checking the two investigators' claims, and the smallest fix set

I read the code only. Nothing was changed or measured. Every ms figure is reasoned from the code and is [UNVERIFIED].

### What the metric is
- `tools/qa/player_smoke.sh:25-26` runs `am force-stop`, then `am start -W`, and records TotalTime.
- After a force-stop, `started` is false and `kmh` is 0 (both companion fields, MainActivity.kt:3348 and 3343). So every measured start takes the logo branch of `runStartup()`, and the frame being timed is the logo frame.
- On Android 11, TotalTime ends when RenderThread has finished that first frame and the "drawn" report has been posted back to the main thread.

### Claims that did not hold or can't be checked here
- **Main-thread investigator, item 4, "pixelSync builds snapJson while the link is down": false.** MainActivity.kt:2007 already starts with `if (!link.connected || !clockOk()) return`. No change needed.
- **Every v0.7.14 comparison can't be checked here.** This folder is not a git repo. That covers "bg_window was a gradient shape", "106 views" and "4 TTFs". Treat them as [UNVERIFIED] history.
- **The 1060 / 1546 ms figures aren't in the repo.** The docs only record 0.6.1/0.7.0 at 918–1062 ms (docs/HARDWARE.md:182, tasks/todo.md:200 and 214).
- **The timing plan in inflation investigator item 1 doesn't work.** It restores the cockpit at 720 ms "in the static hold". But `ui.postDelayed(revealCar, 900)` (line 529) and any 720 ms timer count from onCreate, while the 700 ms mark animator counts from the first frame. On the RK3326, onCreate to first frame is probably several hundred ms, so that hold probably doesn't exist. A 720 ms timer would land on the first traversal (no saving) or mid-animation (a visible hitch).
- **Main-thread investigator item 7 (defer `initTts`/`watchPhone`): dropped as unsafe.**
  - `tts` is `lateinit`. `onDestroy` (446), `annSkip` (331), 1369, 2152, 2784 and 3021 all call it.
  - A cockpit finished by the newest-wins logic (247–249) before the post runs would crash on `tts.shutdown()`.
  - It would also move the "tts" and "phone" start marks, and the greeting at 3 s depends on TTS being up.
- Minor: `startup` is not last in root. `crash` (xml 1126) follows it.

### Claims that held
- **The tick runs before the first frame.** `ui.post(tick)` (394) and `ui.post(startWatch)` (3070) are queued before ViewRootImpl's sync barrier, so they run before frame 1. The ordering is from reading AOSP, not traced. The tick repeats `updateStatus` → `restoreWeather` + `cockpit()`, and also runs `snapshot()` and `Live.tick`.
- **`announce` decodes its background while hidden.** xml 1014 sets `android:background="@drawable/bg_announce"`, a 1280×720 VP8 WebP. A View loads its background in its constructor even when GONE. Only `showAnnounce` (1861) ever makes `announce` visible.
- **Root draws `bg_window` a second time.** xml 12 is the same drawable as `windowBackground` (styles.xml:4). No code changes the root background at runtime (grep).
- **`restoreWeather()` at 3066 is redundant.** `updateStatus()` on the next line calls it (1693). Both callers of `openStart` (383, 3034) go through it.
- **The whole cockpit is laid out and drawn under the opaque logo on frame 1.** `startup` uses the opaque `bg_window` (VP8, no alpha), and HWUI skips nothing that is covered.
- **No Application class and no `<provider>`** (AndroidManifest.xml:33-43).
- **`startGps()` in onResume** makes about 9 location IPCs and does a synchronous file append (Logbook.kt:170-174).
- `link.start()` creates a HandlerThread plus a Thread (PixelLink.kt:61 and 68).

### Smallest change set, ordered by ms saved per line

**1. Run the first tick after the first frame, only when the logo is up.** 1 line, ~10–30 ms.
- MainActivity.kt:394: replace `ui.post(tick)` with `if (startup.visibility == View.VISIBLE) root.post(tick) else ui.post(tick)`.
- **Why it's safe:**
  - Root isn't attached yet, so `View.post` holds the tick until the first traversal and then queues it.
  - The opaque logo hides the clock until the reveal.
  - The moving and replaced-cockpit paths keep `ui.post`, so they never show a blank clock.
  - The tick is posted only once (it's the only `post(tick)`), so there is no double loop.
- **Limit:** on Android 11 the drawn report waits for whatever is running on the main thread. The saving is only the part of the tick that overlaps RenderThread's first frame. Item 3 makes that frame cheaper, which shrinks this saving.
- **Variant, if a trace shows the tick is large:** put `tick.run()` at the top of `revealCar` instead. That saves the whole tick, but the logo stays up about one tick longer.

**2. Load the announcement background only when it is first shown.** 2 lines, ~15–30 ms.
- activity_main.xml:1014: delete `android:background="@drawable/bg_announce"`.
- MainActivity.kt `showAnnounce`, first line inside `if (announce.visibility != View.VISIBLE) {` (1860): add `if (announce.background == null) announce.setBackgroundResource(R.drawable.bg_announce)`.
- **Why it's safe:**
  - Nothing else reads or sets this background.
  - A BitmapDrawable has no padding, so the xml padding is unchanged.
  - The image is in nodpi, so it scales exactly as it does now.
  - The one-off decode moves to the first parked announcement.

**3. Keep the cockpit GONE behind the cold-boot logo and restore it at the reveal.** 6 lines, ~40–100 ms.
- activity_main.xml:14: give the content LinearLayout `android:id="@+id/cockpitPane"`. Don't call it `cockpit`, because `cockpit()` already exists.
- MainActivity.kt, near the lazyViews (112-125): add `private val cockpitPane by lazyView<View>(R.id.cockpitPane)`.
- Line 383: inside the `if (!started)` block, after `runStartup()`, add `if (startup.visibility == View.VISIBLE) cockpitPane.visibility = View.GONE`. This is cold boot only; wakes are untouched.
- Set `cockpitPane.visibility = View.VISIBLE` in three places:
  - the first line of `revealCar` (532)
  - the tap-to-skip handler (340)
  - the moving branch of `runStartup` (507). This is required: a wake into a moving car before the reveal runs line 505 `ui.removeCallbacks(revealCar)`, and without it the cockpit would stay hidden for good.
- **Why it's safe:**
  - GONE skips measure, layout and draw. Every view still exists, so all writes from `cockpit()`, `naviSpeed`, `openStart` and the tick still work.
  - `SpeedGauge.setSpeed` handles `!isShown` (SpeedGauge.kt:60).
  - The width reads are already guarded: `mediaBar` (1610-1612) and `fpTrack` (1811) check `w > 0`, and `fetchMap` clamps (1945). Today those widths are already 0 at the first tick, so nothing new.
  - `CarStage` still loads, because GONE views stay attached and its `post{}` still runs.
- **Flags:**
  - (a) The cockpit's first layout now lands on the fade's first frame. ValueAnimator commits the start time after that frame, so the fade should not skip [UNVERIFIED]. But the logo stays up roughly the length of one layout pass (~50–100 ms) longer. It is a small visible timing change.
  - (b) It only helps if `revealCar` runs after frame 1. Confirm in the player's starts.log that "cockpit" minus "logo" is under 900 ms.
  - (c) On cold boot the "cockpit" start mark will time a logo-only frame with the cockpit not laid out. It already timed the logo frame, but its value will now drop by more than the driver-visible gain.

**4. Remove the duplicate background on root.** 1 line, ~1–3 ms per frame.
- activity_main.xml:12: delete `android:background="@drawable/bg_window"` and move the `>` to line 11.
- **Why it's safe:** the window background underneath is the same drawable, filled the same way, so the pixels are identical.

**5. Delete the duplicate `restoreWeather()`.** 1 line, ~1–3 ms.
- Delete MainActivity.kt:3066.
- **Why it's safe:** `updateStatus()` on the next line always calls it.

**Optional, low value after item 1:**
- `root.post { link.start(); <the two registerNetworkCallback calls> }` in onCreate (367, 390-393).
- `root.post { startGps() }` in onResume (`gpsOn` guards repeats).
- They share the same small RenderThread-overlap window as item 1, so they add little. Flag: the "link" and "fix" marks move by about one frame. `wifi` and `online` are unaffected, because `openStart` marks them synchronously.

### Left out
- **ViewStubs for `crash`, `more` and `announce`:** about 5–15 ms once item 2 is in, for 30–40 lines.
  - Trap: `lazyView` uses `LazyThreadSafetyMode.NONE` (111), so a `findViewById` read before the stub inflates caches null permanently.
- **ViewStub for `flight`:** about 15–35 ms, but about 15 call sites touch it, including every-tick `cockpit()`, `naviSpeed`, `openStart:3068` and onCreate 271/281. Not minimal.
- **Smaller `bg_cockpit`:** a visual change, Uvin's call after comparing photos on the real screen.
- **`CarStage` thread priority:** risks an empty stage at the reveal.
- **Deferring `initTts`/`watchPhone`:** unsafe, see above.
- **`soundCheck`:** stays. The "Sound off" pill must be right on the first frame.

### Expected yield
Items 1–5 come to roughly 70–180 ms [UNVERIFIED], so about 1.37–1.48 s. That is likely under 1.5 s. Under 1.3 s is not assured.

Three measurements settle it:
1. A temporary `SystemClock.uptimeMillis()` log before and after `setContentView` (245), for the inflation share.
2. TotalTime after `adb shell cmd package compile -m speed-profile -f com.iamuvin.copilot`, for the interpreted-code share. This is a test only.
3. The starts.log "cockpit" minus "logo" delta, for item 3.

If inflation dominates, the next step is putting the whole cockpit in a ViewStub (inflation investigator item 5). That touches about 60 call sites, so it is not minimal.

Files:
- /Users/Desktop - Uvin’s MacBook Pro/UvinDev/dev/aqua_build/aqua-one/app/src/main/java/com/iamuvin/copilot/MainActivity.kt
- /Users/Desktop - Uvin’s MacBook Pro/UvinDev/dev/aqua_build/aqua-one/app/src/main/res/layout/activity_main.xml
- /Users/Desktop - Uvin’s MacBook Pro/UvinDev/dev/aqua_build/aqua-one/app/src/main/res/values/styles.xml
- /Users/Desktop - Uvin’s MacBook Pro/UvinDev/dev/aqua_build/aqua-one/tools/qa/player_smoke.sh
