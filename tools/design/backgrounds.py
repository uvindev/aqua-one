#!/usr/bin/env python3
"""Renders the cockpit and announcement backgrounds (docs/design/*.dc.html CSS) to 1280x720 WebP once.
Android 11's XML gradients only take multiples of 45°, and the background never moves, so a static image is exact and free.
Run: python3 -I tools/design/backgrounds.py   (needs pillow, numpy)"""
import math, numpy as np
from PIL import Image
W, H = 1280, 720
hexc = lambda h: np.array([int(h[i:i+2], 16) for i in (1, 3, 5)], float)

def linear(angle, stops):
    a = math.radians(angle); dx, dy = math.sin(a), -math.cos(a)  # CSS: 0deg points up, clockwise
    L = abs(W * dx) + abs(H * dy)
    y, x = np.mgrid[0:H, 0:W].astype(float)
    t = np.clip(((x - W / 2) * dx + (y - H / 2) * dy) / L + .5, 0, 1)
    out = np.zeros((H, W, 3))
    for (p0, c0), (p1, c1) in zip(stops, stops[1:]):
        m = (t >= p0) & (t <= p1); f = ((t - p0) / (p1 - p0))[m][:, None]
        out[m] = hexc(c0) * (1 - f) + hexc(c1) * f
    return out

def light(img, cx, cy, rx, ry, rgb, alpha, end=.7):  # radial-gradient(ellipse rx ry at cx cy, rgba(alpha), transparent end)
    y, x = np.mgrid[0:H, 0:W].astype(float)
    d = np.sqrt(((x - cx * W) / (rx * W)) ** 2 + ((y - cy * H) / (ry * H)) ** 2)
    a = (alpha * np.clip(1 - d / end, 0, 1))[..., None]
    return img * (1 - a) + np.array(rgb, float) * a

def save(img, path):
    noise = np.random.default_rng(7).uniform(-.6, .6, img.shape)  # a hint of dither: no banding on 8-bit panels
    Image.fromarray(np.clip(img + noise, 0, 255).astype(np.uint8)).save(path, 'WEBP', quality=92, method=6)

cockpit = linear(155, [(0, '#0A1430'), (.45, '#11255A'), (.72, '#1A3B78'), (1, '#0D1B42')])
save(light(cockpit, .78, .18, .55, .60, (88, 140, 220), .35), 'app/src/main/res/drawable-nodpi/bg_cockpit.webp')
announce = linear(160, [(0, '#081128'), (.5, '#0F2150'), (1, '#0A1636')])
save(light(announce, .50, .30, .50, .55, (88, 140, 220), .30), 'app/src/main/res/drawable-nodpi/bg_announce.webp')
print('ok')
