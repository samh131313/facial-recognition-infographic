/* Build Fight browser tests (Playwright + Chromium). Start the dev server first:
 *   python buildfight/dev_server.py 8000
 *   node buildfight/tests/e2e_test.js [screenshot-dir]      (env BF_PORT to change the port)
 */
const { chromium } = require('playwright');
const B = 'http://127.0.0.1:' + (process.env.BF_PORT || '8000'), D = process.argv[2] || require('path').join(__dirname, 'shots');
require('fs').mkdirSync(D, { recursive: true });
const res = []; const check = (n, ok, info) => { res.push(ok); console.log((ok ? 'PASS ' : 'FAIL ') + n + (info !== undefined ? ' -- ' + JSON.stringify(info) : '')); };
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
(async () => {
  const b = await chromium.launch({ args: ['--use-gl=angle', '--use-angle=swiftshader', '--enable-unsafe-swiftshader', '--ignore-gpu-blocklist'] });
  const mk = async () => {
    const ctx = await b.newContext({ viewport: { width: 1280, height: 720 } });
    await ctx.addInitScript(() => localStorage.setItem('bf.quality', 'low'));
    await ctx.addCookies([{ name: 'liq_site_access', value: process.env.BF_COOKIE || 'dev', domain: '127.0.0.1', path: '/' }]);
    const p = await ctx.newPage(); const errs = []; p.on('pageerror', (e) => errs.push(String(e)));
    p.on('console', (m) => { if (m.type() === 'error') errs.push('console: ' + m.text()); });
    await p.goto(B + '/buildfight/'); await p.waitForTimeout(1500); return [p, errs];
  };
  // ---------------- practice
  const [p, errs] = await mk();
  check('page loads with WebGL', await p.evaluate(() => !!window.__bf && !!document.querySelector('canvas').getContext), errs);
  await p.screenshot({ path: D + '/bf-menu.png' });
  await p.fill('#nameInput', 'Tester');
  await p.click('#practiceBtn'); await p.waitForTimeout(500);
  check('practice mode starts', await p.evaluate(() => __bf.G.mode === 'practice'));
  await p.evaluate(() => { __bf.S.botFights = false; });
  const y0 = await p.evaluate(() => __bf.G.pos.slice());
  await p.keyboard.down('KeyW'); await p.keyboard.down('ShiftLeft'); await p.waitForTimeout(800); await p.keyboard.up('KeyW'); await p.keyboard.up('ShiftLeft');
  const y1 = await p.evaluate(() => __bf.G.pos.slice());
  check('WASD + sprint moves player', Math.hypot(y1[0] - y0[0], y1[2] - y0[2]) > 3, [y0, y1]);
  await p.keyboard.down('Space'); await p.waitForTimeout(150); const jumpY = await p.evaluate(() => __bf.G.pos[1]); await p.keyboard.up('Space'); await p.waitForTimeout(900);
  check('jump', jumpY > 0.4, jumpY);
  // builds: face +x, build wall/floor/ramp/cone
  await p.evaluate(() => { __bf.G.pos = [-10, 0, 2]; __bf.G.yaw = Math.PI / 2; __bf.G.pitch = 0; });
  await p.waitForTimeout(100);
  for (const k of ['w', 'r', 'f', 'c']) { await p.evaluate((k) => { __bf.G.pitch = k === 'f' ? -1.0 : k === 'c' ? 0.8 : 0; __bf.build(k); }, k); await p.waitForTimeout(120); }
  const kinds = await p.evaluate(() => [...__bf.G.builds.values()].map((b) => b.k).sort().join(''));
  check('wall, floor, ramp, cone placed', kinds === 'cfrw', kinds);
  await p.evaluate(() => { __bf.G.pitch = 0; __bf.G.yaw = Math.PI; __bf.selectBuild('w'); __bf.frame(2); });
  check('translucent build preview shown', await p.evaluate(() => __bf.ghost() && __bf.ghost().ok));
  await p.waitForTimeout(150); await p.screenshot({ path: D + '/bf-preview.png' });
  await p.evaluate(() => __bf.select(0));
  // edit the wall (aim at it)
  await p.evaluate(() => { __bf.G.pitch = 0; __bf.G.yaw = Math.PI / 2; });
  await p.waitForTimeout(100);
  check('edit mode opens on own wall', await p.evaluate(() => __bf.editStart()));
  await p.evaluate(() => { __bf.editToggle(1); __bf.editToggle(4); }); await p.waitForTimeout(150);
  await p.screenshot({ path: D + '/bf-edit-grid.png' });
  await p.evaluate(() => __bf.editConfirm());
  const wv = await p.evaluate(() => [...__bf.G.builds.values()].find((b) => b.k === 'w').v);
  check('edit wall into a door (mask 18)', wv === 18, wv);
  // walk through the door: wall is ahead on +x
  const wb = await p.evaluate(() => { const w = [...__bf.G.builds.values()].find((b) => b.k === 'w'); return [w.i, w.j, w.o]; });
  await p.evaluate((wb) => { __bf.G.pos = [wb[0] * 4 - 1.5, 0, wb[1] * 4 + 2]; __bf.G.yaw = Math.PI / 2; }, wb);
  await p.keyboard.down('KeyW'); await p.waitForTimeout(700); await p.keyboard.up('KeyW');
  check('player walks through the door', await p.evaluate((wb) => __bf.G.pos[0] > wb[0] * 4 + 0.5, wb), await p.evaluate(() => __bf.G.pos));
  // reset the edit: wall becomes solid again and blocks
  await p.evaluate((wb) => { __bf.G.pos = [wb[0] * 4 - 2.5, 0, wb[1] * 4 + 2]; __bf.G.yaw = Math.PI / 2; __bf.G.pitch = 0; }, wb);
  await p.evaluate(() => { __bf.editStart(); __bf.editReset(); });
  check('edit reset restores the wall', await p.evaluate(() => [...__bf.G.builds.values()].find((b) => b.k === 'w').v === 0));
  await p.keyboard.down('KeyW'); await p.waitForTimeout(700); await p.keyboard.up('KeyW');
  check('solid wall blocks movement', await p.evaluate((wb) => __bf.G.pos[0] < wb[0] * 4 - 0.3, wb), await p.evaluate(() => __bf.G.pos));
  // camera must stay on the player's side of the wall when backed up against it
  await p.evaluate((wb) => { __bf.G.pos = [wb[0] * 4 + 0.5, 0, wb[1] * 4 + 2]; __bf.G.yaw = Math.PI / 2; __bf.G.pitch = 0; __bf.frame(10); }, wb);
  check('camera does not clip through a wall behind the player', await p.evaluate((wb) => __bf.camX() > wb[0] * 4, wb), await p.evaluate(() => __bf.camX()));
  // floor edit (remove one quarter) and ramp direction edit
  const fl = await p.evaluate(() => { const f = [...__bf.G.builds.values()].find((b) => b.k === 'f'); return [f.i, f.l, f.j]; });
  await p.evaluate((fl) => { __bf.G.pos = [fl[0] * 4 + 2, 0, fl[2] * 4 - 3]; __bf.G.yaw = 0; __bf.aimAt([fl[0] * 4 + 1, fl[1] * 4, fl[2] * 4 + 1]); }, fl);
  const fe = await p.evaluate(() => { const ok = __bf.editStart(); __bf.editToggle(0); __bf.editConfirm(); return [ok, [...__bf.G.builds.values()].find((b) => b.k === 'f').v]; });
  check('floor edit removes a quarter', fe[0] && fe[1] === 1, fe);
  const rp = await p.evaluate(() => { const r = [...__bf.G.builds.values()].find((b) => b.k === 'r'); return [r.i, r.l, r.j, r.o]; });
  await p.evaluate((r) => { __bf.G.pos = [r[0] * 4 + 2, 0, r[2] * 4 - 3]; __bf.G.yaw = 0; __bf.aimAt([r[0] * 4 + 2, r[1] * 4 + 1.0, r[2] * 4 + 2]); }, rp);
  const re = await p.evaluate(() => { const ok = __bf.editStart(); __bf.editToggle(2); __bf.editToggle(3); __bf.editConfirm(); return [ok, [...__bf.G.builds.values()].find((b) => b.k === 'r').o]; });
  check('ramp edit changes its direction', re[0] && re[1] === 0, { re, before: rp[3] });
  await p.evaluate((r) => { const x = [...__bf.G.builds.values()].find((b) => b.k === 'r'); __bf.G.builds.get(x.key); }, rp);
  await p.waitForTimeout(200); await p.screenshot({ path: D + '/bf-practice-builds.png' });
  // walk up the ramp: ramp is at the cell ahead rising +x; walk forward
  await p.evaluate(() => { for (const b of [...__bf.G.builds.values()]) if (b.k !== 'r') __bf.G.builds.delete(b.key); const r = [...__bf.G.builds.values()].find((b) => b.k === 'r'); const st = [[2, -0.5], [-0.5, 2], [2, 4.5], [4.5, 2]][r.o]; __bf.G.pos = [r.i * 4 + st[0], 0, r.j * 4 + st[1]]; __bf.G.yaw = [0, Math.PI / 2, Math.PI, -Math.PI / 2][r.o]; __bf.G.pitch = 0; });
  const rampInfo = await p.evaluate(() => { const r = [...__bf.G.builds.values()].find((b) => b.k === 'r'); return [r.i, r.j, r.o, r.l]; });
  await p.keyboard.down('KeyW'); await p.waitForTimeout(700); const upY = await p.evaluate(() => __bf.G.pos[1]); await p.keyboard.up('KeyW');
  check('walks up the ramp', upY > 1.0, { upY, rampInfo });
  // the bot fights back: stand in the open and take a few hits
  await p.evaluate(() => { for (const k of [...__bf.G.builds.keys()]) __bf.G.builds.delete(k); __bf.S.botFights = true; __bf.G.pos = [0, 0, -10]; const d = __bf.bot(); d.pos = [0, 0, 6]; });
  await p.waitForFunction(() => __bf.G.hp + __bf.G.shield < 200, null, { timeout: 30000 }).then(() => check('practice bot shoots back', true)).catch(() => check('practice bot shoots back', false));
  await p.screenshot({ path: D + '/bf-bot-fight.png' });
  // shoot the practice bot with the shotgun up close
  await p.evaluate(() => { __bf.G.pos = [0, 0, 6]; __bf.G.yaw = 0; __bf.select(1); });
  let kills = 0;
  for (let n = 0; n < 40 && kills < 1; n++) {
    await p.evaluate(() => { const d = __bf.bot(); if (d.alive) { __bf.G.pos = [d.pos[0], 0, d.pos[2] - 4]; __bf.aimAt([d.pos[0], 1.1, d.pos[2]]); __bf.fire(); } });
    await p.waitForTimeout(300); kills = await p.evaluate(() => __bf.bot().kills);
  }
  check('shotgun eliminates practice bot', kills >= 1, kills);
  check('no page errors in practice', errs.length === 0, errs.slice(0, 3));
  await p.screenshot({ path: D + '/bf-practice.png' });
  await p.close();

  // ---------------- online 1v1
  const [A, ea] = await mk(); const [Bp, eb] = await mk();
  await A.fill('#nameInput', 'Alice'); await A.click('#createBtn');
  await A.waitForFunction(() => __bf.net.room && __bf.G.mode === 'online', null, { timeout: 8000 });
  const code = await A.evaluate(() => __bf.net.room);
  check('create room shows code', /^[A-Z0-9]{6}$/.test(code), code);
  await A.waitForTimeout(400); await A.screenshot({ path: D + '/bf-waiting.png' });
  await Bp.fill('#nameInput', 'Bob'); await Bp.fill('#codeInput', code); await Bp.click('#joinBtn');
  await Bp.waitForFunction(() => __bf.G.mode === 'online', null, { timeout: 8000 });
  await A.waitForFunction(() => __bf.G.phaseInfo && __bf.G.phaseInfo.ph === 'fight', null, { timeout: 8000 });
  check('both players in a fight', await Bp.evaluate(() => __bf.G.phaseInfo.ph === 'fight'));
  // B walks forward (toward A) a bit; A should see B move
  const bStart = await A.evaluate(() => __bf.opp() && __bf.opp().pos.slice());
  await Bp.keyboard.down('KeyW'); await Bp.waitForTimeout(900); await Bp.keyboard.up('KeyW'); await Bp.waitForTimeout(500);
  const bEnd = await A.evaluate(() => __bf.opp() && __bf.opp().pos.slice());
  check('movement syncs to opponent', bStart && bEnd && Math.abs(bEnd[0] - bStart[0]) > 2, [bStart, bEnd]);
  // A builds a wall + ramp; B should receive them
  await A.evaluate(() => { __bf.G.pitch = 0; __bf.build('w'); });
  await A.waitForTimeout(150);
  await A.evaluate(() => { __bf.G.yaw = 0; __bf.build('r'); __bf.G.yaw = Math.PI / 2; });
  await Bp.waitForFunction(() => __bf.G.builds.size >= 2, null, { timeout: 4000 }).catch(() => {});
  const bSees = await Bp.evaluate(() => [...__bf.G.builds.values()].map((x) => x.k + ':' + x.owner));
  check('builds sync to opponent', bSees.length >= 2, bSees);
  const pendingA = await A.evaluate(() => [...__bf.G.builds.values()].filter((x) => x.pending).length);
  await A.waitForTimeout(400);
  // A edits its wall -> B sees variant change
  await A.evaluate(() => { __bf.G.pitch = 0; __bf.G.yaw = Math.PI / 2; __bf.editStart(); __bf.editToggle(1); __bf.editToggle(4); __bf.editConfirm(); });
  await Bp.waitForFunction(() => [...__bf.G.builds.values()].some((x) => x.k === 'w' && x.v === 18), null, { timeout: 4000 }).then(() => check('edit syncs to opponent', true)).catch(() => check('edit syncs to opponent', false));
  await A.screenshot({ path: D + '/bf-online-A.png' }); await Bp.screenshot({ path: D + '/bf-online-B.png' });
  // B shoots A's wall with the rifle until it breaks? (shorter: just check build damage message arrives)
  // A moves to a clear line and shoots B until eliminated
  await A.evaluate(() => { __bf.G.pos = [-4, 0, 10]; }); await Bp.evaluate(() => { __bf.G.pos = [4, 0, 10]; });
  await A.waitForTimeout(800);
  let over = false;
  for (let n = 0; n < 80 && !over; n++) {
    await A.evaluate(() => { const o = __bf.opp(); if (o) { __bf.aimAt([o.pos[0], o.pos[1] + 1.0, o.pos[2]]); __bf.fire(); } });
    await A.waitForTimeout(200);
    over = await A.evaluate(() => __bf.G.phaseInfo && __bf.G.phaseInfo.ph === 'over');
  }
  check('A eliminates B over the network', over);
  await Bp.waitForFunction(() => __bf.G.phaseInfo.ph === 'over', null, { timeout: 4000 }).catch(() => {});
  const winA = await A.evaluate(() => [__bf.G.phaseInfo.win, __bf.G.mySlot, document.getElementById('endText').innerText]);
  const winB = await Bp.evaluate(() => [__bf.G.phaseInfo.win, __bf.G.mySlot, document.getElementById('endText').innerText, __bf.G.hp]);
  check('winner shown to both', winA[0] === winA[1] && winB[0] !== winB[1], { winA, winB });
  await A.screenshot({ path: D + '/bf-win-A.png' }); await Bp.screenshot({ path: D + '/bf-lose-B.png' });
  // rematch
  await A.click('#rematchBtn'); await Bp.click('#rematchBtn');
  await A.waitForFunction(() => __bf.G.phaseInfo.round === 2 && __bf.G.phaseInfo.ph !== 'over', null, { timeout: 6000 }).then(() => check('rematch starts round 2', true)).catch(() => check('rematch starts round 2', false));
  check('builds cleared + health reset on rematch', await Bp.evaluate(() => __bf.G.builds.size === 0 && __bf.G.hp === 100), await Bp.evaluate(() => [__bf.G.builds.size, __bf.G.hp]));
  // reconnect: drop B's socket
  await A.waitForFunction(() => __bf.G.phaseInfo.ph === 'fight', null, { timeout: 6000 }).catch(() => {});
  await A.evaluate(() => { __bf.G.pitch = 0; __bf.build('w'); });
  await A.waitForTimeout(300);
  await Bp.evaluate(() => __bf.net.ws.close(4001));
  await A.waitForFunction(() => __bf.G.phaseInfo.online[1] === false, null, { timeout: 4000 }).then(() => check('A sees B disconnect', true)).catch(() => check('A sees B disconnect', false));
  await Bp.waitForFunction(() => __bf.net.ws && __bf.net.ws.readyState === 1 && __bf.G.builds.size >= 1, null, { timeout: 8000 }).then(() => check('B reconnects with match state', true)).catch(() => check('B reconnects with match state', false));
  await A.waitForFunction(() => __bf.G.phaseInfo.online[1] === true, null, { timeout: 4000 }).then(() => check('A sees B back', true)).catch(() => check('A sees B back', false));
  check('no page errors online', ea.length === 0 && eb.length === 0, ea.concat(eb).slice(0, 4));
  console.log(res.filter(Boolean).length + '/' + res.length + ' passed');
  await b.close();
  process.exit(res.every(Boolean) ? 0 : 1);
})();
