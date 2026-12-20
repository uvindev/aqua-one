# DESIGN: IAMUVIN Airlines

The car is an aircraft and the driver its captain. A deep-blue cockpit, glass cards, Exo 2, and a captain who announces the flight. Source of truth: the design canvas, copied to `docs/design/` (`Main.dc.html` boarding, `Announce.dc.html`, `InFlight.dc.html`). Replaces Graphite & Champagne (decision 2026-12-20, Uvin; `tasks/lessons.md`).

## Palette

| Token | Hex | Use |
|---|---|---|
| background | 155° gradient `#0A1430` → `#11255A` (45%) → `#1A3B78` (72%) → `#0D1B42`, plus a soft light at the top right (ellipse 55%×60% at 78%/18%, `rgba(88,140,220,.35)`) | `res/drawable-nodpi/bg_cockpit.webp`, rendered once by `tools/design/backgrounds.py`: Android 11's XML gradients only take multiples of 45°, and the background never moves |
| glass card | fill `rgba(150,180,235,.17)` at the top to `rgba(110,140,205,.09)`, 1 dp stroke `rgba(255,255,255,.11)`, 18 dp radius | `bg_glass`; no elevation, a shadow would show through the fill |
| inner tile | `rgba(10,22,52,.42)`, stroke `rgba(255,255,255,.08)`, 12 dp | `bg_tile_inner` |
| `text` | `#FFFFFF` | primary |
| `text2` | `#C9D5EE` | secondary |
| `cyan` | `#45C8F5` | accents, switches |
| `selected` | `#4C6FFF` | the chosen destination, "Cleared for take-off" |
| gauge | `#2FE6A0` → `#45C8F5` → `#9180FF` | speed arcs, progress |
| `amber` | `#F5C76B` | over the limit, the limit marker, night accent (clock, greeting) |
| `alert` | `#F0506E` | 10 over the limit, danger |
| `signal` | `#F7931A` | only the IAMUVIN mark, speaking or listening, and alerts; never a background |

**Night:** the cabin-lights toggle follows the headlights (else 18:15–06:15) and can be overridden until the next start. The clock and greeting turn amber and the car shows its lights-on frame.

## Type

- **Exo 2 400, 500, 600, 700** (OFL 1.1, `docs/OFL-Exo2.txt`), Latin subset from `@fontsource/exo-2`, bundled as TTF in `res/font/` (`exo2.xml` is the family). Instrument Serif and Schibsted Grotesk are gone.
- Every changing number sets `'tnum'` (rule 7): the font's default digits are proportional.

```bash
npm pack @fontsource/exo-2 && tar xzf fontsource-exo-2-*.tgz
pip install fonttools brotli
python3 -c "from fontTools.ttLib import TTFont as F; f=F('package/files/exo-2-latin-600-normal.woff2'); f.flavor=None; f.save('exo2_600.ttf')"
```

| Role | Weight | Size |
|---|---|---|
| Clock | 600 | 32 sp, "pm" 16 sp |
| Card title | 600 | 20 sp |
| Boarding speed / in-flight speed | 600 | 44 / 150 sp |
| Airport codes | 700 | 36 sp (pass), 34 sp (progress) |
| Caps labels (DEPART, ALTITUDE) | 600, tracking 0.14 | 10–11 sp |
| Secondary | 400 | 13 sp |

## Layout (0.8.0: 1280×720, density 1.0, so dp = px)

```
┌────┬─────────────────────────────────────────────────────────────────────────┐ 18 padding
│ U  │ 9:24 am                [next turn]   (Ask Captain Aqua) (☾☀) (🔔) (UV)  │ top bar 56
│────│ Sunday | 20 December 2026                                                 │
│ ▣  ├────────────────┬───────────────────────────────┬─────────────────────────┤ 14
│ ◔  │ car            │ Now playing                   │ Captain Aqua      (on)  │
│ ➤  │ Good morning   ├───────────────────────────────┤  ( ETA ring )           │ 220
│ ⇄  │ Toyota Aqua …  │ Weather · wind hum sky UV     │  [⌂][▦][⛽][P]          │
│ ✈  │ ( 200° gauge ) ├───────────────────────────────┼─────────────────────────┤ 14
│ ☁  │ km · score · m │ BOARDING PASS  DHW ✈ CMB      │ Live location           │
│    │ [tiles 2×2]    │ DEPART FLIGHT ARRIVE ROUTE    │ (Maps Static image)     │ 380
│ ⚙  │ BOARD TAXI …   │ 8 apps                        │                         │
└────┴────────────────┴───────────────────────────────┴─────────────────────────┘
 76   320              486                             320
```

- **Rail:** Home, In flight (preview while parked), Navigate, Trips, Messages, Weather; Settings at the bottom (limit chips 50/70/120/150, System, Stock apps, CarPlay, Parked car).
- **Car card:** car, greeting, "Toyota Aqua · plate · Hybrid", 200° gauge (full gradient lit, knob at the speed, amber limit marker), today km, flight score (100 − 4 per harsh brake or start − 2 per minute over, as the Mini App), altitude (GNSS fix only), tiles (Pixel battery once Aqua One Link exists, GPS source, internet, next service), flight phase strip.
- **No sample numbers:** every value is real or "—" (Pixel, altitude without a fix, ETA without a destination, codes without a place).
- **Airport codes:** first letter, then the next two consonants of the place name (Dehiwala → DHW).
- **Boarding pass:** tap to start the flight (the captain's briefing); "Cleared for take-off" opens Google Maps to the planned destination.
- **Map card:** Maps Static, dark style, boarding screen only (parked), new position over 200 m or every 30 min, at most 100 a day; a tap opens Google Maps.
- **In flight (moving ≥ 10 km/h, or picked on the rail):** 240° gauge with the 150 sp speed and the limit sign; flight progress (codes, arrive, time left, distance left from Google); cabin (altitude, score, smooth or turbulence, the captain's last line); media. Swapped instantly, never animated.
- **Announcement overlay:** parked only, over the briefing or the flight announcement: lit FASTEN SEAT BELT, "Good …, this is your captain speaking.", the transcript, orange voice bars, Skip, Cleared for take-off.
- **Touch:** rail and destinations 52 dp, app icons 56 dp, pills 50 dp, overlay buttons 60 dp, chips 64 dp.

## Car stage (M2)

**Today (M1):** a static cutout of the real car from `assets/photos/side.jpg`, plus a plate chip. The plate chip is a white rounded rect with black Schibsted 600 text, `CAC 7014`.

**Now: 8 studio angles (decision 2026-12-01).** Generated with Google Nano Banana from `assets/photos/front.jpg` and `side.jpg` (add a rear photo if you have one, or the model guesses the back). 0.8.0: frames are transparent cut-outs (`tools/spin/cut.py`: rembg isnet-general-use, the 960 px canvas kept, holes filled, largest blob only, floor shadow below the sill dropped). The 7 day frames come from the Mini App's PR #1 once it merges. Swiping snaps between the 8 views with a 240 ms crossfade, or an instant swap while moving. Night shows the `_lights` frame for that angle when one exists, otherwise the day frame.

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

## Phone look (day)

The Pixel's Link app (`link/`) is a day look for a phone in the hand. The car screen keeps the blue cockpit above. Source of truth: `docs/design/LinkHome.dc.html`, `LinkMap`, `LinkCar`, `LinkSetup` and `LinkPair` (412×915 dp). Built from plain Views in `link/.../Ui.kt`.

| Token | Value | Use |
|---|---|---|
| ground | `#F6F7F9` → `#E9ECF0`, top to bottom (`#EDEFF2` behind) | every screen |
| card | white, radius 22 dp, soft shadow (`0 10 26 rgba(24,30,44,.07)`, drawn as elevation 6 dp with a `#181E2C` shadow colour) | content blocks |
| text | `#111418`, `#5B6472`, `#6B7480`; icons idle `#8A93A1` | primary, secondary, tertiary |
| pill | `#111418` with white text | the main action (Pair) |
| round button | `#F7F8FA`, 1 dp `#E2E5EA` border, raised (elevation 3 dp) | quick actions 64 dp, others 48 dp |
| green | `#34C46A`; on light `#D5F5E2` / `#1C7A45` | done, linked, ok |
| alert | `#F2542D` | needs a look |
| amber | `#E0A33A`; pill `#FFF3DC` / `#8A5A00` | waiting for the car |

- **Type:** Exo 2 400 to 700, the same TTFs as the car (`link/app/src/main/res/font/`). Titles 17 sp 700, card titles 15 sp 600, labels 11 to 13 sp. Every changing number uses `tnum`.
- **Tabs:** Home, Map, Car, Settings in a white bar with a 1 dp top border. The active icon is `#111418` and the others `#8A93A1`. Pair is a screen of its own, opened by the car's QR.
- **Touch:** 48 dp at least (the brief overrides the canvas's 44); tab cells 52 dp, settings rows 52 dp, quick actions 64 dp.
- **Edge to edge:** the pages pad by the status bar and the tab bar pads by the gesture bar. System bar icons are dark.
- **The car picture:** one frame (`car_000`) with the plate blanked out, so no plate ships in the APK (rule 8). The name, initials and plate come only from the car's snap at runtime.
- **Greyed controls:** 35% opacity and disabled while `snap.s` is `driving`, there's no link, or no snap has arrived yet.
- **No sample values:** a value with no source shows "—" or stays out. Battery, temperature and GPS come from the Pixel; everything else comes from the car's snap.
- **Footer** on Settings: `Designed and built by IAMUVIN · iamuvin.com`.
- **Live Update** (`docs/design/LinkLive.dc.html`): in flight the notification is promoted; the system draws the chip and card, so the only colour is the `#4C6FFF` accent (colorized notifications can't be promoted). The chip is the plane icon until the car sends an ETA. No flight number from the plate.

## Motion

- **Start-up:** "IAMUVIN" fades in as its letter-spacing tightens, an orange line grows from the centre, then the cockpit shows.
- **Voice dot:** white when idle, orange while speaking or listening.
- **Announcement bars:** five orange bars, 520 ms, staggered; parked only, and only while the overlay shows.
- **While moving:** nothing animates except the speed number and its gauge fill.

## Don'ts

- No emoji, neural-network decoration or animated backgrounds on the car screen.
- Glass on the car is the design's translucent fill over a static background, never a live blur.
- No KITT red scanner. Our light is the orange voice dot.
- No font that isn't bundled.
- Orange is never a background.
