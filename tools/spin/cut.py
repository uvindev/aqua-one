"""Cut the studio background out of car frames: transparent WebP, same canvas size, same car position.

Usage: python3 -I tools/spin/cut.py <out dir> <frame.webp|png>...
Read from untouched studio frames (a frame that is already cut has no background for rembg to find).
Deps, in a venv (pinned 2026-12-20): rembg[cpu]==2.0.94 onnxruntime==1.32.0 scipy==1.18.1 pillow==13.0.0
The isnet-general-use model (~170 MB) downloads to $U2NET_HOME (default ~/.u2net) on first run.
"""
import sys
from pathlib import Path

import numpy as np
from PIL import Image
from rembg import new_session, remove
from scipy import ndimage

out_dir = Path(sys.argv[1])
session = new_session("isnet-general-use")
for src in map(Path, sys.argv[2:]):
    rgb = Image.open(src).convert("RGB")
    # The model sees a gamma-lifted copy: on the dim _lights frames it otherwise loses black tyres
    # and splits a mirror off the body. The output keeps the original pixels.
    lifted = rgb.point(lambda v: round(255 * (v / 255) ** 0.45))
    soft = np.asarray(remove(lifted, session=session, only_mask=True)).copy()  # full canvas, uncropped
    # Floor-shadow wisps: below the sill (lowest row where solid alpha spans half the car's width)
    # only solid tyres stay. Edges above it are left alone.
    solid = soft > 200
    cols = np.nonzero(solid.any(0))[0]
    if cols.size:
        rows = np.nonzero(solid.sum(1) >= 0.5 * (cols[-1] - cols[0] + 1))[0]
        if rows.size:
            below = soft[rows[-1] + 1:]
            below[below < 180] = 0
    hard = soft > 127
    labels, n = ndimage.label(hard)
    if n == 0:
        sys.exit(f"{src.name}: no car found")
    largest = labels == np.argmax(np.bincount(labels.ravel())[1:]) + 1
    # Soft edge pixels joined to the car stay; specks elsewhere go; holes (windows, glass) become solid.
    soft_labels, _ = ndimage.label(soft > 0)
    alpha = np.where(np.isin(soft_labels, np.unique(soft_labels[largest])), soft, 0)
    alpha[ndimage.binary_fill_holes(largest) & ~hard] = 255
    out = Image.fromarray(np.dstack([np.asarray(rgb), alpha]).astype(np.uint8), "RGBA")
    assert out.size == rgb.size
    dst = out_dir / f"{src.stem}.webp"
    out.save(dst, "WEBP", quality=90, method=6)
    print(f"{dst.name}  {out.size[0]}x{out.size[1]}  {dst.stat().st_size // 1024} KB")
