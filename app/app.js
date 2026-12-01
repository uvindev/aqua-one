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

function snapshot() {
  try {
    const m = /(?:^#|[&?])s=([A-Za-z0-9_-]+)/.exec(location.hash);
    const b = m ? m[1] : startParam();
    if (!b) return null;
    const b64 = b.replace(/-/g, '+').replace(/_/g, '/') + '='.repeat((4 - b.length % 4) % 4);
    const o = JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(Uint8Array.from(atob(b64), c => c.charCodeAt(0))));
    return o && typeof o === 'object' && !Array.isArray(o) && o.v === 1 ? o : null;
  } catch { return null; }
}

// The fragment is untrusted: type-check every field, show it with textContent only.
const num = x => typeof x === 'number' && Number.isFinite(x) ? x : null;
// Caps cut by code point so an over-long value never ends in half a surrogate pair.
const str = (x, max = 80) => typeof x === 'string' && x.trim() ? Array.from(x.trim()).slice(0, max).join('') : '';
// Display range: out-of-range is treated as unknown, negatives read as 0.
const upTo = (x, max) => { x = num(x); return x !== null && x <= max ? Math.max(0, x) : null; };
const POINTS = ['N', 'NE', 'E', 'SE', 'S', 'SW', 'W', 'NW'];
const point = h => POINTS[Math.round(h / 45) % 8];
// q: at most 200 UTF-16 units, the same unit as the car's take(200), never ending on a lone high surrogate.
const clean = s => String(s).replace(/[\u0000-\u001F\u007F-\u009F]/g, '').trim().slice(0, 200).replace(/[\uD800-\uDBFF]$/, '').trim();

// ---------- Telegram shell ----------
run('', t => { t.ready(); t.expand(); });
run('6.1', t => t.setBackgroundColor('#0B0C0E'));
run('6.9', t => t.setHeaderColor('#121417')); // before 6.9 only theme keywords are accepted, so skip
run('7.10', t => t.setBottomBarColor('#08090B'));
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
document.addEventListener('click', e => {
  const a = e.target.closest && e.target.closest('a[target=_blank]');
  if (a && has('6.1') && typeof tg.openLink === 'function') { e.preventDefault(); run('6.1', t => t.openLink(a.href)); }
});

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

function li(text, dot) {
  const el = document.createElement('li');
  if (dot) { const i = document.createElement('span'); i.className = 'dot ' + dot; el.append(i); el.className = 'state'; }
  const t = document.createElement('span'); t.append(...nums(text)); el.append(t); // one flex item, not one per digit run
  return el;
}

function render(s) {
  $('empty').hidden = true;
  const call = str(s.c, 40), name = str(s.n, 40), plate = str(s.p, 24);
  if (call) put($('call'), call);
  if (name) put($('model'), `Toyota Aqua · ${name}`);
  if (plate) { put($('plate'), plate); $('plate').hidden = false; }

  // t must be a real time no more than 2 min ahead of this phone (car clock skew); otherwise no as-of line.
  const t0 = num(s.t), tt = t0 !== null && t0 > 0 && t0 < Date.now() / 1000 + 120 ? t0 : null;
  const age = tt === null ? 0 : Date.now() / 1000 - tt, stale = age > 600;
  const k0 = upTo(s.k, 400), k = k0 === null ? null : Math.round(k0);
  const h = num(s.h), hd = h !== null && h >= 0 && h < 360 ? h : null, deg = hd === null ? 0 : Math.round(hd) % 360;
  const driving = s.s === 'driving', parked = s.s === 'parked';

  // 2 Live strip
  const strip = $('strip'), items = [];
  if (driving) items.push(li(k !== null ? `Driving ${k} km/h` : 'Driving', stale ? 'off' : 'live'));
  else if (parked) items.push(li('Parked', 'parked'));
  if (hd !== null) items.push(li(`Heading ${point(hd)}`));
  if (str(s.w)) items.push(li(str(s.w)));
  if (s.g === true) items.push(li('GPS fix'));
  else if (s.g === false) items.push(li('No GPS fix'));
  if (tt !== null) items.push(li(`as of ${new Date(tt * 1000).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })}`));
  strip.append(...items);
  if (stale) {
    const m = Math.round(age / 60);
    put($('stale'), `This snapshot is ${m < 120 ? m + ' min' : m < 2880 ? Math.round(m / 60) + ' h' : Math.round(m / 1440) + ' days'} old. Send /app in the chat for a fresh one.`);
    $('stale').hidden = false;
  }
  $('live').hidden = !items.length && !stale;

  // 3 Instruments: 270° arc from SpeedGauge.kt (start 135°, max 140, ticks every 20, champagne fill)
  const speed = k !== null ? k : parked ? 0 : null;
  const tk = upTo(s.tk, 9999), td = upTo(s.td, 86400); // today: at most 24 h
  if (speed !== null || tk !== null || td !== null) {
    $('arc').innerHTML = gauge(speed || 0);
    put($('speed'), speed === null ? '—' : speed);
    $('unit').textContent = hd !== null ? `km/h · ${point(hd)}` : 'km/h';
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
    } else $('coords').textContent = 'No position yet';
    $('place').hidden = false;
  }

  // 5 Route
  const d = str(s.d), nav = str(s.nav);
  if (d) { put($('dest-t'), d); $('dest').hidden = false; }
  if (nav) { put($('turn-t'), nav); $('turn').hidden = false; }
  $('route').hidden = !d && !nav;

  // 6 Actions: keyboard launch only, read-only otherwise
  // Keyboard launch: sendData. Any other launch inside Telegram (the HQ card): actions go via the private chat.
  if (keyboardLaunch() || (inTelegram() && has('6.1'))) actions(); else $('hint').hidden = false;
}

const P = (cx, cy, r, a) => [cx + r * Math.cos(a * Math.PI / 180), cy + r * Math.sin(a * Math.PI / 180)].map(v => v.toFixed(2)).join(' ');

function gauge(kmh) {
  const r = 86, cx = 100, cy = 100 + r * 0.08, max = 140;
  const arc = `M${P(cx, cy, r, 135)} A${r} ${r} 0 1 1 ${P(cx, cy, r, 45)}`;
  let ticks = '';
  for (let v = 0; v <= max; v += 20) { const a = 135 + 270 * v / max; ticks += `M${P(cx, cy, r - 12, a)} L${P(cx, cy, r - 20, a)} `; }
  const f = Math.min(kmh, max) / max;
  return `<path d="${arc}" fill="none" stroke="#2A2D33" stroke-width="6" stroke-linecap="round"/>`
    + (kmh > 0.5 ? `<path d="${arc}" pathLength="1" stroke-dasharray="${f.toFixed(4)} 2" fill="none" stroke="#CBB089" stroke-width="6" stroke-linecap="round"/>` : '')
    + `<path d="${ticks}" stroke="#6B6F77" stroke-width="1.5"/>`;
}

function rose(h) {
  let ticks = '';
  for (let a = 0; a < 360; a += 15) ticks += `M${P(60, 60, 52, a)} L${P(60, 60, a % 90 ? 48 : 44, a)} `;
  const letters = [['N', 60, 26], ['E', 95, 64], ['S', 60, 101], ['W', 25, 64]]
    .map(([l, x, y]) => `<text x="${x}" y="${y}" text-anchor="middle" fill="${l === 'N' ? '#CBB089' : '#A3A6AD'}" font-size="11" font-weight="500" font-family="Schibsted Grotesk, sans-serif">${l}</text>`).join('');
  const needle = h === null ? '' : `<g transform="rotate(${h} 60 60)"><path d="M60 14 L65 60 L55 60 Z" fill="#CBB089"/><path d="M60 106 L65 60 L55 60 Z" fill="#2A2D33"/><circle cx="60" cy="60" r="3.5" fill="#0B0C0E" stroke="#CBB089" stroke-width="1.5"/></g>`;
  return `<circle cx="60" cy="60" r="57" fill="#0B0C0E" stroke="#2A2D33"/><path d="${ticks}" stroke="#6B6F77" stroke-width="1.2"/>${letters}${needle}`;
}

// ---------- 6 Actions ----------
const b64url = s => btoa(String.fromCharCode(...new TextEncoder().encode(s))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');

function send(a, q) {
  run('6.1', t => t.HapticFeedback.notificationOccurred('success')); // before sendData: it closes the app
  if (!keyboardLaunch()) {
    // From the group, sendData isn't available: hand the action to the private chat as /start <action>_<nonce>[_<text>].
    // The nonce comes from the car's own card (snapshot x); the car refuses actions without a live one.
    // start allows 64 characters of A-Za-z0-9_-, so typed text is base64url and at most about 39 bytes.
    const x = snap && typeof snap.x === 'string' && /^[A-Za-z0-9]{8}$/.test(snap.x) ? snap.x : '';
    // Only known bots: a forged snapshot must not redirect typed text to someone else's bot. Add a car's bot here (M5).
    const BOTS = ['AquaOneHQ_bot'];
    const bot = snap && BOTS.includes(snap.b) ? snap.b : BOTS[0];
    if (!x || !bot) {
      $('hint').textContent = 'Open Aqua One from the card in the Launcher topic to send actions.';
      $('hint').hidden = false;
      return;
    }
    const p = q ? `${a}_${x}_${b64url(q)}` : `${a}_${x}`;
    if (p.length > 64) {
      $('hint').textContent = 'Too long to send from the group. Keep it under about 35 letters, or use Open Aqua One in your private chat with the bot.';
      $('hint').hidden = false;
      return;
    }
    run('6.1', t => t.openTelegramLink(`https://t.me/${bot}?start=${p}`));
    return;
  }
  run('', t => t.sendData(JSON.stringify(q ? { a, q } : { a })));
  // sendData closes the app. Still open later means this client ignored it, so say where actions work.
  setTimeout(() => { $('hint').hidden = false; }, 1500);
}

function actions() {
  const list = $('list'), form = $('form'), input = $('q');
  let mode = '';
  const mainButton = () => run('', t => t.MainButton.setParams({
    text: 'Send to car', color: '#CBB089', text_color: '#0B0C0E', is_active: true, is_visible: !!clean(input.value),
  }));
  const submit = () => { const q = clean(input.value); if (mode && q) send(mode, q); };
  function close() {
    mode = ''; form.hidden = true; list.hidden = false;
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

const snap = snapshot();
if (snap) render(snap);
