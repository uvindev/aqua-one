# Aqua One 1.1: dashcam, animals, trip review, road data

Start this only after the 1.0.0 car session report is in. Designs: boards 12 (Pixel · Dashcam) and 13 (Pixel · Trip review) on the design canvas. Uvin will save their pictures into `docs/design/`.

Same rules as always:
- Write the least code that does each item.
- Read capabilities at runtime and log what was picked.
- Anything not green ships switched off.
- Versions: car and Link 1.1.0.

## A. Dashcam (Link app)

1. **Source.**
   - Use the H.264 MediaCodec encoder from 1.0: 1280×720, 30 fps, keyframe every 1 s, 4 Mbps here.
   - Feed it from a CameraX Preview surface that is never shown on screen. It runs whenever Vision runs, which means the car is on.
   - No audio: never open the microphone for the dashcam.
2. **Ring buffer.** Keep the encoded frames of the last 45 s in RAM, about 23 MB. Drop whole GOPs from the front.
3. **Triggers:**
   - Crash Call detection
   - the existing harsh-brake event (≤ −3.5 m/s²)
   - any Captain Live safety warning
   - an animal warning (part B)
   - "Captain, save that" on the car, sent to the Pixel as a command with an id
   - the Pixel's own button
4. **Saving a clip.**
   - Write from the first keyframe at least 30 s before the trigger, through 15 s after it. MediaMuxer to MP4.
   - Add a JSON sidecar: trigger, time, GPS at 1 Hz, speed.
   - A trigger during an open clip extends it, up to 90 s.
5. **Storage.**
   - App-specific storage, capped at 4 GB or 200 clips.
   - The oldest unstarred clips are deleted first. Starred clips are never deleted automatically.
6. **Privacy.** Nothing uploads. Share sends one clip through the Android share sheet, and only when Uvin taps it.
7. **Heat order.** Under heat, things stop in this order: parked live view first, then Vision passes, then the dashcam at SEVERE. Recording resumes by itself.
8. **Screen.** Board 12: recording state, triggers, storage, clips with a star and Share.

## B. Animals on the road (Link app and car)

1. Add dog, cow and elephant to the detector allowlist. EfficientDet-Lite0 already has these COCO classes.
2. Distance for animals: use the ground method only, with no width blend. Animals are often side-on.
3. Captain rules. Each fires once per event and stays silent during a call, except the elephant line.
   - Elephant anywhere ahead within 80 m: "Elephant ahead. Slow down." At most once a minute.
   - Dog or cow in our lane or the next one, within 30 m, at over 20 km/h: "Animal on the road ahead."
4. Road View: no sprite. Draw an amber tag with the word (Dog, Cow, Elephant) at the ground point.
5. Each warning is also a dashcam trigger.

## C. Trip review and warning quality (Link app)

1. Log every warning with time, place, type and its values. This covers Captain Live, animals, potholes and flood spots.
2. Attach its dashcam clip if one was saved. Otherwise show an icon.
3. Board 13 opens only when parked, after a trip.
   - Right and Wrong buttons on each warning.
   - Three numbers: warnings this trip, marked wrong, and warnings per 100 km over the last 30 days.
   - While driving it shows "Opens when you park" and nothing to tap. No sounds, no notifications while moving.
4. Diagnostics adds the wrong rate per rule, for example "Gap rule: 2 of 15 wrong". The trip report adds "4 warnings, 1 marked wrong".

## D. Road data export (Pixel)

1. An "Export road data (GeoJSON)" button on board 13.
2. The output is a FeatureCollection of points:
   - confirmed potholes and bumps from Pothole Memory, fetched from the car over the link
   - flood spots
   - saved clip locations
3. Fields: `type`, `first_seen`, `last_seen`, `hits`. Coordinates at 5 decimals.
4. No video, no names, no plate.
5. Share sheet only.

## E. Training pictures for a three-wheeler model (Link app)

1. On a starred clip, "Export frames" makes a zip:
   - 1 JPEG per second
   - a COCO-format JSON with the images listed and no annotations
   This is for labelling later. No training in the app.
2. Write `docs/THREEWHEELER.md` with the route:
   - MediaPipe Model Maker retrains MobileNetV2 or MobileNet-MultiHW-AVG detectors, not EfficientDet-Lite. So a three-wheeler model swaps the detector family.
   - Data:
     - three-wheeler and rickshaw sets under CC BY 4.0, with an attribution list kept in the doc
     - our own labelled frames
   - Never use CULane, and don't use IDD: their terms are non-commercial or research-only.
   - The new model replaces the current one only if it beats it on our own labelled test frames.

## Not in 1.1

- Lane detection: the fast public lane models are trained on CULane, whose licence bans commercial use.
- SLAM, BEV, occupancy, HD maps, any backend.

## Tests

- Ring buffer: GOP-aligned cuts; the clip window maths; extending a clip on a second trigger.
- Storage cap and eviction order. Starred clips are kept.
- Allowlist mapping; each animal rule fires once per event.
- Review only parked; stats maths.
- GeoJSON validates and contains no extra fields.
- Frame export: count and COCO JSON shape.

Commits as Uvin Vindula <uvin95dev@gmail.com>. Root causes go in `tasks/lessons.md`.
