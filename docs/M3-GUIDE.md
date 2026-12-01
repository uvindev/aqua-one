# M3 master guide: server, Telegram bot, Mini App

For a Claude Code session on the ThinkPad with full access. Read `CLAUDE.md`, `docs/SPEC.md` › M3 and `docs/ARCHITECTURE.md` first. This file adds the build order, the decisions and the checks. Version-sensitive facts (Telegram Bot API and Mini App API, FastAPI, Coolify) move fast: confirm them against the official docs before writing code, and tag anything unconfirmed `[UNVERIFIED]`.

## 0. Session setup (Uvin does this once)

```bash
# on the ThinkPad
npm i -g @anthropic-ai/claude-code          # or the native installer
git clone https://github.com/uvindev/aqua-one.git ~/aqua-one && cd ~/aqua-one
claude                                       # then /permissions to allow docker, git, gh, curl, uv
```

- Full access means: Claude may edit `~/aqua-one` and `/srv/storage/apps/aqua`, run Docker and Coolify CLI, and push branches.
- It still stops and asks before: touching any other app under `/srv/storage/apps`, DNS or Cloudflare changes, deleting volumes, and merging to `main`.
- Secrets never enter the repo, the chat or a commit: bot token, Cloudflare tokens, car tokens. They live in Coolify environment variables.

## 1. What gets built

```
 Player (Aqua One app)                  ThinkPad · aqua.uvin.dev                      Phone
 ┌──────────────────────┐  HTTPS  ┌──────────────────────────────────┐  Bot API  ┌──────────────┐
 │ pairing, outbox sync │ ──────▶ │ FastAPI + SQLite (one container) │ ◀───────▶ │ Telegram bot │
 │ GET /v1/commands     │ ◀────── │  /v1/*  car API (bearer token)   │           │ Mini App     │
 └──────────────────────┘         │  /tg    bot webhook (secret hdr) │ ◀──────── │ (webview)    │
                                  │  /app   Mini App static + /api   │           └──────────────┘
                                  └──────────────────────────────────┘
```

Repo layout to add:

```
server/
  app/main.py          FastAPI: /v1, /tg, /app, /api
  app/db.py            sqlite3 (stdlib), schema from ARCHITECTURE › Data plus cars, sessions, commands
  app/telegram.py      Bot API calls with httpx, webhook handler, initData check
  app/brain.py         Ask the car: Anthropic SDK, claude-haiku-5-5, tools over the db
  tests/               pytest: auth checks, pairing, sync idempotency
  Dockerfile           python:3.12-slim, uv, non-root user
  compose.yaml         Coolify + Traefik labels for aqua.uvin.dev
miniapp/               Vite + TypeScript, no UI framework; build output served at /app
```

Defaults (Uvin can override): Python 3.12, FastAPI, `uv`, stdlib `sqlite3` with WAL, `httpx`. Mini App: Vite + TypeScript and plain DOM, because it must open instantly inside Telegram. Ask before adding anything else.

## 2. Build order and done checks

Work top to bottom. Put each phase in `tasks/todo.md` before starting, and finish its checks before the next one.

**Phase A: server skeleton on Coolify**
- FastAPI with `GET /health` → `{"ok":true,"version":...}`. Dockerfile, compose with Traefik labels (copy the entrypoint name from an existing app's labels; don't guess).
- SQLite file on a volume at `/srv/storage/apps/aqua/data/aqua.db`, WAL mode, nightly `sqlite3 .backup` to `/srv/storage/backups/aqua/`.
- Cloudflare: `aqua.uvin.dev` through the existing tunnel. Paths `/v1/*`, `/tg`, `/app*`, `/api/*` bypass Cloudflare Access, because the player, Telegram and the Mini App can't do an Access login. Each path authenticates in the app instead (below). Ask Uvin before changing Access rules.
- Check: `curl https://aqua.uvin.dev/health` returns 200 from outside the LAN, and `/v1/sync` without a token returns 401.

**Phase B: pairing and sync (the player side lives in this repo)**
- `POST /v1/pair {code}`: the code is 6 digits, shown by the bot, valid 10 minutes, single use, 5 tries per IP per hour. Returns a random 32-byte car token. Store only its SHA-256.
- `POST /v1/sync`: a batch of outbox rows `{id, ts, path, body}`. Idempotent on `(car, id)` so retries never double-count. Reply with the accepted ids.
- Android: add `Db.kt` (outbox table), a 60 s flush with a 3 s timeout, and System › Pair with phone. Delete rows only on 2xx. Keep CLAUDE.md rule 3: a network failure never shows on screen.
- Check: the player with Wi-Fi off for an hour, then on, delivers every row once (count rows on both sides).

**Phase C: Telegram bot**
- Uvin creates the bot with @BotFather and puts `TG_BOT_TOKEN` and `TG_OWNER_ID` into Coolify. Claude never asks for the token in chat.
- `setWebhook` to `https://aqua.uvin.dev/tg` with a random `secret_token`. The handler rejects any request whose `X-Telegram-Bot-Api-Secret-Token` header doesn't match, and ignores every chat except `TG_OWNER_ID`.
- Commands: `/pair` (issues a code), `/where` (last position + map link), `/trips`, `/fuel 5000`, `/note …`, and shared locations become Send to car. Set the menu button to open the Mini App.
- Messages from M3 in SPEC: parked spot, arrival ping, driver report, departure advisor. Short, plain English, no emoji spam.
- Check: a forged webhook call without the header gets 401. A message from another account gets no reply.

**Phase D: Mini App, "futuristic" done right**
- Auth: the app sends `Telegram.WebApp.initData` with every `/api` call. The server checks the HMAC the way the Telegram docs specify (secret key = HMAC-SHA256 of the bot token with key `"WebAppData"`). It rejects `auth_date` older than 1 hour and any user id other than `TG_OWNER_ID`. Never trust `initDataUnsafe`.
- Look: Graphite & Champagne from `docs/DESIGN.md`. Instrument Serif and Schibsted Grotesk self-hosted, tabular numbers, orange `#F7931A` only for live, speaking and alerts. Force the dark palette rather than following the Telegram theme. DESIGN.md bans glassmorphism, gradient orbs and neural-net decoration, and that holds here.
- Futuristic comes from precision and motion, not effects:
  - **Hero:** the 8-angle car stage (reuse `app/src/main/assets/car/*.webp`). Swipe to turn it with the same follow-the-finger dissolve as the player, plus Telegram haptics on each snap.
  - **Live strip:** status (Parked · Driving 64 km/h · Offline 2 h), last sync time, battery of updates. Numbers roll with tabular figures.
  - **Map:** last position and today's route as a single champagne line on a dark basemap. Tap Navigate to open Google Maps.
  - **Trips:** list → detail with a speed trace. Fuel: km/l, cost per km, range. Reminders with days left.
  - **Send to car:** search or paste a place, and the next start asks "Go to X?".
  - **Aqua Wrapped:** a monthly card you can share as an image.
  - Use full-screen mode and the safe areas the Mini App API provides (check the current Bot API version for the exact calls), the main button for the primary action, and the back button for navigation.
- Budget: first paint under 1 s on 4G, JS under 60 KB gzipped, no web fonts beyond the two families.
- Check: opening the Mini App URL in a normal browser shows "Open in Telegram" and no data. Lighthouse mobile 95+. It works offline-first for the last cached snapshot.

**Phase E: brain and full hard reset**
- `POST /v1/ask` and the bot's free-text path call `claude-haiku-5-5` with tools `trips`, `fuel`, `reminders`, `parked`, `weather`, `eta`. Two-sentence replies. The API key lives in Coolify, and a daily spend cap goes in the code.
- `DELETE /v1/car` wipes the car's rows and unlinks Telegram, then the player runs its local wipe.

## 3. Rules that bind every phase

- `server/` gets its own checks in `.claude/verify.sh`: `uv run pytest`, `uv run ruff check`, and the Mini App `npm run build` + `tsc --noEmit`. CI runs the same script.
- Before merging anything that touches pairing, tokens, the webhook or initData, run the `evaluator` agent and fix what it confirms.
- Privacy: location history stays on the ThinkPad. Passenger names are never stored. Live-share links expire after the trip.
- Production breaks: roll back in Coolify to the last good deployment first, tell Uvin, then fix forward on a branch.
- Log root causes in `tasks/lessons.md` after any correction.

## 4. Open decisions for Uvin

1. Mini App domain: `aqua.uvin.dev/app` (default) or a separate `app.uvin.dev`.
2. Voice pack engine for M2 premium voices: Piper on the ThinkPad (free) or ElevenLabs (paid).
3. Whether family members get read-only Mini App access (adds a second allowed user id).
