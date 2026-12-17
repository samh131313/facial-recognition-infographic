/* Build Fight client: original code and art for the Liquidity site (Three.js r159). */
(function () {
'use strict';
const C = window.BFCore, A = window.BFArt;
const {VERSION, CELL, GRID, ARENA, MAX_LEVEL, EYE, WEAPONS, BUILD_HP, BUILD_START, BUILD_TIME, PROPS,
  pieceKey, pieceBoxes, surfaceHeight, rayBox, rayPiece, rayPlayer, pelletDirs} = C;
const BOT = 9;

// ================================================================ settings
const $ = (id) => document.getElementById(id);
const store = {get(k, d) { try { const v = localStorage.getItem('bf.' + k); return v === null ? d : v; } catch (e) { return d; } },
  set(k, v) { try { localStorage.setItem('bf.' + k, String(v)); } catch (e) {} }};
const S = {
  sens: parseFloat(store.get('sens', '1.6')) || 1.6, zoomSens: parseFloat(store.get('zoomSens', '0.6')) || 0.6,
  invertY: store.get('invertY', '0') === '1', fov: parseFloat(store.get('fov', '80')) || 80,
  volume: parseFloat(store.get('volume', '0.7')), editRelease: store.get('editRelease', '0') === '1',
  botFights: store.get('botFights', '1') === '1', quality: store.get('quality', 'auto'),
};
if (!(S.volume >= 0)) S.volume = 0.7;
$('nameInput').value = store.get('name', '');
const qp = new URLSearchParams(location.search);
if (qp.get('room')) $('codeInput').value = qp.get('room').toUpperCase().slice(0, 6);

// ================================================================ renderer + world
const canvas = $('view');
const renderer = new THREE.WebGLRenderer({canvas, antialias: true, powerPreference: 'high-performance'});
renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 1.25));
renderer.outputColorSpace = THREE.SRGBColorSpace;
const scene = new THREE.Scene();
const camera = new THREE.PerspectiveCamera(S.fov, 1, 0.1, 1200);
const world = A.createWorld(scene, renderer);
let gfx = S.quality === 'auto' ? 'high' : S.quality;
function applyQuality(q) {
  gfx = q; world.setQuality(q);
  renderer.setPixelRatio(q === 'high' ? Math.min(window.devicePixelRatio || 1, 1.25) : q === 'medium' ? 1 : 0.75);
  resize();
}
const sparks = new A.Particles(scene, 500, true), dust = new A.Particles(scene, 400, false), debris = new A.Debris(scene);
const Audio = A.Audio; Audio.setVolume(S.volume);
document.addEventListener('pointerdown', () => Audio.init());
document.addEventListener('keydown', () => Audio.init(), {once: true});

// ================================================================ state
const G = {
  mode: 'menu', mySlot: 0, pos: [-14, 0, 2], vel: [0, 0, 0], yaw: Math.PI / 2, pitch: 0, onGround: true, support: null,
  hp: 100, shield: 100, alive: true, weapon: 0, buildKind: null, ammo: [30, 5], reloadUntil: [0, 0], lastFire: [-9, -9],
  builds: new Map(), zoom: false, frozen: false, spread: 0.012, kick: 0, edit: null, endShown: false, phaseInfo: null, sprinting: false,
};
const meshes = new Map(), growing = [];
let me = A.makeCharacter(A.PALETTES[0]); scene.add(me.root);
let opp = null, oppBuf = [], oppState = null, bot = null;
const myFlash = A.muzzleFlash(); scene.add(myFlash);
const flashLight = new THREE.PointLight(0xffd27a, 0, 7); scene.add(flashLight);
let flashUntil = 0;

// ================================================================ builds
const dmgMats = {};
function ownerIdx(o) { return o === G.mySlot ? 0 : o === BOT ? 2 : 1; }
function pieceMat(p) {
  const n = ownerIdx(p.owner), base = A.woodMats[n], frac = p.hp / BUILD_HP[p.k];
  if (p.growEnd && p.growEnd > performance.now() / 1000) {
    const key = n + 'g' + Math.min(3, Math.floor(frac * 4));
    if (!dmgMats[key]) { const m = base.clone(); m.transparent = true; m.opacity = 0.45 + 0.13 * Math.min(3, Math.floor(frac * 4)); m.depthWrite = false; dmgMats[key] = m; }
    return dmgMats[key];
  }
  if (frac > 0.66) return base;
  const key = n + (frac > 0.33 ? 'm' : 'l');
  if (!dmgMats[key]) { const m = base.clone(); m.color.multiplyScalar(frac > 0.33 ? 0.8 : 0.6); dmgMats[key] = m; }
  return dmgMats[key];
}
function pieceCenter(p) {
  const cx = p.i * CELL + (p.k === 'w' && p.o === 1 ? 0 : 2), cz = p.j * CELL + (p.k === 'w' && p.o === 0 ? 0 : 2);
  return [cx, p.l * CELL + (p.k === 'f' ? 0 : 2), cz];
}
function redraw(p, animateIn) {
  const old = meshes.get(p.key); if (old) scene.remove(old);
  const m = A.pieceMesh(p, pieceMat(p), A.edgeMat); scene.add(m); meshes.set(p.key, m);
  if (animateIn) { const c = pieceCenter(p); m.scale.setScalar(0.88); m.position.set(c[0] * 0.12, c[1] * 0.12, c[2] * 0.12); growing.push({m, t: 0, c}); }
}
function setPiece(arr, fresh) {
  const [key, k, i, l, j, o, v, hp, owner, grow] = arr;
  const old = G.builds.get(key);
  const p = {key, k, i, l, j, o, v, hp, owner, pending: false, growEnd: grow ? performance.now() / 1000 + grow : 0};
  G.builds.set(key, p);
  if (old && old.k === k && old.v === v && old.o === o && old.owner === owner && meshes.has(key)) { damagePiece(p, hp); return; }
  redraw(p, fresh);
}
function removePiece(key, broken) {
  const p = G.builds.get(key);
  G.builds.delete(key); const m = meshes.get(key); if (m) { scene.remove(m); meshes.delete(key); }
  if (broken && p) { const c = pieceCenter(p); debris.burst(c, 9); dust.emit(c, 18, 0xe8c38f, 4, 6, 0.8); playAt('break', c, 1); }
  if (G.edit && G.edit.key === key) exitEdit();
}
function clearBuilds() { for (const k of [...G.builds.keys()]) removePiece(k); }
function damagePiece(p, hp) {
  p.hp = hp; const m = meshes.get(p.key);
  if (m) { const mat = pieceMat(p); m.traverse((o) => { if (o.isMesh) o.material = mat; }); }
}

// ================================================================ input + rebindable controls
const ACTIONS = [
  ['forward', 'Move forward', ['KeyW', 'ArrowUp']], ['back', 'Move back', ['KeyS', 'ArrowDown']],
  ['left', 'Move left', ['KeyA', 'ArrowLeft']], ['right', 'Move right', ['KeyD', 'ArrowRight']],
  ['jump', 'Jump', ['Space', '']], ['sprint', 'Sprint', ['ShiftLeft', '']],
  ['fire', 'Shoot / place / select tiles', ['Mouse0', '']], ['zoom', 'Aim (reset in edit mode)', ['Mouse2', '']],
  ['reload', 'Reload', ['KeyR', '']], ['weapon1', 'Rifle', ['Digit1', '']], ['weapon2', 'Pump shotgun', ['Digit2', '']],
  ['wall', 'Build wall', ['KeyQ', 'Mouse4']], ['floor', 'Build floor', ['KeyF', '']], ['ramp', 'Build ramp', ['KeyE', 'Mouse3']],
  ['cone', 'Build cone', ['KeyC', '']], ['edit', 'Edit (press again to confirm)', ['KeyG', '']],
];
const DEFAULT_BINDS = Object.fromEntries(ACTIONS.map(([a, , d]) => [a, d.slice()]));
let binds = JSON.parse(JSON.stringify(DEFAULT_BINDS));
try { const saved = JSON.parse(store.get('binds', 'null')); if (saved) for (const [a] of ACTIONS) if (Array.isArray(saved[a]) && saved[a].length === 2) binds[a] = saved[a].map((v) => typeof v === 'string' ? v : ''); } catch (e) {}
function saveBinds() { store.set('binds', JSON.stringify(binds)); refreshBindLabels(); }
function keyName(c) {
  if (!c) return '—';
  const m = {Mouse0: 'Left click', Mouse1: 'Middle click', Mouse2: 'Right click', Mouse3: 'Mouse 4', Mouse4: 'Mouse 5', WheelUp: 'Wheel up', WheelDown: 'Wheel down',
    Space: 'Space', ShiftLeft: 'L-Shift', ShiftRight: 'R-Shift', ControlLeft: 'L-Ctrl', ControlRight: 'R-Ctrl', AltLeft: 'L-Alt', AltRight: 'R-Alt',
    ArrowUp: '↑', ArrowDown: '↓', ArrowLeft: '←', ArrowRight: '→', Backquote: '`', CapsLock: 'Caps', Tab: 'Tab', Enter: 'Enter'};
  if (m[c]) return m[c];
  if (c.startsWith('Key')) return c.slice(3);
  if (c.startsWith('Digit')) return c.slice(5);
  if (c.startsWith('Numpad')) return 'Num ' + c.slice(6);
  return c;
}
function shortName(c) {
  const m = {Mouse0: 'LMB', Mouse1: 'MMB', Mouse2: 'RMB', Mouse3: 'M4', Mouse4: 'M5', WheelUp: 'Wh↑', WheelDown: 'Wh↓', ShiftLeft: 'Shift', ShiftRight: 'RShft',
    ControlLeft: 'Ctrl', ControlRight: 'RCtrl', AltLeft: 'Alt', AltRight: 'RAlt', CapsLock: 'Caps', Space: 'Spc'};
  return m[c] || keyName(c);
}
function codeActions(code) { return ACTIONS.filter(([a]) => binds[a].includes(code)).map(([a]) => a); }
const pressed = new Set();
function held(a) { const b = binds[a]; return !!((b[0] && pressed.has(b[0])) || (b[1] && pressed.has(b[1]))); }
let wantFire = false, capture = null;
function locked() { return document.pointerLockElement === canvas; }
function lockMouse() { try { const r = canvas.requestPointerLock(); if (r && r.catch) r.catch(() => {}); } catch (e) {} }
function overlaysClosed() { return $('pause').classList.contains('hidden') && $('settings').classList.contains('hidden'); }
canvas.addEventListener('click', () => { if (G.mode !== 'menu' && !locked() && overlaysClosed() && !G.endShown) lockMouse(); });
document.addEventListener('pointerlockchange', () => {
  if (!locked() && (G.mode === 'practice' || G.mode === 'online') && !G.endShown && $('settings').classList.contains('hidden')) showPause();
});
document.addEventListener('mousemove', (e) => {
  if (!locked()) return;
  const k = 0.0022 * S.sens * (G.zoom ? S.zoomSens : 1);
  G.yaw -= e.movementX * k; G.pitch = Math.max(-1.45, Math.min(1.45, G.pitch - e.movementY * k * (S.invertY ? -1 : 1)));
});
function press(code) {
  if (capture) { finishCapture(code); return true; }
  const inGame = G.mode !== 'menu' && !G.endShown && overlaysClosed();
  if (!inGame || (code.startsWith('Mouse') && !locked())) return false;
  const first = !pressed.has(code);
  pressed.add(code);
  const acts = codeActions(code);
  if (first) for (const a of acts) trigger(a);
  return acts.length > 0;
}
function release(code) {
  const acts = codeActions(code), wasPressed = pressed.delete(code);
  if (wasPressed && overlaysClosed() && G.edit && S.editRelease && acts.includes('edit') && !held('edit')) confirmEdit();
  if (G.edit && acts.includes('fire')) G.edit.painting = null;
}
function trigger(a) {
  if (G.edit) {
    if (a === 'fire') { G.edit.painting = 'start'; return; }
    if (a === 'zoom') { resetEdit(); return; }
    if (a === 'edit') { if (!S.editRelease) confirmEdit(); return; }
    if (['weapon1', 'weapon2', 'wall', 'floor', 'ramp', 'cone'].includes(a)) exitEdit();
  }
  if (a === 'fire') wantFire = true;
  else if (a === 'weapon1') selectWeapon(0); else if (a === 'weapon2') selectWeapon(1);
  else if (a === 'wall') selectBuild('w'); else if (a === 'floor') selectBuild('f');
  else if (a === 'ramp') selectBuild('r'); else if (a === 'cone') selectBuild('c');
  else if (a === 'edit') enterEdit(); else if (a === 'reload') startReload(G.weapon);
}
document.addEventListener('mousedown', (e) => {
  if (capture && e.button === 0 && e.target !== capture.btn) { finishCapture(null); return; }
  if (press('Mouse' + e.button) || locked()) e.preventDefault();
});
document.addEventListener('mouseup', (e) => { release('Mouse' + e.button); if (e.button === 3 || e.button === 4) e.preventDefault(); });
document.addEventListener('wheel', (e) => {
  if (!e.deltaY) return;
  const code = e.deltaY < 0 ? 'WheelUp' : 'WheelDown';
  if (capture || locked()) { press(code); release(code); }
}, {passive: true});
document.addEventListener('contextmenu', (e) => e.preventDefault());
document.addEventListener('keydown', (e) => {
  if (capture) { e.preventDefault(); finishCapture(e.code === 'Escape' ? null : (e.code === 'Backspace' || e.code === 'Delete') ? '' : e.code); return; }
  if (e.target && e.target.tagName === 'INPUT') return;
  if (press(e.code)) e.preventDefault();
});
document.addEventListener('keyup', (e) => release(e.code));
function cancelInput() {
  pressed.clear(); wantFire = false;
  if (G.edit) G.edit.painting = null;
}
window.addEventListener('blur', cancelInput);
function selectWeapon(w) { G.weapon = w; G.buildKind = null; updateSlots(); }
function selectBuild(k) { G.buildKind = k; updateSlots(); }

// settings screen
function startCapture(a, slot, btn) {
  if (capture) capture.btn.classList.remove('listening');
  capture = {a, slot, btn}; btn.classList.add('listening'); btn.textContent = 'Press a key…';
  $('bindMsg').textContent = 'Press any key or mouse button. Esc cancels, Backspace clears.';
}
function finishCapture(code) {
  const c = capture; capture = null; c.btn.classList.remove('listening');
  if (code === null) { $('bindMsg').textContent = ''; renderBinds(); return; }
  let moved = '';
  if (code) for (const [a, label] of ACTIONS) for (let k = 0; k < 2; k++) if (binds[a][k] === code && !(a === c.a && k === c.slot)) { binds[a][k] = ''; moved = label; }
  binds[c.a][c.slot] = code; saveBinds(); renderBinds();
  $('bindMsg').textContent = code ? (moved ? `${keyName(code)} was moved from “${moved}”.` : '') : 'Bind cleared.';
}
function renderBinds() {
  const box = $('bindList'); box.innerHTML = '';
  for (const [a, label] of ACTIONS) {
    const row = document.createElement('div'); row.className = 'bindrow';
    const name = document.createElement('span'); name.textContent = label; row.appendChild(name);
    for (let k = 0; k < 2; k++) {
      const b = document.createElement('button'); b.type = 'button'; b.className = 'bindbtn'; b.dataset.action = a; b.dataset.slot = k;
      b.textContent = keyName(binds[a][k]);
      b.onclick = (ev) => { ev.stopPropagation(); setTimeout(() => startCapture(a, k, b), 0); };
      row.appendChild(b);
    }
    box.appendChild(row);
  }
}
function refreshBindLabels() {
  const lab = (a) => shortName(binds[a][0] || binds[a][1]);
  const map = {0: 'weapon1', 1: 'weapon2', w: 'wall', f: 'floor', r: 'ramp', c: 'cone'};
  for (const s of document.querySelectorAll('.slot')) s.querySelector('b').textContent = lab(map[s.dataset.s]);
  $('editKey').textContent = lab('edit'); $('editKey2').textContent = lab('edit'); $('fireKey').textContent = lab('fire'); $('zoomKey').textContent = lab('zoom');
  const both = (a) => [binds[a][0], binds[a][1]].filter(Boolean).map(keyName).join(' / ') || '—';
  $('keysLegend').innerHTML = ACTIONS.map(([a, label]) => `<div><b>${esc(both(a))}</b> ${esc(label)}</div>`).join('');
}
function setSens(v) { v = Math.max(0.05, Math.min(20, +v || 1.6)); S.sens = Math.round(v * 100) / 100; store.set('sens', S.sens); $('sensInput').value = Math.min(4, S.sens); $('sensNum').value = S.sens; }
$('sensInput').oninput = () => setSens($('sensInput').value);
$('sensNum').onchange = () => setSens($('sensNum').value);
$('zoomInput').oninput = () => { S.zoomSens = $('zoomInput').value / 100; $('zoomVal').textContent = $('zoomInput').value + '%'; store.set('zoomSens', S.zoomSens); };
$('invertInput').onchange = () => { S.invertY = $('invertInput').checked; store.set('invertY', S.invertY ? '1' : '0'); };
$('fovInput').oninput = () => { S.fov = +$('fovInput').value; $('fovVal').textContent = S.fov + '°'; store.set('fov', S.fov); };
$('volInput').oninput = () => { S.volume = $('volInput').value / 100; $('volVal').textContent = $('volInput').value + '%'; store.set('volume', S.volume); Audio.setVolume(S.volume); };
$('editRelInput').onchange = () => { S.editRelease = $('editRelInput').checked; store.set('editRelease', S.editRelease ? '1' : '0'); };
$('qualInput').onchange = () => { S.quality = $('qualInput').value; store.set('quality', S.quality); applyQuality(S.quality === 'auto' ? 'high' : S.quality); perf.n = 0; perf.t = 0; };
$('botInput').onchange = () => { S.botFights = $('botInput').checked; store.set('botFights', S.botFights ? '1' : '0'); };
$('resetBinds').onclick = () => { binds = JSON.parse(JSON.stringify(DEFAULT_BINDS)); saveBinds(); renderBinds(); $('bindMsg').textContent = 'Controls reset to defaults.'; };
$('settingsBack').onclick = () => closeSettings();
$('menuSettings').onclick = () => openSettings('menu');
$('pauseSettings').onclick = () => openSettings('pause');
function openSettings(from) {
  G.settingsFrom = from; $(from).classList.add('hidden'); $('settings').classList.remove('hidden');
  $('sensNum').value = S.sens; $('sensInput').value = Math.min(4, S.sens); $('zoomInput').value = Math.round(S.zoomSens * 100); $('zoomVal').textContent = Math.round(S.zoomSens * 100) + '%';
  $('invertInput').checked = S.invertY; $('fovInput').value = S.fov; $('fovVal').textContent = S.fov + '°';
  $('volInput').value = Math.round(S.volume * 100); $('volVal').textContent = Math.round(S.volume * 100) + '%';
  $('qualInput').value = S.quality; $('editRelInput').checked = S.editRelease; $('botInput').checked = S.botFights; $('bindMsg').textContent = ''; renderBinds();
}
function closeSettings() { if (capture) finishCapture(null); $('settings').classList.add('hidden'); $(G.settingsFrom || 'menu').classList.remove('hidden'); }

// ================================================================ physics
const R = 0.35, H = 1.8, STEP = 0.45, GRAV = 27, JUMP = 8.6, WALK = 5.4, SPRINT = 7.6;
function colliders() {
  const out = PROPS.slice();
  for (const p of G.builds.values()) if (p.k === 'w' || p.k === 'f') for (const b of pieceBoxes(p)) out.push(b);
  return out;
}
function stepPhysics(dt) {
  const fwd = [Math.sin(G.yaw), Math.cos(G.yaw)], right = [-Math.cos(G.yaw), Math.sin(G.yaw)];
  let mx = 0, mz = 0;
  if (!G.frozen && G.alive) {
    if (held('forward')) { mx += fwd[0]; mz += fwd[1]; }
    if (held('back')) { mx -= fwd[0]; mz -= fwd[1]; }
    if (held('right')) { mx += right[0]; mz += right[1]; }
    if (held('left')) { mx -= right[0]; mz -= right[1]; }
  }
  const len = Math.hypot(mx, mz);
  G.sprinting = held('sprint') && !G.zoom && len > 0 && held('forward');
  const speed = (G.sprinting ? SPRINT : WALK) * (G.zoom ? 0.72 : 1);
  const tx = len ? mx / len * speed : 0, tz = len ? mz / len * speed : 0;
  const acc = G.onGround ? (len ? 16 : 22) : 5;
  G.vel[0] += (tx - G.vel[0]) * Math.min(1, acc * dt);
  G.vel[2] += (tz - G.vel[2]) * Math.min(1, acc * dt);
  if (held('jump') && G.onGround && !G.frozen && G.alive) { G.vel[1] = JUMP; G.onGround = false; playAt('jump', G.pos, 0.35); }
  G.vel[1] = Math.max(-40, G.vel[1] - GRAV * dt);
  const boxes = colliders();
  const steps = Math.max(1, Math.ceil(Math.max(Math.abs(G.vel[0]), Math.abs(G.vel[1]), Math.abs(G.vel[2])) * dt / 0.12));
  const h = dt / steps;
  G.onGround = false; G.support = null;
  for (let s = 0; s < steps; s++) {
    const prevY = G.pos[1];
    G.pos[0] += G.vel[0] * h; G.pos[1] += G.vel[1] * h; G.pos[2] += G.vel[2] * h;
    if (G.pos[1] <= 0) { G.pos[1] = 0; if (G.vel[1] < 0) G.vel[1] = 0; G.onGround = true; }
    for (const b of boxes) resolve(b);
    for (const p of G.builds.values()) {
      if (p.k !== 'r' && p.k !== 'c') continue;
      const lx = G.pos[0] - p.i * CELL, lz = G.pos[2] - p.j * CELL;
      if (lx < 0 || lx > CELL || lz < 0 || lz > CELL) continue;
      const sy = p.l * CELL + surfaceHeight(p, lx, lz);
      if ((G.pos[1] <= sy + 0.08 && G.pos[1] >= sy - 0.9 && G.vel[1] <= 0.5) || (prevY >= sy - 0.08 && G.pos[1] < sy)) {
        G.pos[1] = sy; if (G.vel[1] < 0) G.vel[1] = 0; G.onGround = true; if (p.k === 'r') G.support = p;
      } else if (G.pos[1] < sy - 0.9 && G.pos[1] + H > sy - C.SHELL - 0.05 && G.pos[1] + H > p.l * CELL) blockUnder(p, lx, lz);
    }
    const lim = ARENA - 0.4;
    G.pos[0] = Math.max(-lim, Math.min(lim, G.pos[0])); G.pos[2] = Math.max(-lim, Math.min(lim, G.pos[2]));
  }
}
// Ramps and cones are solid: walking into one from the side or underneath (where there's no headroom)
// pushes you out the shortest way, instead of letting you clip through the slope.
function blockUnder(p, lx, lz) {
  const need = G.pos[1] + H + C.SHELL - p.l * CELL;            // surface height needed above the head
  const opts = [[lx + R, 0, -1], [CELL - lx + R, 0, 1], [lz + R, 2, -1], [CELL - lz + R, 2, 1]];
  if (p.k === 'r' && need < CELL) {
    const tNeed = need / CELL, u = p.o === 0 ? lz : p.o === 1 ? lx : p.o === 2 ? CELL - lz : CELL - lx;
    const d = tNeed * CELL - u;                                  // move uphill until there's headroom
    if (d > 0) opts.push([d, p.o === 0 || p.o === 2 ? 2 : 0, p.o === 0 || p.o === 1 ? 1 : -1]);
  }
  opts.sort((a, c) => a[0] - c[0]);
  const [d, axis, sign] = opts[0];
  G.pos[axis] += d * sign; G.vel[axis] = 0;
}
function resolve(b) {
  const x0 = G.pos[0] - R, x1 = G.pos[0] + R, y0 = G.pos[1], y1 = G.pos[1] + H, z0 = G.pos[2] - R, z1 = G.pos[2] + R;
  if (x1 <= b[0] || x0 >= b[3] || y1 <= b[1] || y0 >= b[4] || z1 <= b[2] || z0 >= b[5]) return;
  const up = b[4] - y0;
  if (up <= STEP && G.vel[1] <= 2) { G.pos[1] = b[4]; if (G.vel[1] < 0) G.vel[1] = 0; G.onGround = true; return; }
  const opts = [[b[3] - x0, 0, 1], [x1 - b[0], 0, -1], [b[5] - z0, 2, 1], [z1 - b[2], 2, -1]];
  if (G.vel[1] > 0) opts.push([y1 - b[1], 1, -1]);
  opts.sort((a, c) => a[0] - c[0]);
  const [d, axis, sign] = opts[0];
  G.pos[axis] += d * sign;
  if (axis === 1) G.vel[1] = Math.min(G.vel[1], 0); else G.vel[axis] = 0;
}

// ================================================================ camera + aiming
function camVectors() {
  const cp = Math.cos(G.pitch);
  return {f: [Math.sin(G.yaw) * cp, Math.sin(G.pitch), Math.cos(G.yaw) * cp], r: [-Math.cos(G.yaw), 0, Math.sin(G.yaw)]};
}
function worldRay(o, d, max, opts) {
  let best = max, kind = 'none', ref = null;
  if (d[1] < -1e-6) { const t = -o[1] / d[1]; if (t < best) { best = t; kind = 'ground'; } }
  for (const b of PROPS) { const t = rayBox(o, d, b, best); if (t !== null && t < best) { best = t; kind = 'prop'; } }
  for (const p of G.builds.values()) { const t = rayPiece(o, d, p, best); if (t !== null && t < best) { best = t; kind = 'build'; ref = p; } }
  if (opts && opts.target) { const r = rayPlayer(o, d, opts.target, best); if (r && r[0] < best) { best = r[0]; kind = 'player'; ref = r[1]; } }
  return {t: best, kind, ref};
}
const camPos = new THREE.Vector3(), pivotS = [G.pos[0], 1.6, G.pos[2]];
let camDist = 3.7;
function updateCamera(dt) {
  const {f, r} = camVectors();
  const target = [G.pos[0], G.pos[1] + 1.6, G.pos[2]];
  const k = 1 - Math.exp(-dt * 22);
  for (let a = 0; a < 3; a++) pivotS[a] += (target[a] - pivotS[a]) * k;
  if (Math.hypot(target[0] - pivotS[0], target[1] - pivotS[1], target[2] - pivotS[2]) > 3) pivotS.splice(0, 3, ...target);
  const wantDist = G.zoom ? 2.0 : 3.7, side = G.zoom ? 0.7 : 1.0;
  camDist += (wantDist - camDist) * Math.min(1, dt * 14);
  const sh = [pivotS[0] + r[0] * side, pivotS[1] + 0.3, pivotS[2] + r[2] * side];
  let want = [sh[0] - f[0] * camDist, sh[1] - f[1] * camDist, sh[2] - f[2] * camDist];
  // keep the camera out of builds: probe from the head to the shoulder point, then on to the camera point
  const probe = (from, to) => {
    const dv = [to[0] - from[0], to[1] - from[1], to[2] - from[2]], dl = Math.hypot(...dv) || 1e-6, dn = dv.map((a) => a / dl);
    const hit = worldRay(from, dn, dl + 0.25);
    if (hit.kind !== 'none' && hit.kind !== 'ground') { const t = Math.max(0.05, hit.t - 0.28); return from.map((a, n) => a + dn[n] * Math.min(dl, t)); }
    return to;
  };
  const shoulder = probe(pivotS, sh);
  want = probe(shoulder, want);
  if (want[1] < 0.25) want[1] = 0.25;
  camPos.set(want[0], want[1], want[2]); camera.position.copy(camPos);
  camera.lookAt(want[0] + f[0] * 60, want[1] + f[1] * 60, want[2] + f[2] * 60);
  const fov = G.zoom ? S.fov * 0.72 : S.fov;
  if (Math.abs(camera.fov - fov) > 0.05) { camera.fov += (fov - camera.fov) * Math.min(1, dt * 16 || 1); camera.updateProjectionMatrix(); }
  me.root.visible = G.alive && Math.hypot(camPos.x - G.pos[0], camPos.z - G.pos[2]) > 0.45;
}
function currentTargetPos() { return G.mode === 'practice' ? (bot && bot.alive ? bot.pos : null) : (oppState && oppState.alive ? oppState.pos : null); }
function aimPoint() {
  const {f} = camVectors();
  const o = [camPos.x, camPos.y, camPos.z];
  const hit = worldRay(o, f, 250, {target: currentTargetPos()});
  return [o[0] + f[0] * hit.t, o[1] + f[1] * hit.t, o[2] + f[2] * hit.t];
}

// ================================================================ building
const ghostFill = new THREE.MeshBasicMaterial({color: 0x46b8ff, transparent: true, opacity: 0.3, depthWrite: false, side: THREE.DoubleSide});
const ghostEdge = new THREE.LineBasicMaterial({color: 0xbff0ff, transparent: true, opacity: 0.95});
const badFill = new THREE.MeshBasicMaterial({color: 0xff4d5e, transparent: true, opacity: 0.25, depthWrite: false, side: THREE.DoubleSide});
const badEdge = new THREE.LineBasicMaterial({color: 0xffb0b8});
let ghost = null, ghostSig = '', gridLines = null, gridSig = '', lastGhost = null;
function wallAt(i, j, dir) { return dir === 0 ? {i, j: j + 1, o: 0} : dir === 2 ? {i, j, o: 0} : dir === 1 ? {i: i + 1, j, o: 1} : {i, j, o: 1}; }
// Where the crosshair points, limited to build reach: walk the camera ray until it hits something or
// leaves the 3x3 cells around the player. Pieces then snap to the grid cell / level of that point.
function aimBuildPoint() {
  const {f} = camVectors(), o = [camPos.x, camPos.y, camPos.z];
  const hit = worldRay(o, f, 9);
  const reach = CELL * 1.45;
  let pt = null;
  for (let s = 0.4; s <= hit.t; s += 0.2) {
    const x = o[0] + f[0] * s, y = o[1] + f[1] * s, z = o[2] + f[2] * s;
    if (Math.hypot(x - G.pos[0], z - G.pos[2]) > reach) break;
    pt = [x, y, z];
  }
  if (!pt) pt = [G.pos[0] + Math.sin(G.yaw) * 2, G.pos[1] + 1, G.pos[2] + Math.cos(G.yaw) * 2];
  return pt;
}
function buildTarget(k) {
  const ci = Math.floor(G.pos[0] / CELL), cj = Math.floor(G.pos[2] / CELL);
  const Lp = Math.max(0, Math.min(MAX_LEVEL, Math.floor((G.pos[1] + 0.6) / CELL)));
  const fx = Math.sin(G.yaw), fz = Math.cos(G.yaw);
  const dir = ((Math.round(Math.atan2(fx, fz) / (Math.PI / 2)) % 4) + 4) % 4;
  const step = [[0, 1], [1, 0], [0, -1], [-1, 0]][dir];
  const pt = aimBuildPoint();
  const clampC = (v, c) => Math.max(c - 1, Math.min(c + 1, v));
  const ai = clampC(Math.floor(pt[0] / CELL), ci), aj = clampC(Math.floor(pt[2] / CELL), cj);
  const sup = G.support, rush = sup && sup.k === 'r' && sup.o === dir;
  let p;
  if (k === 'w') {
    // walls go on the edge of your own cell that you face; aiming high puts them one level up
    if (rush) { p = wallAt(sup.i, sup.j, dir); p.l = Math.min(MAX_LEVEL, sup.l + 1); }
    else { p = wallAt(ci, cj, dir); p.l = Math.min(MAX_LEVEL, G.pitch > 0.55 ? Lp + 1 : Lp); }
  } else if (k === 'f') {
    if (rush) p = {i: sup.i + step[0], j: sup.j + step[1], l: Math.min(MAX_LEVEL, sup.l + 1)};
    else if (G.pitch > 0.45) p = G.pitch > 0.9 ? {i: ci, j: cj, l: Math.min(MAX_LEVEL, Lp + 1)} : {i: ai, j: aj, l: Math.min(MAX_LEVEL, Lp + 1)};  // looking up: floor above
    else p = {i: ai, j: aj, l: Lp};                                                   // ahead or under you
    p.o = 0;
  } else if (k === 'r') {
    if (rush) p = {i: sup.i + step[0], j: sup.j + step[1], l: Math.min(MAX_LEVEL, sup.l + 1), o: dir};
    else {
      // in front of you by default; looking down at your own cell puts it right where you stand
      const here = G.pitch < -0.75 || (ai === ci && aj === cj);
      p = here ? {i: ci, j: cj, l: Lp, o: dir} : {i: ai, j: aj, l: Lp, o: dir};
    }
  } else {
    p = rush ? {i: sup.i + step[0], j: sup.j + step[1], l: Math.min(MAX_LEVEL, sup.l + 1)}
      : G.pitch > 0.45 ? {i: ai, j: aj, l: Math.min(MAX_LEVEL, Lp + 1)} : {i: ai, j: aj, l: Lp};
    p.o = 0;
  }
  p.k = k; p.v = 0;
  const inside = k === 'w' ? (p.o === 0 ? p.i >= -GRID && p.i < GRID && p.j >= -GRID && p.j <= GRID : p.j >= -GRID && p.j < GRID && p.i >= -GRID && p.i <= GRID)
    : p.i >= -GRID && p.i < GRID && p.j >= -GRID && p.j < GRID;
  p.key = pieceKey(k, p.i, p.l, p.j, k === 'w' ? p.o : 0);
  p.ok = inside && !G.builds.has(p.key) && G.alive && !G.frozen;
  return p;
}
function updateGhost() {
  if (!G.buildKind || !G.alive || G.edit) {
    if (ghost) { scene.remove(ghost); ghost = null; ghostSig = ''; }
    if (gridLines) gridLines.visible = false;
    lastGhost = null;
    return null;
  }
  const t = buildTarget(G.buildKind), sig = t.key + t.ok + t.o;
  if (sig !== ghostSig) {
    if (ghost) scene.remove(ghost);
    ghost = A.pieceMesh(t, t.ok ? ghostFill : badFill, t.ok ? ghostEdge : badEdge);
    ghost.traverse((o) => { o.castShadow = false; o.receiveShadow = false; o.renderOrder = 5; });
    scene.add(ghost); ghostSig = sig;
  }
  // faint build grid around the player at the target level
  const gs = Math.floor(G.pos[0] / CELL) + ':' + Math.floor(G.pos[2] / CELL) + ':' + t.l;
  if (gs !== gridSig) {
    if (gridLines) { scene.remove(gridLines); gridLines.geometry.dispose(); }
    const pts = [], ci = Math.floor(G.pos[0] / CELL), cj = Math.floor(G.pos[2] / CELL), y = t.l * CELL + 0.03;
    for (let n = -3; n <= 4; n++) {
      pts.push((ci - 3) * CELL, y, (cj + n) * CELL, (ci + 4) * CELL, y, (cj + n) * CELL);
      pts.push((ci + n) * CELL, y, (cj - 3) * CELL, (ci + n) * CELL, y, (cj + 4) * CELL);
    }
    const g = new THREE.BufferGeometry(); g.setAttribute('position', new THREE.Float32BufferAttribute(pts, 3));
    gridLines = new THREE.LineSegments(g, gridMat); scene.add(gridLines); gridSig = gs;
  }
  gridLines.visible = true;
  lastGhost = t;
  return t;
}
const gridMat = new THREE.LineBasicMaterial({color: 0x9fe4ff, transparent: true, opacity: 0.32, depthWrite: false});
let lastPlace = 0;
function placeBuild(t) {
  if (!t || !t.ok) return false;
  const now = performance.now() / 1000;
  if (now - lastPlace < 0.075) return false;
  lastPlace = now;
  const piece = {key: t.key, k: t.k, i: t.i, l: t.l, j: t.j, o: t.o, v: 0, hp: Math.round(BUILD_HP[t.k] * BUILD_START), owner: G.mySlot,
    pending: G.mode === 'online', growEnd: now + BUILD_TIME};
  G.builds.set(t.key, piece); redraw(piece, true); ghostSig = '';
  me.swing = 1; Audio.play('build', 0.7);
  if (G.mode === 'online') net.send({t: 'b', k: t.k, i: t.i, l: t.l, j: t.j, o: t.o, key: t.key});
  return true;
}

// ================================================================ edit mode
const tileMats = {
  idle: new THREE.MeshBasicMaterial({color: 0x56c2ff, transparent: true, opacity: 0.3, depthWrite: false, side: THREE.DoubleSide}),
  hover: new THREE.MeshBasicMaterial({color: 0xa8e6ff, transparent: true, opacity: 0.6, depthWrite: false, side: THREE.DoubleSide}),
  sel: new THREE.MeshBasicMaterial({color: 0xffa62b, transparent: true, opacity: 0.62, depthWrite: false, side: THREE.DoubleSide}),
  selHover: new THREE.MeshBasicMaterial({color: 0xffd27a, transparent: true, opacity: 0.78, depthWrite: false, side: THREE.DoubleSide}),
};
const tileEdge = new THREE.LineBasicMaterial({color: 0xffffff, transparent: true, opacity: 0.85});
function enterEdit() {
  if (!G.alive || G.frozen) return;
  const {f} = camVectors();
  const o = [camPos.x, camPos.y, camPos.z], hit = worldRay(o, f, 14);
  // ramps and cones are thin sloped shells; also accept aiming anywhere inside their cell
  let p = hit.kind === 'build' ? hit.ref : null, best = hit.t;
  for (const q of G.builds.values()) {
    if (q.k !== 'r' && q.k !== 'c') continue;
    const t = rayBox(o, f, [q.i * CELL, q.l * CELL - 0.3, q.j * CELL, q.i * CELL + CELL, q.l * CELL + CELL, q.j * CELL + CELL], 14);
    if (t !== null && t < best) { best = t; p = q; }
  }
  if (!p) { flashMsg('Aim at one of your builds to edit it'); return; }
  if (p.owner !== G.mySlot) { flashMsg('You can only edit your own builds'); return; }
  const c = pieceCenter(p);
  if (Math.hypot(G.pos[0] - c[0], G.pos[1] + 1 - c[1], G.pos[2] - c[2]) > 10) { flashMsg('Get closer to edit'); return; }
  const sel = new Set();
  if (p.k === 'w') { for (let n = 0; n < 9; n++) if (p.v >> n & 1) sel.add(n); }
  else if (p.k === 'f') { for (let n = 0; n < 4; n++) if (p.v >> n & 1) sel.add(n); }
  G.edit = {key: p.key, kind: p.k, sel, hover: -1, painting: null, group: null, sig: ''};
  G.buildKind = null; updateSlots(); Audio.play('edit', 0.6);
  $('editHint').classList.remove('hidden');
}
function exitEdit() {
  if (!G.edit) return;
  if (G.edit.group) scene.remove(G.edit.group);
  G.edit = null; $('editHint').classList.add('hidden'); updateSlots();
}
function editTiles(p) {
  const out = [];
  if (p.k === 'w') {
    const side = (p.o === 0 ? Math.sign(camPos.z - p.j * CELL) : Math.sign(camPos.x - p.i * CELL)) || 1, t = CELL / 3;
    for (let r = 0; r < 3; r++) for (let c = 0; c < 3; c++) {
      const u = (c + 0.5) * t, v = (r + 0.5) * t;
      out.push({idx: r * 3 + c, size: t * 0.92, center: p.o === 0 ? [p.i * CELL + u, p.l * CELL + v, p.j * CELL + side * 0.14] : [p.i * CELL + side * 0.14, p.l * CELL + v, p.j * CELL + u], rot: [0, p.o === 0 ? 0 : Math.PI / 2, 0]});
    }
  } else if (p.k === 'f') {
    const side = Math.sign(camPos.y - p.l * CELL) || 1;
    for (let b = 0; b < 2; b++) for (let a = 0; a < 2; a++) out.push({idx: b * 2 + a, size: 1.85, center: [p.i * CELL + (a + 0.5) * 2, p.l * CELL + side * 0.16, p.j * CELL + (b + 0.5) * 2], rot: [-Math.PI / 2, 0, 0]});
  } else {
    for (let b = 0; b < 2; b++) for (let a = 0; a < 2; a++) {
      const lx = (a + 0.5) * 2, lz = (b + 0.5) * 2;
      out.push({idx: b * 2 + a, size: 1.6, center: [p.i * CELL + lx, p.l * CELL + surfaceHeight(p, lx, lz) + 0.3, p.j * CELL + lz], rot: [-Math.PI / 2, 0, 0]});
    }
  }
  return out;
}
function hoverTile(p) {
  const {f} = camVectors(), o = [camPos.x, camPos.y, camPos.z];
  if (p.k === 'w' || p.k === 'f') {
    const axis = p.k === 'f' ? 1 : p.o === 0 ? 2 : 0, plane = p.k === 'f' ? p.l * CELL : p.o === 0 ? p.j * CELL : p.i * CELL;
    if (Math.abs(f[axis]) < 1e-6) return -1;
    const t = (plane - o[axis]) / f[axis]; if (t <= 0 || t > 16) return -1;
    const x = o[0] + f[0] * t, y = o[1] + f[1] * t, z = o[2] + f[2] * t;
    if (p.k === 'w') {
      const u = p.o === 0 ? x - p.i * CELL : z - p.j * CELL, v = y - p.l * CELL;
      if (u < 0 || u >= CELL || v < 0 || v >= CELL) return -1;
      return Math.floor(v / (CELL / 3)) * 3 + Math.floor(u / (CELL / 3));
    }
    const a = x - p.i * CELL, b = z - p.j * CELL;
    if (a < 0 || a >= CELL || b < 0 || b >= CELL) return -1;
    return Math.floor(b / 2) * 2 + Math.floor(a / 2);
  }
  // ramps/cones: aim at the sloped surface (or its bounding box if the surface is missed)
  let t = rayPiece(o, f, p, 16);
  if (t === null) t = rayBox(o, f, [p.i * CELL, p.l * CELL - 0.3, p.j * CELL, p.i * CELL + CELL, p.l * CELL + CELL, p.j * CELL + CELL], 16);
  if (t === null) return -1;
  const a = o[0] + f[0] * t - p.i * CELL, b = o[2] + f[2] * t - p.j * CELL;
  return Math.max(0, Math.min(1, Math.floor(b / 2))) * 2 + Math.max(0, Math.min(1, Math.floor(a / 2)));
}
function updateEdit() {
  const E = G.edit; if (!E) return;
  const p = G.builds.get(E.key), c = p && pieceCenter(p);
  if (!p || !G.alive || Math.hypot(G.pos[0] - c[0], G.pos[2] - c[2]) > 11) { exitEdit(); return; }
  E.hover = hoverTile(p);
  if (E.painting !== null && E.hover >= 0) {
    if (E.painting === 'start') E.painting = !E.sel.has(E.hover);
    const had = E.sel.has(E.hover);
    if (E.painting && !had) { E.sel.add(E.hover); Audio.play('edit', 0.35); } else if (!E.painting && had) { E.sel.delete(E.hover); Audio.play('edit', 0.35); }
  }
  const sig = [...E.sel].sort().join(',') + '|' + E.hover + '|' + Math.sign(camPos.x - c[0]) + Math.sign(camPos.z - c[2]) + (camPos.y > p.l * CELL) + p.o;
  if (sig === E.sig) return;
  E.sig = sig;
  if (E.group) { scene.remove(E.group); E.group.traverse((o) => { if (o.geometry) o.geometry.dispose(); }); }
  const g = new THREE.Group();
  for (const t of editTiles(p)) {
    const sel = E.sel.has(t.idx), hov = t.idx === E.hover;
    const geo = new THREE.PlaneGeometry(t.size, t.size);
    const m = new THREE.Mesh(geo, sel ? (hov ? tileMats.selHover : tileMats.sel) : (hov ? tileMats.hover : tileMats.idle));
    m.position.set(...t.center); m.rotation.set(...t.rot); m.renderOrder = 6; g.add(m);
    const e = new THREE.LineSegments(new THREE.EdgesGeometry(geo), tileEdge); e.position.copy(m.position); e.rotation.copy(m.rotation); e.renderOrder = 7; g.add(e);
  }
  E.group = g; scene.add(g);
}
// tile selection -> piece value. Walls/floors: bitmask of removed tiles. Ramp: direction. Cone: shape.
function editResult(p, sel) {
  if (p.k === 'w') { let m = 0; for (const n of sel) m |= 1 << n; return m === 511 ? null : m; }
  if (p.k === 'f') { let m = 0; for (const n of sel) m |= 1 << n; return m === 15 ? null : m; }
  const s = [...sel].sort().join(',');
  if (p.k === 'r') { const map = {'2,3': 0, '1,3': 1, '0,1': 2, '0,2': 3}; return s in map ? map[s] : p.o; }
  const cm = {'0,2': 1, '1,3': 1, '0,1': 2, '2,3': 2}; return s in cm ? cm[s] : 0;
}
function applyEdit(p, v) {
  const cur = p.k === 'r' ? p.o : p.v;
  if (v === cur) return;
  if (p.k === 'r') p.o = v; else p.v = v;
  redraw(p, false);
  if (G.mode === 'online') net.send({t: 'e', k: p.key, v});
}
function confirmEdit() {
  const E = G.edit; if (!E) return;
  const p = G.builds.get(E.key); if (!p) { exitEdit(); return; }
  const v = editResult(p, E.sel);
  if (v === null) { flashMsg("You can't remove every tile"); return; }
  applyEdit(p, v); Audio.play('editConfirm', 0.6); exitEdit();
}
function resetEdit() {
  const E = G.edit; if (!E) return;
  const p = G.builds.get(E.key); if (p && p.k !== 'r') { applyEdit(p, 0); Audio.play('editConfirm', 0.6); }
  exitEdit();
}

// ================================================================ weapons + effects
const tracers = [];
function addTracer(a, b, color) {
  const g = new THREE.BufferGeometry().setFromPoints([new THREE.Vector3(...a), new THREE.Vector3(...b)]);
  const l = new THREE.Line(g, new THREE.LineBasicMaterial({color, transparent: true, opacity: 0.85}));
  scene.add(l); tracers.push({l, until: performance.now() + 70});
}
function startReload(w) {
  const now = performance.now() / 1000;
  if (G.reloadUntil[w] || G.ammo[w] >= WEAPONS[w].mag || G.buildKind || G.edit || !G.alive) return;
  G.reloadUntil[w] = now + WEAPONS[w].reload;
  Audio.play('reload', 0.6);
  if (G.mode === 'online') net.send({t: 'rl', w});
}
// 0..1 progress of the reload in progress for weapon w (each weapon reloads independently)
function reloadFrac(w, t) { return Math.max(0, Math.min(1, 1 - (G.reloadUntil[w] - t) / WEAPONS[w].reload)); }
function muzzleWorld(rig, w) { const v = new THREE.Vector3(); (w ? rig.pump : rig.rifle).userData.muzzle.getWorldPosition(v); return [v.x, v.y, v.z]; }
function showFlash(pos, big) {
  myFlash.position.set(...pos); myFlash.visible = true; myFlash.scale.setScalar(big ? 1.1 : 0.7); myFlash.material.rotation = Math.random() * 6;
  flashLight.position.set(...pos); flashLight.intensity = big ? 6 : 3.5; flashUntil = performance.now() + 50;
}
function impact(kind, point) {
  if (kind === 'build') dust.emit(point, 6, 0xe2a35c, 3, 9, 0.5);
  else if (kind === 'ground' || kind === 'prop') dust.emit(point, 5, kind === 'ground' ? 0x9be08a : 0xffc46a, 2.4, 8, 0.45);
}
function tryFire() {
  const w = G.weapon, spec = WEAPONS[w], now = performance.now() / 1000;
  if (!G.alive || G.frozen || G.reloadUntil[w] || now - G.lastFire[w] < spec.interval) return false;
  if (G.ammo[w] <= 0) { startReload(w); return false; }
  G.lastFire[w] = now; G.ammo[w]--;
  const eye = [G.pos[0], G.pos[1] + EYE, G.pos[2]];
  const P = aimPoint();
  let d = [P[0] - eye[0], P[1] - eye[1], P[2] - eye[2]];
  let n = Math.hypot(...d);
  if (n < 0.5) { d = camVectors().f; n = 1; }
  d = d.map((a) => a / n);
  if (w === 0) {
    const s = G.spread;
    d = [d[0] + (Math.random() - 0.5) * s, d[1] + (Math.random() - 0.5) * s, d[2] + (Math.random() - 0.5) * s];
    n = Math.hypot(...d); d = d.map((a) => a / n);
    G.spread = Math.min(0.075, G.spread + 0.011);
  }
  me.fired = true;
  me.root.updateMatrixWorld(true);
  const muzzle = muzzleWorld(me, w);
  showFlash(muzzle, w === 1);
  Audio.play(w ? 'pump' : 'rifle', w ? 0.9 : 0.55);
  for (const pd of pelletDirs(d, spec.pellets)) {
    const hit = worldRay(eye, pd, spec.range, {target: currentTargetPos()});
    const end = [eye[0] + pd[0] * hit.t, eye[1] + pd[1] * hit.t, eye[2] + pd[2] * hit.t];
    addTracer(muzzle, end, w ? 0xffe08a : 0xfff7c2);
    if (hit.kind !== 'player') impact(hit.kind, end);
  }
  // recoil: kick the view up a little, it settles back on its own
  const kick = w ? 0.06 : 0.012 + Math.random() * 0.006;
  G.pitch = Math.min(1.45, G.pitch + kick); G.kick += kick * 0.75; G.yaw += (Math.random() - 0.5) * (w ? 0.02 : 0.008);
  if (G.mode === 'online') net.send({t: 'f', w, o: eye.map((a) => +a.toFixed(3)), d: d.map((a) => +a.toFixed(4))});
  else practiceShot(eye, d, w);
  if (G.ammo[w] <= 0) startReload(w);
  return true;
}

// floating damage numbers projected from the world each frame
const nums = [];
function damageNumber(pos, text, cls) {
  const el = document.createElement('div'); el.className = 'dnum ' + (cls || ''); el.textContent = text; $('nums').appendChild(el);
  nums.push({el, pos: [pos[0] + (Math.random() - 0.5) * 0.5, pos[1], pos[2] + (Math.random() - 0.5) * 0.5], t: 0});
}
function updateNums(dt) {
  const v = new THREE.Vector3(), w = window.innerWidth, h = window.innerHeight;
  for (let k = nums.length - 1; k >= 0; k--) {
    const n = nums[k]; n.t += dt;
    if (n.t > 0.9) { n.el.remove(); nums.splice(k, 1); continue; }
    v.set(n.pos[0], n.pos[1] + n.t * 0.9, n.pos[2]).project(camera);
    if (v.z > 1) { n.el.style.display = 'none'; continue; }
    n.el.style.display = ''; n.el.style.transform = `translate(${(v.x * 0.5 + 0.5) * w}px,${(-v.y * 0.5 + 0.5) * h}px) translate(-50%,-50%) scale(${1.15 - n.t * 0.3})`;
    n.el.style.opacity = String(Math.min(1, (0.9 - n.t) * 4));
  }
}
function pulse(el, cls) { el.classList.remove(cls); void el.offsetWidth; el.classList.add(cls); }
function hitConfirm(dmg, head, at, shieldHit) {
  const h = $('hitmark'); h.classList.toggle('head', !!head); pulse(h, 'on');
  Audio.play(head ? 'head' : shieldHit ? 'shield' : 'hit', 0.7);
  if (at) damageNumber([at[0], at[1] + 1.5, at[2]], dmg, head ? 'head' : shieldHit ? 'shield' : '');
}
function hurt() { pulse($('hurt'), 'on'); Audio.play('hurt', 0.5); }

// ================================================================ practice (fully local)
function makeBot() {
  const rig = A.makeCharacter(A.PALETTES[2], 'Training Bot'); scene.add(rig.root);
  bot = {pos: [0, 0, 16], vy: 0, hp: 100, shield: 100, alive: true, rig, t: 0, respawnAt: 0, kills: 0,
    strafe: 1, strafeT: 0, fireAt: 0, buildAt: 0, jumpAt: 2, vel: [0, 0], fired: false};
}
function practiceShot(o, d, w) {
  const spec = WEAPONS[w];
  let dmgTotal = 0, head = false;
  const hitsB = new Map();
  for (const pd of pelletDirs(d, spec.pellets)) {
    const hit = worldRay(o, pd, spec.range, {target: currentTargetPos()});
    if (hit.kind === 'player') {
      let dmg = spec.dmg * (hit.ref ? spec.head : 1);
      if (w === 1 && hit.t > 12) dmg *= Math.max(0.35, 1 - (hit.t - 12) / 30);
      dmgTotal += dmg; head = head || hit.ref;
      sparks.emit([o[0] + pd[0] * hit.t, o[1] + pd[1] * hit.t, o[2] + pd[2] * hit.t], 6, hit.ref ? 0xffe14d : 0xffffff, 3.5, 4, 0.3);
    } else if (hit.kind === 'build') hitsB.set(hit.ref.key, (hitsB.get(hit.ref.key) || 0) + spec.struct);
  }
  for (const [k, dmg] of hitsB) { const p = G.builds.get(k); if (!p) continue; const hp = p.hp - dmg; if (hp <= 0) removePiece(k, true); else { damagePiece(p, hp); playAt('wood', pieceCenter(p), 0.4); } }
  if (dmgTotal > 0 && bot && bot.alive) {
    const dmg = Math.round(dmgTotal), shieldHit = bot.shield > 0;
    const a = Math.min(bot.shield, dmg); bot.shield -= a; bot.hp -= dmg - a;
    hitConfirm(dmg, head, bot.pos, shieldHit);
    if (bot.hp <= 0) {
      bot.alive = false; bot.kills++; bot.respawnAt = performance.now() + 2500; bot.rig.root.visible = false;
      sparks.emit([bot.pos[0], bot.pos[1] + 1, bot.pos[2]], 40, 0x9be7ff, 6, 3, 0.8); Audio.play('elim', 0.6);
      bigBanner('ELIMINATED', 'Training Bot · ' + bot.kills + (bot.kills === 1 ? ' elimination' : ' eliminations'), 1400, 'win');
      $('scoreNums').textContent = bot.kills + ' – ' + (G.deaths || 0);
    }
  }
}
function botBlocked(x, y, z) {
  return colliders().some((b) => x + 0.35 > b[0] && x - 0.35 < b[3] && z + 0.35 > b[2] && z - 0.35 < b[5] && y + 1.8 > b[1] && y + 0.4 < b[4]);
}
function updateBot(dt) {
  if (!bot) return;
  const now = performance.now();
  if (!bot.alive) {
    if (now > bot.respawnAt) { bot.alive = true; bot.hp = 100; bot.shield = 100; bot.rig.root.visible = true; bot.pos = [(Math.random() - 0.5) * 24, 0, 16 * (G.pos[2] > 0 ? -1 : 1)]; bot.vy = 0; }
    return;
  }
  bot.t += dt;
  const to = [G.pos[0] - bot.pos[0], G.pos[2] - bot.pos[2]], dist = Math.hypot(...to) || 1, dir = [to[0] / dist, to[1] / dist];
  bot.strafeT -= dt; if (bot.strafeT <= 0) { bot.strafe = Math.random() < 0.5 ? -1 : 1; bot.strafeT = 0.6 + Math.random() * 1.4; }
  const keep = dist > 16 ? 1 : dist < 9 ? -1 : 0;
  const vx = dir[0] * keep * 4 - dir[1] * bot.strafe * 4.2, vz = dir[1] * keep * 4 + dir[0] * bot.strafe * 4.2;
  bot.vel[0] += (vx - bot.vel[0]) * Math.min(1, dt * 8); bot.vel[1] += (vz - bot.vel[1]) * Math.min(1, dt * 8);
  const nx = bot.pos[0] + bot.vel[0] * dt, nz = bot.pos[2] + bot.vel[1] * dt;
  if (!botBlocked(nx, bot.pos[1], nz)) { bot.pos[0] = Math.max(-46, Math.min(46, nx)); bot.pos[2] = Math.max(-46, Math.min(46, nz)); } else { bot.strafe *= -1; bot.vel = [0, 0]; }
  bot.vy -= GRAV * dt; bot.pos[1] = Math.max(0, bot.pos[1] + bot.vy * dt); if (bot.pos[1] === 0) bot.vy = Math.max(0, bot.vy);
  if (bot.t > bot.jumpAt && bot.pos[1] === 0) { bot.vy = JUMP; bot.jumpAt = bot.t + 1.5 + Math.random() * 3; }
  bot.rig.root.position.set(...bot.pos); bot.rig.root.rotation.y = Math.atan2(to[0], to[1]);
  const aimPitch = Math.atan2(G.pos[1] + 1 - bot.pos[1] - EYE, dist);
  A.animate(bot.rig, {speed: Math.hypot(...bot.vel), air: bot.pos[1] > 0.01, vy: bot.vy, mode: 'rifle', zoom: false, reload: -1, pitch: aimPitch, fired: bot.fired}, dt);
  bot.fired = false;
  bot.rig.tag.userData.set('Training Bot', (bot.hp + bot.shield) / 200);
  if (!S.botFights || G.frozen || !G.alive || G.mode !== 'practice') return;
  const eye = [bot.pos[0], bot.pos[1] + EYE, bot.pos[2]], aim = [G.pos[0] - eye[0], G.pos[1] + 1.1 - eye[1], G.pos[2] - eye[2]], an = Math.hypot(...aim), ad = aim.map((a) => a / an);
  const los = worldRay(eye, ad, 120, {target: G.pos});
  if (now > bot.fireAt && dist < 45 && (los.kind === 'player' || los.kind === 'build')) {
    bot.fired = true; bot.rig.root.updateMatrixWorld(true);
    const mz = muzzleWorld(bot.rig, 0);
    playAt('rifle', bot.pos, 0.45);
    if (los.kind === 'player') {
      bot.fireAt = now + 380 + Math.random() * 260;
      const hitMe = Math.random() < Math.max(0.12, 0.4 - dist / 120);
      const end = hitMe ? [G.pos[0], G.pos[1] + 1.2, G.pos[2]] : [eye[0] + ad[0] * los.t + (Math.random() - 0.5) * 2, eye[1] + ad[1] * los.t + Math.random(), eye[2] + ad[2] * los.t + (Math.random() - 0.5) * 2];
      addTracer(mz, end, 0xffb27a);
      if (hitMe) takeDamage(8, 'Training Bot', bot.pos);
    } else {
      bot.fireAt = now + 420;
      const p = los.ref, end = [eye[0] + ad[0] * los.t, eye[1] + ad[1] * los.t, eye[2] + ad[2] * los.t];
      addTracer(mz, end, 0xffb27a); impact('build', end);
      const hp = p.hp - 30; if (hp <= 0) removePiece(p.key, true); else damagePiece(p, hp);
    }
  }
  if (bot.hp + bot.shield < 150 && los.kind === 'player' && now > bot.buildAt) {
    bot.buildAt = now + 3500;
    const dd = ((Math.round(Math.atan2(to[0], to[1]) / (Math.PI / 2)) % 4) + 4) % 4;
    const w = wallAt(Math.floor(bot.pos[0] / CELL), Math.floor(bot.pos[2] / CELL), dd);
    const key = pieceKey('w', w.i, 0, w.j, w.o);
    if (!G.builds.has(key) && Math.abs(w.i) <= GRID && Math.abs(w.j) <= GRID) { const p = {key, k: 'w', i: w.i, l: 0, j: w.j, o: w.o, v: 0, hp: Math.round(BUILD_HP.w * BUILD_START), owner: BOT, growEnd: now / 1000 + BUILD_TIME}; G.builds.set(key, p); redraw(p, true); playAt('build', bot.pos, 0.6); }
  }
}
function takeDamage(dmg, by, from) {
  const a = Math.min(G.shield, dmg); G.shield -= a; G.hp = Math.max(0, G.hp - (dmg - a)); hurt();
  if (from) hitDirection(from);
  if (G.hp <= 0 && G.alive) {
    G.alive = false; G.deaths = (G.deaths || 0) + 1; exitEdit(); Audio.play('lose', 0.6);
    bigBanner('ELIMINATED', 'by ' + by + ' — respawning…', 2200, 'lose');
    $('scoreNums').textContent = (bot ? bot.kills : 0) + ' – ' + G.deaths;
    setTimeout(() => { if (G.mode === 'practice') { G.alive = true; G.hp = 100; G.shield = 100; G.pos = [-14, 0, 2]; G.vel = [0, 0, 0]; G.ammo = [30, 5]; G.reloadUntil = [0, 0]; } }, 2400);
  }
}
function hitDirection(from) {
  const a = Math.atan2(from[0] - G.pos[0], from[2] - G.pos[2]) - G.yaw;
  const el = $('hitdir'); el.style.transform = `translate(-50%,-50%) rotate(${-a}rad)`; pulse(el, 'on');
}

// ================================================================ networking
const net = {
  ws: null, room: '', token: '', seq: 0, rtt: 0.15, offset: null, want: false, retryUntil: 0, lastSend: 0,
  connect(mode, room) {
    this.want = true;
    const url = new URL('ws', location.href.replace(/[?#].*$/, '').replace(/[^/]*$/, '')).href.replace(/^http/, 'ws');
    const ws = new WebSocket(url);
    this.ws = ws;
    setNet('Connecting…');
    ws.onopen = () => { ws.send(JSON.stringify({t: 'hello', v: VERSION, mode, room, name: playerName(), token: this.token || undefined})); };
    ws.onmessage = (ev) => { if (ws === this.ws) { let m; try { m = JSON.parse(ev.data); } catch (e) { return; } onNet(m); } };
    ws.onclose = (ev) => {
      if (ws !== this.ws) return;
      this.ws = null;
      if (!this.want) return;
      if (ev.code === 1000 && ev.reason && G.mode === 'menu') { menuError(ev.reason); return; }
      if (ev.code === 4000) { menuError('This match was opened in another tab.'); return; }
      if (!this.token) { menuError(ev.reason || 'Could not reach the game server.'); return; }
      if (!this.retryUntil) this.retryUntil = performance.now() + 45000;
      if (performance.now() > this.retryUntil) { menuError('Lost connection to the match.'); return; }
      setNet('Reconnecting…'); feed('Connection lost, reconnecting…');
      setTimeout(() => { if (this.want && !this.ws) this.connect('resume', this.room); }, 1200);
    };
  },
  send(m) { if (this.ws && this.ws.readyState === 1) this.ws.send(JSON.stringify(m)); },
  close() { this.want = false; this.token = ''; this.retryUntil = 0; this.offset = null; if (this.ws) { try { this.ws.close(1000); } catch (e) {} } this.ws = null; },
};
function playerName() { const n = ($('nameInput').value || '').replace(/[^A-Za-z0-9 _-]/g, '').trim().slice(0, 16) || 'Player'; store.set('name', n); return n; }
let lastPhase = null;
function onNet(m) {
  switch (m.t) {
    case 'welcome':
      net.room = m.room; net.token = m.token; net.retryUntil = 0;
      try { sessionStorage.setItem('bf.token.' + m.room, m.token); } catch (e) {}
      if (G.mode !== 'online' || G.mySlot !== m.you) { G.mySlot = m.you; recolorMe(); }
      clearBuilds();
      G.pos = m.p.slice(); G.yaw = m.yw; G.vel = [0, 0, 0];
      $('codeBox').textContent = m.room; $('roomInfo').classList.remove('hidden');
      history.replaceState(null, '', location.pathname + '?room=' + m.room + (qp.get('embed') ? '&embed=1' : ''));
      setNet('Connected'); if (G.mode !== 'online') enterGame('online');
      break;
    case 'b+':
      for (const b of m.b) {
        const fresh = !m.sync && b[8] !== G.mySlot;
        setPiece(b, fresh);
        if (fresh) playAt('build', pieceCenter({k: b[1], i: b[2], l: b[3], j: b[4], o: b[5]}), 0.5);
      }
      break;
    case 'bx': { const p = G.builds.get(m.k); if (p && p.pending) removePiece(m.k); break; }
    case 'b-': for (const k of m.k) removePiece(k, true); break;
    case 'bh': { const p = G.builds.get(m.k); if (p) { p.growEnd = m.g ? performance.now() / 1000 + m.g : 0; damagePiece(p, m.hp); playAt('wood', pieceCenter(p), 0.35); } break; }
    case 'be': { const p = G.builds.get(m.k); if (p && (p.v !== m.v || p.o !== m.o)) { p.v = m.v; p.o = m.o; redraw(p, false); if (G.edit && G.edit.key === p.key) G.edit.sig = ''; } break; }
    case 'reset': clearBuilds(); exitEdit(); G.ammo = [30, 5]; G.reloadUntil = [0, 0]; G.hp = 100; G.shield = 100; G.alive = true; G.spread = 0.012; break;
    case 'fix': G.pos = m.p.slice(); G.vel = [0, 0, 0]; if (m.hard && typeof m.yw === 'number') { G.yaw = m.yw; G.pitch = 0; } break;
    case 's': onSnapshot(m); break;
    case 'ph': onPhase(m); break;
    case 'sh': {
      const o = m.o, spec = WEAPONS[m.w];
      let from = o;
      if (opp) { opp.fired = true; opp.root.updateMatrixWorld(true); from = muzzleWorld(opp, m.w); showFlash(from, m.w === 1); }
      for (const pd of pelletDirs(m.d, spec.pellets)) {
        const hit = worldRay(o, pd, spec.range, {target: G.alive ? G.pos : null});
        const end = [o[0] + pd[0] * hit.t, o[1] + pd[1] * hit.t, o[2] + pd[2] * hit.t];
        addTracer(from, end, 0xff9db8); if (hit.kind !== 'player') impact(hit.kind, end);
      }
      playAt(m.w ? 'pump' : 'rifle', o, m.w ? 0.9 : 0.55);
      break;
    }
    case 'hit':
      if (m.by === G.mySlot) {
        const at = oppState ? oppState.pos : null;
        hitConfirm(m.dmg, m.head, at, m.hp >= 100);
        if (at) sparks.emit([at[0], at[1] + 1.2, at[2]], 8, m.head ? 0xffe14d : 0xffffff, 3.5, 4, 0.3);
      }
      if (m.to === G.mySlot) { G.hp = m.hp; G.shield = m.sh; hurt(); if (oppState) hitDirection(oppState.pos); }
      break;
    case 'ko':
      if (m.to === G.mySlot) { G.alive = false; exitEdit(); Audio.play('lose', 0.6); feed('You were eliminated.'); }
      else {
        Audio.play('elim', 0.6); feed('You eliminated ' + ((G.phaseInfo && G.phaseInfo.names[1 - G.mySlot]) || 'your opponent') + '!');
        if (oppState) sparks.emit([oppState.pos[0], oppState.pos[1] + 1, oppState.pos[2]], 40, 0x9be7ff, 6, 3, 0.8);
      }
      break;
    case 'err': if (G.mode === 'online') feed(m.m); else menuError(m.m); break;
    case 'P': { const r = (performance.now() - m.c) / 1000; net.rtt = net.rtt * 0.7 + r * 0.3; break; }
  }
}
function onSnapshot(m) {
  const now = performance.now();
  if (net.offset === null) net.offset = m.tm - now; else net.offset = Math.max(net.offset * 0.98 + (m.tm - now) * 0.02, m.tm - now);
  let sawOpp = false;
  for (const a of m.pl) {
    const [slot, x, y, z, yw, pt, w, hp, sh, alive, online, a0, a1, fl] = a;
    if (slot === G.mySlot) { G.hp = hp; G.shield = sh; G.alive = !!alive; if (a0 !== undefined && !G.reloadUntil[0] && Math.abs(a0 - G.ammo[0]) > 1) G.ammo[0] = a0; if (a1 !== undefined && !G.reloadUntil[1] && Math.abs(a1 - G.ammo[1]) > 1) G.ammo[1] = a1; continue; }
    sawOpp = true;
    oppBuf.push({tm: m.tm, pos: [x, y, z], yaw: yw, pitch: pt, w, alive: !!alive, online: !!online, hp, sh, fl: fl || 0});
    if (oppBuf.length > 40) oppBuf.shift();
  }
  if (!sawOpp) { oppBuf = []; oppState = null; }
}
function onPhase(m) {
  G.phaseInfo = m;
  const meName = m.names[G.mySlot] || 'You', themName = m.names[1 - G.mySlot];
  if (themName && (!opp || opp.name !== themName)) { if (opp) scene.remove(opp.root); opp = A.makeCharacter(A.PALETTES[1 - G.mySlot], themName); opp.name = themName; scene.add(opp.root); }
  $('scoreMe').textContent = meName; $('scoreThem').textContent = themName || 'Waiting…';
  $('scoreNums').textContent = m.score[G.mySlot] + ' – ' + m.score[1 - G.mySlot]; $('roundNum').textContent = 'Round ' + Math.max(1, m.round);
  G.frozen = m.ph === 'count' || m.ph === 'wait';
  const changed = m.ph !== lastPhase; lastPhase = m.ph;
  if (changed && m.note) feed(m.note);
  if (m.ph === 'wait') bigBanner('WAITING FOR OPPONENT', 'Room ' + net.room + ' — press Esc to copy the invite link', 0);
  else if (m.ph === 'count') { G.countEnd = performance.now() + m.in * 1000; if (changed) G.lastCount = 0; }
  else if (m.ph === 'fight' && changed) { bigBanner('FIGHT!', '', 900); Audio.play('go', 0.7); }
  if (m.ph === 'over') {
    const won = m.win === G.mySlot;
    if (changed) { bigBanner(m.win === null || m.win === undefined ? 'ROUND OVER' : won ? 'VICTORY' : 'DEFEAT', m.note || '', 0, won ? 'win' : 'lose'); Audio.play(won ? 'elim' : 'lose', 0.5); }
    $('endText').innerHTML = `<b>${won ? 'You won the round!' : m.win === null || m.win === undefined ? 'Round over.' : 'You lost the round.'}</b><br><span>Score ${m.score[G.mySlot]} – ${m.score[1 - G.mySlot]}</span>` +
      (m.rm[G.mySlot] ? '<br><small>Waiting for your opponent to accept the rematch…</small>' : m.rm[1 - G.mySlot] ? '<br><small>Your opponent wants a rematch!</small>' : '');
    $('rematchBtn').disabled = !!m.rm[G.mySlot] || !m.online[1 - G.mySlot];
    showEnd(true);
  } else showEnd(false);
  if (themName && !m.online[1 - G.mySlot] && m.ph !== 'wait') feed(themName + ' disconnected — waiting for them to reconnect…');
}
function recolorMe() { scene.remove(me.root); me = A.makeCharacter(A.PALETTES[G.mySlot]); scene.add(me.root); }
function myFlags() { return (G.zoom ? 1 : 0) | (G.reloadUntil[G.weapon] ? 2 : 0) | (G.edit ? 4 : 0) | (G.sprinting ? 8 : 0); }
function sendInput(now) {
  if (G.mode !== 'online' || now - net.lastSend < 50) return;
  net.lastSend = now;
  net.send({t: 'i', s: ++net.seq, p: G.pos.map((a) => +a.toFixed(3)), yw: +G.yaw.toFixed(4), pt: +G.pitch.toFixed(4), w: G.edit ? 3 : G.buildKind ? 2 : G.weapon, a: myFlags(), r: +net.rtt.toFixed(3)});
  if (net.seq % 40 === 0) net.send({t: 'p', c: performance.now()});
}
function interpOpp(dt) {
  if (!opp || !oppBuf.length) { oppState = null; if (opp) opp.root.visible = false; return; }
  const renderT = performance.now() + (net.offset || 0) - 110;
  let a = oppBuf[0], b = oppBuf[oppBuf.length - 1];
  for (let n = 0; n < oppBuf.length - 1; n++) if (oppBuf[n].tm <= renderT && oppBuf[n + 1].tm >= renderT) { a = oppBuf[n]; b = oppBuf[n + 1]; break; }
  if (renderT > b.tm) a = b;
  const span = b.tm - a.tm, k = span > 0 ? Math.max(0, Math.min(1, (renderT - a.tm) / span)) : 1;
  const pos = a.pos.map((v, i) => v + (b.pos[i] - v) * k);
  let dy = b.yaw - a.yaw; dy = Math.atan2(Math.sin(dy), Math.cos(dy));
  const latest = oppBuf[oppBuf.length - 1];
  oppState = {pos, yaw: a.yaw + dy * k, pitch: a.pitch + (b.pitch - a.pitch) * k, alive: latest.alive, online: latest.online, w: b.w, fl: b.fl};
  // speed from a slightly wider window so the run cycle is steady
  const i0 = Math.max(0, oppBuf.length - 4), q0 = oppBuf[i0], q1 = latest, sdt = (q1.tm - q0.tm) / 1000;
  const sp = sdt > 0 ? Math.hypot(q1.pos[0] - q0.pos[0], q1.pos[2] - q0.pos[2]) / sdt : 0, vy = sdt > 0 ? (q1.pos[1] - q0.pos[1]) / sdt : 0;
  opp.root.position.set(...pos); opp.root.rotation.y = oppState.yaw; opp.root.visible = oppState.alive;
  if (oppState.fl & 2) { if (!opp.reloadT) opp.reloadT = performance.now(); } else opp.reloadT = 0;
  const mode = b.w === 3 ? 'edit' : b.w === 2 ? 'build' : b.w === 1 ? 'pump' : 'rifle';
  A.animate(opp, {speed: Math.min(9, sp), air: pos[1] > 0.02 && Math.abs(vy) > 0.4, vy, mode, zoom: !!(oppState.fl & 1), sprint: !!(oppState.fl & 8),
    reload: opp.reloadT ? Math.min(1, (performance.now() - opp.reloadT) / (WEAPONS[b.w === 1 ? 1 : 0].reload * 1000)) : -1, pitch: oppState.pitch, fired: opp.fired}, dt);
  opp.fired = false;
  if (opp.tag) opp.tag.userData.set(opp.name, (latest.hp + latest.sh) / 200);
}

// ================================================================ hud + audio helpers
function esc(s) { return String(s).replace(/[&<>"']/g, (c) => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'}[c])); }
let msgTimer = 0, bannerTimer = 0;
function bigBanner(a, b, ms, cls) {
  clearTimeout(bannerTimer);
  const el = $('banner'); el.className = cls || ''; el.innerHTML = a ? '<span>' + esc(a) + '</span>' + (b ? '<small>' + esc(b) + '</small>' : '') : '';
  if (a) pulse(el, 'pop');
  if (ms) bannerTimer = setTimeout(() => { el.innerHTML = ''; }, ms);
}
function feed(t) { const d = document.createElement('div'); d.textContent = t; $('feed').prepend(d); setTimeout(() => d.remove(), 5000); while ($('feed').children.length > 5) $('feed').lastChild.remove(); }
function flashMsg(t) { const now = performance.now(); if (now - msgTimer > 800) { feed(t); msgTimer = now; } }
function setNet(t) { $('net').textContent = t; }
function playAt(name, pos, vol) {
  const dx = pos[0] - camPos.x, dz = pos[2] - camPos.z, d = Math.hypot(dx, dz, pos[1] - camPos.y);
  const {r} = camVectors(); const pan = d > 0.5 ? (dx * r[0] + dz * r[2]) / d : 0;
  Audio.play(name, vol * Math.max(0.05, 1 - d / 90), pan * 0.8);
}
function updateSlots() {
  for (const s of document.querySelectorAll('.slot')) {
    const k = s.dataset.s, on = !G.edit && (G.buildKind ? k === G.buildKind : k === String(G.weapon));
    s.classList.toggle('on', on);
  }
}
function updateHud(now) {
  $('shieldFill').style.width = G.shield + '%'; $('shieldNum').textContent = G.shield;
  $('hpFill').style.width = G.hp + '%'; $('hpNum').textContent = G.hp;
  $('hud').classList.toggle('low', G.hp > 0 && G.hp <= 30);
  for (let w = 0; w < 2; w++) $('ammo' + w).textContent = G.ammo[w];
  const w = G.weapon, rl = G.reloadUntil[w], building = G.buildKind || G.edit;
  $('ammoNow').textContent = building ? '∞' : G.ammo[w]; $('ammoMax').textContent = building ? 'MATS' : '/ ' + WEAPONS[w].mag;
  $('ammoNow').classList.toggle('empty', !building && G.ammo[w] <= Math.ceil(WEAPONS[w].mag / 5));
  $('itemName').textContent = G.edit ? 'EDITING' : G.buildKind ? {w: 'WALL', f: 'FLOOR', r: 'RAMP', c: 'CONE'}[G.buildKind] : WEAPONS[w].name.toUpperCase();
  const rb = $('reloadBar');
  if (rl && !building) { rb.classList.remove('hidden'); rb.firstElementChild.style.width = Math.min(100, reloadFrac(w, now / 1000) * 100) + '%'; } else rb.classList.add('hidden');
  const ch = $('cross');
  ch.className = building ? 'dot' : w === 1 ? 'ring' : 'lines';
  const gap = 5 + G.spread * 380 + (Math.hypot(G.vel[0], G.vel[2]) > 1 ? 5 : 0) + (G.onGround ? 0 : 8);
  ch.style.setProperty('--gap', (G.zoom ? gap * 0.6 : gap).toFixed(1) + 'px');
  if (G.mode === 'online') {
    setNet(net.ws ? `${Math.round(net.rtt * 1000)} ms · Room ${net.room}` : 'Reconnecting…');
    if (lastPhase === 'count' && G.countEnd) {
      const left = Math.max(1, Math.ceil((G.countEnd - now) / 1000));
      if (left !== G.lastCount) { G.lastCount = left; bigBanner(String(left), 'Round ' + (G.phaseInfo ? G.phaseInfo.round : 1) + ' — get ready', 0); Audio.play('beep', 0.6); }
    }
  }
}
function showEnd(on) { G.endShown = on; $('endPanel').classList.toggle('hidden', !on); if (on && locked()) document.exitPointerLock(); }

// ================================================================ menus
function menuError(t) { leaveToMenu(); $('menuMsg').textContent = t; }
function enterGame(mode) {
  G.mode = mode; $('menu').classList.add('hidden'); $('pause').classList.add('hidden'); $('hud').classList.remove('hidden');
  updateSlots(); refreshBindLabels();
  if (mode === 'practice') {
    $('scoreMe').textContent = playerName(); $('scoreThem').textContent = 'Training Bot'; $('scoreNums').textContent = '0 – 0'; $('roundNum').textContent = 'Practice · offline';
    setNet('Offline practice'); bigBanner('PRACTICE', 'Fight the bot, build and edit freely', 1800);
  }
  lockMouse();
}
function resetLocal(slot) {
  cancelInput();
  G.mySlot = slot; G.pos = slot ? [14, 0, 2] : [-14, 0, 2]; G.vel = [0, 0, 0]; G.yaw = slot ? -Math.PI / 2 : Math.PI / 2; G.pitch = 0;
  G.hp = 100; G.shield = 100; G.alive = true; G.ammo = [30, 5]; G.reloadUntil = [0, 0]; G.buildKind = null; G.weapon = 0; G.frozen = false; G.deaths = 0;
  exitEdit(); clearBuilds(); oppBuf = []; oppState = null; lastPhase = null; G.phaseInfo = null;
  if (opp) { scene.remove(opp.root); opp = null; }
  if (bot) { scene.remove(bot.rig.root); bot = null; }
  recolorMe(); pivotS.splice(0, 3, G.pos[0], 1.6, G.pos[2]);
}
function leaveToMenu() {
  net.close(); resetLocal(0); G.mode = 'menu'; showEnd(false); bigBanner('', '', 0);
  $('hud').classList.add('hidden'); $('pause').classList.add('hidden'); $('settings').classList.add('hidden'); $('menu').classList.remove('hidden'); $('roomInfo').classList.add('hidden');
  if (locked()) document.exitPointerLock();
  history.replaceState(null, '', location.pathname + (qp.get('embed') ? '?embed=1' : ''));
}
function showPause() { if (G.mode === 'menu') return; cancelInput(); $('pause').classList.remove('hidden'); $('pauseMsg').textContent = ''; }
$('practiceBtn').onclick = () => { $('menuMsg').textContent = ''; resetLocal(0); makeBot(); enterGame('practice'); };
$('createBtn').onclick = () => { $('menuMsg').textContent = ''; resetLocal(0); net.token = ''; net.connect('create', ''); };
$('joinBtn').onclick = () => {
  const code = ($('codeInput').value || '').toUpperCase().trim();
  if (!/^[A-Z0-9]{6}$/.test(code)) { $('menuMsg').textContent = 'Enter the 6-character room code.'; return; }
  $('menuMsg').textContent = ''; resetLocal(1);
  let tok = ''; try { tok = sessionStorage.getItem('bf.token.' + code) || ''; } catch (e) {}
  net.token = tok; net.room = code; net.connect(tok ? 'resume' : 'join', code);
};
$('codeInput').addEventListener('keydown', (e) => { if (e.key === 'Enter') $('joinBtn').click(); });
$('resumeBtn').onclick = () => { $('pause').classList.add('hidden'); lockMouse(); };
$('quitBtn').onclick = () => leaveToMenu();
$('leaveBtn').onclick = () => leaveToMenu();
$('rematchBtn').onclick = () => { net.send({t: 'rm'}); $('rematchBtn').disabled = true; };
$('copyBtn').onclick = async () => {
  const link = location.origin + location.pathname + '?room=' + net.room;
  try { await navigator.clipboard.writeText(link); $('pauseMsg').textContent = 'Invite link copied!'; } catch (e) { $('pauseMsg').textContent = link; }
};

// ================================================================ main loop
function resize() { const w = window.innerWidth, h = window.innerHeight; renderer.setSize(w, h, false); camera.aspect = w / h; camera.updateProjectionMatrix(); }
window.addEventListener('resize', resize); applyQuality(gfx);
// auto quality: step down when the frame rate stays low
const perf = {t: 0, n: 0};
let last = performance.now(), stepPhase = 0;
function tick(now, dt) {
  const t = now / 1000;
  for (let w = 0; w < 2; w++) if (G.reloadUntil[w] && t >= G.reloadUntil[w]) { G.reloadUntil[w] = 0; G.ammo[w] = WEAPONS[w].mag; }
  G.zoom = held('zoom') && !G.edit && !G.buildKind && G.alive;
  for (let rem = dt; rem > 1e-4; rem -= 0.05) stepPhysics(Math.min(0.05, rem));
  const rec = G.kick * Math.min(1, dt * 7); G.pitch -= rec; G.kick -= rec;
  if (!(held('fire') && G.weapon === 0 && !G.buildKind)) G.spread = Math.max(G.zoom ? 0.004 : 0.012, G.spread - dt * 0.12);
  updateCamera(dt);
  const target = updateGhost();
  updateEdit();
  if (G.alive && !G.frozen && !G.edit) {
    if (G.buildKind) { if (held('fire') || wantFire) placeBuild(target); }
    else if (wantFire || (held('fire') && WEAPONS[G.weapon].auto)) tryFire();
  }
  wantFire = false;
  if (G.mode === 'practice') updateBot(dt); else { interpOpp(dt); sendInput(now); }
  me.root.position.set(...G.pos); me.root.rotation.y = G.yaw;
  const sp = Math.hypot(G.vel[0], G.vel[2]);
  A.animate(me, {speed: G.onGround ? sp : 0, air: !G.onGround, vy: G.vel[1], mode: G.edit ? 'edit' : G.buildKind ? 'build' : G.weapon ? 'pump' : 'rifle', zoom: G.zoom, sprint: G.sprinting,
    reload: G.reloadUntil[G.weapon] ? reloadFrac(G.weapon, t) : -1, pitch: G.pitch, fired: me.fired}, dt);
  me.fired = false;
  if (G.onGround && sp > 1.5) { const s = Math.sin(me.phase); if (s * stepPhase < 0) Audio.play('step', 0.15); stepPhase = s; }
  updateHud(now);
  world.update(dt, G.pos);
  for (let n = tracers.length - 1; n >= 0; n--) if (now > tracers[n].until) { scene.remove(tracers[n].l); tracers[n].l.geometry.dispose(); tracers[n].l.material.dispose(); tracers.splice(n, 1); }
  for (const p of G.builds.values()) {
    if (!p.growEnd) continue;
    const full = BUILD_HP[p.k], before = pieceMat(p);
    if (t >= p.growEnd) { p.growEnd = 0; p.hp = Math.min(full, Math.max(p.hp, Math.round(p.hp))); }
    else p.hp = Math.min(full, p.hp + full * (1 - BUILD_START) / BUILD_TIME * dt);
    if (pieceMat(p) !== before) damagePiece(p, p.hp);
  }
  for (let n = growing.length - 1; n >= 0; n--) {
    const g = growing[n]; g.t += dt; const k = Math.min(1, g.t / 0.12), s = 0.88 + 0.12 * k;
    g.m.scale.setScalar(s); g.m.position.set(g.c[0] * (1 - s), g.c[1] * (1 - s), g.c[2] * (1 - s)); if (k >= 1) growing.splice(n, 1);
  }
  if (now > flashUntil) { myFlash.visible = false; flashLight.intensity = 0; }
}
function frame(now) {
  requestAnimationFrame(frame);
  const dt = Math.min(0.2, Math.max(0, (now - last) / 1000)); last = now;
  if (G.mode !== 'menu') {
    tick(now, dt);
    if (S.quality === 'auto' && gfx !== 'low' && !document.hidden) {
      perf.t += dt; perf.n++;
      if (perf.t > 6) { if (perf.n / perf.t < 32) { applyQuality(gfx === 'high' ? 'medium' : 'low'); feed('Graphics set to ' + gfx + ' for a smoother frame rate (change it in Settings).'); } perf.t = 0; perf.n = 0; }
    }
  }
  else {
    const t = now / 9000; camera.position.set(Math.cos(t) * 30, 9, Math.sin(t) * 30); camera.lookAt(0, 2, 0);
    if (camera.fov !== S.fov) { camera.fov = S.fov; camera.updateProjectionMatrix(); }
    world.update(dt, [0, 0, 0]);
  }
  sparks.update(dt); dust.update(dt); debris.update(dt); updateNums(dt);
  renderer.render(scene, camera);
}
refreshBindLabels();
requestAnimationFrame(frame);

// small hook for automated tests / debugging
window.__bf = {G, S, net, binds: () => binds, held, opp: () => oppState, bot: () => bot, fire: tryFire,
  aimAt(pos) { updateCamera(0.016); const eye = [camPos.x, camPos.y, camPos.z]; const dx = pos[0] - eye[0], dy = pos[1] - eye[1], dz = pos[2] - eye[2]; G.yaw = Math.atan2(dx, dz); G.pitch = Math.atan2(dy, Math.hypot(dx, dz)); G.kick = 0; updateCamera(0.016); },
  build(k) { updateCamera(0.016); const ok = placeBuild(buildTarget(k)); lastPlace = 0; return ok; },
  target: (k) => buildTarget(k),
  editStart() { updateCamera(0.016); enterEdit(); return !!G.edit; },
  editToggle(idx) { if (G.edit) { if (G.edit.sel.has(idx)) G.edit.sel.delete(idx); else G.edit.sel.add(idx); } },
  editConfirm: () => confirmEdit(), editReset: () => resetEdit(), hover: () => (G.edit ? G.edit.hover : -2),
  camX: () => camPos.x, info: () => ({calls: renderer.info.render.calls, tris: renderer.info.render.triangles, gfx}), quality: (q) => applyQuality(q), ghost: () => lastGhost && ghost && {ok: lastGhost.ok, key: lastGhost.key},
  select: selectWeapon, selectBuild: (k) => { G.buildKind = k; updateSlots(); }, frame: (n) => { for (let k = 0; k < (n || 1); k++) tick(performance.now(), 1 / 60); }};
})();
