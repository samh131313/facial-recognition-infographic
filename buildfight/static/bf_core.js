/* Build Fight shared rules: must stay identical to bf_server.py. */
(function (root) {
'use strict';
const VERSION = 3, CELL = 4, GRID = 12, ARENA = CELL * GRID, MAX_LEVEL = 9, EYE = 1.6, HALF = 0.1, SHELL = 0.3;
const WEAPONS = [
  {name: 'Rifle', interval: 0.18, mag: 30, reload: 2.0, range: 130, dmg: 24, head: 1.5, struct: 30, pellets: null, auto: true},
  {name: 'Pump', interval: 0.85, mag: 5, reload: 2.6, range: 45, dmg: 11, head: 1.5, struct: 12, auto: false,
   pellets: [[0, 0], [3, 0], [-3, 0], [0, 3], [0, -3], [2.2, 2.2], [-2.2, 2.2], [2.2, -2.2], [-2.2, -2.2]]},
];
const BUILD_HP = {w: 150, f: 140, r: 140, c: 140};
// New pieces start at BUILD_START of full health and fill up over BUILD_TIME seconds.
const BUILD_START = 0.1, BUILD_TIME = 3.0;
const EDIT_MAX = {w: 510, f: 14, r: 3, c: 2};
const PROPS = [[-7.5, 0, -9, -5, 2.5, -6.5], [5, 0, 6.5, 7.5, 2.5, 9], [-1.5, 0, -1.5, 1.5, 1.6, 1.5],
  [-20, 0, 8, -17, 3, 11], [17, 0, -11, 20, 3, -8]];

function pieceKey(k, i, l, j, o) { return k === 'w' ? `${k}:${i}:${l}:${j}:${o}` : `${k}:${i}:${l}:${j}`; }
function maskRects(mask, cols, rows, size) {
  const out = [], t = size / cols, h = size / rows;
  for (let r = 0; r < rows; r++) {
    let c = 0;
    while (c < cols) {
      if (mask >> (r * cols + c) & 1) { c++; continue; }
      const c0 = c;
      while (c < cols && !(mask >> (r * cols + c) & 1)) c++;
      out.push([c0 * t, c * t, r * h, (r + 1) * h]);
    }
  }
  return out;
}
function pieceBoxes(p) {
  const out = [];
  if (p.k === 'w') {
    for (const [u0, u1, v0, v1] of maskRects(p.v, 3, 3, CELL)) {
      const y0 = p.l * CELL + v0, y1 = p.l * CELL + v1;
      if (p.o === 0) out.push([p.i * CELL + u0, y0, p.j * CELL - HALF, p.i * CELL + u1, y1, p.j * CELL + HALF]);
      else out.push([p.i * CELL - HALF, y0, p.j * CELL + u0, p.i * CELL + HALF, y1, p.j * CELL + u1]);
    }
  } else if (p.k === 'f') {
    for (const [a0, a1, b0, b1] of maskRects(p.v, 2, 2, CELL))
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
root.BFCore = {VERSION, CELL, GRID, ARENA, MAX_LEVEL, EYE, HALF, SHELL, WEAPONS, BUILD_HP, BUILD_START, BUILD_TIME, EDIT_MAX, PROPS,
  pieceKey, maskRects, pieceBoxes, surfaceHeight, rayBox, rayPiece, rayPlayer, pelletDirs};
})(typeof window !== 'undefined' ? window : globalThis);
