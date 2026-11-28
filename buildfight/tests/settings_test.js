/* Build Fight browser tests (Playwright + Chromium). Start the dev server first:
 *   python buildfight/dev_server.py 8000
 *   node buildfight/tests/settings_test.js [screenshot-dir]      (env BF_PORT to change the port)
 */
const { chromium } = require('playwright');
const B = 'http://127.0.0.1:' + (process.env.BF_PORT || '8000'), D = process.argv[2] || require('path').join(__dirname, 'shots');
require('fs').mkdirSync(D, { recursive: true });
const res = []; const check = (n, ok, info) => { res.push(ok); console.log((ok ? 'PASS ' : 'FAIL ') + n + (info !== undefined ? ' -- ' + JSON.stringify(info) : '')); };
(async () => {
  const b = await chromium.launch({ args: ['--use-gl=angle', '--use-angle=swiftshader', '--enable-unsafe-swiftshader'] });
  const ctx = await b.newContext({ viewport: { width: 1280, height: 800 } });
  await ctx.addInitScript(() => localStorage.setItem('bf.quality', 'low'));
  await ctx.addCookies([{ name: 'liq_site_access', value: process.env.BF_COOKIE || 'dev', domain: '127.0.0.1', path: '/' }]);
  const p = await ctx.newPage(); const errs = []; p.on('pageerror', (e) => errs.push(String(e)));
  await p.goto(B + '/buildfight/'); await p.waitForTimeout(1200);
  check('menu shows controls legend', (await p.$$eval('#keysLegend div', (d) => d.length)) === 16);
  await p.click('#menuSettings'); await p.waitForTimeout(200);
  check('settings opens with 16 actions x 2 binds', (await p.$$eval('.bindbtn', (d) => d.length)) === 32);
  await p.screenshot({ path: D + '/bf-settings.png' });
  // sensitivity: type exact value
  await p.fill('#sensNum', '2.75'); await p.press('#sensNum', 'Tab');
  check('exact sensitivity saved', await p.evaluate(() => localStorage.getItem('bf.sens')) === '2.75');
  await p.$eval('#zoomInput', (e) => { e.value = 80; e.dispatchEvent(new Event('input')); });
  check('zoom sensitivity saved', await p.evaluate(() => localStorage.getItem('bf.zoomSens')) === '0.8');
  await p.check('#invertInput'); check('invert Y saved', await p.evaluate(() => localStorage.getItem('bf.invertY')) === '1');
  // rebind forward bind 2 to KeyI
  await p.click('.bindbtn[data-action="forward"][data-slot="1"]'); await p.waitForTimeout(50);
  await p.keyboard.press('KeyI'); await p.waitForTimeout(50);
  check('bind 2 set by keypress', (await p.evaluate(() => __bf.binds().forward)).join() === 'KeyW,KeyI');
  // rebind wall bind 1 to KeyF -> floor loses F
  await p.click('.bindbtn[data-action="wall"][data-slot="0"]'); await p.waitForTimeout(50);
  await p.keyboard.press('KeyF'); await p.waitForTimeout(50);
  const bw = await p.evaluate(() => [__bf.binds().wall.join(), __bf.binds().floor.join(), document.getElementById('bindMsg').textContent]);
  check('duplicate key moves to new action', bw[0] === 'KeyF,Mouse4' && bw[1] === ',', bw);
  // mouse button bind: click the listening box itself with middle button
  await p.click('.bindbtn[data-action="floor"][data-slot="0"]'); await p.waitForTimeout(50);
  await p.click('.bindbtn[data-action="floor"][data-slot="0"]', { button: 'middle' }); await p.waitForTimeout(50);
  check('mouse button bind', (await p.evaluate(() => __bf.binds().floor[0])) === 'Mouse1');
  // clicking elsewhere cancels instead of binding left click
  await p.click('.bindbtn[data-action="cone"][data-slot="1"]'); await p.waitForTimeout(50);
  await p.click('#bindMsg'); await p.waitForTimeout(50);
  check('click elsewhere cancels capture', (await p.evaluate(() => __bf.binds().cone[1])) === '');
  // backspace clears
  await p.click('.bindbtn[data-action="edit"][data-slot="0"]'); await p.waitForTimeout(50); await p.keyboard.press('Backspace');
  check('backspace clears a bind', (await p.evaluate(() => __bf.binds().edit[0])) === '');
  // persisted across reload
  await p.reload(); await p.waitForTimeout(1000);
  check('binds persist after reload', (await p.evaluate(() => __bf.binds().forward.join())) === 'KeyW,KeyI');
  check('HUD shows new wall key', (await p.$eval('.slot[data-s="w"] b', (e) => e.textContent)) === 'F');
  // use the new bind in game: KeyI moves forward, KeyF selects wall
  await p.click('#practiceBtn'); await p.waitForTimeout(400);
  const a = await p.evaluate(() => __bf.G.pos.slice());
  await p.keyboard.down('KeyI'); await p.waitForFunction(a => Math.hypot(__bf.G.pos[0] - a[0], __bf.G.pos[2] - a[2]) > 1.5, a, {timeout: 5000}); await p.keyboard.up('KeyI');
  const c = await p.evaluate(() => __bf.G.pos.slice());
  check('rebound key moves player', Math.hypot(c[0] - a[0], c[2] - a[2]) > 1.5, [a, c]);
  await p.keyboard.press('KeyF'); check('rebound key selects wall', (await p.evaluate(() => __bf.G.buildKind)) === 'w');
  await p.keyboard.press('KeyF');
  check('pressing selected build key keeps building', (await p.evaluate(() => __bf.G.buildKind)) === 'w');
  await p.evaluate(() => { document.dispatchEvent(new MouseEvent('mousedown', {button: 4})); document.dispatchEvent(new MouseEvent('mouseup', {button: 4})); });
  check('alternate build bind keeps same piece selected', (await p.evaluate(() => __bf.G.buildKind)) === 'w');
  await p.keyboard.press('Digit1');
  check('weapon key exits building', (await p.evaluate(() => __bf.G.buildKind)) === null);
  await p.evaluate(() => {
    __bf.G.pos = [-10, 0, 2]; __bf.G.yaw = Math.PI / 2; __bf.G.pitch = 0;
    __bf.build('w'); __bf.editStart();
  });
  check('own wall enters editing', await p.evaluate(() => !!__bf.G.edit));
  await p.keyboard.down('KeyI');
  await p.evaluate(() => { __bf.G.edit.painting = 'start'; window.dispatchEvent(new Event('blur')); });
  check('focus loss clears movement and edit drag', await p.evaluate(() => !__bf.held('forward') && __bf.G.edit.painting === null));
  await p.keyboard.up('KeyI');
  check('focus loss leaves edit unconfirmed', await p.evaluate(() => !!__bf.G.edit && [...__bf.G.builds.values()].find(b => b.k === 'w').v === 0));
  await p.keyboard.down('KeyI');
  await p.evaluate(() => { __bf.G.edit.painting = 'start'; document.exitPointerLock(); });
  await p.waitForFunction(() => !document.getElementById('pause').classList.contains('hidden'));
  check('pause clears movement and edit drag', await p.evaluate(() => !__bf.held('forward') && __bf.G.edit.painting === null));
  await p.keyboard.up('KeyI');
  await p.click('#resumeBtn');
  await p.keyboard.press('Digit1');
  check('weapon key cancels editing', await p.evaluate(() => !__bf.G.edit && __bf.G.buildKind === null));
  // reset defaults
  await p.evaluate(() => document.getElementById('quitBtn').click()); await p.waitForTimeout(200);
  await p.click('#menuSettings'); await p.click('#resetBinds');
  check('reset restores defaults', (await p.evaluate(() => __bf.binds().wall.join() + '|' + __bf.binds().floor.join())) === 'KeyQ,Mouse4|KeyF,');
  await p.click('#settingsBack');
  check('HUD labels short (no overflow)', (await p.$$eval('.slot b', (e) => e.every((x) => x.textContent.length <= 5))));
  await p.click('#practiceBtn');
  await p.evaluate(() => {
    __bf.S.botFights = false; __bf.S.editRelease = true;
    __bf.G.pos = [-10, 0, 2]; __bf.G.yaw = Math.PI / 2; __bf.G.pitch = 0;
    __bf.build('w');
  });
  await p.keyboard.down('KeyG');
  await p.evaluate(() => { __bf.editToggle(1); __bf.editToggle(4); window.dispatchEvent(new Event('blur')); });
  await p.keyboard.up('KeyG');
  check('edit release after focus loss does not submit', await p.evaluate(() => !!__bf.G.edit && [...__bf.G.builds.values()].find(b => b.k === 'w').v === 0));
  await p.keyboard.press('KeyG');
  check('fresh edit-key release confirms selected door', await p.evaluate(() => !__bf.G.edit && [...__bf.G.builds.values()].find(b => b.k === 'w').v === 18));
  check('no page errors', errs.length === 0, errs);
  console.log(res.filter(Boolean).length + '/' + res.length + ' passed');
  await b.close();
  process.exit(res.every(Boolean) ? 0 : 1);
})();
