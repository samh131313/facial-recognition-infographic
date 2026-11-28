/* Build Fight client. Original code and art for the Liquidity site (Three.js r159). */
(function () {
'use strict';

// ---------------------------------------------------------------- shared rules (mirror bf_server.py)
const VERSION = 1, CELL = 4, GRID = 12, ARENA = CELL * GRID, MAX_LEVEL = 9, EYE = 1.6;
const WEAPONS = [
  {name: 'Rifle', interval: 0.18, mag: 30, reload: 2.0, range: 130, dmg: 24, head: 1.5, struct: 30, pellets: null, auto: true},
  {name: 'Shotgun', interval: 0.85, mag: 5, reload: 2.6, range: 45, dmg: 11, head: 1.5, struct: 12, auto: false,
   pellets: [[0, 0], [3, 0], [-3, 0], [0, 3], [0, -3], [2.2, 2.2], [-2.2, 2.2], [2.2, -2.2], [-2.2, -2.2]]},
];
const BUILD_HP = {w: 150, f: 140, r: 140, c: 140};
const EDITS = {w: 4, f: 3, r: 4, c: 3};
const WALL_RECTS = [[[0, 4, 0, 4]], [[0, 1.3, 0, 4], [2.7, 4, 0, 4], [1.3, 2.7, 2.6, 4]],
  [[0, 1.2, 0, 4], [2.8, 4, 0, 4], [1.2, 2.8, 0, 1.4], [1.2, 2.8, 2.8, 4]], [[0, 4, 0, 2]]];
const FLOOR_RECTS = [[[0, 4, 0, 4]], [[0, 4, 0, 2], [0, 2, 2, 4]], [[0, 4, 0, 2]]];
const HALF = 0.1, SHELL = 0.3;
const PROPS = [[-7.5, 0, -9, -5, 2.5, -6.5], [5, 0, 6.5, 7.5, 2.5, 9], [-1.5, 0, -1.5, 1.5, 1.6, 1.5],
  [-20, 0, 8, -17, 3, 11], [17, 0, -11, 20, 3, -8]];

function pieceKey(k, i, l, j, o) { return k === 'w' ? `${k}:${i}:${l}:${j}:${o}` : `${k}:${i}:${l}:${j}`; }
function pieceBoxes(p) {
  const out = [];
  if (p.k === 'w') {
    for (const [u0, u1, v0, v1] of WALL_RECTS[p.v]) {
      const y0 = p.l * CELL + v0, y1 = p.l * CELL + v1;
      if (p.o === 0) out.push([p.i * CELL + u0, y0, p.j * CELL - HALF, p.i * CELL + u1, y1, p.j * CELL + HALF]);
      else out.push([p.i * CELL - HALF, y0, p.j * CELL + u0, p.i * CELL + HALF, y1, p.j * CELL + u1]);
    }
  } else if (p.k === 'f') {
    for (const [a0, a1, b0, b1] of FLOOR_RECTS[p.v])
      out.push([p.i * CELL + a0, p.l * CELL - HALF, p.j * CELL + b0, p.i * CELL + a1, p.l * CELL + HALF, p.j * CELL + b1]);
  }
  return out;
}
function surfaceHeight(p, lx, lz) {
  if (p.k === 'r') {
    const o = p.o, t = o === 0 ? lz / CELL : o === 1 ? lx / CELL : o === 2 ? 1 - lz / CELL : 1 - lx / CELL;
    return CELL * t;
  }
  const d = p.v === 0 ? Math.max(Math.abs(lx - 2), Math.abs(lz - 2)) / 2 : p.v === 1 ? Math.abs(lx - 2) / 2 : Math.abs(lz - 2) / 2;
  return 2 * (1 - d);
}
function rayBox(o, d, b, tmax) {
  let t0 = 0, t1 = tmax;
  for (let a = 0; a < 3; a++) {
    const lo = b[a], hi = b[a + 3];
    if (Math.abs(d[a]) < 1e-9) { if (o[a] < lo || o[a] > hi) return null; continue; }
    let ta = (lo - o[a]) / d[a], tb = (hi - o[a]) / d[a];
    if (ta > tb) { const s = ta; ta = tb; tb = s; }
    t0 = Math.max(t0, ta); t1 = Math.min(t1, tb);
    if (t0 > t1) return null;
  }
  return t0;
}
function rayPiece(o, d, p, tmax) {
  if (p.k === 'w' || p.k === 'f') {
    let best = null;
    for (const b of pieceBoxes(p)) { const t = rayBox(o, d, b, tmax); if (t !== null && (best === null || t < best)) best = t; }
    return best;
  }
  const x0 = p.i * CELL, z0 = p.j * CELL, y0 = p.l * CELL;
  let t = rayBox(o, d, [x0, y0 - SHELL, z0, x0 + CELL, y0 + CELL, z0 + CELL], tmax);
  if (t === null) return null;
  const end = Math.min(tmax, t + 8);
  for (; t <= end; t += 0.05) {
    const x = o[0] + d[0] * t, y = o[1] + d[1] * t, z = o[2] + d[2] * t, lx = x - x0, lz = z - z0;
    if (lx >= 0 && lx <= CELL && lz >= 0 && lz <= CELL) {
      const s = y0 + surfaceHeight(p, lx, lz);
      if (y >= s - SHELL && y <= s) return t;
    }
  }
  return null;
}
function rayPlayer(o, d, pos, tmax) {
  const [x, y, z] = pos, hits = [];
  const th = rayBox(o, d, [x - 0.28, y + 1.42, z - 0.28, x + 0.28, y + 1.92, z + 0.28], tmax);
  if (th !== null) hits.push([th, true]);
  const tb = rayBox(o, d, [x - 0.42, y, z - 0.42, x + 0.42, y + 1.42, z + 0.42], tmax);
  if (tb !== null) hits.push([tb, false]);
  hits.sort((a, b) => a[0] - b[0]);
  return hits[0] || null;
}
function pelletDirs(d, pattern) {
  if (!pattern) return [d];
  let rx = -d[2], rz = d[0];
  const n = Math.hypot(rx, rz) || 1; rx /= n; rz /= n;
  const ux = -rz * d[1], uy = rz * d[0] - rx * d[2], uz = rx * d[1];
  return pattern.map(([a, b]) => {
    const ta = Math.tan(a * Math.PI / 180), tb = Math.tan(b * Math.PI / 180);
    const v = [d[0] + rx * ta + ux * tb, d[1] + uy * tb, d[2] + rz * ta + uz * tb], m = Math.hypot(v[0], v[1], v[2]);
    return [v[0] / m, v[1] / m, v[2] / m];
  });
}

// ---------------------------------------------------------------- dom + settings
const $ = (id) => document.getElementById(id);
const store = {get(k, d) { try { const v = localStorage.getItem('bf.' + k); return v === null ? d : v; } catch (e) { return d; } },
  set(k, v) { try { localStorage.setItem('bf.' + k, String(v)); } catch (e) {} }};
let sens = parseFloat(store.get('sens', '1.6')) || 1.6;
function setSens(v) { v = Math.max(0.05, Math.min(20, +v || 1.6)); sens = Math.round(v * 100) / 100; store.set('sens', sens); $('sensInput').value = Math.min(4, sens); $('sensNum').value = sens; }
$('sensInput').oninput = () => setSens($('sensInput').value);
$('sensNum').onchange = () => setSens($('sensNum').value);
$('zoomInput').oninput = () => { zoomSens = $('zoomInput').value / 100; $('zoomVal').textContent = $('zoomInput').value + '%'; store.set('zoomSens', zoomSens); };
$('invertInput').onchange = () => { invertY = $('invertInput').checked; store.set('invertY', invertY ? '1' : '0'); };
$('resetBinds').onclick = () => { binds = JSON.parse(JSON.stringify(DEFAULT_BINDS)); saveBinds(); renderBinds(); $('bindMsg').textContent = 'Controls reset to defaults.'; };
$('settingsBack').onclick = () => closeSettings();
$('menuSettings').onclick = () => openSettings('menu');
$('pauseSettings').onclick = () => openSettings('pause');
$('nameInput').value = store.get('name', '');
const qp = new URLSearchParams(location.search);
if (qp.get('room')) $('codeInput').value = qp.get('room').toUpperCase().slice(0, 6);

// ---------------------------------------------------------------- three.js scene
const canvas = $('view');
const renderer = new THREE.WebGLRenderer({canvas, antialias: false, powerPreference: 'high-performance', preserveDrawingBuffer: false});
renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 1.5));
const scene = new THREE.Scene();
scene.background = new THREE.Color(0x8fd3ff);
scene.fog = new THREE.Fog(0x8fd3ff, 70, 170);
const camera = new THREE.PerspectiveCamera(78, 1, 0.1, 400);
scene.add(new THREE.HemisphereLight(0xffffff, 0x6a7a4a, 0.95));
const sun = new THREE.DirectionalLight(0xfff1d6, 0.85); sun.position.set(30, 60, 20); scene.add(sun);

function canvasTex(w, h, draw, repeat) {
  const c = document.createElement('canvas'); c.width = w; c.height = h; draw(c.getContext('2d'), w, h);
  const t = new THREE.CanvasTexture(c); t.magFilter = THREE.NearestFilter; t.colorSpace = THREE.SRGBColorSpace;
  if (repeat) { t.wrapS = t.wrapT = THREE.RepeatWrapping; t.repeat.set(repeat, repeat); }
  return t;
}
const grassTex = canvasTex(64, 64, (g, w, h) => {
  g.fillStyle = '#5ccf5a'; g.fillRect(0, 0, w, h); g.fillStyle = '#52c050'; g.fillRect(0, 0, 32, 32); g.fillRect(32, 32, 32, 32);
  for (let n = 0; n < 90; n++) { g.fillStyle = n % 2 ? '#6ee06a' : '#48b347'; g.fillRect(Math.random() * w | 0, Math.random() * h | 0, 2, 2); }
}, 24);
const plankTex = canvasTex(64, 64, (g, w, h) => {
  g.fillStyle = '#e8a862'; g.fillRect(0, 0, w, h);
  for (let r = 0; r < 4; r++) { g.fillStyle = r % 2 ? '#dc9a52' : '#f0b673'; g.fillRect(0, r * 16, w, 15); g.fillStyle = '#9a5f2c'; g.fillRect(0, r * 16 + 15, w, 1); g.fillRect((r * 23) % 64, r * 16, 1, 15);
    g.fillStyle = 'rgba(255,255,255,.18)'; g.fillRect(0, r * 16 + 1, w, 2); }
  g.strokeStyle = '#7a4520'; g.lineWidth = 4; g.strokeRect(2, 2, w - 4, h - 4);
});
const crateTex = canvasTex(32, 32, (g) => {
  g.fillStyle = '#ffb347'; g.fillRect(0, 0, 32, 32); g.strokeStyle = '#c0661a'; g.lineWidth = 3; g.strokeRect(2, 2, 28, 28);
  g.beginPath(); g.moveTo(2, 2); g.lineTo(30, 30); g.moveTo(30, 2); g.lineTo(2, 30); g.stroke();
});
const ground = new THREE.Mesh(new THREE.PlaneGeometry(ARENA * 2, ARENA * 2), new THREE.MeshLambertMaterial({map: grassTex}));
ground.rotation.x = -Math.PI / 2; scene.add(ground);
const outer = new THREE.Mesh(new THREE.PlaneGeometry(600, 600), new THREE.MeshLambertMaterial({color: 0x3f9e4a}));
outer.rotation.x = -Math.PI / 2; outer.position.y = -0.05; scene.add(outer);
// arena edge: glowing barrier (original look)
const barrierMat = new THREE.MeshBasicMaterial({color: 0xb26bff, transparent: true, opacity: 0.13, side: THREE.DoubleSide, depthWrite: false});
for (let s = 0; s < 4; s++) {
  const m = new THREE.Mesh(new THREE.PlaneGeometry(ARENA * 2, 24), barrierMat);
  m.position.set(s === 0 ? 0 : s === 1 ? ARENA : s === 2 ? 0 : -ARENA, 12, s === 0 ? ARENA : s === 2 ? -ARENA : 0);
  m.rotation.y = s % 2 ? Math.PI / 2 : 0; scene.add(m);
}
for (const b of PROPS) {
  const m = new THREE.Mesh(new THREE.BoxGeometry(b[3] - b[0], b[4] - b[1], b[5] - b[2]), new THREE.MeshLambertMaterial({map: crateTex}));
  m.position.set((b[0] + b[3]) / 2, (b[1] + b[4]) / 2, (b[2] + b[5]) / 2); scene.add(m);
}
// distant scenery: lollipop trees and hills outside the arena
const trunkMat = new THREE.MeshLambertMaterial({color: 0x8a5a2b}), leafMats = [0x2fbf71, 0x48d483, 0x1fa65e].map((c) => new THREE.MeshLambertMaterial({color: c}));
for (let n = 0; n < 46; n++) {
  const a = n / 46 * Math.PI * 2, r = 62 + (n * 37 % 30);
  const g = new THREE.Group(); g.position.set(Math.cos(a) * r, 0, Math.sin(a) * r);
  const tr = new THREE.Mesh(new THREE.CylinderGeometry(0.4, 0.6, 4, 6), trunkMat); tr.position.y = 2; g.add(tr);
  const lf = new THREE.Mesh(new THREE.IcosahedronGeometry(2.6 + (n % 3), 0), leafMats[n % 3]); lf.position.y = 5.5; g.add(lf);
  scene.add(g);
}

// ---------------------------------------------------------------- build meshes
const OWNER_TINT = [0xffffff, 0xffb3cf, 0xffffff];   // mine: natural wood, opponent: pink-tinted
const buildMats = OWNER_TINT.map((c) => new THREE.MeshLambertMaterial({map: plankTex, color: c, side: THREE.DoubleSide}));
const ghostOk = new THREE.MeshBasicMaterial({color: 0x56b6ff, transparent: true, opacity: 0.38, depthWrite: false, side: THREE.DoubleSide});
const ghostBad = new THREE.MeshBasicMaterial({color: 0xff5a5a, transparent: true, opacity: 0.3, depthWrite: false, side: THREE.DoubleSide});
function tentGeometry(alongZ) {
  const P = alongZ
    ? [[0, 0, 0], [2, 2, 0], [2, 2, 4], [0, 0, 4], [4, 0, 0], [4, 0, 4], [2, 2, 4], [2, 2, 0], [0, 0, 0], [4, 0, 0], [2, 2, 0], [0, 0, 4], [2, 2, 4], [4, 0, 4]]
    : [[0, 0, 0], [0, 2, 2], [4, 2, 2], [4, 0, 0], [0, 0, 4], [4, 0, 4], [4, 2, 2], [0, 2, 2], [0, 0, 0], [0, 0, 4], [0, 2, 2], [4, 0, 0], [4, 2, 2], [4, 0, 4]];
  const quads = [[0, 1, 2, 3], [4, 5, 6, 7]], tris = [[8, 9, 10], [11, 12, 13]], pos = [], uv = [];
  for (const q of quads) for (const k of [q[0], q[1], q[2], q[0], q[2], q[3]]) { pos.push(...P[k]); uv.push(P[k][0] / 4, (P[k][1] + P[k][2]) / 4); }
  for (const t of tris) for (const k of t) { pos.push(...P[k]); uv.push(P[k][0] / 4 + P[k][2] / 4, P[k][1] / 2); }
  const g = new THREE.BufferGeometry(); g.setAttribute('position', new THREE.Float32BufferAttribute(pos, 3));
  g.setAttribute('uv', new THREE.Float32BufferAttribute(uv, 2)); g.computeVertexNormals(); return g;
}
const geoCache = {};
function pieceMesh(p, mat) {
  const g = new THREE.Group();
  const box = (w, h, d, x, y, z) => { const m = new THREE.Mesh(geoCache['b' + w + h + d] || (geoCache['b' + w + h + d] = new THREE.BoxGeometry(w, h, d)), mat); m.position.set(x, y, z); g.add(m); return m; };
  if (p.k === 'w' || p.k === 'f') {
    for (const b of pieceBoxes(p)) box(b[3] - b[0], b[4] - b[1], b[5] - b[2], (b[0] + b[3]) / 2, (b[1] + b[4]) / 2, (b[2] + b[5]) / 2);
  } else if (p.k === 'r') {
    const s = new THREE.Group(); s.position.set(p.i * CELL + 2, p.l * CELL + 2, p.j * CELL + 2); s.rotation.y = [0, Math.PI / 2, Math.PI, -Math.PI / 2][p.o];
    const m = new THREE.Mesh(geoCache.ramp || (geoCache.ramp = new THREE.BoxGeometry(4, 0.2, 5.657)), mat); m.rotation.x = -Math.PI / 4; m.position.y = -0.1; s.add(m); g.add(s);
  } else if (p.k === 'c') {
    if (p.v === 0) {
      const m = new THREE.Mesh(geoCache.cone || (geoCache.cone = new THREE.ConeGeometry(2 * Math.SQRT2, 2, 4, 1)), mat);
      m.rotation.y = Math.PI / 4; m.position.set(p.i * CELL + 2, p.l * CELL + 1, p.j * CELL + 2); g.add(m);
    } else {
      const m = new THREE.Mesh(geoCache['tent' + p.v] || (geoCache['tent' + p.v] = tentGeometry(p.v === 1)), mat);
      m.position.set(p.i * CELL, p.l * CELL, p.j * CELL); g.add(m);
    }
  }
  return g;
}

// ---------------------------------------------------------------- player models
function makeAvatar(color, name) {
  const g = new THREE.Group(), body = new THREE.MeshLambertMaterial({color}), skin = new THREE.MeshLambertMaterial({color: 0xffd3a6}), dark = new THREE.MeshLambertMaterial({color: 0x30264a});
  const part = (w, h, d, x, y, z, m) => { const mesh = new THREE.Mesh(new THREE.BoxGeometry(w, h, d), m); mesh.position.set(x, y, z); g.add(mesh); return mesh; };
  g.legL = part(0.26, 0.8, 0.28, -0.16, 0.4, 0, dark); g.legR = part(0.26, 0.8, 0.28, 0.16, 0.4, 0, dark);
  part(0.66, 0.68, 0.36, 0, 1.12, 0, body); part(0.5, 0.5, 0.48, 0, 1.68, 0, skin);
  part(0.52, 0.16, 0.5, 0, 1.97, 0, body); part(0.12, 0.08, 0.02, -0.1, 1.72, 0.245, dark); part(0.12, 0.08, 0.02, 0.1, 1.72, 0.245, dark);
  g.armL = part(0.18, 0.62, 0.2, -0.43, 1.12, 0.1, body); g.armR = part(0.18, 0.62, 0.2, 0.43, 1.12, 0.1, body);
  g.gun = part(0.12, 0.14, 0.8, 0.3, 1.2, 0.5, dark);
  if (name) {
    const c = document.createElement('canvas'); c.width = 256; c.height = 48; const x = c.getContext('2d');
    x.font = 'bold 30px system-ui,sans-serif'; x.textAlign = 'center'; x.fillStyle = 'rgba(0,0,0,.45)'; x.fillRect(0, 4, 256, 40);
    x.fillStyle = '#fff'; x.fillText(name.slice(0, 16), 128, 35);
    const sp = new THREE.Sprite(new THREE.SpriteMaterial({map: new THREE.CanvasTexture(c), depthTest: false, transparent: true}));
    sp.scale.set(1.6, 0.3, 1); sp.position.y = 2.35; g.add(sp); g.tag = sp;
  }
  scene.add(g); return g;
}
const SLOT_COLORS = [0x3f8cff, 0xff4f9a];

// ---------------------------------------------------------------- game state
const G = {
  mode: 'menu', mySlot: 0, pos: [-14, 0, 2], vel: [0, 0, 0], yaw: Math.PI / 2, pitch: 0, onGround: true,
  hp: 100, shield: 100, alive: true, weapon: 0, buildKind: null, ammo: [30, 5], reloadUntil: [0, 0], lastFire: [-9, -9],
  builds: new Map(), phase: 'practice', zoom: false, frozen: false,
};
const meshes = new Map();
let me = makeAvatar(SLOT_COLORS[0]);
let opp = null, oppBuf = [], oppState = null, dummy = null;
let ghost = null, ghostKey = '';

function setPiece(arr) {
  const [key, k, i, l, j, o, v, hp, owner] = arr;
  const p = {key, k, i, l, j, o, v, hp, owner, pending: false};
  G.builds.set(key, p); redraw(p);
}
function redraw(p) {
  const old = meshes.get(p.key); if (old) scene.remove(old);
  const mat = buildMats[p.owner === G.mySlot ? 0 : p.owner === 9 ? 2 : 1];
  const m = pieceMesh(p, mat); scene.add(m); meshes.set(p.key, m);
}
function removePiece(key) {
  G.builds.delete(key); const m = meshes.get(key); if (m) { scene.remove(m); meshes.delete(key); }
}
function clearBuilds() { for (const k of [...G.builds.keys()]) removePiece(k); }

// ---------------------------------------------------------------- input + rebindable controls (2 binds each)
const ACTIONS = [
  ['forward', 'Move forward', ['KeyW', 'ArrowUp']], ['back', 'Move back', ['KeyS', 'ArrowDown']],
  ['left', 'Move left', ['KeyA', 'ArrowLeft']], ['right', 'Move right', ['KeyD', 'ArrowRight']],
  ['jump', 'Jump', ['Space', '']], ['sprint', 'Sprint', ['ShiftLeft', '']],
  ['fire', 'Shoot / place build', ['Mouse0', '']], ['zoom', 'Zoom / aim', ['Mouse2', '']],
  ['reload', 'Reload', ['KeyR', '']], ['weapon1', 'Rifle', ['Digit1', '']], ['weapon2', 'Shotgun', ['Digit2', '']],
  ['wall', 'Build wall', ['KeyQ', 'Mouse4']], ['floor', 'Build floor', ['KeyF', '']], ['ramp', 'Build ramp', ['KeyE', 'Mouse3']],
  ['cone', 'Build cone', ['KeyC', '']], ['edit', 'Edit build', ['KeyG', '']],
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
  const m = {Mouse0: 'LMB', Mouse1: 'MMB', Mouse2: 'RMB', Mouse3: 'M4', Mouse4: 'M5', WheelUp: 'Wh↑', WheelDown: 'Wh↓', ShiftLeft: 'Shift', ShiftRight: 'RShift',
    ControlLeft: 'Ctrl', ControlRight: 'RCtrl', AltLeft: 'Alt', AltRight: 'RAlt', CapsLock: 'Caps', Space: 'Spc'};
  return m[c] || keyName(c);
}
function codeActions(code) { return ACTIONS.filter(([a]) => binds[a].includes(code)).map(([a]) => a); }
const pressed = new Set();
function held(a) { const b = binds[a]; return (b[0] && pressed.has(b[0])) || (b[1] && pressed.has(b[1])); }
let mouseDown = false, wantFire = false, capture = null;
function locked() { return document.pointerLockElement === canvas; }
function lockMouse() { try { const r = canvas.requestPointerLock(); if (r && r.catch) r.catch(() => {}); } catch (e) {} }
canvas.addEventListener('click', () => { if (G.mode !== 'menu' && !locked() && $('pause').classList.contains('hidden') && $('settings').classList.contains('hidden')) lockMouse(); });
document.addEventListener('pointerlockchange', () => {
  if (!locked() && (G.mode === 'practice' || G.mode === 'online') && !G.endShown && $('settings').classList.contains('hidden')) showPause();
});
document.addEventListener('mousemove', (e) => {
  if (!locked()) return;
  const k = 0.0022 * sens * (G.zoom ? zoomSens : 1);
  G.yaw -= e.movementX * k; G.pitch = Math.max(-1.45, Math.min(1.45, G.pitch - e.movementY * k * (invertY ? -1 : 1)));
});
function press(code) {
  if (capture) { finishCapture(code); return true; }
  const inGame = G.mode !== 'menu' && !G.endShown && $('pause').classList.contains('hidden') && $('settings').classList.contains('hidden');
  if (!inGame || (code.startsWith('Mouse') && !locked())) return false;
  const first = !pressed.has(code);
  pressed.add(code);
  const acts = codeActions(code);
  if (first) for (const a of acts) trigger(a);
  return acts.length > 0;
}
function release(code) { pressed.delete(code); }
function trigger(a) {
  if (a === 'fire') wantFire = true;
  else if (a === 'weapon1') selectWeapon(0); else if (a === 'weapon2') selectWeapon(1);
  else if (a === 'wall') selectBuild('w'); else if (a === 'floor') selectBuild('f');
  else if (a === 'ramp') selectBuild('r'); else if (a === 'cone') selectBuild('c');
  else if (a === 'edit') tryEdit(); else if (a === 'reload') startReload(G.weapon);
}
document.addEventListener('mousedown', (e) => {
  if (capture && e.button === 0 && e.target !== capture.btn) { finishCapture(null); return; }   // clicking elsewhere cancels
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
window.addEventListener('blur', () => { pressed.clear(); });
function selectWeapon(w) { G.weapon = w; G.buildKind = null; updateSlots(); }
function selectBuild(k) { G.buildKind = G.buildKind === k ? null : k; updateSlots(); }

// settings screen
let zoomSens = parseFloat(store.get('zoomSens', '0.55')) || 0.55, invertY = store.get('invertY', '0') === '1';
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
  $('hint').textContent = `Click to aim · Esc for menu · ${lab('edit')} edits your builds`;
  const both = (a) => [binds[a][0], binds[a][1]].filter(Boolean).map(keyName).join(' / ') || '—';
  $('keysLegend').innerHTML = ACTIONS.map(([a, label]) => `<div><b>${esc(both(a))}</b> ${esc(label)}</div>`).join('');
}
function openSettings(from) {
  G.settingsFrom = from; $(from).classList.add('hidden'); $('settings').classList.remove('hidden');
  $('sensNum').value = sens; $('sensInput').value = Math.min(4, sens); $('zoomInput').value = Math.round(zoomSens * 100); $('zoomVal').textContent = Math.round(zoomSens * 100) + '%';
  $('invertInput').checked = invertY; $('bindMsg').textContent = ''; renderBinds();
}
function closeSettings() { if (capture) finishCapture(null); $('settings').classList.add('hidden'); $(G.settingsFrom || 'menu').classList.remove('hidden'); }

// ---------------------------------------------------------------- physics
const R = 0.35, H = 1.8, STEP = 0.45, GRAV = 22, JUMP = 7.6, WALK = 5.6, SPRINT = 7.9;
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
  const sprint = held('sprint');
  const speed = (sprint && !G.zoom ? SPRINT : WALK) * (G.zoom ? 0.7 : 1);
  const tx = len ? mx / len * speed : 0, tz = len ? mz / len * speed : 0;
  const acc = G.onGround ? 14 : 4;
  G.vel[0] += (tx - G.vel[0]) * Math.min(1, acc * dt);
  G.vel[2] += (tz - G.vel[2]) * Math.min(1, acc * dt);
  if (held('jump') && G.onGround && !G.frozen && G.alive) { G.vel[1] = JUMP; G.onGround = false; }
  G.vel[1] -= GRAV * dt;
  const boxes = colliders();
  const steps = Math.max(1, Math.ceil(Math.max(Math.abs(G.vel[0]), Math.abs(G.vel[1]), Math.abs(G.vel[2])) * dt / 0.12));
  const h = dt / steps;
  G.onGround = false;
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
      if ((G.pos[1] <= sy + 0.06 && G.pos[1] >= sy - 0.9 && G.vel[1] <= 0.5) || (prevY >= sy - 0.06 && G.pos[1] < sy)) {
        G.pos[1] = sy; if (G.vel[1] < 0) G.vel[1] = 0; G.onGround = true;
      }
    }
    const lim = ARENA - 0.4;
    G.pos[0] = Math.max(-lim, Math.min(lim, G.pos[0])); G.pos[2] = Math.max(-lim, Math.min(lim, G.pos[2]));
  }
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

// ---------------------------------------------------------------- aiming + camera
function camVectors() {
  const cp = Math.cos(G.pitch);
  const f = [Math.sin(G.yaw) * cp, Math.sin(G.pitch), Math.cos(G.yaw) * cp];
  const r = [-Math.cos(G.yaw), 0, Math.sin(G.yaw)];
  return {f, r};
}
function worldRay(o, d, max, opts) {
  let best = max, kind = 'none', ref = null;
  if (d[1] < -1e-6) { const t = -o[1] / d[1]; if (t < best) { best = t; kind = 'ground'; } }
  for (const b of PROPS) { const t = rayBox(o, d, b, best); if (t !== null && t < best) { best = t; kind = 'prop'; } }
  for (const p of G.builds.values()) { const t = rayPiece(o, d, p, best); if (t !== null && t < best) { best = t; kind = 'build'; ref = p; } }
  if (opts && opts.target) { const r = rayPlayer(o, d, opts.target, best); if (r && r[0] < best) { best = r[0]; kind = 'player'; ref = r[1]; } }
  return {t: best, kind, ref};
}
const camPos = new THREE.Vector3();
function updateCamera() {
  const {f, r} = camVectors();
  const pivot = [G.pos[0], G.pos[1] + 1.62, G.pos[2]];
  const back = G.zoom ? 1.6 : 3.1, side = G.zoom ? 0.55 : 0.75;
  let want = [pivot[0] - f[0] * back + r[0] * side, pivot[1] - f[1] * back + 0.22, pivot[2] - f[2] * back + r[2] * side];
  const dv = [want[0] - pivot[0], want[1] - pivot[1], want[2] - pivot[2]], dl = Math.hypot(...dv);
  const dn = dv.map((a) => a / dl), hit = worldRay(pivot, dn, dl);
  if (hit.kind !== 'none' && hit.kind !== 'ground') { const t = Math.max(0.3, hit.t - 0.25); want = pivot.map((a, k) => a + dn[k] * t); }
  if (want[1] < 0.2) want[1] = 0.2;
  camPos.set(want[0], want[1], want[2]); camera.position.copy(camPos);
  camera.lookAt(pivot[0] + f[0] * 60, pivot[1] + f[1] * 60, pivot[2] + f[2] * 60);
  const fov = G.zoom ? 55 : 78; if (camera.fov !== fov) { camera.fov = fov; camera.updateProjectionMatrix(); }
}
function aimPoint() {
  const {f} = camVectors();
  const o = [camPos.x, camPos.y, camPos.z];
  const tgt = currentTargetPos();
  const hit = worldRay(o, f, 250, {target: tgt});
  return [o[0] + f[0] * hit.t, o[1] + f[1] * hit.t, o[2] + f[2] * hit.t];
}
function currentTargetPos() { return G.mode === 'practice' ? (dummy && dummy.alive ? dummy.pos : null) : (oppState && oppState.alive ? oppState.pos : null); }

// ---------------------------------------------------------------- building + editing
function buildTarget(k) {
  const ci = Math.floor(G.pos[0] / CELL), cj = Math.floor(G.pos[2] / CELL);
  const L = Math.max(0, Math.min(MAX_LEVEL, Math.floor((G.pos[1] + 0.6) / CELL)));
  const fx = Math.sin(G.yaw), fz = Math.cos(G.yaw);
  const dir = ((Math.round(Math.atan2(fx, fz) / (Math.PI / 2)) % 4) + 4) % 4;
  const ai = Math.floor((G.pos[0] + fx * 2.6) / CELL), aj = Math.floor((G.pos[2] + fz * 2.6) / CELL);
  const up = G.pitch > 0.45, down = G.pitch < -0.75;
  let p;
  if (k === 'w') {
    const l = Math.min(MAX_LEVEL, L + (G.pitch > 0.7 ? 1 : 0));
    p = dir === 0 ? {i: ci, j: cj + 1, o: 0} : dir === 2 ? {i: ci, j: cj, o: 0} : dir === 1 ? {i: ci + 1, j: cj, o: 1} : {i: ci, j: cj, o: 1};
    p.l = l;
  } else if (k === 'f') {
    p = down ? {i: ci, j: cj, l: L} : up ? {i: ci, j: cj, l: Math.min(MAX_LEVEL, L + 1)} : {i: ai, j: aj, l: L};
    p.o = 0;
  } else if (k === 'r') {
    p = down ? {i: ci, j: cj, l: L, o: dir} : {i: ai, j: aj, l: L, o: dir};
  } else {
    p = up ? {i: ci, j: cj, l: Math.min(MAX_LEVEL, L + 1)} : {i: ai, j: aj, l: L}; p.o = 0;
  }
  p.k = k; p.v = 0;
  const inside = k === 'w' ? (p.o === 0 ? p.i >= -GRID && p.i < GRID && p.j >= -GRID && p.j <= GRID : p.j >= -GRID && p.j < GRID && p.i >= -GRID && p.i <= GRID)
    : p.i >= -GRID && p.i < GRID && p.j >= -GRID && p.j < GRID;
  p.key = pieceKey(k, p.i, p.l, p.j, k === 'w' ? p.o : 0);
  p.ok = inside && !G.builds.has(p.key);
  return p;
}
let lastPlace = 0;
function updateGhost() {
  if (!G.buildKind || !G.alive) { if (ghost) { scene.remove(ghost); ghost = null; ghostKey = ''; } return null; }
  const t = buildTarget(G.buildKind), sig = t.key + t.ok + t.o;
  if (sig !== ghostKey) { if (ghost) scene.remove(ghost); ghost = pieceMesh(t, t.ok ? ghostOk : ghostBad); scene.add(ghost); ghostKey = sig; }
  return t;
}
function placeBuild(t) {
  if (!t || !t.ok) return;
  const now = performance.now() / 1000;
  if (now - lastPlace < 0.07) return;
  lastPlace = now;
  const piece = {key: t.key, k: t.k, i: t.i, l: t.l, j: t.j, o: t.o, v: 0, hp: BUILD_HP[t.k], owner: G.mySlot, pending: G.mode === 'online'};
  G.builds.set(t.key, piece); redraw(piece); ghostKey = '';
  if (G.mode === 'online') net.send({t: 'b', k: t.k, i: t.i, l: t.l, j: t.j, o: t.o, key: t.key});
}
function tryEdit() {
  const {f} = camVectors();
  const hit = worldRay([camPos.x, camPos.y, camPos.z], f, 12);
  if (hit.kind !== 'build' || !hit.ref || hit.ref.owner !== G.mySlot) { flashMsg('Aim at one of your builds to edit it'); return; }
  const p = hit.ref, n = EDITS[p.k];
  const v = ((p.k === 'r' ? p.o : p.v) + 1) % n;
  if (p.k === 'r') p.o = v; else p.v = v;
  redraw(p);
  if (G.mode === 'online') net.send({t: 'e', k: p.key, v});
}

// ---------------------------------------------------------------- weapons
const tracers = [];
function addTracer(a, b, color) {
  const g = new THREE.BufferGeometry().setFromPoints([new THREE.Vector3(...a), new THREE.Vector3(...b)]);
  const l = new THREE.Line(g, new THREE.LineBasicMaterial({color, transparent: true, opacity: 0.9}));
  scene.add(l); tracers.push({l, until: performance.now() + 90});
}
function startReload(w) {
  const now = performance.now() / 1000;
  if (G.reloadUntil[w] || G.ammo[w] >= WEAPONS[w].mag) return;
  G.reloadUntil[w] = now + WEAPONS[w].reload;
  if (G.mode === 'online') net.send({t: 'rl', w});
}
function tryFire() {
  const w = G.weapon, spec = WEAPONS[w], now = performance.now() / 1000;
  if (!G.alive || G.frozen || G.reloadUntil[w] || now - G.lastFire[w] < spec.interval) return;
  if (G.ammo[w] <= 0) { startReload(w); return; }
  G.lastFire[w] = now; G.ammo[w]--;
  const eye = [G.pos[0], G.pos[1] + EYE, G.pos[2]];
  const P = aimPoint();
  let d = [P[0] - eye[0], P[1] - eye[1], P[2] - eye[2]];
  let n = Math.hypot(...d);
  if (n < 0.5) { d = camVectors().f; n = 1; }
  d = d.map((a) => a / n);
  if (w === 0) {   // bloom: moving or hip-firing spreads the rifle a little
    const moving = Math.hypot(G.vel[0], G.vel[2]) > 1 || !G.onGround;
    const s = (G.zoom ? 0.006 : 0.018) + (moving ? 0.02 : 0);
    d = [d[0] + (Math.random() - 0.5) * s, d[1] + (Math.random() - 0.5) * s, d[2] + (Math.random() - 0.5) * s];
    n = Math.hypot(...d); d = d.map((a) => a / n);
  }
  const muzzle = [eye[0] + d[0] * 0.8, eye[1] + d[1] * 0.8 - 0.25, eye[2] + d[2] * 0.8];
  for (const pd of pelletDirs(d, spec.pellets)) {
    const hit = worldRay(eye, pd, spec.range, {target: currentTargetPos()});
    addTracer(muzzle, [eye[0] + pd[0] * hit.t, eye[1] + pd[1] * hit.t, eye[2] + pd[2] * hit.t], w ? 0xffe08a : 0xfff7c2);
  }
  G.pitch = Math.min(1.45, G.pitch + (w ? 0.03 : 0.006));
  if (G.mode === 'online') net.send({t: 'f', w, o: eye.map((a) => +a.toFixed(3)), d: d.map((a) => +a.toFixed(4))});
  else practiceShot(eye, d, w);
  if (G.ammo[w] <= 0) startReload(w);
}

// ---------------------------------------------------------------- practice mode (fully local)
function makeDummy() {
  dummy = {pos: [0, 0, 14], hp: 200, alive: true, t: 0, respawnAt: 0, model: makeAvatar(0xffa630, 'Practice bot'), kills: 0};
}
function practiceShot(o, d, w) {
  const spec = WEAPONS[w];
  let dmgTotal = 0, head = false;
  const hitsB = new Map();
  for (const pd of pelletDirs(d, spec.pellets)) {
    const hit = worldRay(o, pd, spec.range, {target: currentTargetPos()});
    if (hit.kind === 'player') { let dmg = spec.dmg * (hit.ref ? spec.head : 1); if (w === 1 && hit.t > 12) dmg *= Math.max(0.35, 1 - (hit.t - 12) / 30); dmgTotal += dmg; head = head || hit.ref; }
    else if (hit.kind === 'build') hitsB.set(hit.ref.key, (hitsB.get(hit.ref.key) || 0) + spec.struct);
  }
  for (const [k, dmg] of hitsB) { const p = G.builds.get(k); if (!p) continue; p.hp -= dmg; if (p.hp <= 0) removePiece(k); }
  if (dmgTotal > 0 && dummy && dummy.alive) {
    const dmg = Math.round(dmgTotal); dummy.hp -= dmg; hitmarker(dmg, head);
    if (dummy.hp <= 0) { dummy.alive = false; dummy.kills++; dummy.respawnAt = performance.now() + 2000; dummy.model.visible = false; feed('Eliminated the practice bot (' + dummy.kills + ')'); }
  }
}
function updateDummy(dt) {
  if (!dummy) return;
  if (!dummy.alive && performance.now() > dummy.respawnAt) { dummy.alive = true; dummy.hp = 200; dummy.model.visible = true; }
  dummy.t += dt;
  dummy.pos[0] = Math.sin(dummy.t * 0.9) * 7; dummy.pos[2] = 14 + Math.sin(dummy.t * 0.37) * 3;
  dummy.model.position.set(...dummy.pos);
  dummy.model.rotation.y = Math.atan2(G.pos[0] - dummy.pos[0], G.pos[2] - dummy.pos[2]);
  animateLegs(dummy.model, dummy.t * 8, 1);
}

// ---------------------------------------------------------------- networking
const net = {
  ws: null, room: '', token: '', seq: 0, rtt: 0.15, offset: null, want: false, retryUntil: 0, lastSend: 0,
  connect(mode, room) {
    this.want = true;
    const url = new URL('ws', location.href.replace(/[?#].*$/, '').replace(/[^/]*$/, '')).href.replace(/^http/, 'ws');
    const ws = new WebSocket(url);
    this.ws = ws;
    setNet('Connecting…');
    ws.onopen = () => {
      ws.send(JSON.stringify({t: 'hello', v: VERSION, mode, room, name: playerName(), token: this.token || undefined}));
    };
    ws.onmessage = (ev) => { if (ws === this.ws) { let m; try { m = JSON.parse(ev.data); } catch (e) { return; } onNet(m); } };
    ws.onclose = (ev) => {
      if (ws !== this.ws) return;
      this.ws = null;
      if (!this.want) return;
      if (ev.code === 1000 && ev.reason && !this.token) { menuError(ev.reason); return; }
      if (ev.code === 4000) { menuError('This match was opened in another tab.'); return; }
      if (!this.retryUntil) this.retryUntil = performance.now() + 45000;
      if (performance.now() > this.retryUntil) { menuError('Lost connection to the match.'); return; }
      setNet('Reconnecting…'); feed('Connection lost, reconnecting…');
      setTimeout(() => { if (this.want && !this.ws) this.connect('resume', this.room); }, 1200);
    };
  },
  send(m) { if (this.ws && this.ws.readyState === 1) this.ws.send(JSON.stringify(m)); },
  close() { this.want = false; this.token = ''; if (this.ws) { try { this.ws.close(1000); } catch (e) {} } this.ws = null; },
};
function playerName() { const n = ($('nameInput').value || '').replace(/[^A-Za-z0-9 _-]/g, '').trim().slice(0, 16) || 'Player'; store.set('name', n); return n; }
let lastPhase = null;
function onNet(m) {
  switch (m.t) {
    case 'welcome':
      net.room = m.room; net.token = m.token; net.retryUntil = 0;
      try { sessionStorage.setItem('bf.token.' + m.room, m.token); } catch (e) {}
      G.mySlot = m.you; me.traverse((o) => { if (o.material && o.material.color && o !== me.gun) {} });
      recolorMe(); clearBuilds();
      G.pos = m.p.slice(); G.yaw = m.yw; G.vel = [0, 0, 0];
      $('codeBox').textContent = m.room; $('roomInfo').classList.remove('hidden');
      history.replaceState(null, '', location.pathname + '?room=' + m.room + (qp.get('embed') ? '&embed=1' : ''));
      setNet('Connected'); enterGame('online');
      break;
    case 'b+': for (const b of m.b) setPiece(b); break;
    case 'bx': if (G.builds.get(m.k) && G.builds.get(m.k).pending) removePiece(m.k); break;
    case 'b-': for (const k of m.k) removePiece(k); break;
    case 'bh': { const p = G.builds.get(m.k); if (p) p.hp = m.hp; break; }
    case 'be': { const p = G.builds.get(m.k); if (p) { p.v = m.v; p.o = m.o; redraw(p); } break; }
    case 'reset': clearBuilds(); G.ammo = [30, 5]; G.reloadUntil = [0, 0]; G.hp = 100; G.shield = 100; G.alive = true; break;
    case 'fix': G.pos = m.p.slice(); G.vel = [0, 0, 0]; if (m.hard && typeof m.yw === 'number') { G.yaw = m.yw; G.pitch = 0; } break;
    case 's': onSnapshot(m); break;
    case 'ph': onPhase(m); break;
    case 'sh': {
      const d = m.d, o = m.o;
      for (const pd of pelletDirs(d, WEAPONS[m.w].pellets)) { const hit = worldRay(o, pd, WEAPONS[m.w].range, {target: G.pos}); addTracer(o, [o[0] + pd[0] * hit.t, o[1] + pd[1] * hit.t, o[2] + pd[2] * hit.t], 0xff9db8); }
      break;
    }
    case 'hit':
      if (m.by === G.mySlot) hitmarker(m.dmg, m.head);
      if (m.to === G.mySlot) { G.hp = m.hp; G.shield = m.sh; hurt(); }
      break;
    case 'ko': feed(m.to === G.mySlot ? 'You were eliminated.' : 'You eliminated your opponent!'); if (m.to === G.mySlot) G.alive = false; break;
    case 'err': menuOrFeed(m.m); break;
    case 'P': { const r = (performance.now() - m.c) / 1000; net.rtt = net.rtt * 0.7 + r * 0.3; break; }
  }
}
function onSnapshot(m) {
  const now = performance.now();
  if (net.offset === null) net.offset = m.tm - now; else net.offset = Math.max(net.offset * 0.98 + (m.tm - now) * 0.02, m.tm - now);
  for (const a of m.pl) {
    const [slot, x, y, z, yw, pt, w, hp, sh, alive, online, a0, a1] = a;
    if (slot === G.mySlot) { G.hp = hp; G.shield = sh; G.alive = !!alive; continue; }
    oppBuf.push({tm: m.tm, pos: [x, y, z], yaw: yw, pitch: pt, w, alive: !!alive, online: !!online, hp, sh});
    if (oppBuf.length > 40) oppBuf.shift();
  }
  if (!m.pl.some((a) => a[0] !== G.mySlot)) { oppBuf = []; oppState = null; if (opp) { scene.remove(opp); opp = null; } }
}
function onPhase(m) {
  G.phaseInfo = m;
  const meName = m.names[G.mySlot] || 'You', themName = m.names[1 - G.mySlot];
  if (themName && (!opp || opp.name !== themName)) { if (opp) scene.remove(opp); opp = makeAvatar(SLOT_COLORS[1 - G.mySlot], themName); opp.name = themName; }
  $('topinfo').innerHTML = `<span class="me">${esc(meName)} ${m.score[G.mySlot]}</span> &nbsp;–&nbsp; <span class="them">${m.score[1 - G.mySlot]} ${esc(themName || 'waiting…')}</span>`;
  G.frozen = m.ph === 'count' || m.ph === 'wait';
  if (m.ph !== lastPhase && m.note) feed(m.note);
  lastPhase = m.ph;
  if (m.ph === 'wait') banner('Waiting for opponent', 'Room code: ' + net.room + ' — press Esc to copy the invite link');
  else if (m.ph === 'count') { G.countEnd = performance.now() + m.in * 1000; }
  else if (m.ph === 'fight') { banner('FIGHT!', ''); setTimeout(() => { if (lastPhase === 'fight') banner('', ''); }, 1000); }
  if (m.ph === 'over') {
    const won = m.win === G.mySlot;
    banner(m.win === null ? 'Match ended' : won ? 'VICTORY!' : 'Defeated', m.note || '');
    $('endText').innerHTML = `${won ? 'You won the round!' : m.win === null ? 'Round over.' : 'You lost the round.'}<br><small>Score ${m.score[G.mySlot]} – ${m.score[1 - G.mySlot]}</small>` +
      (m.rm[G.mySlot] ? '<br><small>Waiting for your opponent to accept the rematch…</small>' : m.rm[1 - G.mySlot] ? '<br><small>Your opponent wants a rematch!</small>' : '');
    $('rematchBtn').disabled = !!m.rm[G.mySlot] || !m.online[1 - G.mySlot];
    showEnd(true);
  } else showEnd(false);
  if (!m.online[1 - G.mySlot] && themName && m.ph !== 'wait') feed(themName + ' disconnected — waiting for them to reconnect…');
}
function recolorMe() { scene.remove(me); me = makeAvatar(SLOT_COLORS[G.mySlot]); }
function sendInput(now) {
  if (G.mode !== 'online' || now - net.lastSend < 50) return;
  net.lastSend = now;
  net.send({t: 'i', s: ++net.seq, p: G.pos.map((a) => +a.toFixed(3)), yw: +G.yaw.toFixed(4), pt: +G.pitch.toFixed(4), w: G.buildKind ? 2 : G.weapon, r: +net.rtt.toFixed(3)});
  if (net.seq % 40 === 0) net.send({t: 'p', c: performance.now()});
}
function interpOpp() {
  if (!opp || !oppBuf.length) { oppState = null; return; }
  const renderT = performance.now() + (net.offset || 0) - 110;
  let a = oppBuf[0], b = oppBuf[oppBuf.length - 1];
  for (let n = 0; n < oppBuf.length - 1; n++) if (oppBuf[n].tm <= renderT && oppBuf[n + 1].tm >= renderT) { a = oppBuf[n]; b = oppBuf[n + 1]; break; }
  const span = b.tm - a.tm, k = span > 0 ? Math.max(0, Math.min(1, (renderT - a.tm) / span)) : 1;
  const pos = a.pos.map((v, i) => v + (b.pos[i] - v) * k);
  let dy = b.yaw - a.yaw; dy = Math.atan2(Math.sin(dy), Math.cos(dy));
  oppState = {pos, yaw: a.yaw + dy * k, alive: b.alive, online: b.online, w: b.w};
  const latest = oppBuf[oppBuf.length - 1];
  oppState.alive = latest.alive;
  opp.position.set(...pos); opp.rotation.y = oppState.yaw; opp.visible = oppState.alive;
  opp.gun.visible = oppState.w !== 2;
  const moved = a !== b ? Math.hypot(b.pos[0] - a.pos[0], b.pos[2] - a.pos[2]) : 0;
  animateLegs(opp, performance.now() / 90, moved > 0.05 ? 1 : 0);
}

// ---------------------------------------------------------------- hud
function esc(s) { return String(s).replace(/[&<>"']/g, (c) => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'}[c])); }
let msgTimer = 0;
function banner(a, b) { $('banner').innerHTML = esc(a) + (b ? '<small>' + esc(b) + '</small>' : ''); }
function feed(t) { const d = document.createElement('div'); d.textContent = t; $('feed').prepend(d); setTimeout(() => d.remove(), 5000); while ($('feed').children.length > 5) $('feed').lastChild.remove(); }
function flashMsg(t) { const now = performance.now(); if (now - msgTimer > 800) { feed(t); msgTimer = now; } }
function menuOrFeed(t) { if (G.mode === 'online') feed(t); else menuError(t); }
function setNet(t) { $('net').textContent = t; }
function hitmarker(dmg, head) {
  const h = $('hitmark'), n = $('dmgnum');
  h.className = 'on' + (head ? ' head' : ''); n.textContent = dmg; n.className = 'on' + (head ? ' head' : '');
  requestAnimationFrame(() => requestAnimationFrame(() => { h.className = head ? 'head' : ''; n.className = head ? 'head' : ''; }));
}
function hurt() { const e = $('hurt'); e.className = 'on'; requestAnimationFrame(() => requestAnimationFrame(() => { e.className = ''; })); }
function updateSlots() {
  for (const s of document.querySelectorAll('.slot')) {
    const k = s.dataset.s, on = G.buildKind ? k === G.buildKind : k === String(G.weapon);
    s.classList.toggle('on', on);
  }
}
function updateHud(now) {
  $('shieldBar').firstElementChild.style.width = G.shield + '%'; $('shieldBar').lastElementChild.textContent = G.shield;
  $('hpBar').firstElementChild.style.width = G.hp + '%'; $('hpBar').lastElementChild.textContent = G.hp;
  const w = G.weapon, rl = G.reloadUntil[w];
  $('ammo').innerHTML = G.buildKind ? '<small>BUILD</small>' : rl ? '<small>Reloading…</small>' : `${G.ammo[w]}<small> / ${WEAPONS[w].mag}</small>`;
  $('modeTag').textContent = G.buildKind ? {w: 'WALL', f: 'FLOOR', r: 'RAMP', c: 'CONE'}[G.buildKind] : WEAPONS[w].name.toUpperCase();
  if (G.mode === 'online') {
    $('net').textContent = net.ws ? `Ping ${Math.round(net.rtt * 1000)} ms · Room ${net.room}` : 'Reconnecting…';
    if (lastPhase === 'count' && G.countEnd) banner(String(Math.max(1, Math.ceil((G.countEnd - now) / 1000))), 'Get ready');
  }
}
function showEnd(on) { G.endShown = on; $('endPanel').classList.toggle('hidden', !on); if (on && locked()) document.exitPointerLock(); }
function animateLegs(model, t, amt) {
  const s = Math.sin(t) * 0.6 * amt;
  model.legL.rotation.x = s; model.legR.rotation.x = -s; model.armL.rotation.x = -s * 0.6;
}

// ---------------------------------------------------------------- menus
function menuError(t) { leaveToMenu(); $('menuMsg').textContent = t; }
function enterGame(mode) {
  G.mode = mode; $('menu').classList.add('hidden'); $('pause').classList.add('hidden'); $('hud').classList.remove('hidden');
  updateSlots();
  if (mode === 'practice') { $('topinfo').textContent = 'Practice — shoot the bot, build and edit freely'; setNet('Offline practice'); banner('', ''); }
  lockMouse();
}
function resetLocal(slot) {
  G.mySlot = slot; G.pos = slot ? [14, 0, 2] : [-14, 0, 2]; G.vel = [0, 0, 0]; G.yaw = slot ? -Math.PI / 2 : Math.PI / 2; G.pitch = 0;
  G.hp = 100; G.shield = 100; G.alive = true; G.ammo = [30, 5]; G.reloadUntil = [0, 0]; G.buildKind = null; G.weapon = 0; G.frozen = false;
  clearBuilds(); oppBuf = []; oppState = null; lastPhase = null;
  if (opp) { scene.remove(opp); opp = null; }
  if (dummy) { scene.remove(dummy.model); dummy = null; }
  recolorMe();
}
function leaveToMenu() {
  net.close(); resetLocal(0); G.mode = 'menu'; showEnd(false);
  $('hud').classList.add('hidden'); $('pause').classList.add('hidden'); $('menu').classList.remove('hidden'); $('roomInfo').classList.add('hidden');
  if (locked()) document.exitPointerLock();
  history.replaceState(null, '', location.pathname + (qp.get('embed') ? '?embed=1' : ''));
}
function showPause() { if (G.mode === 'menu') return; $('pause').classList.remove('hidden'); $('pauseMsg').textContent = ''; }
$('practiceBtn').onclick = () => { $('menuMsg').textContent = ''; resetLocal(0); makeDummy(); enterGame('practice'); };
$('createBtn').onclick = () => { $('menuMsg').textContent = ''; resetLocal(0); net.token = ''; net.connect('create', ''); };
$('joinBtn').onclick = () => {
  const code = ($('codeInput').value || '').toUpperCase().trim();
  if (!/^[A-Z0-9]{6}$/.test(code)) { $('menuMsg').textContent = 'Enter the 6-character room code.'; return; }
  $('menuMsg').textContent = ''; resetLocal(1);
  let tok = ''; try { tok = sessionStorage.getItem('bf.token.' + code) || ''; } catch (e) {}
  net.token = tok; net.room = code; net.connect('join', code);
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

// ---------------------------------------------------------------- main loop
function resize() { const w = window.innerWidth, h = window.innerHeight; renderer.setSize(w, h, false); camera.aspect = w / h; camera.updateProjectionMatrix(); }
window.addEventListener('resize', resize); resize();
let last = performance.now();
function frame(now) {
  requestAnimationFrame(frame);
  const dt = Math.min(0.05, (now - last) / 1000); last = now;
  if (G.mode !== 'menu') {
    const t = now / 1000;
    for (let w = 0; w < 2; w++) if (G.reloadUntil[w] && t >= G.reloadUntil[w]) { G.reloadUntil[w] = 0; G.ammo[w] = WEAPONS[w].mag; }
    stepPhysics(dt);
    const target = updateGhost();
    mouseDown = locked() && held('fire'); G.zoom = locked() && held('zoom');
    if (locked() && G.alive && !G.frozen) {
      if (G.buildKind) { if (mouseDown) placeBuild(target); }
      else if (wantFire || (mouseDown && WEAPONS[G.weapon].auto)) tryFire();
    }
    wantFire = false;
    if (G.mode === 'practice') updateDummy(dt); else { interpOpp(); sendInput(now); }
    me.position.set(...G.pos); me.rotation.y = G.yaw; me.visible = G.alive;
    me.gun.visible = !G.buildKind;
    animateLegs(me, now / 90, Math.hypot(G.vel[0], G.vel[2]) > 0.5 && G.onGround ? 1 : 0);
    updateCamera(); updateHud(now);
    for (let n = tracers.length - 1; n >= 0; n--) if (now > tracers[n].until) { scene.remove(tracers[n].l); tracers[n].l.geometry.dispose(); tracers.splice(n, 1); }
  } else {
    const t = now / 4000; camera.position.set(Math.cos(t) * 40, 18, Math.sin(t) * 40); camera.lookAt(0, 2, 0);
  }
  renderer.render(scene, camera);
}
refreshBindLabels();
requestAnimationFrame(frame);

// small read-only hook for automated tests / debugging
window.__bf = {G, net, binds: () => binds, held, aimAt(pos) { const eye = [G.pos[0], G.pos[1] + EYE, G.pos[2]]; const dx = pos[0] - eye[0], dy = pos[1] - eye[1], dz = pos[2] - eye[2]; G.yaw = Math.atan2(dx, dz); G.pitch = Math.atan2(dy, Math.hypot(dx, dz)); },
  opp: () => oppState, fire: tryFire, build(k) { G.buildKind = k; updateCamera(); placeBuild(buildTarget(k)); G.buildKind = null; }, edit: tryEdit, select: selectWeapon, dummy: () => dummy};
})();
