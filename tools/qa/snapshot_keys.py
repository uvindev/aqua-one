#!/usr/bin/env python3
"""Fails if the car's snapshot (MainActivity.snapJson) has a field the Mini App (gh-pages app/app.js) never reads.
Any release that changes the snapshot therefore ships the Mini App with it. Run from the repo root (verify.sh does)."""
import re, subprocess, sys

src = open("app/src/main/java/com/iamuvin/copilot/MainActivity.kt", encoding="utf-8").read()
start = src.index("private fun snapJson(")
body = src[start:src.index("\n    }\n", start)]
keys = set(re.findall(r'\bj\.put\("([a-z]+)"', body))
META = {"v"}  # the format version: read by the page's loader, not rendered
# Sent before the Mini App renders them, by Uvin's decision of 2026-12-20: vo (voice model ready) and ob (OBD state)
# feed the Pixel's Car tab in 0.8.3; their Mini App rows come after 0.8.3. Remove each name once app.js reads it.
PENDING = {"vo", "ob", "mu", "eta", "dm", "dla", "dlo"}  # mu: Captain muted (1.0 C2); eta, dm, dla, dlo: the route (C7), for the Pixel; Mini App rows come later
META |= PENDING

def show(ref):
    r = subprocess.run(["git", "show", f"{ref}:app/app.js"], capture_output=True, text=True)
    return r.stdout if r.returncode == 0 else None

js = show("origin/gh-pages") or show("gh-pages")  # what is live first
if js is None:  # CI checks out main only
    subprocess.run(["git", "fetch", "--depth=1", "origin", "gh-pages:refs/remotes/origin/gh-pages"], capture_output=True)
    js = show("origin/gh-pages")
if js is None:
    sys.exit("snapshot_keys: can't read app/app.js from gh-pages")
missing = sorted(k for k in keys - META if not re.search(rf"\b(?:s|snap|o)\.{k}\b", js))
if missing:
    sys.exit("snapshot_keys: the car sends fields the Mini App doesn't render: " + ", ".join(missing))
print(f"snapshot_keys: {len(keys)} fields, all rendered")
