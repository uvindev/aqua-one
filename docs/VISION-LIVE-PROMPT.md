# Pixel Vision Live: from camera frame to car screen as fast as the hardware allows

This replaces the vision part of Part 4 (15 Hz `objs`, distance from box width) and drives Road View. First unzip `~/Downloads/roadview-road-layer.zip` into `docs/design/`: it adds `road-bg.webp` and replaces the README with one that includes the exact camera projection.

Same gate as before: anything not green ships switched off. The 15 Hz `objs` stream from the earlier plan stays as the fallback until this passes.

## Targets (measured in Diagnostics, never assumed)

- 30 detection passes a second in total, in two alternating kinds (section 2).
- One `objs` message per pass.
- The player draws at its display rate.
- Photon-to-screen age, median under 120 ms. Drawn positions are predicted forward to the moment of drawing.

## 1. Camera (Link app)

1. Use the main rear camera (80° field of view, OIS), not the ultrawide.
2. ImageAnalysis at 1280×720 with `STRATEGY_KEEP_ONLY_LATEST`. The analyser always gets the newest frame, never a queued one.
3. A fixed 30 fps:
   - `CONTROL_AE_TARGET_FPS_RANGE` [30,30] if `CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES` lists it. Otherwise use the highest fixed range listed.
   - At night the frames get darker but arrive on time. Log the range chosen.
4. Video stabilisation off for this stream.
5. Focus at infinity with AF off if manual focus is supported, otherwise continuous-video AF. Log which.
6. Intrinsics:
   - `LENS_INTRINSIC_CALIBRATION` if present.
   - Otherwise derive them from the focal length, the physical sensor size, the active array and the stream's crop.
   - Scale to 1280×720 and log fx, fy, cx and cy. For an 80° diagonal at 1280×720, fx comes out at roughly 875 px; use that only as a sanity check.
7. Capture time: use the frame's sensor timestamp. Find its clock at runtime: on arrival, compare it with `elapsedRealtimeNanos()` and `nanoTime()`, and use whichever it trails by 0–300 ms. Log which.
8. Mount angle: read the `TYPE_GRAVITY` sensor at 50 Hz, low-pass it over 1 s, and get the camera pitch and roll from it. Horizon row = cy − fy·tan(pitch).

## 2. Detection: two alternating passes (Link app)

1. MediaPipe ObjectDetector, EfficientDet-Lite0 int8, `LIVE_STREAM` mode.
   - Score at least 0.4, at most 25 results.
   - Allowlist: car, bus, truck, motorcycle, bicycle, person.
2. **Even frames:** the whole frame, padded to 1280×1280 with black bars so nothing is squashed.
3. **Odd frames:** a 640×640 crop centred on the horizon row and the image centre. This catches far vehicles: a car 30 m ahead is about 50 px wide in the full frame, which is about 13 px after the model's 320 px resize. The crop doubles that.
4. Map crop boxes back to full-frame pixels before tracking.
5. Adaptive rate: if the rolling mean inference time goes over 30 ms, drop to 20 passes a second (10 of each kind). The heat ladder applies on top.

## 3. Tracking (Link app)

Road frame: x to the right, Z ahead of the camera, in metres.

**Distance:**
- **Ground method:** Z_g = h / tan(pitch + atan((v_bottom − cy) / fy)). Use it only when that angle is over 0.5°. h is the camera-height setting.
- **Width method:** Z_w = fx · W / w_px, with W = car 1.8, bus 2.5, truck 2.4, motorcycle 0.8, bicycle 0.6, person 0.5 m.
- **Blend:** Z = a·Z_g + (1 − a)·Z_w, where a = clamp((40 − Z_w) / 20, 0, 1). Near objects use the ground method, far ones use width.
- **Lateral:** undo the roll first, then x = Z · (u_centre − cx) / fx.
- Subtract the camera-to-front-bumper setting before any gap is shown or spoken.

**Kalman filter:**
- One per track, constant velocity, state (x, Z, vx, vZ).
- Measurement noise σ = 0.3 m + 0.04·Z.

**Rules:**
- Match on IoU ≥ 0.3 in the image first, then the nearest in road space within 2 m + 0.1·Z. Greedy matching is enough.
- Show a track after 3 hits in its last 5 updates.
- With no hits, it coasts on prediction for up to 0.6 s, then is dropped.
- Class = the most common of its last 10 labels, so a sprite never flickers between car and truck.

**Settings** (Link › Vision), with defaults to be measured once in the Aqua:
- camera height: 1.25 m
- camera to front bumper: 1.8 m
- camera offset from the car's centre line: 0 m

## 4. Sending (Pixel to player)

1. `objs` over UDP on port 7017, one datagram per pass, bound to the hotspot interface like 7014.
   - Sealed with the session key: AES-GCM, nonce from the sequence number.
   - The player drops any datagram with a sequence number ≤ the last one it accepted, and any that fails to open.
2. Format: `{s, t, o:[[id, k, x, Z, vx, vZ], ...]}`.
   - t = capture time on the Pixel clock, in ns.
   - Two decimals. Under 1 KB.
3. Fallback: if no UDP `objs` arrive for 2 s while 7014 is alive, the player asks for `objs` on 7014, and switches back when UDP resumes. Log the transport.
4. Clock offset: from the 2 s pings on 7014, keep the sample with the smallest round trip in the last 20 s.
5. Update the contract in `docs/LINK.md`.

## 5. Drawing (player, Road View)

1. A SurfaceView with its own render thread, paced by Choreographer, drawing through `lockHardwareCanvas`.
2. Layer order, as in the README:
   - `road-bg.webp`
   - lane dashes that scroll with distance driven
   - the green band to the lead
   - sprites far to near
   - ego
   - overlays
3. Each frame:
   - dt = now on the Pixel clock − t, clamped to 0–0.3 s.
   - predicted = (x + vx·dt, Z + vZ·dt).
   - shown += (predicted − shown) · min(1, frame_dt / 0.08).
   - Never snap. A new track fades in over 150 ms; a dropped one fades out over 200 ms.
4. Lead = the nearest confirmed track with |x| < 1.6 m. An existing lead stays until |x| > 1.9 m.
5. When parked and nothing is moving, draw no frames. The jank guard from before still applies.

## 6. Diagnostics and self-test

1. A **Vision** line showing:
   - camera fps
   - inference ms, p50 and p95
   - passes a second
   - `objs` received a second
   - transport (UDP or TCP)
   - age at draw, p50 and p95
   - track count
2. The self-test passes when:
   - at least 20 `objs` a second arrive
   - age at draw p50 is under 150 ms
   - UDP works, or the TCP fallback is active and logged

## 7. Tests

1. Geometry: a synthetic camera and known ground points give distances within 1%.
2. Kalman filter: a constant-velocity track converges; coasting works; the track is dropped after 0.6 s.
3. Clock offset with a fake asymmetric link.
4. Prediction and smoothing: a 30 Hz stream with 10% of datagrams dropped draws with no per-frame step over 0.5 m at 20 m/s closing speed.
5. UDP: replayed, old and tampered datagrams are all rejected.
6. Replay: record a detection log with the Pixel parked in test mode, run it through the tracker, and check the output is smooth.

## Rules that still hold

- Video only when parked.
- Nothing secret in the APK, logs or repo.
- Read-only to the car.
- Commits as Uvin Vindula <uvin95dev@gmail.com>.
- Root causes logged in `tasks/lessons.md`.
