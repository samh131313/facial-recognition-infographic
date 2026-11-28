/* Build Fight art + audio. Everything here is original and generated in code (no external assets). */
(function (root) {
'use strict';
const {CELL, ARENA, PROPS, maskRects, pieceBoxes} = root.BFCore;

// ---------------------------------------------------------------- materials
const gradient = (() => {
  const t = new THREE.DataTexture(new Uint8Array([90, 90, 90, 255, 170, 170, 170, 255, 235, 235, 235, 255, 255, 255, 255, 255]), 4, 1);
  t.minFilter = t.magFilter = THREE.NearestFilter; t.needsUpdate = true; return t;
})();
function toon(color, extra) { return new THREE.MeshToonMaterial(Object.assign({color, gradientMap: gradient}, extra || {})); }
const OUTLINE = new THREE.MeshBasicMaterial({color: 0x15121f, side: THREE.BackSide});
function outline(mesh, s) {
  const o = new THREE.Mesh(mesh.geometry, OUTLINE); o.scale.setScalar(s || 1.07); o.castShadow = false; mesh.add(o); return mesh;
}
function canvasTex(w, h, draw, repeat) {
  const c = document.createElement('canvas'); c.width = w; c.height = h; draw(c.getContext('2d'), w, h);
  const t = new THREE.CanvasTexture(c); t.colorSpace = THREE.SRGBColorSpace; t.anisotropy = 4;
  if (repeat) { t.wrapS = t.wrapT = THREE.RepeatWrapping; t.repeat.set(repeat[0], repeat[1]); }
  return t;
}
function rand(seed) { let s = seed >>> 0; return () => { s = (s * 1664525 + 1013904223) >>> 0; return s / 4294967296; }; }

const woodTex = canvasTex(128, 128, (g, w, h) => {
  const r = rand(7);
  for (let row = 0; row < 4; row++) {
    const y = row * 32, base = [[226, 160, 92], [214, 146, 80], [233, 171, 103], [220, 152, 86]][row];
    g.fillStyle = `rgb(${base})`; g.fillRect(0, y, w, 32);
    for (let n = 0; n < 9; n++) { g.strokeStyle = `rgba(150,90,40,${0.15 + r() * 0.2})`; g.lineWidth = 1; g.beginPath(); const yy = y + 4 + r() * 24; g.moveTo(0, yy); g.bezierCurveTo(40, yy + r() * 6 - 3, 90, yy + r() * 6 - 3, 128, yy); g.stroke(); }
    g.fillStyle = 'rgba(255,240,210,.35)'; g.fillRect(0, y + 2, w, 3);
    g.fillStyle = '#7a4520'; g.fillRect(0, y + 30, w, 2);
    const seam = (row * 47 + 20) % 110 + 9; g.fillRect(seam, y, 2, 30);
    g.fillStyle = '#5b5f66'; for (const x of [6, seam - 6, seam + 8, 120]) { g.beginPath(); g.arc(x, y + 16, 2.2, 0, 7); g.fill(); }
  }
  g.strokeStyle = '#6b3a17'; g.lineWidth = 6; g.strokeRect(3, 3, w - 6, h - 6);
});
const crateTex = canvasTex(64, 64, (g) => {
  g.fillStyle = '#f0a43c'; g.fillRect(0, 0, 64, 64); g.fillStyle = '#d98a26'; for (let y = 0; y < 64; y += 16) g.fillRect(0, y + 14, 64, 2);
  g.strokeStyle = '#8c4f12'; g.lineWidth = 6; g.strokeRect(3, 3, 58, 58); g.lineWidth = 5; g.beginPath(); g.moveTo(6, 6); g.lineTo(58, 58); g.stroke();
  g.fillStyle = '#c9ccd3'; for (const [x, y] of [[3, 3], [53, 3], [3, 53], [53, 53]]) g.fillRect(x, y, 8, 8);
});
const grassTex = canvasTex(256, 256, (g, w, h) => {
  const r = rand(3);
  for (let y = 0; y < 2; y++) for (let x = 0; x < 2; x++) { g.fillStyle = (x + y) % 2 ? '#62cf58' : '#58c34f'; g.fillRect(x * 128, y * 128, 128, 128); }
  for (let n = 0; n < 1600; n++) { const c = r(); g.fillStyle = c < 0.5 ? 'rgba(120,230,100,.55)' : 'rgba(60,150,55,.45)'; g.fillRect(r() * w | 0, r() * h | 0, 2, 3); }
  for (let n = 0; n < 40; n++) { g.fillStyle = ['#fff7a8', '#ffffff', '#ffb3d1'][n % 3]; const x = r() * w, y = r() * h; g.beginPath(); g.arc(x, y, 1.6, 0, 7); g.fill(); }
}, [ARENA * 2 / 8, ARENA * 2 / 8]);
const roundSprite = canvasTex(64, 64, (g) => { const gr = g.createRadialGradient(32, 32, 0, 32, 32, 32); gr.addColorStop(0, 'rgba(255,255,255,1)'); gr.addColorStop(0.45, 'rgba(255,255,255,.8)'); gr.addColorStop(1, 'rgba(255,255,255,0)'); g.fillStyle = gr; g.fillRect(0, 0, 64, 64); });
const flashTex = canvasTex(128, 128, (g) => {
  g.translate(64, 64);
  for (let n = 0; n < 8; n++) { g.rotate(Math.PI / 4); const gr = g.createLinearGradient(0, 0, 0, -60); gr.addColorStop(0, 'rgba(255,250,200,1)'); gr.addColorStop(1, 'rgba(255,160,40,0)'); g.fillStyle = gr; g.beginPath(); g.moveTo(-7, 0); g.lineTo(0, n % 2 ? -60 : -38); g.lineTo(7, 0); g.fill(); }
  const gr = g.createRadialGradient(0, 0, 0, 0, 0, 26); gr.addColorStop(0, 'rgba(255,255,240,1)'); gr.addColorStop(1, 'rgba(255,200,80,0)'); g.fillStyle = gr; g.beginPath(); g.arc(0, 0, 26, 0, 7); g.fill();
});

// ---------------------------------------------------------------- world
// merge many static meshes into one mesh per material (far fewer draw calls)
function bake(group, into) {
  group.updateMatrixWorld(true);
  const buckets = new Map();
  group.traverse((o) => {
    if (!o.isMesh) return;
    const g = o.geometry.index ? o.geometry.toNonIndexed() : o.geometry.clone();
    g.applyMatrix4(o.matrixWorld);
    const key = o.material.uuid + (o.castShadow ? 's' : '') + (o.receiveShadow ? 'r' : '');
    if (!buckets.has(key)) buckets.set(key, {mat: o.material, cast: o.castShadow, recv: o.receiveShadow, geos: []});
    buckets.get(key).geos.push(g);
  });
  for (const b of buckets.values()) {
    let n = 0; for (const g of b.geos) n += g.attributes.position.count;
    const pos = new Float32Array(n * 3), nor = new Float32Array(n * 3); let off = 0;
    for (const g of b.geos) { pos.set(g.attributes.position.array, off * 3); nor.set(g.attributes.normal.array, off * 3); off += g.attributes.position.count; g.dispose(); }
    const geo = new THREE.BufferGeometry(); geo.setAttribute('position', new THREE.BufferAttribute(pos, 3)); geo.setAttribute('normal', new THREE.BufferAttribute(nor, 3)); geo.computeBoundingSphere();
    const m = new THREE.Mesh(geo, b.mat); m.castShadow = b.cast; m.receiveShadow = b.recv; into.add(m);
  }
}
function createWorld(scene, renderer) {
  renderer.shadowMap.enabled = true; renderer.shadowMap.type = THREE.PCFSoftShadowMap;
  scene.fog = new THREE.Fog(0xbfe8ff, 120, 420);
  const sky = new THREE.Mesh(new THREE.SphereGeometry(500, 32, 16), new THREE.ShaderMaterial({
    side: THREE.BackSide, depthWrite: false, fog: false,
    uniforms: {top: {value: new THREE.Color(0x1f7cff)}, mid: {value: new THREE.Color(0x6cc4ff)}, bottom: {value: new THREE.Color(0xd8f3ff)}},
    vertexShader: 'varying vec3 vP; void main(){ vP = normalize(position); gl_Position = projectionMatrix * modelViewMatrix * vec4(position,1.0); }',
    fragmentShader: 'uniform vec3 top; uniform vec3 mid; uniform vec3 bottom; varying vec3 vP; void main(){ float h = vP.y; vec3 c = h > 0.0 ? mix(mid, top, smoothstep(0.0, 0.55, h)) : mid; c = mix(bottom, c, smoothstep(-0.05, 0.18, h)); gl_FragColor = vec4(c,1.0);\n#include <colorspace_fragment>\n}',
  }));
  scene.add(sky);
  const deco = new THREE.Group();
  scene.add(new THREE.HemisphereLight(0xcfeeff, 0x5b8f3a, 1.15));
  const sun = new THREE.DirectionalLight(0xfff0d0, 2.1);
  sun.position.set(40, 80, 25); sun.castShadow = true;
  sun.shadow.mapSize.set(2048, 2048); sun.shadow.bias = -0.0008; sun.shadow.normalBias = 0.09;
  const sc = sun.shadow.camera; sc.left = -45; sc.right = 45; sc.top = 45; sc.bottom = -45; sc.near = 10; sc.far = 220;
  scene.add(sun); scene.add(sun.target);

  // arena ground (checker matches the 4m build grid) + outer meadow
  const ground = new THREE.Mesh(new THREE.PlaneGeometry(ARENA * 2, ARENA * 2), toon(0xffffff, {map: grassTex}));
  ground.rotation.x = -Math.PI / 2; ground.receiveShadow = true; scene.add(ground);
  const meadow = new THREE.Mesh(new THREE.CircleGeometry(460, 48), toon(0x4fb04a));
  meadow.rotation.x = -Math.PI / 2; meadow.position.y = -0.06; meadow.receiveShadow = true; scene.add(meadow);
  // path ring around arena
  const ring = new THREE.Mesh(new THREE.RingGeometry(ARENA * 1.43, ARENA * 1.52, 64, 1), toon(0xe7d49b));
  ring.rotation.x = -Math.PI / 2; ring.position.y = -0.03; scene.add(ring);

  // arena border: low stone wall, posts with glowing caps, and a faint energy fence
  const stone = toon(0xb8bcc8), stoneDark = toon(0x8d93a3), glow = new THREE.MeshBasicMaterial({color: 0x7fe3ff});
  // energy fence: bright at the base, fading out with height, faint vertical bands
  const fenceTex = canvasTex(64, 128, (g, w, h) => {
    const gr = g.createLinearGradient(0, 0, 0, h); gr.addColorStop(0, 'rgba(255,255,255,0)'); gr.addColorStop(0.7, 'rgba(255,255,255,.35)'); gr.addColorStop(1, 'rgba(255,255,255,.9)');
    g.fillStyle = gr; g.fillRect(0, 0, w, h); g.fillStyle = 'rgba(255,255,255,.25)'; g.fillRect(0, 0, 3, h);
  });
  fenceTex.wrapS = THREE.RepeatWrapping; fenceTex.repeat.set(24, 1);
  const fence = new THREE.MeshBasicMaterial({color: 0x63d0ff, map: fenceTex, transparent: true, opacity: 0.55, side: THREE.DoubleSide, depthWrite: false, fog: false});
  for (let s = 0; s < 4; s++) {
    const horiz = s % 2 === 0, sign = s < 2 ? 1 : -1, off = ARENA + 0.6;
    const wall = new THREE.Mesh(new THREE.BoxGeometry(horiz ? ARENA * 2 + 2.4 : 1.2, 0.9, horiz ? 1.2 : ARENA * 2 + 2.4), stone);
    wall.position.set(horiz ? 0 : sign * off, 0.45, horiz ? sign * off : 0); wall.castShadow = wall.receiveShadow = true; deco.add(wall);
    const f = new THREE.Mesh(new THREE.PlaneGeometry(ARENA * 2, 7), fence);
    f.position.set(horiz ? 0 : sign * ARENA, 3.5, horiz ? sign * ARENA : 0); f.rotation.y = horiz ? 0 : Math.PI / 2; scene.add(f);
    for (let n = -ARENA; n <= ARENA; n += 8) {
      const post = new THREE.Mesh(new THREE.BoxGeometry(1.4, 2.2, 1.4), stoneDark);
      post.position.set(horiz ? n : sign * off, 1.1, horiz ? sign * off : n); post.castShadow = true; deco.add(post);
      const cap = new THREE.Mesh(new THREE.BoxGeometry(0.9, 0.25, 0.9), glow); cap.position.set(post.position.x, 2.32, post.position.z); deco.add(cap);
    }
  }
  // crates (same boxes the server uses for bullets)
  const crateMat = toon(0xffffff, {map: crateTex});
  for (const b of PROPS) {
    const m = new THREE.Mesh(new THREE.BoxGeometry(b[3] - b[0], b[4] - b[1], b[5] - b[2]), crateMat);
    m.position.set((b[0] + b[3]) / 2, (b[1] + b[4]) / 2, (b[2] + b[5]) / 2); m.castShadow = m.receiveShadow = true; scene.add(m);
  }
  // scenery: rolling hills, trees, rocks, mountains
  const r = rand(11);
  const hillMats = [toon(0x58c050), toon(0x4cae47), toon(0x67cc5c)];
  for (let n = 0; n < 26; n++) {
    const a = n / 26 * Math.PI * 2 + r() * 0.2, d = 150 + r() * 120, s = 25 + r() * 35;
    const h = new THREE.Mesh(new THREE.SphereGeometry(1, 10, 6), hillMats[n % 3]); h.scale.set(s * 1.6, s * (0.35 + r() * 0.3), s * 1.4);
    h.position.set(Math.cos(a) * d, -2, Math.sin(a) * d); deco.add(h);
  }
  const mtn = toon(0x7d8fb8), snow = toon(0xf4f8ff);
  for (let n = 0; n < 12; n++) {
    const a = n / 12 * Math.PI * 2 + 0.3, d = 330 + r() * 60, hgt = 90 + r() * 80;
    const m = new THREE.Mesh(new THREE.ConeGeometry(hgt * 0.7, hgt, 6), mtn); m.position.set(Math.cos(a) * d, hgt / 2 - 8, Math.sin(a) * d); deco.add(m);
    const c = new THREE.Mesh(new THREE.ConeGeometry(hgt * 0.21, hgt * 0.3, 6), snow); c.position.set(m.position.x, hgt - 8 - hgt * 0.15 + 0.5, m.position.z); deco.add(c);
  }
  const trunk = toon(0x8a5530), leaf = [toon(0x2fb36b), toon(0x3fc779), toon(0x24995a)], pine = toon(0x1f8a55);
  for (let n = 0; n < 70; n++) {
    const a = r() * Math.PI * 2, d = 64 + r() * 70, g = new THREE.Group(); g.position.set(Math.cos(a) * d, 0, Math.sin(a) * d);
    const s = 0.8 + r() * 0.8; g.scale.setScalar(s);
    const t = new THREE.Mesh(new THREE.CylinderGeometry(0.35, 0.5, 3, 7), trunk); t.position.y = 1.5; t.castShadow = true; g.add(t);
    if (n % 3 === 0) { for (let k = 0; k < 3; k++) { const c = new THREE.Mesh(new THREE.ConeGeometry(2.4 - k * 0.6, 2.8, 8), pine); c.position.y = 3.6 + k * 1.5; c.castShadow = true; g.add(c); } }
    else { const b = new THREE.Mesh(new THREE.IcosahedronGeometry(2.4, 1), leaf[n % 3]); b.position.y = 4.6; b.castShadow = true; g.add(b); const b2 = new THREE.Mesh(new THREE.IcosahedronGeometry(1.6, 1), leaf[(n + 1) % 3]); b2.position.set(1.4, 3.9, 0.6); g.add(b2); }
    deco.add(g);
  }
  const rock = toon(0x9aa0ad);
  for (let n = 0; n < 30; n++) { const a = r() * Math.PI * 2, d = 58 + r() * 50, m = new THREE.Mesh(new THREE.DodecahedronGeometry(0.8 + r() * 1.6, 0), rock); m.position.set(Math.cos(a) * d, 0.3, Math.sin(a) * d); m.rotation.set(r() * 3, r() * 3, 0); m.castShadow = true; deco.add(m); }
  // clouds
  const cloudSrc = new THREE.Group(), cloudMat = toon(0xffffff, {emissive: 0x9fb8d8, emissiveIntensity: 0.35});
  for (let n = 0; n < 16; n++) {
    const c = new THREE.Group(), a = n / 16 * Math.PI * 2 + r(), d = 120 + r() * 160;
    for (let k = 0; k < 5; k++) { const p = new THREE.Mesh(new THREE.IcosahedronGeometry(5 + r() * 6, 1), cloudMat); p.position.set(k * 7 - 14 + r() * 3, r() * 3, r() * 6 - 3); p.scale.y = 0.55; c.add(p); }
    c.position.set(Math.cos(a) * d, 60 + r() * 40, Math.sin(a) * d); c.scale.setScalar(0.9 + r() * 0.8); cloudSrc.add(c);
  }
  bake(deco, scene);
  const clouds = new THREE.Group(); bake(cloudSrc, clouds); scene.add(clouds);
  const quality = {high: [2048, THREE.PCFSoftShadowMap], medium: [1024, THREE.PCFShadowMap], low: [0, null]};
  return {sun, setQuality(q) {
    const [size, type] = quality[q] || quality.high;
    sun.castShadow = size > 0; renderer.shadowMap.enabled = size > 0; if (type) renderer.shadowMap.type = type;
    if (size && sun.shadow.mapSize.x !== size) { sun.shadow.mapSize.set(size, size); if (sun.shadow.map) { sun.shadow.map.dispose(); sun.shadow.map = null; } }
    scene.traverse((o) => { if (o.material) for (const m of [].concat(o.material)) m.needsUpdate = true; });
  }, update(dt, focus) {
    clouds.rotation.y += dt * 0.004;
    sun.position.set(focus[0] + 40, 80, focus[2] + 25); sun.target.position.set(focus[0], 0, focus[2]); sun.target.updateMatrixWorld();
  }};
}

// ---------------------------------------------------------------- weapons
function makeRifle() {
  const g = new THREE.Group(), dark = toon(0x2c2f3a), metal = toon(0x5b6070), accent = toon(0x3f8cff);
  const add = (geo, mat, x, y, z, rx) => { const m = outline(new THREE.Mesh(geo, mat), 1.12); m.position.set(x, y, z); if (rx) m.rotation.x = rx; m.castShadow = true; g.add(m); return m; };
  add(new THREE.BoxGeometry(0.08, 0.11, 0.46), dark, 0, 0, 0.05);
  add(new THREE.BoxGeometry(0.075, 0.08, 0.26), accent, 0, -0.005, 0.38);
  add(new THREE.CylinderGeometry(0.018, 0.018, 0.22, 8), metal, 0, 0.01, 0.6, Math.PI / 2);
  add(new THREE.BoxGeometry(0.055, 0.15, 0.08), dark, 0, -0.11, 0.12, 0.25);
  add(new THREE.BoxGeometry(0.05, 0.12, 0.06), dark, 0, -0.1, -0.08, -0.3);
  add(new THREE.BoxGeometry(0.065, 0.1, 0.22), accent, 0, -0.01, -0.28);
  add(new THREE.CylinderGeometry(0.03, 0.03, 0.18, 10), metal, 0, 0.085, 0.06, Math.PI / 2);
  const muzzle = new THREE.Object3D(); muzzle.position.set(0, 0.01, 0.73); g.add(muzzle); g.userData.muzzle = muzzle;
  return g;
}
function makePump() {
  const g = new THREE.Group(), dark = toon(0x33303a), wood = toon(0xb06a35), gold = toon(0xffc24a);
  const add = (geo, mat, x, y, z, rx) => { const m = outline(new THREE.Mesh(geo, mat), 1.12); m.position.set(x, y, z); if (rx) m.rotation.x = rx; m.castShadow = true; g.add(m); return m; };
  add(new THREE.BoxGeometry(0.085, 0.12, 0.26), dark, 0, 0, 0.02);
  add(new THREE.CylinderGeometry(0.028, 0.028, 0.6, 10), dark, 0, 0.025, 0.42, Math.PI / 2);
  add(new THREE.CylinderGeometry(0.022, 0.022, 0.42, 8), dark, 0, -0.035, 0.36, Math.PI / 2);
  g.userData.pump = add(new THREE.BoxGeometry(0.075, 0.07, 0.18), wood, 0, -0.035, 0.34);
  add(new THREE.BoxGeometry(0.07, 0.13, 0.3), wood, 0, -0.03, -0.26, -0.12);
  add(new THREE.BoxGeometry(0.09, 0.02, 0.1), gold, 0, 0.07, 0.02);
  const muzzle = new THREE.Object3D(); muzzle.position.set(0, 0.025, 0.73); g.add(muzzle); g.userData.muzzle = muzzle;
  return g;
}

// ---------------------------------------------------------------- character rig
const PALETTES = [
  {jacket: 0x2f7dff, pants: 0x2b2f45, skin: 0xffc99c, hair: 0x4a2c1a, accent: 0xffd23f, pack: 0x1f5bc2},
  {jacket: 0xff4f8b, pants: 0x3a2446, skin: 0xf1b184, hair: 0x221a2e, accent: 0x55e0ff, pack: 0xc23468},
  {jacket: 0xff9a2a, pants: 0x35303f, skin: 0xe8b08a, hair: 0x6b3a1c, accent: 0x9b6bff, pack: 0xc36d12},
];
function makeCharacter(pal, name) {
  const root = new THREE.Group(), mats = {};
  for (const k of Object.keys(pal)) mats[k] = toon(pal[k]);
  const part = (parent, geo, mat, x, y, z, ol) => { const m = new THREE.Mesh(geo, mat); m.position.set(x, y, z); m.castShadow = true; if (ol !== false) outline(m, ol || 1.08); parent.add(m); return m; };
  const grp = (parent, x, y, z) => { const g = new THREE.Group(); g.position.set(x, y, z); parent.add(g); return g; };
  const hips = grp(root, 0, 0.94, 0);
  part(hips, new THREE.BoxGeometry(0.4, 0.2, 0.26), mats.pants, 0, 0, 0);
  const legs = [-1, 1].map((s) => {
    const hip = grp(hips, s * 0.11, -0.04, 0);
    part(hip, new THREE.CapsuleGeometry(0.085, 0.28, 4, 8), mats.pants, 0, -0.21, 0);
    const knee = grp(hip, 0, -0.43, 0);
    part(knee, new THREE.CapsuleGeometry(0.075, 0.27, 4, 8), mats.pants, 0, -0.19, 0);
    part(knee, new THREE.BoxGeometry(0.15, 0.11, 0.27), mats.hair, 0, -0.42, 0.04);
    return {hip, knee};
  });
  const torso = grp(hips, 0, 0.06, 0);
  const chest = part(torso, new THREE.CapsuleGeometry(0.2, 0.24, 4, 10), mats.jacket, 0, 0.3, 0); chest.scale.set(1.2, 1, 0.78);
  part(torso, new THREE.BoxGeometry(0.42, 0.05, 0.27), mats.accent, 0, 0.12, 0);
  const pack = part(torso, new THREE.CapsuleGeometry(0.12, 0.14, 4, 10), mats.pack, 0, 0.33, -0.19); pack.scale.set(1.05, 1, 0.62);
  part(torso, new THREE.BoxGeometry(0.2, 0.07, 0.05), mats.accent, 0, 0.28, -0.27, false);
  for (const s of [-1, 1]) { const strap = part(torso, new THREE.BoxGeometry(0.05, 0.42, 0.04), mats.accent, s * 0.12, 0.36, 0.17, false); strap.rotation.x = -0.12; }
  const neck = grp(torso, 0, 0.6, 0);
  const head = grp(neck, 0, 0, 0);
  part(head, new THREE.SphereGeometry(0.17, 16, 12), mats.skin, 0, 0.14, 0, 1.06);
  const hair = part(head, new THREE.SphereGeometry(0.18, 16, 10, 0, Math.PI * 2, 0, Math.PI * 0.55), mats.hair, 0, 0.16, -0.01, false); hair.scale.set(1.02, 1, 1.04);
  const cap = part(head, new THREE.SphereGeometry(0.19, 16, 8, 0, Math.PI * 2, 0, Math.PI * 0.45), mats.pack, 0, 0.17, -0.005, false); cap.scale.set(1.02, 1.05, 1.06);
  const brim = part(head, new THREE.BoxGeometry(0.26, 0.025, 0.14), mats.pack, 0, 0.215, 0.2, false); brim.rotation.x = 0.12;
  part(head, new THREE.SphereGeometry(0.035, 8, 6), mats.accent, 0, 0.36, 0, false);
  const eyeMat = toon(0x1b1726);
  part(head, new THREE.BoxGeometry(0.04, 0.06, 0.02), eyeMat, -0.06, 0.12, 0.165, false);
  part(head, new THREE.BoxGeometry(0.04, 0.06, 0.02), eyeMat, 0.06, 0.12, 0.165, false);
  const arms = [-1, 1].map((s) => {
    const sh = grp(torso, s * 0.29, 0.5, 0);
    part(sh, new THREE.SphereGeometry(0.095, 10, 8), mats.jacket, 0, 0, 0);
    part(sh, new THREE.CapsuleGeometry(0.068, 0.2, 4, 8), mats.jacket, 0, -0.15, 0);
    const el = grp(sh, 0, -0.29, 0);
    part(el, new THREE.CapsuleGeometry(0.062, 0.18, 4, 8), mats.skin, 0, -0.12, 0);
    const hand = grp(el, 0, -0.26, 0);
    part(hand, new THREE.SphereGeometry(0.07, 10, 8), mats.pack, 0, 0, 0);
    return {sh, el, hand};
  });
  // weapons ride on a torso-mounted socket (stable aim), arms are posed to reach them
  const socket = grp(torso, 0.13, 0.34, 0.32);
  const rifle = makeRifle(), pump = makePump(); socket.add(rifle); socket.add(pump);
  const blueprint = new THREE.Mesh(new THREE.PlaneGeometry(0.34, 0.26), new THREE.MeshBasicMaterial({color: 0x5fc8ff, transparent: true, opacity: 0.85, side: THREE.DoubleSide}));
  blueprint.position.set(0, -0.02, 0.06); blueprint.rotation.x = -0.6; arms[1].hand.add(blueprint);
  let tag = null;
  if (name) { tag = makeTag(name); tag.position.y = 2.3; root.add(tag); }
  const rig = {root, hips, torso, head, neck, legs, arms, socket, rifle, pump, blueprint, tag,
    phase: 0, kick: 0, swing: 0, land: 0, prevAir: false};
  return rig;
}
function makeTag(text, sub) {
  const c = document.createElement('canvas'); c.width = 256; c.height = 64; const x = c.getContext('2d');
  const draw = (t, hpFrac) => {
    x.clearRect(0, 0, 256, 64); x.font = '800 30px system-ui,sans-serif'; x.textAlign = 'center';
    x.lineWidth = 6; x.strokeStyle = 'rgba(10,8,25,.8)'; x.strokeText(t, 128, 32); x.fillStyle = '#fff'; x.fillText(t, 128, 32);
    if (hpFrac !== undefined) { x.fillStyle = 'rgba(0,0,0,.5)'; x.fillRect(48, 44, 160, 12); x.fillStyle = hpFrac > 0.5 ? '#5be37d' : hpFrac > 0.25 ? '#ffd23f' : '#ff5a5a'; x.fillRect(50, 46, 156 * hpFrac, 8); }
  };
  draw(text);
  const tex = new THREE.CanvasTexture(c); tex.colorSpace = THREE.SRGBColorSpace;
  const sp = new THREE.Sprite(new THREE.SpriteMaterial({map: tex, depthTest: false, transparent: true}));
  sp.scale.set(1.9, 0.48, 1); sp.renderOrder = 10;
  sp.userData.set = (t, f) => { draw(t, f); tex.needsUpdate = true; };
  return sp;
}
// procedural animation. st: {speed, air, vy, mode ('rifle'|'pump'|'build'|'edit'), zoom, reload (0..1 or -1), pitch, fired}
function animate(rig, st, dt) {
  const L = rig.legs, A = rig.arms;
  const moving = Math.min(1, st.speed / 5);
  rig.phase += dt * (3 + st.speed * 1.5);
  const ph = rig.phase;
  if (st.fired) { rig.kick = st.mode === 'pump' ? 1 : 0.45; }
  rig.kick = Math.max(0, rig.kick - dt * (st.mode === 'pump' ? 4 : 9));
  if (rig.prevAir && !st.air) rig.land = 1;
  rig.prevAir = st.air; rig.land = Math.max(0, rig.land - dt * 5);
  // legs
  if (st.air) {
    const tuck = st.vy > 0 ? 0.7 : 0.45;
    L[0].hip.rotation.x = -tuck; L[0].knee.rotation.x = tuck * 1.3; L[1].hip.rotation.x = -tuck * 0.4; L[1].knee.rotation.x = tuck * 0.9;
  } else {
    const sw = Math.sin(ph) * 0.75 * moving;
    L[0].hip.rotation.x = sw; L[1].hip.rotation.x = -sw;
    L[0].knee.rotation.x = Math.max(0, -Math.sin(ph)) * 1.1 * moving + rig.land * 0.5;
    L[1].knee.rotation.x = Math.max(0, Math.sin(ph)) * 1.1 * moving + rig.land * 0.5;
    L[0].hip.rotation.x -= rig.land * 0.3; L[1].hip.rotation.x -= rig.land * 0.3;
  }
  // body
  const bob = st.air ? 0 : Math.abs(Math.sin(ph)) * 0.05 * moving + Math.sin(performance.now() / 600) * 0.008 * (1 - moving) - rig.land * 0.08;
  rig.hips.position.y = 0.94 + bob;
  const lean = moving * (st.sprint ? 0.22 : 0.1);
  rig.torso.rotation.x = lean - st.pitch * 0.45 - rig.kick * 0.12;
  rig.neck.rotation.x = -st.pitch * 0.35;
  rig.torso.rotation.y = 0;
  const gunMode = st.mode === 'rifle' || st.mode === 'pump';
  rig.rifle.visible = st.mode === 'rifle'; rig.pump.visible = st.mode === 'pump';
  rig.blueprint.visible = st.mode === 'build' || st.mode === 'edit';
  rig.blueprint.material.color.setHex(st.mode === 'edit' ? 0xffd23f : 0x5fc8ff);
  rig.socket.position.set(0.13, 0.34 + (st.zoom ? 0.06 : 0), 0.32 - rig.kick * 0.08);
  if (gunMode) {
    const r = st.reload >= 0 ? Math.sin(st.reload * Math.PI) : 0;
    A[1].sh.rotation.set(-1.3 - (st.zoom ? 0.18 : 0) + rig.kick * 0.25, 0, -0.15);
    A[1].el.rotation.set(-0.55, 0, 0);
    A[0].sh.rotation.set(-1.25 - (st.zoom ? 0.2 : 0) + r * 0.9 + rig.kick * 0.2, 0.55 - r * 0.3, 0.2);
    A[0].el.rotation.set(-0.7 + r * 0.6, 0, 0);
    if (rig.pump.userData.pump) rig.pump.userData.pump.position.z = 0.34 - (st.mode === 'pump' ? rig.kick * 0.12 : 0);
  } else {
    rig.swing = Math.max(0, rig.swing - dt * 5);
    const sw = Math.sin(ph) * 0.6 * moving;
    A[1].sh.rotation.set(-1.15 - rig.swing * 0.6, 0, -0.1); A[1].el.rotation.set(-0.5 + rig.swing * 0.4, 0, 0);
    A[0].sh.rotation.set(st.mode === 'edit' ? -1.1 : sw, st.mode === 'edit' ? 0.4 : 0, 0.12); A[0].el.rotation.set(st.mode === 'edit' ? -0.5 : -0.2, 0, 0);
  }
}

// ---------------------------------------------------------------- build pieces
const woodMats = [toon(0xffffff, {map: woodTex}), toon(0xffc9da, {map: woodTex}), toon(0xffe0b8, {map: woodTex})];
const edgeMat = new THREE.LineBasicMaterial({color: 0x5a2e10});
const geoCache = new Map();
function cachedBox(w, h, d) { const k = w.toFixed(3) + h.toFixed(3) + d.toFixed(3); if (!geoCache.has(k)) { const g = new THREE.BoxGeometry(w, h, d); geoCache.set(k, [g, new THREE.EdgesGeometry(g)]); } return geoCache.get(k); }
function tentGeometry(alongZ) {
  const P = alongZ
    ? [[0, 0, 0], [2, 2, 0], [2, 2, 4], [0, 0, 4], [4, 0, 0], [4, 0, 4], [2, 2, 4], [2, 2, 0], [0, 0, 0], [4, 0, 0], [2, 2, 0], [0, 0, 4], [2, 2, 4], [4, 0, 4]]
    : [[0, 0, 0], [0, 2, 2], [4, 2, 2], [4, 0, 0], [0, 0, 4], [4, 0, 4], [4, 2, 2], [0, 2, 2], [0, 0, 0], [0, 0, 4], [0, 2, 2], [4, 0, 0], [4, 2, 2], [4, 0, 4]];
  const pos = [], uv = [];
  for (const q of [[0, 1, 2, 3], [4, 5, 6, 7]]) for (const k of [q[0], q[1], q[2], q[0], q[2], q[3]]) { pos.push(...P[k]); uv.push((P[k][0] + P[k][2]) / 4, P[k][1] / 2); }
  for (const t of [[8, 9, 10], [11, 12, 13]]) for (const k of t) { pos.push(...P[k]); uv.push((P[k][0] + P[k][2]) / 4, P[k][1] / 2); }
  const g = new THREE.BufferGeometry(); g.setAttribute('position', new THREE.Float32BufferAttribute(pos, 3));
  g.setAttribute('uv', new THREE.Float32BufferAttribute(uv, 2)); g.computeVertexNormals(); return g;
}
const shapeCache = {};
function shape(name, make) { if (!shapeCache[name]) { const g = make(); shapeCache[name] = [g, new THREE.EdgesGeometry(g, 20)]; } return shapeCache[name]; }
// mat: material for faces; edges: LineBasicMaterial or null
function pieceMesh(p, mat, edges) {
  const g = new THREE.Group();
  const put = (pair, x, y, z, parent) => {
    const m = new THREE.Mesh(pair[0], mat); m.position.set(x, y, z); m.castShadow = true; m.receiveShadow = true; (parent || g).add(m);
    if (edges) { const e = new THREE.LineSegments(pair[1], edges); e.position.copy(m.position); (parent || g).add(e); }
    return m;
  };
  if (p.k === 'w' || p.k === 'f') {
    for (const b of pieceBoxes(p)) put(cachedBox(b[3] - b[0], b[4] - b[1], b[5] - b[2]), (b[0] + b[3]) / 2, (b[1] + b[4]) / 2, (b[2] + b[5]) / 2);
  } else if (p.k === 'r') {
    const s = new THREE.Group(); s.position.set(p.i * CELL + 2, p.l * CELL + 2, p.j * CELL + 2); s.rotation.y = [0, Math.PI / 2, Math.PI, -Math.PI / 2][p.o];
    const inner = new THREE.Group(); inner.rotation.x = -Math.PI / 4; inner.position.y = -0.1; s.add(inner);
    put(shape('ramp', () => new THREE.BoxGeometry(4, 0.2, 5.657)), 0, 0, 0, inner);
    // side rails make the ramp read clearly
    put(shape('rail', () => new THREE.BoxGeometry(0.12, 0.18, 5.657)), -1.94, 0.15, 0, inner); put(shape('rail', () => null), 1.94, 0.15, 0, inner);
    g.add(s);
  } else if (p.k === 'c') {
    if (p.v === 0) { const m = put(shape('cone', () => new THREE.ConeGeometry(2 * Math.SQRT2, 2, 4, 1)), p.i * CELL + 2, p.l * CELL + 1, p.j * CELL + 2); m.rotation.y = Math.PI / 4; g.children[g.children.length - 1].rotation.y = Math.PI / 4; }
    else put(shape('tent' + p.v, () => tentGeometry(p.v === 1)), p.i * CELL, p.l * CELL, p.j * CELL);
  }
  return g;
}

// ---------------------------------------------------------------- particles + flashes
class Particles {
  constructor(scene, max, additive) {
    this.max = max; this.n = 0;
    this.pos = new Float32Array(max * 3); this.col = new Float32Array(max * 3); this.vel = new Float32Array(max * 3); this.life = new Float32Array(max); this.grav = new Float32Array(max);
    const g = new THREE.BufferGeometry(); g.setAttribute('position', new THREE.BufferAttribute(this.pos, 3)); g.setAttribute('color', new THREE.BufferAttribute(this.col, 3));
    this.mat = new THREE.PointsMaterial({size: 0.22, map: roundSprite, vertexColors: true, transparent: true, depthWrite: false, blending: additive ? THREE.AdditiveBlending : THREE.NormalBlending});
    this.points = new THREE.Points(g, this.mat); this.points.frustumCulled = false; scene.add(this.points);
  }
  emit(p, count, color, speed, grav, life) {
    const c = new THREE.Color(color);
    for (let k = 0; k < count; k++) {
      const i = this.n++ % this.max;
      this.pos.set(p, i * 3);
      const a = Math.random() * Math.PI * 2, u = Math.random() * 2 - 1, s = speed * (0.4 + Math.random() * 0.6), q = Math.sqrt(1 - u * u);
      this.vel[i * 3] = Math.cos(a) * q * s; this.vel[i * 3 + 1] = Math.abs(u) * s + speed * 0.3; this.vel[i * 3 + 2] = Math.sin(a) * q * s;
      this.col[i * 3] = c.r; this.col[i * 3 + 1] = c.g; this.col[i * 3 + 2] = c.b; this.life[i] = life * (0.6 + Math.random() * 0.4); this.grav[i] = grav;
    }
  }
  update(dt) {
    for (let i = 0; i < this.max; i++) {
      if (this.life[i] <= 0) { this.pos[i * 3 + 1] = -999; continue; }
      this.life[i] -= dt; this.vel[i * 3 + 1] -= this.grav[i] * dt;
      for (let a = 0; a < 3; a++) this.pos[i * 3 + a] += this.vel[i * 3 + a] * dt;
      if (this.life[i] < 0.15) { const f = Math.max(0, this.life[i] / 0.15); this.col[i * 3] *= f; this.col[i * 3 + 1] *= f; this.col[i * 3 + 2] *= f; }
    }
    this.points.geometry.attributes.position.needsUpdate = true; this.points.geometry.attributes.color.needsUpdate = true;
  }
}
class Debris {
  constructor(scene) { this.scene = scene; this.items = []; this.geo = new THREE.BoxGeometry(0.35, 0.12, 0.5); this.mat = toon(0xd99a55, {map: woodTex}); }
  burst(center, n) {
    for (let k = 0; k < n; k++) {
      const m = new THREE.Mesh(this.geo, this.mat); m.position.set(center[0] + (Math.random() - 0.5) * 2.5, center[1] + (Math.random() - 0.5) * 2.5, center[2] + (Math.random() - 0.5) * 2.5);
      m.castShadow = true; this.scene.add(m);
      this.items.push({m, v: [(Math.random() - 0.5) * 7, Math.random() * 6 + 2, (Math.random() - 0.5) * 7], r: [Math.random() * 8, Math.random() * 8], life: 1.1 + Math.random() * 0.4});
    }
  }
  update(dt) {
    for (let k = this.items.length - 1; k >= 0; k--) {
      const d = this.items[k]; d.life -= dt; d.v[1] -= 22 * dt;
      d.m.position.x += d.v[0] * dt; d.m.position.y = Math.max(0.06, d.m.position.y + d.v[1] * dt); d.m.position.z += d.v[2] * dt;
      d.m.rotation.x += d.r[0] * dt; d.m.rotation.z += d.r[1] * dt; d.m.scale.setScalar(Math.min(1, d.life * 2));
      if (d.life <= 0) { this.scene.remove(d.m); this.items.splice(k, 1); }
    }
  }
}
function muzzleFlash() {
  const s = new THREE.Sprite(new THREE.SpriteMaterial({map: flashTex, blending: THREE.AdditiveBlending, depthWrite: false, transparent: true}));
  s.scale.set(0.7, 0.7, 1); s.visible = false; return s;
}

// ---------------------------------------------------------------- audio (synthesized)
const Audio = {
  ctx: null, master: null, volume: 0.7, noise: null,
  init() {
    if (this.ctx) { if (this.ctx.state === 'suspended') this.ctx.resume(); return; }
    try { this.ctx = new (window.AudioContext || window.webkitAudioContext)(); } catch (e) { return; }
    this.master = this.ctx.createGain(); this.master.gain.value = this.volume; this.master.connect(this.ctx.destination);
    const len = this.ctx.sampleRate; const b = this.ctx.createBuffer(1, len, this.ctx.sampleRate); const d = b.getChannelData(0);
    for (let i = 0; i < len; i++) d[i] = Math.random() * 2 - 1; this.noise = b;
  },
  setVolume(v) { this.volume = v; if (this.master) this.master.gain.value = v; },
  out(vol, pan) {
    const g = this.ctx.createGain(); g.gain.value = vol;
    if (pan && this.ctx.createStereoPanner) { const p = this.ctx.createStereoPanner(); p.pan.value = Math.max(-1, Math.min(1, pan)); g.connect(p); p.connect(this.master); } else g.connect(this.master);
    return g;
  },
  burst(dest, t, dur, freq, q, type) {
    const s = this.ctx.createBufferSource(); s.buffer = this.noise; s.playbackRate.value = 0.6 + Math.random() * 0.8;
    const f = this.ctx.createBiquadFilter(); f.type = type || 'lowpass'; f.frequency.value = freq; f.Q.value = q || 0.7;
    const g = this.ctx.createGain(); g.gain.setValueAtTime(1, t); g.gain.exponentialRampToValueAtTime(0.001, t + dur);
    s.connect(f); f.connect(g); g.connect(dest); s.start(t, Math.random() * 0.5); s.stop(t + dur + 0.05);
  },
  tone(dest, t, dur, f0, f1, type, vol) {
    const o = this.ctx.createOscillator(); o.type = type || 'sine'; o.frequency.setValueAtTime(f0, t); if (f1) o.frequency.exponentialRampToValueAtTime(f1, t + dur);
    const g = this.ctx.createGain(); g.gain.setValueAtTime(vol || 1, t); g.gain.exponentialRampToValueAtTime(0.001, t + dur);
    o.connect(g); g.connect(dest); o.start(t); o.stop(t + dur + 0.05);
  },
  play(name, vol, pan) {
    if (!this.ctx) return;
    const t = this.ctx.currentTime, d = this.out(vol === undefined ? 1 : vol, pan);
    switch (name) {
      case 'rifle': this.burst(d, t, 0.12, 2600, 0.8); this.tone(d, t, 0.09, 180, 60, 'triangle', 0.8); break;
      case 'pump': this.burst(d, t, 0.32, 1300, 0.6); this.tone(d, t, 0.22, 110, 40, 'sine', 1.2); this.burst(d, t + 0.45, 0.05, 3000, 2, 'bandpass'); this.burst(d, t + 0.55, 0.06, 2200, 2, 'bandpass'); break;
      case 'build': this.tone(d, t, 0.09, 240, 140, 'triangle', 0.7); this.burst(d, t, 0.05, 1800, 1.5, 'bandpass'); break;
      case 'edit': this.tone(d, t, 0.07, 900, 1300, 'square', 0.12); break;
      case 'editConfirm': this.tone(d, t, 0.06, 600, 900, 'square', 0.12); this.tone(d, t + 0.06, 0.08, 900, 1400, 'square', 0.12); break;
      case 'hit': this.tone(d, t, 0.06, 1900, 1700, 'triangle', 0.5); break;
      case 'head': this.tone(d, t, 0.25, 1500, null, 'sine', 0.5); this.tone(d, t, 0.25, 2250, null, 'sine', 0.3); break;
      case 'shield': this.tone(d, t, 0.12, 2600, 1400, 'sine', 0.25); this.burst(d, t, 0.08, 5000, 1, 'highpass'); break;
      case 'hurt': this.tone(d, t, 0.15, 220, 120, 'sawtooth', 0.25); break;
      case 'wood': this.burst(d, t, 0.08, 900, 1.2, 'bandpass'); this.tone(d, t, 0.06, 200, 120, 'triangle', 0.4); break;
      case 'break': this.burst(d, t, 0.35, 700, 0.8); this.tone(d, t, 0.2, 160, 60, 'triangle', 0.6); break;
      case 'reload': this.burst(d, t, 0.04, 3000, 3, 'bandpass'); this.burst(d, t + 0.35, 0.04, 2400, 3, 'bandpass'); break;
      case 'step': this.burst(d, t, 0.05, 500, 0.8); break;
      case 'jump': this.burst(d, t, 0.08, 700, 0.8); break;
      case 'beep': this.tone(d, t, 0.15, 880, null, 'square', 0.15); break;
      case 'go': this.tone(d, t, 0.3, 1320, null, 'square', 0.15); break;
      case 'elim': [523, 659, 784, 1047].forEach((f, n) => this.tone(d, t + n * 0.08, 0.3, f, null, 'triangle', 0.35)); break;
      case 'lose': [392, 330, 262].forEach((f, n) => this.tone(d, t + n * 0.12, 0.35, f, null, 'triangle', 0.35)); break;
    }
  },
};

root.BFArt = {toon, outline, createWorld, makeCharacter, makeTag, animate, PALETTES, pieceMesh, woodMats, edgeMat,
  Particles, Debris, muzzleFlash, Audio, makeRifle, makePump};
})(window);
