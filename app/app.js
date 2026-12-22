// Aqua One Mini App. Snapshot in the URL fragment, commands back with sendData. No server.
// Telegram API facts: https://core.telegram.org/bots/webapps (fetched 2026-12-01).

console.log(String.raw`
  ___    _    __  __ _   _ __     _____ _   _
 |_ _|  / \  |  \/  | | | |\ \   / /_ _| \ | |
  | |  / _ \ | |\/| | | | | \ \ / / | ||  \| |
  | | / ___ \| |  | | |_| |  \ V /  | || |\  |
 |___/_/   \_\_|  |_|\___/    \_/  |___|_| \_|
 Aqua One · Designed and built by IAMUVIN · iamuvin.com`);

const tg = window.Telegram && window.Telegram.WebApp;
const $ = id => document.getElementById(id);

// Every WebApp call goes through here: missing object, stub without a method, or a client older than
// `v` (the real script console.errors or throws WebAppMethodUnsupported) all become a silent no-op.
const has = v => { try { return !!tg && (!v || tg.isVersionAtLeast(v)); } catch { return false; } };
const run = (v, f) => { if (has(v)) try { f(tg); } catch { /* unsupported on this client */ } };

// Launch type. sendData "is only available for Mini Apps launched via a Keyboard button". WebAppInitData
// "is empty if the Mini App was launched from a keyboard button or from inline mode", while menu-button
// launches work "in the exact same way" as inline buttons, which receive query_id (all: core.telegram.org/bots/webapps).
// Rule: inside Telegram and no query_id => keyboard launch. [UNVERIFIED] as a stated rule; it is inferred
// from those quotes. Outside Telegram, telegram-web-app.js leaves platform 'unknown', so a plain browser stays read-only.
// Inline mode also has no query_id; this bot never launches the app from inline mode.
function keyboardLaunch() {
  try {
    return !!tg && typeof tg.sendData === 'function' && !!tg.platform && tg.platform !== 'unknown'
      && !(tg.initDataUnsafe && tg.initDataUnsafe.query_id) && !startParam(); // a startapp launch is never a keyboard launch
  } catch { return false; }
}

// #s=<base64url UTF-8 JSON, no padding>. Anything bad -> null.
// Clients add their tgWebApp* params to the fragment; whether after '&' or '?' is [UNVERIFIED]
// (telegram-web-app.js parses both), so take s= wherever it sits and stop at the first non-base64url char.
// Aqua One HQ: the pinned card opens t.me/<bot>?startapp=<snapshot>, which arrives as start_param (max 512, A-Za-z0-9_-).
function startParam() {
  try {
    const sp = tg && tg.initDataUnsafe && tg.initDataUnsafe.start_param;
    return typeof sp === 'string' && /^[A-Za-z0-9_-]{1,512}$/.test(sp) ? sp : '';
  } catch { return ''; }
}
const inTelegram = () => { try { return !!tg && !!tg.platform && tg.platform !== 'unknown'; } catch { return false; } };

let fromHash = false; // #s= is set only by the bot's own keyboard and menu buttons; startapp links can be forged by anyone
function snapshot() {
  try {
    const m = /(?:^#|[&?])s=([A-Za-z0-9_-]+)/.exec(location.hash);
    fromHash = !!m;
    const b = m ? m[1] : startParam();
    if (!b) return null;
    const b64 = b.replace(/-/g, '+').replace(/_/g, '/') + '='.repeat((4 - b.length % 4) % 4);
    return valid(JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(Uint8Array.from(atob(b64), c => c.charCodeAt(0)))));
  } catch { return null; }
}
// A snapshot is also invalid when t is more than 2 min in the future (the skew when() allows) or more than 7 days old: a crafted
// link with a far-future t would otherwise sit in the cache for good. No t at all: shown, never cached.
const valid = o => {
  if (!o || typeof o !== 'object' || Array.isArray(o) || o.v !== 1) return null;
  const t = o.t, n = Date.now() / 1000;
  return t === undefined || (typeof t === 'number' && t <= n + 120 && t >= n - 7 * 86400) ? o : null;
};
const parse = j => { try { return JSON.parse(j); } catch { return null; } };

// Snapshot cache. DeviceStorage (9.0, stays on the phone), else localStorage. Never CloudStorage: the
// snapshot carries the car's position, often home. Only the keys the cached view renders are kept (no x, no b).
function local(k, v) { try { return v === undefined ? localStorage.getItem('aq.' + k) : localStorage.setItem('aq.' + k, v); } catch { return null; } }
function devGet(k, cb) {
  let done = false;
  const fin = v => { if (!done) { done = true; cb(v); } };
  setTimeout(() => fin(local(k)), 1500); // a client that never answers
  if (has('9.0') && tg.DeviceStorage) try { return tg.DeviceStorage.getItem(k, (e, v) => fin(!e && v ? v : local(k))); } catch { /* unsupported */ }
  fin(local(k));
}
function devSet(k, v) { local(k, v); run('9.0', t => t.DeviceStorage.setItem(k, v)); }
// Persist only #s= snapshots (the bot's own buttons), never start_param, and only inside Telegram (initData present).
const trusted = () => { try { return fromHash && !!tg.initData; } catch { return false; } };
const KEEP = 'v t c n p s k h la lo w tk td g d nav pt tr fu rm rk pl sl rd lm fp eta dm dla dlo mu vo ob'.split(' ');
function saveSnap(o) {
  if (!trusted() || typeof o.t !== 'number') return;
  const c = {};
  for (const k of KEEP) if (k in o) c[k] = o[k];
  // Replace only with a strictly newer t: keyboard-button snapshots can be older than the menu's.
  devGet('snap', old => { const p = valid(parse(old)); if (!p || !(typeof p.t === 'number') || c.t > p.t) devSet('snap', JSON.stringify(c)); });
}

// The fragment is untrusted: type-check every field, show it with textContent only.
const num = x => typeof x === 'number' && Number.isFinite(x) ? x : null;
// Caps cut by code point so an over-long value never ends in half a surrogate pair.
const str = (x, max = 80) => typeof x === 'string' && x.trim() ? Array.from(x.trim()).slice(0, max).join('') : '';
// Display range: out-of-range is treated as unknown, negatives read as 0.
const upTo = (x, max) => { x = num(x); return x !== null && x <= max ? Math.max(0, x) : null; };
const POINTS = ['N', 'NE', 'E', 'SE', 'S', 'SW', 'W', 'NW'];
const point = h => POINTS[Math.round(h / 45) % 8];
const ago = sec => { const m = Math.max(0, Math.round(sec / 60)); return m < 120 ? m + ' min' : m < 2880 ? Math.round(m / 60) + ' h' : Math.round(m / 1440) + ' days'; };
const nowS = () => Date.now() / 1000;
// A unix time from the car: positive and no more than 2 min ahead of this phone (clock skew), else null.
const when = x => { x = num(x); return x !== null && x > 0 && x < nowS() + 120 ? x : null; };
// q: at most 200 UTF-16 units, the same unit as the car's take(200), never ending on a lone high surrogate.
const clean = s => String(s).replace(/[\u0000-\u001F\u007F-\u009F]/g, '').trim().slice(0, 200).replace(/[\uD800-\uDBFF]$/, '').trim();

// ---------- Telegram shell ----------
run('', t => { t.ready(); t.expand(); });
run('6.1', t => t.setBackgroundColor('#EDEFF2'));
run('6.9', t => t.setHeaderColor('#F6F7F9')); // before 6.9 only theme keywords are accepted, so skip
run('7.10', t => t.setBottomBarColor('#FFFFFF'));
// Fullscreen on phones only: on desktop it would take over the whole screen.
if (tg && /^(android|ios)/.test(String(tg.platform))) run('8.0', t => { if (!t.isFullscreen) t.requestFullscreen(); });
function insets() {
  const a = tg.safeAreaInset || {}, b = tg.contentSafeAreaInset || {}, s = document.documentElement.style;
  for (const k of ['top', 'bottom', 'left', 'right']) s.setProperty('--s' + k[0], ((+a[k] || 0) + (+b[k] || 0)) + 'px');
}
run('8.0', t => {
  insets();
  for (const e of ['safeAreaChanged', 'contentSafeAreaChanged', 'fullscreenChanged']) t.onEvent(e, insets);
});

// Outbound links: Telegram's openLink when available (6.1+, user gesture), a normal new tab otherwise.
// t.me links go through openTelegramLink so they open inside Telegram.
document.addEventListener('click', e => {
  const a = e.target.closest && e.target.closest('a[target=_blank]');
  if (!a || !has('6.1')) return;
  e.preventDefault();
  run('6.1', t => a.href.startsWith('https://t.me/') ? t.openTelegramLink(a.href) : t.openLink(a.href));
});

// A light tap on every button and link (tabs use selectionChanged, sends add success).
document.addEventListener('click', e => {
  if (e.target.closest && e.target.closest('main button, main a, #a2hs-b')) run('6.1', t => t.HapticFeedback.impactOccurred('light'));
});
// Closing confirmation while any form holds typed text (6.2).
function dirty() {
  const d = [...document.querySelectorAll('main input')].some(i => i.value.trim());
  run('6.2', t => d ? t.enableClosingConfirmation() : t.disableClosingConfirmation());
}
document.addEventListener('input', dirty);
document.addEventListener('reset', () => setTimeout(dirty));

// Toast: one line of feedback above the tab bar, wherever the user is.
let toastT = 0;
function toast(text) {
  const el = $('toast');
  put(el, text); el.hidden = false;
  clearTimeout(toastT); toastT = setTimeout(() => { el.hidden = true; }, 4000);
}

// ---------- Views ----------
let view = 'car';
const views = { find: [findStart, findStop] }; // enter/leave hooks
function show(v) {
  if (v === view || !$('v-' + v)) return;
  const prev = views[view]; if (prev) prev[1]();
  if (window.closeForm) window.closeForm();
  $('v-' + view).hidden = true; $('v-' + v).hidden = false; view = v;
  for (const b of $('tabs').children) b.toggleAttribute('aria-current', b.dataset.v === v);
  scrollTo(0, 0);
  run('6.1', t => t.HapticFeedback.selectionChanged());
  const next = views[v]; if (next) next[0]();
}
$('tabs').addEventListener('click', e => { const b = e.target.closest('button'); if (b) show(b.dataset.v); });

// ---------- 1 Hero: car stage (port of CarStage.kt) ----------
// Frames that exist in car/. car_270 has not been generated yet; add it here when it ships.
const FRAMES = [[0, 'Front three-quarter'], [45, 'Front'], [90, 'Front three-quarter, right'], [135, 'Right side'],
  [180, 'Rear three-quarter, right'], [225, 'Rear'], [315, 'Left side']];
const src = i => `car/car_${String(FRAMES[i][0]).padStart(3, '0')}.webp`;
const reduce = matchMedia('(prefers-reduced-motion: reduce)').matches;
const stage = $('stage'), dots = $('dots');
let cur = $('fa'), inc = $('fb');
let index = 0, next = -1, t = 0, dir = 1, raf = 0, downX = 0, dragging = false;

dots.append(...FRAMES.map(() => document.createElement('i')));
stage.setAttribute('aria-valuemax', FRAMES.length);
const neighbour = d => (index + d + FRAMES.length) % FRAMES.length;

// Smoothstep over the middle half: each angle stays solid at the ends, so the swap reads as a turn.
const dissolve = x => { const k = Math.min(1, Math.max(0, (x - 0.25) / 0.5)); return k * k * (3 - 2 * k); };

function draw() {
  const blend = !reduce && next >= 0 && t > 0;
  cur.style.zIndex = 0; inc.style.zIndex = 1;
  cur.style.transform = `translateX(${blend ? -dir * 5 * t : 0}%)`; // slide 5% of the frame width
  if (blend) {
    if (inc.dataset.i !== String(next)) { inc.src = src(next); inc.dataset.i = next; }
    inc.style.transform = `translateX(${dir * 5 * (1 - t)}%)`;
    inc.style.opacity = dissolve(t);
  } else inc.style.opacity = 0;
  const showing = blend && t > 0.5 ? next : index;
  [...dots.children].forEach((d, i) => d.classList.toggle('on', i === showing));
}

function commit() {
  if (inc.dataset.i !== String(next)) { inc.src = src(next); inc.dataset.i = next; }
  [cur, inc] = [inc, cur]; // the incoming image is already on screen: swap roles instead of reloading
  index = next;
  cur.style.opacity = 1;
  stage.setAttribute('aria-valuenow', index + 1);
  stage.setAttribute('aria-valuetext', FRAMES[index][1]);
  reset();
  run('6.1', t => t.HapticFeedback.selectionChanged());
}
function reset() { next = -1; t = 0; draw(); }

// Tween t towards `to` with Android's DecelerateInterpolator(f): 1 - (1 - x)^(2f).
function tween(to, ms, f, done) {
  cancelAnimationFrame(raf);
  const from = t, t0 = performance.now();
  const step = now => {
    const x = Math.min(1, (now - t0) / ms);
    t = from + (to - from) * (1 - Math.pow(1 - x, 2 * f));
    draw();
    if (x < 1) raf = requestAnimationFrame(step); else { raf = 0; done(); }
  };
  raf = requestAnimationFrame(step);
}

function go(target, d, ms) {
  cancelAnimationFrame(raf); raf = 0;
  if (target === index) return reset();
  if (next !== target) { next = target; dir = d; t = 0; }
  if (reduce) return commit();
  tween(1, ms, 1.8, commit);
}
function settleBack() {
  if (reduce || t <= 0) return reset();
  tween(0, 260 * t + 80, 1.6, reset);
}

stage.addEventListener('pointerdown', e => {
  if (!e.isPrimary || e.button > 0) return;
  downX = e.clientX; dragging = false;
  if (raf && next >= 0) { cancelAnimationFrame(raf); raf = 0; t >= 0.5 ? commit() : reset(); } // grab mid-turn
  try { stage.setPointerCapture(e.pointerId); } catch { /* pointer already gone */ }
});
stage.addEventListener('pointermove', e => {
  if (!e.isPrimary || !stage.hasPointerCapture(e.pointerId)) return;
  const dx = e.clientX - downX;
  if (!dragging && Math.abs(dx) > 12) dragging = true;
  if (!dragging) return;
  const d = dx < 0 ? 1 : -1, target = neighbour(d);
  if (next !== target) { next = target; dir = d; }
  t = Math.min(1, Math.abs(dx) / (stage.clientWidth * 0.4)); // the finger leads the blend
  draw();
});
function release() {
  if (!dragging) return;
  dragging = false;
  if (next < 0) return;
  t > 0.22 ? go(next, dir, 300 * (1 - t) + 120) : settleBack();
}
stage.addEventListener('pointerup', release);
stage.addEventListener('pointercancel', () => { if (dragging) { dragging = false; settleBack(); } });
stage.addEventListener('keydown', e => {
  const d = { ArrowRight: 1, ArrowDown: 1, ArrowLeft: -1, ArrowUp: -1 }[e.key];
  if (!d) return;
  e.preventDefault();
  if (raf && next >= 0) { cancelAnimationFrame(raf); raf = 0; commit(); }
  go(neighbour(d), d, 380);
});
draw();
addEventListener('load', () => FRAMES.forEach((_, i) => { if (i) new Image().src = src(i); }), { once: true });

// ---------- Snapshot ----------
// Every digit run goes in a .n span (tabular figures). Separators stay outside it: this font's tnum also
// widens . and :, which would read as "12 . 4".
const nums = text => String(text).split(/(\d+)/).filter(Boolean).map(p => {
  if (!/^\d/.test(p)) return p;
  const n = document.createElement('span'); n.className = 'n'; n.textContent = p; return n;
});
const put = (el, text) => el.replaceChildren(...nums(text));
// Icon tile for list rows; d is a constant path from this file, never snapshot data.
const tile = (c, d) => { const i = document.createElement('i'); i.className = 'tile ' + c; i.innerHTML = `<svg viewBox="0 0 24 24"><path d="${d}"/></svg>`; return i; };

function li(text, dot) {
  const el = document.createElement('li');
  if (dot) { const i = document.createElement('span'); i.className = 'dot ' + dot; el.append(i); if (!/wx|road/.test(dot)) el.className = 'state'; }
  const t = document.createElement('span'); t.append(...nums(text)); el.append(t); // one flex item, not one per digit run
  return el;
}

// "Live" under 2 min old (6 min for a parked car's card), else when the car went quiet (CarPlay holds its Wi-Fi). With the live channel: "Live · 3 s ago"
// from this phone's clock at each message (no car clock skew), "Car offline since" 2 min after the last one. Every second.
const LIVE_S = 120;
let shown = null, liveAt = 0;
function freshness() {
  if (!shown) return;
  const el = $('stale'), tt = when(shown.s.t);
  if (tt === null && !liveAt) { el.hidden = true; return; }
  const age = liveAt ? (Date.now() - liveAt) / 1000 : nowS() - tt;
  // Without the live channel a parked car's card refreshes every 5 min, so it counts as live for 6 min, not 2.
  const fresh = !liveAt && shown.s.s === 'parked' ? 360 : LIVE_S;
  const live = (liveAt || !shown.ro) && age < fresh;
  const at = new Date(liveAt || tt * 1000).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' });
  const since = age < 60 ? `${Math.max(0, Math.round(age))} s` : `${Math.round(age / 60)} min`;
  const said = live ? 'Live' : `Car offline since ${at} · last known state${shown.ro ? ', read-only' : ''}`;
  const tail = live && liveAt ? ` · ${since} ago` : '';
  if (el.textContent !== said + tail) { // a screen reader hears "Live" or "Car offline since", not every second
    if (el.dataset.said !== said) { put(el, said); el.dataset.said = said; }
    let t = el.querySelector('.ago');
    if (tail && !t) { t = Object.assign(document.createElement('span'), { className: 'ago' }); t.setAttribute('aria-hidden', 'true'); el.append(t); }
    if (t) { if (tail) t.replaceChildren(...nums(tail)); else t.remove(); }
  }
  el.classList.toggle('live', !!live);
  el.hidden = false;
}
setInterval(() => { freshness(); arrTick(); }, 1000);

function render(s, ro) {
  $('empty').hidden = true;
  const call = str(s.c, 40), name = str(s.n, 40), plate = str(s.p, 24);
  if (call) put($('call'), call);
  if (name) put($('model'), `Toyota Aqua · ${name}`);
  if (plate) { put($('plate'), plate); $('plate').hidden = false; }
  // IAMUVIN Airlines: flight UV + the plate's digits; phase from the car (fp, 0.8+), else from driving or parked.
  const fno = (/\d{3,4}/.exec(plate) || [''])[0];
  put($('flight'), fno ? `IAMUVIN Airlines · UV ${fno}` : 'IAMUVIN Airlines');
  put($('pass-no'), fno ? `UV ${fno}` : '');
  const PH = { board: 'Boarding', taxi: 'Taxiing', flight: 'In flight', arrive: 'Arrived' };
  const ph = PH[s.fp] || (s.s === 'driving' ? 'In flight' : s.s === 'parked' ? 'On the ground' : '');
  $('phase').textContent = ph; $('phase').hidden = !ph;

  // t must be a real time no more than 2 min ahead of this phone (car clock skew); otherwise no as-of line.
  const tt = when(s.t);
  const age = tt === null ? 0 : nowS() - tt, stale = age > LIVE_S;
  const k0 = upTo(s.k, 400), k = k0 === null ? null : Math.round(k0);
  const h = num(s.h), hd = h !== null && h >= 0 && h < 360 ? h : null, deg = hd === null ? 0 : Math.round(hd) % 360;
  const driving = s.s === 'driving', parked = s.s === 'parked';

  // 2 Live strip
  const strip = $('strip'), items = [];
  strip.replaceChildren(); // render runs again on each live message
  if (driving) items.push(li(k !== null ? `Driving ${k} km/h` : 'Driving', stale ? 'off' : 'live'));
  else if (parked) items.push(li('Parked', 'parked'));
  if (hd !== null) items.push(li(`Heading ${point(hd)}`));
  const rd = str(s.rd, 40), lm = upTo(s.lm, 200);
  if (rd || lm) items.push(li(rd && lm ? `${rd} · limit ${lm}` : rd || `Limit ${lm}`, 'road'));
  if (str(s.w)) items.push(li(str(s.w), 'wx'));
  // What the GPS really is (0.7.11+), else the older yes/no.
  const gs = str(s.gs, 60);
  if (gs) items.push(li(gs.charAt(0).toUpperCase() + gs.slice(1)));
  else if (s.g === true) items.push(li('GPS fix'));
  else if (s.g === false) items.push(li('No GPS fix'));
  const tf = upTo(s.tf, 600);
  if (tf !== null && tf >= 5) items.push(li(`Traffic +${Math.round(tf)} min`, 'road'));
  if (tt !== null) items.push(li(`as of ${new Date(tt * 1000).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })}`));
  strip.append(...items);
  shown = { s, ro };
  freshness();
  $('live').hidden = !items.length;

  // 3 Instruments: 270° arc from SpeedGauge.kt (start 135°, max 140, ticks every 20, gradient fill)
  const speed = k !== null ? k : parked ? 0 : null;
  const tk = upTo(s.tk, 9999), td = upTo(s.td, 86400); // today: at most 24 h
  if (speed !== null || tk !== null || td !== null) {
    $('arc').innerHTML = gauge(speed || 0, speed && upTo(s.sl, 200) && speed > s.sl);
    put($('speed'), speed === null ? '—' : speed);
    const sl0 = upTo(s.sl, 200);
    $('speed').classList.toggle('over', !!(speed && sl0 && speed > sl0));
    // Where the number comes from: a Wi-Fi estimate is labelled as one, as on the car.
    const src = { wifi: 'estimate', iphone: 'iPhone GPS', car: 'car', headunit: 'head unit' }[s.ss] || '';
    $('unit').textContent = ['km/h', src, hd !== null ? point(hd) : ''].filter(Boolean).join(' · ');
    if (tk !== null) $('tk').replaceChildren(...nums(tk.toFixed(1) + ' '), Object.assign(document.createElement('small'), { textContent: 'km' }));
    if (td !== null) { const m = Math.floor(td / 60); put($('td'), `${Math.floor(m / 60)}:${String(m % 60).padStart(2, '0')}`); }
    $('inst').hidden = false;
  }

  // 4 Place: compass rose, coordinates, Google Maps
  const la = num(s.la), lo = num(s.lo), pos = la !== null && lo !== null && Math.abs(la) <= 90 && Math.abs(lo) <= 180;
  if (pos || hd !== null) {
    $('rose').innerHTML = rose(hd);
    $('rose').setAttribute('aria-label', hd !== null ? `Compass, heading ${point(hd)}, ${deg} degrees` : 'Compass, heading unknown');
    put($('heading'), hd !== null ? `${point(hd)} · ${deg}°` : 'No heading yet');
    if (pos) {
      put($('coords'), `${Math.abs(la).toFixed(5)}° ${la < 0 ? 'S' : 'N'}\n${Math.abs(lo).toFixed(5)}° ${lo < 0 ? 'W' : 'E'}`);
      $('maps').href = `https://maps.google.com/?q=${la.toFixed(5)},${lo.toFixed(5)}`;
      $('maps').hidden = false;
      car = [la, lo];
      $('to-find').hidden = false;
    } else { $('coords').textContent = 'No position yet'; $('maps').hidden = true; $('to-find').hidden = true; }
    $('place').hidden = false;
  }

  const pt = s.s === 'parked' ? when(s.pt) : null;
  put($('f-parked'), pt !== null ? `Parked ${ago(nowS() - pt)} ago` : parked ? 'Parked' : driving ? 'On the move, last seen here' : '');

  // 5 Route
  const d = str(s.d), nav = str(s.nav);
  if (d) put($('dest-t'), tf !== null && tf >= 1 ? `${d} · traffic +${Math.round(tf)} min` : d);
  if (nav) put($('turn-t'), nav);
  $('dest').hidden = !d; $('turn').hidden = !nav; // render runs on every live message: a cleared route clears
  $('route').hidden = !d && !nav;
  arrival(d ? s : null);
  systems(s);

  // 6 Actions: keyboard launch only, read-only otherwise
  // Keyboard launch: sendData. Any other launch inside Telegram (the HQ card): actions go via the private chat.
  const trj = JSON.stringify(s.tr === undefined ? null : s.tr);
  if (trj !== shownTr) { shownTr = trj; trips(tripOk(s.tr)); } // history writes only when the last trip changes
  fuel(s);
  const plj = JSON.stringify(s.pl === undefined ? null : s.pl);
  if (plj !== shownPl) { shownPl = plj; places(s); }

  // A cached snapshot is read-only: no action controls at all. Elsewhere: keyboard launch or HQ card.
  const act = !ro && (keyboardLaunch() || (inTelegram() && has('6.1')));
  document.body.classList.toggle('ro', !act);
  limit(upTo(s.sl, 200), act);
  if (act && !actionsOn) { actionsOn = true; actions(); } else if (!act && !ro) $('hint').hidden = false;
}
let shownTr = undefined, shownPl = undefined, actionsOn = false;

// 1.0 route (car C7): eta is the arrival as unix seconds, dm the metres left, dla/dlo where the route ends.
// eta is in the future, so when() (no more than 2 min ahead) can't check it: an hour back to two days ahead.
let arr = null;
function arrival(s) {
  const e = s ? num(s.eta) : null, n = nowS();
  const eta = e !== null && e > n - 3600 && e < n + 2 * 86400 ? e : null;
  const dm = s ? upTo(s.dm, 2e6) : null;
  const la = s ? num(s.dla) : null, lo = s ? num(s.dlo) : null;
  const pin = la !== null && lo !== null && Math.abs(la) <= 90 && Math.abs(lo) <= 180;
  arr = eta !== null ? { eta, dm } : null;
  $('arr').hidden = !arr;
  if (arr) put($('arr-at'), clock(eta));
  if (pin) $('dir').href = `https://www.google.com/maps/dir/?api=1&destination=${la.toFixed(5)},${lo.toFixed(5)}&travelmode=driving`;
  $('dir-row').hidden = !pin;
  arrTick();
}
// Every second with freshness(): minutes left from this phone's clock. A view that isn't live keeps the arrival time
// but says it may have changed, since the car's traffic and route updates aren't reaching it.
function arrTick() {
  if (!arr) { $('arr-note').hidden = true; return; }
  const left = Math.max(0, Math.round((arr.eta - nowS()) / 60));
  const km = arr.dm === null ? '' : arr.dm < 1000 ? `${Math.round(arr.dm / 10) * 10} m` : `${(arr.dm / 1000).toFixed(arr.dm < 1e5 ? 1 : 0)} km`;
  const txt = left < 1 ? 'Arriving' : left < 60 ? `${left} min` : hm(left);
  const el = $('arr-left'), want = txt + '|' + km;
  if (el.dataset.t !== want) {
    el.dataset.t = want;
    el.replaceChildren(...nums(txt), ...(km ? [Object.assign(document.createElement('small'), { textContent: ' ' + km })] : []));
  }
  const tt = shown && when(shown.s.t), live = liveAt ? Date.now() - liveAt < LIVE_S * 1000 : tt !== null && nowS() - tt < LIVE_S;
  const note = live ? '' : 'From the last update. The car may have a newer arrival time.';
  $('arr-note').hidden = !note; if (note && $('arr-note').textContent !== note) $('arr-note').textContent = note;
}

// Cabin systems: Captain's voice (mu, 1.0), the offline speech model (vo) and the OBD adapter (ob).
function systems(s) {
  const items = [];
  if (typeof s.mu === 'boolean') items.push(li(s.mu ? 'Captain muted · safety calls still speak' : 'Captain speaking', s.mu ? 'amber' : 'live'));
  if (typeof s.vo === 'boolean') items.push(li(s.vo ? 'Offline voice ready' : 'Offline voice loading', s.vo ? 'live' : 'off'));
  const ob = typeof s.ob === 'string' && /^[a-z]{1,12}$/.test(s.ob) ? s.ob : ''; // a state word, never free text
  if (ob) items.push(li(ob === 'none' ? 'OBD adapter not fitted' : `OBD adapter: ${ob}`, ob === 'none' ? 'off' : 'live'));
  $('sys-list').replaceChildren(...items);
  $('sys').hidden = !items.length;
}
// sl: the alert limit in use, a 50/70/100 chip or the road's legal limit. Chips send lim.
function limit(sl, act) {
  for (const c of $('chips').children) { c.setAttribute('aria-pressed', +c.dataset.l === sl); c.disabled = !act; }
  put($('sl-note'), sl === null ? 'No limit set yet.' : [50, 70, 120, 150].includes(sl) ? `The car warns above ${sl} km/h.` : `Following the road's limit, ${sl} km/h.`);
  $('limit').hidden = false;
}
$('chips').addEventListener('click', e => { const c = e.target.closest('button'); if (c && !c.disabled) send('lim', c.dataset.l); });

const P = (cx, cy, r, a) => [cx + r * Math.cos(a * Math.PI / 180), cy + r * Math.sin(a * Math.PI / 180)].map(v => v.toFixed(2)).join(' ');

function gauge(kmh, over) {
  const r = 86, cx = 100, cy = 100 + r * 0.08, max = 140;
  const arc = `M${P(cx, cy, r, 135)} A${r} ${r} 0 1 1 ${P(cx, cy, r, 45)}`;
  let ticks = '';
  for (let v = 0; v <= max; v += 20) { const a = 135 + 270 * v / max; ticks += `M${P(cx, cy, r - 12, a)} L${P(cx, cy, r - 20, a)} `; }
  const f = Math.min(kmh, max) / max;
  // The car screen's gauge: green to cyan to violet; red above the alert limit.
  return `<defs><linearGradient id="ga" x1="0" y1="0" x2="1" y2="0"><stop offset="0" stop-color="#2FE6A0"/><stop offset=".5" stop-color="#45C8F5"/><stop offset="1" stop-color="#9180FF"/></linearGradient></defs>`
    + `<path d="${arc}" fill="none" stroke="#E6E9EE" stroke-width="9" stroke-linecap="round"/>`
    + (kmh > 0.5 ? `<path d="${arc}" pathLength="1" stroke-dasharray="${f.toFixed(4)} 2" fill="none" stroke="${over ? '#E5484D' : 'url(#ga)'}" stroke-width="9" stroke-linecap="round"/>` : '')
    + `<path d="${ticks}" stroke="#B8BFC9" stroke-width="1.5"/>`;
}

function rose(h) {
  let ticks = '';
  for (let a = 0; a < 360; a += 15) ticks += `M${P(60, 60, 52, a)} L${P(60, 60, a % 90 ? 48 : 44, a)} `;
  const letters = [['N', 60, 26], ['E', 95, 64], ['S', 60, 101], ['W', 25, 64]]
    .map(([l, x, y]) => `<text x="${x}" y="${y}" text-anchor="middle" fill="${l === 'N' ? '#E5484D' : '#6B7480'}" font-size="11" font-weight="600" font-family="Exo 2, sans-serif">${l}</text>`).join('');
  const needle = h === null ? '' : `<g transform="rotate(${h} 60 60)"><path d="M60 14 L65 60 L55 60 Z" fill="#E5484D"/><path d="M60 106 L65 60 L55 60 Z" fill="#C9CED6"/><circle cx="60" cy="60" r="3.5" fill="#111418" stroke="#FFFFFF" stroke-width="1.5"/></g>`;
  return `<circle cx="60" cy="60" r="57" fill="#F7F8FA" stroke="#E2E5EA"/><path d="${ticks}" stroke="#B8BFC9" stroke-width="1.2"/>${letters}${needle}`;
}

// ---------- 6 Actions ----------
const b64url = s => btoa(String.fromCharCode(...new TextEncoder().encode(s))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');

function send(a, q) {
  run('6.1', t => t.HapticFeedback.notificationOccurred('success')); // before sendData: it closes the app
  run('6.2', t => t.disableClosingConfirmation()); // the send is the point of the form
  if (!keyboardLaunch()) {
    // From the group, sendData isn't available: hand the action to the private chat as /start <action>_<nonce>[_<text>].
    // The nonce comes from the car's own card (snapshot x); the car refuses actions without a live one.
    // start allows 64 characters of A-Za-z0-9_-, so typed text is base64url and at most about 39 bytes.
    const x = snap && typeof snap.x === 'string' && /^[A-Za-z0-9]{8}$/.test(snap.x) ? snap.x : '';
    // Only known bots: a forged snapshot must not redirect typed text to someone else's bot. Add a car's bot here (M5).
    const BOTS = ['AquaOneHQ_bot'];
    const bot = snap && BOTS.includes(snap.b) ? snap.b : BOTS[0];
    if (!x || !bot) return toast('Open Aqua One from the card in the Launcher topic to send actions.');
    const p = q ? `${a}_${x}_${b64url(q)}` : `${a}_${x}`;
    if (p.length > 64) return toast('Too long to send from the group: Telegram allows 64 characters. Shorten it, or open Aqua One from your private chat with the bot.');
    run('6.1', t => t.openTelegramLink(`https://t.me/${bot}?start=${p}`));
    return toast('Opening your chat with the car to send it.');
  }
  run('', t => t.sendData(JSON.stringify(q ? { a, q } : { a })));
  // sendData closes the app. Still open later means this client ignored it, so say where actions work.
  setTimeout(() => toast('Actions work from the Open Aqua One button under the chat.'), 1500);
}

function actions() {
  const list = $('list'), form = $('form'), input = $('q');
  let mode = '';
  const mainButton = () => run('', t => t.MainButton.setParams({
    text: 'Send to car', color: '#111418', text_color: '#FFFFFF', is_active: true, is_visible: !!clean(input.value),
  }));
  const submit = () => { const q = clean(input.value); if (mode && q) send(mode, q); };
  window.closeForm = () => { if (mode) close(); };
  function close() {
    mode = ''; form.hidden = true; list.hidden = false; input.value = ''; dirty();
    run('', t => { t.MainButton.offClick(submit); t.MainButton.hide(); }); // offClick is documented from 6.1, but the script has it in 6.0 too
    run('6.1', t => { t.BackButton.offClick(close); t.BackButton.hide(); });
    list.querySelector('button').focus();
  }
  function open(m) {
    mode = m; list.hidden = true; form.hidden = false; input.value = '';
    $('q-l').textContent = m === 'go' ? 'Where to?' : 'What should Aqua One say?';
    input.placeholder = m === 'go' ? 'A place or an address' : 'Your message, read out in the car';
    run('', t => t.MainButton.onClick(submit));
    run('6.1', t => { t.BackButton.onClick(close); t.BackButton.show(); });
    $('cancel').hidden = has('6.1'); // no BackButton before 6.1: a plain Cancel instead
    mainButton();
    input.focus();
    form.scrollIntoView({ block: 'center', behavior: reduce ? 'auto' : 'smooth' });
  }
  list.addEventListener('click', e => {
    const a = e.target.closest('button') && e.target.closest('button').dataset.a;
    if (a === 'go' || a === 'say') open(a); else if (a) send(a);
  });
  $('cancel').addEventListener('click', close);
  input.addEventListener('input', mainButton);
  input.addEventListener('keydown', e => { if (e.key === 'Escape') close(); });
  form.addEventListener('submit', e => { e.preventDefault(); submit(); });
  $('actions').hidden = false;
}

// ---------- Find my car ----------
// Phone position: Telegram LocationManager (8.0), else the browser's geolocation. cb(fix | null, why).
// LocationManager.getLocation hands back null when access is denied (telegram-web-app.js, location_requested).
let car = null; // [lat, lng] of the car from the snapshot
function locate(cb) {
  const LM = has('8.0') && tg.LocationManager;
  if (LM) {
    try {
      const go = () => {
        if (!LM.isLocationAvailable) return cb(null, 'Location is not available on this phone.');
        LM.getLocation(d => d ? cb({ lat: d.latitude, lng: d.longitude, acc: d.horizontal_accuracy, course: d.course, speed: d.speed })
          : cb(null, LM.isAccessRequested && !LM.isAccessGranted ? 'denied' : 'No fix yet.'));
      };
      LM.isInited ? go() : LM.init(go); // init never calls back once inited (telegram-web-app.js)
    } catch { cb(null, 'Location is not available here.'); }
    return;
  }
  if (!navigator.geolocation) return cb(null, 'Location is not available here.');
  navigator.geolocation.getCurrentPosition(p => cb({ lat: p.coords.latitude, lng: p.coords.longitude, acc: p.coords.accuracy, course: p.coords.heading, speed: p.coords.speed }),
    () => cb(null, 'denied'), { enableHighAccuracy: true, maximumAge: 2000, timeout: 10000 });
}

const R = Math.PI / 180;
function haversine(a, b) {
  const dLa = (b[0] - a[0]) * R, dLo = (b[1] - a[1]) * R;
  const h = Math.sin(dLa / 2) ** 2 + Math.cos(a[0] * R) * Math.cos(b[0] * R) * Math.sin(dLo / 2) ** 2;
  return 2 * 6371000 * Math.asin(Math.min(1, Math.sqrt(h)));
}
function bearing(a, b) {
  const y = Math.sin((b[1] - a[1]) * R) * Math.cos(b[0] * R);
  const x = Math.cos(a[0] * R) * Math.sin(b[0] * R) - Math.sin(a[0] * R) * Math.cos(b[0] * R) * Math.cos((b[1] - a[1]) * R);
  return (Math.atan2(y, x) / R + 360) % 360;
}

const fx = { on: false, gen: 0, timer: 0, me: null, head: null, why: '', rot: 0, ring: 0, near: false };
// Turn by the shortest way: 359° -> 1° is +2°, not -358°.
const turn = (from, to) => from + ((to - from) % 360 + 540) % 360 - 180;

function poll() {
  const g = fx.gen;
  locate((me, why) => {
    if (!fx.on || g !== fx.gen) return; // a stop/start since this call began owns the chain now
    if (me && Number.isFinite(me.lat) && Number.isFinite(me.lng)) { fx.me = me; fx.why = ''; } else fx.why = why;
    fdraw();
    if (fx.why !== 'denied') fx.timer = setTimeout(poll, 2000); // the next poll only after this one answered
  });
}
// Compass: DeviceOrientation with need_absolute. alpha is radians; heading = 360 - alpha (the W3C convention).
// [UNVERIFIED] on a real iPhone and Android: the sign and the absolute flag.
function onOri() {
  const D = tg.DeviceOrientation, a = num(D.alpha);
  fx.head = D.absolute && a !== null ? ((360 - a / R) % 360 + 360) % 360 : null;
  fdraw();
}
function findStart() {
  if (fx.on) return;
  fdraw();
  if (!car) return; // nothing to point at
  fx.on = true; fx.near = false;
  run('7.7', t => t.disableVerticalSwipes()); // a swipe down while turning round would close the app
  run('8.0', t => { t.onEvent('deviceOrientationChanged', onOri); t.DeviceOrientation.start({ refresh_rate: 100, need_absolute: true }); });
  poll();
}
function findStop() {
  if (!fx.on) return;
  fx.on = false; fx.gen++; clearTimeout(fx.timer);
  run('8.0', t => { t.offEvent('deviceOrientationChanged', onOri); t.DeviceOrientation.stop(); });
  run('7.7', t => t.enableVerticalSwipes());
}
// Pause the sensors whenever the app is not on screen.
run('8.0', t => { t.onEvent('deactivated', findStop); t.onEvent('activated', () => { if (view === 'find') findStart(); }); });
document.addEventListener('visibilitychange', () => document.hidden ? findStop() : view === 'find' && findStart());

function fdraw() {
  const note = $('f-note'), arrow = $('f-arrow'), me = fx.me;
  $('f-retry').hidden = fx.why !== 'denied';
  if (!car) { put($('f-dist'), '—'); $('f-unit').textContent = ''; return put(note, 'This snapshot has no position for the car.'); }
  $('f-walk').href = `https://www.google.com/maps/dir/?api=1&destination=${car[0].toFixed(5)},${car[1].toFixed(5)}&travelmode=walking`;
  $('f-walk').hidden = $('f-share').hidden = false;
  // Share: Telegram's own share sheet with a maps link (core.telegram.org/api/links, share links).
  $('f-share').href = `https://t.me/share/url?url=${encodeURIComponent(`https://maps.google.com/?q=${car[0].toFixed(5)},${car[1].toFixed(5)}`)}&text=${encodeURIComponent('My car is parked here')}`;
  if (!me) {
    arrow.classList.add('dim');
    return put(note, fx.why === 'denied' ? 'Location access is off for Telegram. Allow it, then try again.' : fx.why || 'Finding you…');
  }
  const d = haversine([me.lat, me.lng], car), b = bearing([me.lat, me.lng], car), acc = num(me.acc);
  put($('f-dist'), d < 1000 ? Math.round(d) : (d / 1000).toFixed(d < 10000 ? 1 : 0));
  $('f-unit').textContent = d < 1000 ? 'm' : 'km';
  // Compass first; then the direction of travel while walking (GPS course needs movement); else north-up.
  const course = num(me.course), moving = num(me.speed) !== null && me.speed > 0.7;
  const head = fx.head !== null ? fx.head : course !== null && moving ? course : null;
  const close = acc !== null && d <= acc;
  arrow.classList.toggle('dim', close);
  fx.rot = turn(fx.rot, head === null ? b : b - head);
  fx.ring = turn(fx.ring, head === null ? 0 : -head);
  arrow.style.transform = `rotate(${fx.rot.toFixed(1)}deg)`;
  $('f-ring').style.transform = `rotate(${fx.ring.toFixed(1)}deg)`;
  put(note, close ? `You're within about ${Math.round(acc)} m. Look around.`
    : head === null ? `${point(b)} · ${Math.round(b)}° from you. Hold the top of the phone north, or start walking.`
    : fx.head === null ? 'Arrow follows your walking direction.' : 'Arrow points at the car.');
  if (d < 20 && !fx.near) { fx.near = true; run('6.1', t => t.HapticFeedback.impactOccurred('light')); }
}
function ring() {
  let s = '';
  for (let a = 0; a < 360; a += 6) s += `M${P(120, 120, 116, a - 90)} L${P(120, 120, a % 30 ? 110 : 104, a - 90)} `;
  return `<circle cx="120" cy="120" r="88" fill="none" stroke="#E2E5EA"/><path d="${s}" stroke="#B8BFC9" stroke-width="1.2"/>`
    + `<text x="120" y="38" text-anchor="middle" fill="#E5484D" font-size="13" font-weight="600" font-family="Exo 2, sans-serif">N</text>`;
}
$('f-ring').innerHTML = ring();
$('to-find').addEventListener('click', () => show('find'));
$('f-retry').addEventListener('click', () => {
  try { const LM = tg.LocationManager; if (LM.isAccessRequested && !LM.isAccessGranted) return LM.openSettings(); } catch { /* browser */ }
  fx.why = ''; fdraw(); poll();
});

// ---------- Trips ----------
// tr: [km×10, minutes, top km/h, average km/h, minutes over the limit, harsh brakes, harsh accelerations, end unix].
const TRMAX = [20000, 1440, 250, 250, 1440, 999, 999];
function tripOk(a) {
  if (!Array.isArray(a) || a.length < 8) return null;
  const v = a.slice(0, 8).map(num);
  if (v.some((x, i) => x === null || x < 0 || (i < 7 && x > TRMAX[i]))) return null;
  if (!when(v[7])) return null;
  const out = v.map(Math.round);
  // 0.9 flight report, appended by the car when it has them: Smooth Landing 0–100 (-1 = no stops scored), potholes hit, minutes of rain.
  const opt = (i, max) => { const x = num(a[i]); return x !== null && x >= 0 && x <= max ? Math.round(x) : null; };
  out.landing = opt(8, 100); out.potholes = opt(9, 999); out.rain = opt(10, 1440);
  return out;
}
const score = r => Math.max(0, Math.min(100, 100 - 4 * r[5] - 4 * r[6] - 2 * r[4]));
const hm = m => `${Math.floor(m / 60)}:${String(m % 60).padStart(2, '0')}`;
const day = u => new Date(u * 1000).toLocaleDateString([], { weekday: 'short', day: 'numeric', month: 'short' });
const clock = u => new Date(u * 1000).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' });
const plural = (n, w) => `${n} ${w}${n === 1 ? '' : 's'}`;

function trips(r) {
  if (r) {
    put($('tr-when'), `${day(r[7])}, ended ${clock(r[7])}`);
    put($('tr-score'), score(r));
    put($('tr-km'), (r[0] / 10).toFixed(1) + ' km');
    put($('tr-min'), hm(r[1]));
    put($('tr-top'), r[2] + ' km/h');
    put($('tr-avg'), r[3] + ' km/h');
    const extra = [];
    if (r.landing !== null) extra.push(li(`Smooth Landing ${r.landing}`));
    if (r.potholes !== null) extra.push(li(plural(r.potholes, 'pothole') + ' hit'));
    if (r.rain) extra.push(li(`${r.rain} min of rain`, 'wx'));
    $('tr-counts').replaceChildren(li(plural(r[5], 'harsh brake')), li(plural(r[6], 'harsh start')), li(`${r[4]} min over the limit`), ...extra);
    $('trip').hidden = false; $('trips-empty').hidden = true;
  }
  tripStore(trusted() ? r : null, hist); // a forged startapp trip is shown, never stored
}
// History: CloudStorage (6.9, synced, key t<end unix>, the tr array only), else localStorage. Last 50 trips.
function tripStore(r, cb) {
  const CS = has('6.9') && tg.CloudStorage, key = k => /^t\d{1,11}$/.test(k), by = (a, b) => a.slice(1) - b.slice(1);
  if (!CS) {
    const o = parse(local('trips')) || {}, keep = {};
    if (r) o['t' + r[7]] = r;
    const ks = Object.keys(o).filter(key).sort(by).slice(-50);
    ks.forEach(k => { keep[k] = o[k]; });
    local('trips', JSON.stringify(keep));
    return cb(ks.map(k => tripOk(keep[k])).filter(Boolean));
  }
  const load = () => CS.getKeys((e, ks) => {
    if (e || !Array.isArray(ks)) return cb([]);
    ks = ks.filter(key).sort(by);
    if (ks.length > 50) CS.removeItems(ks.slice(0, -50));
    ks = ks.slice(-50);
    if (!ks.length) return cb([]);
    CS.getItems(ks, (e2, v) => cb(e2 || !v ? [] : ks.map(k => tripOk(parse(v[k]))).filter(Boolean)));
  });
  try { if (r) CS.setItem('t' + r[7], JSON.stringify(r), load); else load(); } catch { cb([]); }
}
function hist(list) {
  if (!list.length) return;
  $('trips-empty').hidden = true; $('hist').hidden = false;
  const sc = list.map(score), n = sc.length, x = i => n < 2 ? 150 : 6 + i * 288 / (n - 1), y = v => 58 - v * 0.52;
  const pts = sc.map((v, i) => `${x(i).toFixed(1)},${y(v).toFixed(1)}`).join(' ');
  $('spark').innerHTML = `<path d="M6 6H294M6 32H294M6 58H294" stroke="#EEF0F3" stroke-width="1" vector-effect="non-scaling-stroke"/>`
    + `<polyline points="${pts}" fill="none" stroke="#2BB6EC" stroke-width="2.5" vector-effect="non-scaling-stroke" stroke-linejoin="round"/>`
    + `<circle cx="${x(n - 1).toFixed(1)}" cy="${y(sc[n - 1]).toFixed(1)}" r="4" fill="#34C46A"/>`;
  $('h-list').replaceChildren(...list.slice(-5).reverse().map(r => {
    const el = document.createElement('li'), a = document.createElement('span'), b = document.createElement('b');
    a.append(...nums(`${day(r[7])} · ${(r[0] / 10).toFixed(1)} km · ${hm(r[1])}`)); b.append(...nums(score(r)));
    el.append(tile('indigo', 'M3 18l5-6 4 3 5-8 4 5'), a, b); return el;
  }));
}

// ---------- Fuel & reminders ----------
// fu: [rupees per km ×10, km per litre ×10], 0 = unknown. rm: free text such as "Oil in 420 km".
let rmKey = '';
function fuel(s) {
  const f = Array.isArray(s.fu) ? s.fu : [], rs = upTo(f[0], 1e5), kml = upTo(f[1], 1e4);
  put($('fu-rs'), rs ? `Rs ${(rs / 10).toFixed(1)}/km` : '—');
  put($('fu-kml'), kml ? `${(kml / 10).toFixed(1)} km/l` : '—');
  $('fu-none').hidden = !!(rs || kml);
  const rm = str(s.rm, 40);
  // rk: the car's key for that reminder. Without it, guess from the first word ("Oil in 420 km" -> oil).
  const rk = typeof s.rk === 'string' && /^[\p{L}\p{N}_-]{1,24}$/u.test(s.rk) ? s.rk : '';
  rmKey = rk || ((/^\p{L}+/u.exec(rm) || [''])[0]).toLowerCase().slice(0, 16);
  put($('rm-t'), rm); $('rm-card').hidden = !rm;
  $('rm-done').textContent = `Mark ${rmKey} done`; $('rm-done').hidden = !rmKey;
}
$('rm-done').addEventListener('click', () => { if (rmKey) send('done', rmKey); });
$('fuel-f').addEventListener('submit', e => {
  e.preventDefault();
  const a = $('fu-a').value.trim(), l = $('fu-l').value.trim();
  if (!/^\d{1,7}$/.test(a) || +a < 1) return toast('Enter the amount paid in rupees, digits only.');
  if (l && !(/^\d{1,3}(\.\d{1,2})?$/.test(l) && +l > 0)) return toast('Litres: a number such as 12.3, or leave it empty.');
  send('fuel', l ? `${+a} ${+l}` : String(+a));
  e.target.reset();
});

// ---------- Saved places ----------
// pl: names only, never coordinates. Go sends the name; the car matches its saved place.
function places(s) {
  const pl = (Array.isArray(s.pl) ? s.pl : []).slice(0, 8).map(x => str(x, 16)).filter(Boolean);
  $('pl-list').replaceChildren(...pl.map(n => {
    const el = document.createElement('li'), t = document.createElement('span'), b = document.createElement('button');
    t.textContent = n; b.type = 'button'; b.className = 'button tint blue act'; b.textContent = 'Go';
    b.setAttribute('aria-label', 'Go to ' + n);
    b.addEventListener('click', () => send('go', n));
    el.append(tile('blue', 'M12 21s-7-6.2-7-11.5a7 7 0 0114 0C19 14.8 12 21 12 21z'), t, b); return el;
  }));
  $('pl-card').hidden = !pl.length; $('pl-none').hidden = !!pl.length;
  // Home already has its own button above, so it isn't repeated here.
  const quick = pl.filter(n => n.toLowerCase() !== 'home').slice(0, 4);
  $('qp').replaceChildren(...quick.map(n => {
    const b = document.createElement('button');
    b.type = 'button'; b.className = 'button tint blue'; b.textContent = n; b.setAttribute('aria-label', 'Go to ' + n);
    b.addEventListener('click', () => send('go', n));
    return b;
  }));
  $('qp').hidden = $('qp-l').hidden = !quick.length;
}
// Two taps: the first fixes the phone's position and shows it, the second sends it (a tap, so openTelegramLink has its gesture).
let spQ = '';
const spReset = () => { spQ = ''; $('sp-at').hidden = true; $('sp-b').textContent = 'Use my location'; };
$('sp-n').addEventListener('input', spReset);
$('sp-f').addEventListener('submit', e => {
  e.preventDefault();
  if (spQ) { send('sp', spQ); e.target.reset(); return spReset(); }
  const n = $('sp-n').value.trim().replace(/\s+/g, ' ');
  if (!/^[\p{L}\p{M}\p{N} ]{1,16}$/u.test(n)) return toast('Name: up to 16 letters, digits or spaces.');
  put($('sp-at'), 'Finding you…'); $('sp-at').hidden = false;
  locate(me => {
    if (!me || !Number.isFinite(me.lat) || !Number.isFinite(me.lng)) { spReset(); return toast('No location. Allow it for Telegram, then try again.'); }
    spQ = `${me.lat.toFixed(5)},${me.lng.toFixed(5)},${n}`;
    put($('sp-at'), `${me.lat.toFixed(5)}, ${me.lng.toFixed(5)}` + (num(me.acc) ? ` · within ${Math.round(me.acc)} m` : ''));
    $('sp-b').textContent = `Save “${n}” on the car`;
  });
});

// ---------- Home screen ----------
// The home-screen icon opens the Main Mini App with no snapshot: the cache below answers it.
run('8.0', t => {
  t.checkHomeScreenStatus(st => { $('a2hs').hidden = !(st === 'missed' || st === 'unknown'); });
  t.onEvent('homeScreenAdded', () => { $('a2hs').hidden = true; });
});
$('a2hs-b').addEventListener('click', () => run('8.0', t => t.addToHomeScreen()));

// ---------- Live: Supabase Realtime broadcast, end-to-end encrypted ----------
// The car makes a random channel id and an AES-256-GCM key and puts them only in this page's link fragment (&c=…&k=…):
// Supabase relays ciphertext it can't read. They stay on this phone (DeviceStorage, else localStorage; never CloudStorage)
// so the HQ card's launches, which carry no fragment, go live too. A message that doesn't decrypt to a valid snapshot
// newer than the one shown is ignored. This page only listens: it never sends anything to Supabase.
const SB = {
  url: 'https://zsyamtmlxhvgkeublkas.supabase.co',
  key: 'sb_publishable_KMZVsWdFppyX5I4vCnFWPQ_l5Da_zP5', // public by design: public channels only (gitleaks:allow, Supabase publishable key)
  js: 'https://cdn.jsdelivr.net/npm/@supabase/supabase-js@2.120.0/dist/umd/supabase.js',
  sri: 'sha384-52qrr4g2otI6DO3GY9aVkrMvpcIQmZsUFXzMF3SqV/x7cWDxfdXmNBaNj1lio1MV', // a changed CDN file never runs
};
const b64u = x => Uint8Array.from(atob(x.replace(/-/g, '+').replace(/_/g, '/') + '='.repeat((4 - x.length % 4) % 4)), c => c.charCodeAt(0));
// Kept in this bot's DeviceStorage only: per bot, so another bot's button can't plant ids for ours, and never in
// localStorage, which every page on this origin can read. Clients without DeviceStorage go live from the link only.
function liveIds(cb) {
  const c = /[&?]c=([A-Za-z0-9_-]{22})(?![A-Za-z0-9_-])/.exec(location.hash), k = /[&?]k=([A-Za-z0-9_-]{43})(?![A-Za-z0-9_-])/.exec(location.hash);
  if (c && k) { if (trusted()) run('9.0', t => t.DeviceStorage.setItem('live', c[1] + '.' + k[1])); return cb(c[1], k[1]); }
  run('9.0', t => t.DeviceStorage.getItem('live', (e, v) => {
    const m = !e && /^([A-Za-z0-9_-]{22})\.([A-Za-z0-9_-]{43})$/.exec(v || '');
    if (m) cb(m[1], m[2]);
  }));
}
const script = (src, sri) => new Promise((ok, no) => {
  const e = Object.assign(document.createElement('script'), { src, integrity: sri, crossOrigin: 'anonymous', onload: ok, onerror: no });
  document.head.append(e);
});
let savedAt = 0;
async function onLive(key, ch, p) {
  try {
    const all = b64u(String(p && p.c));
    if (all.length < 29 || all.length > 65536) return;
    const plain = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: all.slice(0, 12), additionalData: new TextEncoder().encode(ch) }, key, all.slice(12));
    const o = valid(parse(new TextDecoder('utf-8', { fatal: true }).decode(plain)));
    // Only fresh (2 min) and newer than shown: an old genuine message re-sent to the channel is never "live".
    if (!o || typeof o.t !== 'number' || nowS() - o.t > LIVE_S || (snap && typeof snap.t === 'number' && o.t <= snap.t)) return;
    if (snap) for (const f of ['x', 'b']) if (f in snap) o[f] = snap[f]; // the card's nonce and bot stay from the link
    snap = o;
    liveAt = Date.now();
    $('empty').hidden = true; $('skel').hidden = true;
    render(o, shown ? shown.ro : true); // no link snapshot: read-only, like the cached view
    if (Date.now() - savedAt > 60_000) { savedAt = Date.now(); saveSnap(o); } // the offline cache, at most once a minute
  } catch { /* not ours, tampered or malformed: ignored */ }
}
function goLive() {
  if (!(window.crypto && crypto.subtle)) return;
  liveIds(async (ch, k) => {
    try {
      const key = await crypto.subtle.importKey('raw', b64u(k), 'AES-GCM', false, ['decrypt']);
      await script(SB.js, SB.sri);
      const client = window.supabase.createClient(SB.url, SB.key, { auth: { persistSession: false, autoRefreshToken: false, detectSessionInUrl: false } });
      let wait = 5000;
      const join = () => {
        const chan = client.channel(ch).on('broadcast', { event: 's' }, m => onLive(key, ch, m && m.payload));
        chan.subscribe(st => {
          if (st === 'SUBSCRIBED') wait = 5000;
          if (st === 'CLOSED') { client.removeChannel(chan); setTimeout(join, wait); wait = Math.min(wait * 2, 60_000); } // a server close isn't rejoined by the library
        });
      };
      join();
    } catch { /* no live updates: the link's snapshot stays */ }
  });
}

let snap = snapshot();
if (snap) { render(snap); saveSnap(snap); } else {
  $('empty').hidden = true; $('skel').hidden = false;
  devGet('snap', j => {
    $('skel').hidden = true;
    if (liveAt) return; // a live message already came in: it is newer than any cache
    const o = valid(parse(j));
    if (!o || typeof o.t !== 'number') return void ($('empty').hidden = false);
    delete o.x; delete o.b;
    snap = o;
    render(o, true);
  });
}
goLive();
