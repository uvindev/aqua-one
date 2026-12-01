# DESIGN: Graphite & Champagne

A quiet, expensive cockpit. Dark graphite surfaces carry champagne detail. IAMUVIN orange is the signal colour: it shows up only when the car starts, speaks, listens or warns.

## Palette

| Token | Hex | Use |
|---|---|---|
| `bg` | `#0B0C0E` | Base. The window background is a gradient from `#121417` to `#08090B`, top to bottom. |
| `surface` | `#16181C` | Cards, tiles |
| `surface2` | `#1D2025` | Voice bar, round buttons |
| `hairline` | `#2A2D33` | 1 dp card stroke |
| `text` | `#F3F1EC` | Primary text (warm white) |
| `text2` | `#A3A6AD` | Secondary |
| `text3` | `#6B6F77` | Tertiary, labels |
| `champagne` | `#CBB089` | Accent, line art, the idle voice dot |
| `signal` | `#F7931A` | IAMUVIN mark, speaking or listening dot, alerts |
| `amber` | `#E9B872` | Night cockpit text |
| `alert` | `#E5484D` | Erase and danger actions |

**Night cockpit:** the background becomes `#050506`. The greeting, clock, speed, turn and song text switch to `amber`, and the car shows its lights-on state.

## Type

- **Instrument Serif 400:** greeting and screen titles.
- **Schibsted Grotesk 400, 500 and 600:** UI and numbers, with `'tnum'` on the clock and speed.
- **Bundling:** both fonts are OFL 1.1 and bundled as TTF in `res/font/`. Source them from Fontsource on npm and convert:

```bash
npm pack @fontsource/instrument-serif @fontsource/schibsted-grotesk
pip install fonttools brotli
python3 -c "from fontTools.ttLib import TTFont as F; f=F('in.woff2'); f.flavor=None; f.save('out.ttf')"
```

| Role | Font | Size |
|---|---|---|
| Greeting | Instrument Serif | 38 sp |
| Clock | Schibsted 500 | autosize 24–64 sp |
| Speed | Schibsted 500 | autosize 32–140 sp |
| Body | Schibsted 400 | 16 sp |
| Label | Schibsted 500, caps, tracking 0.18 | 12 sp |
| Tile | Schibsted 500 | 15 sp |

## Layout (0.7.0: 1280×720 landscape, density 1.0, so dp = px)

```
┌──────────────────────────────────────────────────────────────────────────────┐ 24 px padding
│ 5:24 PM  TUESDAY · 1 DECEMBER  28° · drizzly        ◎ 0/6  ☎  ✈  ⌁  ◐       │ top strip 56
├───────────────────────────────────────────────┬──────────────────────────────┤ 12
│ Good evening, Uvin            (serif 44)      │ ┌──────────────────────────┐ │
│ caption (20, two lines)                       │ │      ◜   88   ◝           │ │
│                                               │ │      KM/H · NE            │ │
│        [ CAR STAGE, widest view 88% ]         │ │  Galle Road · limit 60    │ │ middle 480
│                                               │ │  [ 50 ] [ 70 ] [ 100 ]    │ │
│                 [ CAC 7014 ]                  │ └──────────────────────────┘ │
│                                               │ [ Next turn, only on route ] │
│                                               │ [art] Song · Artist ⏮ ⏯ ⏭   │ 88
├───────────────────────────────────────────────┴──────────────────────────────┤ 12
│ [Navigate] [ Voice ] [ Phone ] [ Radio ] [ Music ] [ More ]                  │ dock 112
└──────────────────────────────────────────────────────────────────────────────┘
        left weight 60                                  right weight 40
```

- **Sizes (×1.25 over 0.6):** clock autosize to 48 sp (a 64 sp clock can't fit a 56 px strip), greeting 44, speed autosize to 120, body 20, labels 15, dock labels 19, chips 22.
- **Touch:** everything a driver touches is at least 64 px: dock tiles 112, chips 64, media buttons 64, More tiles about 190, dialog buttons 64.
- **Status strip:** GPS (satellites used/in view, champagne with a fix), phone (owner's phone connected), Telegram (dimmed while messages wait), offline, headlights (amber).
- **Speed colours:** champagne under the limit, amber `#E9B872` limit+1 to +9, red `#E5484D` from limit+10, 3 km/h hysteresis; "--" when the speed isn't known. The limit is the road's mapped limit when known (OSM), else the chip.
- **Dock:** Navigate (Home, saved places, save this spot, Google Maps search), Voice (dot + state), Phone, Radio, Music (the player's own apps; a tile hides when its app is missing), More (3×3: Trips, Fuel, Reminders, Parked car, Weather, Telegram, CarPlay, Stock apps, System).
- **Colour icons (decision 2026-12-01, Uvin: "colourful, like Apple's official apps"):** dock and More icon plates use Apple's dark-mode system colours, lit from the top, with white glyphs. Navigate and Parked blue `#0A84FF`, Phone and CarPlay green `#30D158`, Radio red `#FF453A`, Music and album art pink `#FF375F`, Trips indigo `#5E5CE6`, Fuel orange `#FF9F0A`, Reminders yellow `#FFD60A`, Weather teal `#64D2FF`, Telegram `#2AABEE`, More, Stock apps and System graphite. Brand orange `#F7931A` stays reserved for the start-up mark, the voice dot and alerts.
- **Glass (0.7.3, Uvin: "Apple new look"):** cards, tiles, round buttons, chips and dialogs are Liquid Glass adapted to Android 11 (no live blur): a translucent body over the graphite backdrop and a lit rim, brightest at the top. App drawer: large serif title, 76 px squircle icons, 17 sp labels. System: iOS Settings rows (64 px, chevron). The pill over other apps is a Dynamic Island-style black capsule.
- **Surfaces:** cards 24 px radius, top-lit gradient `#1A1D21` → `#14161A`, 1 px hairline; icon plates 16 px radius, champagne glyphs. Dialogs: 20 sp champagne buttons, 72 px list rows.
- **Glance (≥ 10 km/h):** date, weather and caption hide; the dock stays, because Voice lives there.

## Car stage (M2)

**Today (M1):** a static cutout of the real car from `assets/photos/side.jpg`, plus a plate chip. The plate chip is a white rounded rect with black Schibsted 600 text, `CAC 7014`.

**Now: 8 studio angles (decision 2026-12-01).** Generated with Google Nano Banana from `assets/photos/front.jpg` and `side.jpg` (add a rear photo if you have one, or the model guesses the back). Every image sits on `#0B0C0E`, and `CarStage` feathers the edges so it melts into the cockpit with no cut-out work. Swiping snaps between the 8 views with a 240 ms crossfade, or an instant swap while moving. Night shows the `_lights` frame for that angle when one exists, otherwise the day frame.

| View | File | Lights |
|---|---|---|
| 1 Front three-quarter, camera at the front-left corner (hero) | `car_000` | yes |
| 2 Front, straight on, plate centred | `car_045` | yes |
| 3 Front three-quarter, front-right corner | `car_090` | yes |
| 4 Right side profile, 90° | `car_135` | |
| 5 Rear three-quarter, rear-right corner | `car_180` | |
| 6 Rear, straight on | `car_225` | yes |
| 7 Rear three-quarter, rear-left corner | `car_270` | |

**All 12 frames exist (0.7.0):** the 8 views plus `_lights` for 000, 045, 090 and 225. `car_270`, `car_090_lights` and `car_225_lights` were generated on 1 Dec 2026 (no source PNG kept; the other 9 have PNGs in `tools/spin/src/`). No mirrored stopgap: a flipped `car_090` gives the `car_000` view, not `car_270`. `CarStage` measures the car's width in each frame at load and scales every angle by the widest view (the profile), so the car keeps its size as it turns. Prompts for optional extra `_lights` frames: `docs/RENDER-PROMPT.md`.
| 8 Left side profile, 90° | `car_315` | |

Master prompt (attach the photos; change only the last line):

> Use the attached photos as the exact reference for my car. Create a photorealistic studio photograph of this exact car: first-generation Toyota Aqua (NHP10) hatchback, solid white paint, halogen projector headlights, black lower grille, Toyota emblem, body-colour mirrors, black B-pillar trim, dark-tinted rear windows, "Hybrid" badge on the front wing, black steel wheels with no hub caps. Number plate reads exactly "CAC 7014": white plate, bold black characters, same style as in the reference photo. Keep every real detail. Add nothing, remove nothing, no other text or logos. Setting: seamless dark graphite studio, background colour #0B0C0E, soft overhead light, subtle reflection on a matte floor, soft contact shadow under the tyres. Camera height 1.0 m, 50 mm lens, car centred and filling 80% of the frame width with the whole car visible. 16:9, 1920x1080. Sharp, photorealistic, no people, no watermark.
> View: [ANGLE]

After the hero: "Same car, same studio, same lighting and camera height as the attached hero image. Only the camera moves. View: [ANGLE]" with the hero plus the original photos attached. Lights (views 1, 2, 3, 6): "Same image, same angle, nothing else changes. Turn on the low-beam headlights and front position lamps: warm white light from the projector lenses, soft pool of light on the floor in front of the car. Dim the studio light by 70%. On rear views, the red tail lamps are on."

Check the plate in every image and re-run any that doesn't read exactly CAC 7014. Then `tools/spin/prepare.sh <folder>` writes 960 px WebP into `app/src/main/assets/car/`. Raw PNGs dropped straight into that folder also work, at about 40 MB more APK.

**Upgrade path: 72-frame spin from a walk-around video** (smooth rotation instead of snapping):
- 72 frames, one every 5°, as transparent WebP at 1280 px wide, about 60 KB each, about 4.5 MB in total.
- Two sets: `car/day/000.webp` to `071.webp` and `car/lights/000.webp` to `071.webp`.
- Swiping moves one frame per 12 px, with inertia. Bitmaps are decoded on demand into an LRU cache of 12. At start-up it spins once (frames 0→71 over 2.4 s) and settles on the front three-quarter view.
- Why frames instead of 3D: it's your exact car with the real plate, and the RK3326 only swaps images. A 3D model (glTF with the Filament renderer) is the M5 product path, one model per car type, recoloured.

**Filming the walk-around** (one pass in daylight, one at dusk with the low beams on):

1. Choose an open space with only your car in frame, in even light: overcast, or before 8 AM.
2. Wash the car, straighten the wheels, close the doors and keep the plate clean.
3. Shoot iPhone video, landscape, 4K at 30 fps, on the 1× lens. Hold it at headlight height, about 70 cm. Long-press to lock exposure and focus.
4. Walk one full circle at a steady 3 m from the car, starting at the front-left corner. Take about 40 s and keep the car centred.

**Pipeline:** `tools/spin/` runs on the Mac.

```bash
ffmpeg -i walk_day.mov -vf "fps=72/40" frames/%03d.png   # 72 frames from a 40 s loop
pip install rembg pillow && rembg p frames/ cut/          # remove the background
# then crop to a shared bounding box, scale to 1280 px wide, export WebP (quality 80)
```

## Motion

- **Start-up:**
  - 0–1.6 s: "IAMUVIN" fades in while its letter-spacing tightens from 0.9 em to 0.4 em, and a 2 dp orange line grows from the centre.
  - 0.9 s: the voice starts.
  - 2.3 s: the overlay fades out over 0.6 s and the car spins in.
- **Voice dot:** champagne when idle. Orange pulsing at 520 ms while speaking. While listening, it scales with mic level.
- **While moving:** nothing animates except the speed number.

## Don'ts

- No gradient orbs, glassmorphism, neural-network decoration or emoji on the car screen.
- **Exception, the Telegram Mini App (decision 2026-12-01, Uvin):** the phone page uses Apple-style frosted glass panels and a luxury type pairing, with a solid fallback without `backdrop-filter` and under `prefers-reduced-transparency`. The car screen stays solid: frosted layers cost readability at a glance.
- No KITT red scanner. Our light is the orange voice dot.
- No font that isn't bundled.
- Orange is never a background.
