# Road View sprite pack

151 transparent WebP sprites rendered from the 3D models behind board 11 on the design canvas (the Road View board). All of them are procedural, with no third-party assets. `manifest.json` lists every file with its size and anchor.

## Naming

`{type}_{facing}_y{yaw}_p{pitch}.webp`

- **type:** car, suv, hatch, truck, bus, motorcycle, person, threewheeler, plus `ego_rear_y0_p31` for our own car.
- **facing:**
  - `rear` for traffic going our way
  - `front` for oncoming traffic
  - `any` for a person
- **yaw:** the object's bearing from the Road View camera, in degrees. Positive is right of centre. Values: −24, −12, 0, 12, 24.
- **pitch:** the camera's elevation above the object, in degrees. Values: 24 (near) and 12 (far).

## Drawing one object

Use the board's camera so the screen matches the design:

- 6.0 m up, 10 m behind the ego car's centre
- looking 16.7° down
- focal length 640 px in a 1156×684 view

For an object at lateral offset `x` and distance `Z` metres ahead of the ego centre:

1. `yaw = atan2(x, Z + 10)` in degrees; use the nearest bucket, clamped to ±24.
2. `pitch = atan2(6, Z + 10)` in degrees; use the nearest bucket.
3. Project the ground point `(x, 0, Z)` with the camera. Put the sprite's anchor `(ax, ay)` on that pixel.
4. Scale = screen pixels per metre at that depth ÷ 64 (`pixelsPerMetre`).
5. Draw far to near.

Draw `ego_rear_y0_p31` at the fixed ego position.

## Mapping detector classes (EfficientDet-Lite0, COCO)

| COCO class | Sprite |
|---|---|
| car | car (hatch and suv add variety: pick by track id) |
| bus | bus |
| truck | truck |
| motorcycle, bicycle | motorcycle |
| person | person |

`threewheeler` has no COCO class, so the detector can't produce it. It is in the pack for a later model and is never shown from COCO results.

Use `front` only when the track is clearly oncoming: in the lanes right of the median, and closing faster than our own speed plus 3 m/s.

## Memory

Load sprites lazily, decode each at the size it's drawn, and keep an LRU of about 40 bitmaps. The whole pack is under 1 MB on disk.

## Camera projection (exact)

Ego centre at the origin. `x` runs to the right, `Z` ahead and `y` up, all in metres. The camera sits at (0, 6.0, −10) and looks along +Z, pitched p = 16.7° down. For a world point (x, y, Z):

```
d  = (Z + 10)·cos p − (y − 6)·sin p        // depth
yc = (Z + 10)·sin p + (y − 6)·cos p
px = 578 + 640·x / d
py = 342 − 640·yc / d
```

The view is 1156×684. Pixels per metre at depth d are 640/d, so the sprite scale is (640/d)/64 = 10/d.

## Background and moving layers

`road-bg.webp` (1156×684) is the empty road from this camera: sky, far city, asphalt, medians, the solid edge lines and the green tint of our lane. It has no dashes, junction or vehicles. Draw it first, unscaled, then:

1. **Lane dashes:**
   - Lines at x = −5.25, −1.75 and 1.75 (our side) and x = 11.25 and 14.75 (oncoming), from Z = −6 to 160.
   - Dash 4 m, gap 6 m, width 0.15 m, colour #C2C7CF.
   - Shift the pattern by (distance driven mod 10 m) so the dashes flow toward the camera at our speed.
   - Project each dash's four corners and fill the quad.
2. **Green band:** from our front bumper (Z = 2.03) to the lead's rear, x −0.88 to 0.88, colour #20CF61 at 85% opacity. Draw it only when there is a lead.
3. **Sprites:** far to near, then `ego_rear_y0_p31` at the origin, then the overlays.

The lanes assume 3.5 m width and a straight road.
