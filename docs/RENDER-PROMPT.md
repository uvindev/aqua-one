# RENDER-PROMPT: car stage frames

**Status (1 Dec 2026): nothing is missing.** `app/src/main/assets/car/` holds all 8 views (`car_000` … `car_315`) and the 4 planned night frames (`car_000_lights`, `car_045_lights`, `car_090_lights`, `car_225_lights`). The prompts below are for optional night frames on the other four views, and for regenerating any frame that needs replacing.

## Rules for every frame

- Attach the hero `tools/spin/src/car_000.png` and the reference photos `docs/assets/photos/front.jpg` and `side.jpg`.
- Same studio, same lighting, same camera height (1.0 m, 50 mm lens) as the hero. Only the camera moves.
- The plate must read exactly **CAC 7014**. Re-run any image where it doesn't.
- 16:9, 1920×1080, background `#0B0C0E`, the whole car visible.
- Then run `tools/spin/prepare.sh <folder>` → 960 px WebP (quality 85) in `app/src/main/assets/car/`.

## Base prompt

> Same car, same studio, same lighting and camera height as the attached hero image. Only the camera moves. The car is my exact first-generation Toyota Aqua (NHP10) hatchback: solid white paint, halogen projector headlights, black lower grille, body-colour mirrors, black B-pillar trim, dark-tinted rear windows, "Hybrid" badge on the front wing, black steel wheels with no hub caps. The number plate reads exactly "CAC 7014", white plate, bold black characters. Seamless dark graphite studio, background colour #0B0C0E, soft overhead light, subtle reflection on a matte floor, soft contact shadow under the tyres. Camera height 1.0 m, 50 mm lens, car centred and filling 80% of the frame width, whole car visible. 16:9, 1920x1080. Photorealistic, no people, no text, no watermark.
> View: [VIEW]

## Optional night frames

Attach the matching day frame and say:

> Same image, same angle, nothing else changes. Turn on the low-beam headlights and the front position lamps: warm white light from the projector lenses, a soft pool of light on the floor in front of the car. The red tail lamps are on and the plate lamp lights the rear plate. Dim the studio light by 70%.

| File | [VIEW] for the base prompt (if regenerating the day frame) |
|---|---|
| `car_135_lights.png` | Right side profile, camera at exactly 90° to the right side of the car |
| `car_180_lights.png` | Rear three-quarter, camera at the rear-right corner |
| `car_270_lights.png` | Rear three-quarter, camera at the rear-left corner |
| `car_315_lights.png` | Left side profile, camera at exactly 90° to the left side of the car |

## Regenerating a day frame

| File | [VIEW] |
|---|---|
| `car_000.png` | Front three-quarter, camera at the front-left corner (hero) |
| `car_045.png` | Front, straight on, plate centred |
| `car_090.png` | Front three-quarter, camera at the front-right corner |
| `car_135.png` | Right side profile, 90° |
| `car_180.png` | Rear three-quarter, rear-right corner |
| `car_225.png` | Rear, straight on, plate centred |
| `car_270.png` | Rear three-quarter, rear-left corner |
| `car_315.png` | Left side profile, 90° |
