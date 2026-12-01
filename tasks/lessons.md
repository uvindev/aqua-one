# lessons

Format: date · what happened · root cause · rule.

- 2026-12-01 · Planned APK install by USB stick, but the player has no USB port · Assumed standard head-unit I/O before seeing the player · Confirm the player's ports and settings from photos before planning install or hardware paths.
- 2026-12-01 · Wake word via Picovoice Porcupine was planned · Its free tier keys stopped working on 30 June 2026 · Check a vendor's current pricing before adding any SDK.
- 2026-12-01 · First build stalled: no SDK at `~/Library/Android/sdk`, and sdkmanager, Gradle and pip failed through the Claude Code sandbox proxy (it needs auth and its CA isn't in Java's truststore) · The SDK actually lives at `~/.cache/byd-toolchain/android-sdk` (`local.properties`) · Look for an existing SDK before downloading one. Run Gradle and sdkmanager outside the sandbox; Java tools can't reach the network through its proxy.
- 2026-12-01 · Every car frame failed to load (divide by zero) and only the emulator test with synthetic frames caught it · `BitmapFactory.Options.inSampleSize` defaults to 0, not 1 · Set it to 1 before any sizing loop, and test asset paths with real files before calling them done.
- 2026-12-01 · Asked for a woman's voice; Google TTS voice names don't say gender · Guessing from names is unreliable · Measure it: synthesise each voice to WAV and take the median pitch (female about 200 to 235 Hz, male about 115 to 155 Hz).
- 2026-12-01 · First library: `com.google.android.gms:play-services-maps` for the cockpit map, approved by Uvin · No platform API draws a Google map in a View, and the Maps SDK for Android is free on mobile without a map ID · It pulls in AndroidX (fragment, collection) and play-services-base, so `gradle.properties` sets `android.useAndroidX=true`. It is the only library: the app's own code still uses no AndroidX. The MapView is built 3 s after start so it never lands on the cold-start path; re-measure cold start and PSS whenever its version changes.
