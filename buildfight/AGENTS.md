# Build Fight: guide for coding agents

Read this whole file before changing anything. It explains what Build Fight is, how it plugs into the
owner's live website, and the rules that keep the site and the Minecraft server running.

## What this is

Build Fight is a browser 3D third-person build-battle game with these modes:
- a solo practice mode against a bot, which works offline once loaded;
- private-room online 1v1 matches.

It is one tab of the owner's website "Liquidity":
- **Website:** a large single-file Flask/ASGI app, `flask_app.py`. It is **not in this repository**. It lives on the server.
- **Hosting:** Appliku, on one small Hetzner VPS, in a Docker container named `liquidity_web`.
- **Shared VPS:** the same VPS also runs the owner's Minecraft server and an Eaglercraft relay. Those are unrelated to this folder and must never be affected.

The live site loads this game as follows:
- `scripts/buildfight_install.py` copies `buildfight/` next to `flask_app.py`.
- It then patches `flask_app.py` in three small places:
  - `_bf.register(app)` adds the Flask routes;
  - one WebSocket dispatch line sends `/buildfight/ws` to `bf_server.socket`;
  - a sidebar link is added.
- The site password check runs **before** any request reaches this code.
- Everything runs in **one uvicorn process**, started with `--ws-max-size 4096`.

You cannot run or see the real site. Use `dev_server.py`, which imitates it (see "Run and test").

## Files

| File | What it is |
|---|---|
| `bf_server.py` | The authoritative game server: rooms, rounds, hits, builds, edits, reconnects. It also has `register(app)` (Flask routes) and `socket(scope, receive, send)` (ASGI WebSocket). |
| `static/bf_core.js` | Shared rules: grid, weapons, build HP, edit limits, crates, piece collision boxes, ray tests, pellet pattern. **Must stay identical to the same values and math in `bf_server.py`.** |
| `static/bf_art.js` | Every visual and audio asset, generated in code: toon materials, sky and terrain, the character rig and `animate()`, weapons, `pieceMesh()`, particles, synthesized sounds. Exposes `window.BFArt`. |
| `static/bf_game.js` | The client: input and keybinds, settings, physics, camera, building, edit mode, weapons, practice bot, networking, HUD, and the `window.__bf` test hook. |
| `static/index.html` | Page, CSS, HUD and menus. Scripts load in this order: `three.min.js`, `bf_core.js`, `bf_art.js`, `bf_game.js`. |
| `static/three.min.js` | Three.js **r159**, UMD build, bundled. |
| `dev_server.py` | Runs the game alone at http://127.0.0.1:8000/buildfight/. |
| `tests/` | `protocol_test.py` (server and protocol), `e2e_test.js` (practice and a two-browser online match), `settings_test.js` (settings, keybinds, input edge cases). Each prints `N/N passed` and exits non-zero on any failure. |
| `../scripts/buildfight_install.py` | The installer the owner runs on the server. |

## Hard rules

1. **Only edit files inside `buildfight/`.**
   - The one exception: if you add a new static file, also add its name to the copy list in `scripts/buildfight_install.py`.
   - Do not touch any other folder in this repo. `app/`, `appliku/`, `mirror/`, `minecraft-packs/`, the root `Dockerfile` and the other scripts all run the live site and Minecraft.
2. **Keep the integration surface unchanged:**
   - routes `/buildfight/`, `/buildfight/ws`, `/buildfight/health` and `/buildfight/<file>`;
   - the signatures `register(app)` and `async socket(scope, receive, send)`;
   - module-level imports must stay standard library only. Flask is imported inside `register()`.
3. **Static files must be in the `STATIC_FILES` whitelist** in `bf_server.py`, or they return 404. Add new ones there and in the installer.
4. **No build step, bundler, npm runtime dependencies, ES modules or CDNs.**
   - Plain scripts that attach to `window`.
   - The game must keep working offline after the page loads.
   - Don't upgrade or replace `three.min.js`. If you need a Three.js example add-on, write it yourself.
5. **The server is authoritative. Never trust the client.**
   - Validate every new message field: type, range, reach, rate, ownership.
   - Keep each client message under **2048 characters**. The server closes the socket on anything bigger, and the live site caps WebSocket frames at 4096.
   - The server also rate-limits to about 60 messages per second (burst 80). Don't add per-frame messages; inputs go at 20 Hz.
6. **Shared rules stay in sync.**
   - Any change to grid, weapons, build HP, edit encoding, crates, piece geometry, ray tests or pellets must be made in **both** `bf_core.js` and `bf_server.py`.
   - Server movement validation allows about 9.5 m/s horizontally (client sprint is 7.6). If you make players faster, update that budget too.
7. **Protocol changes bump `VERSION`** in both `bf_server.py` and `bf_core.js`. Clients send `v` in `hello`, and old cached clients get refused cleanly.
8. **Original content only.**
   - No Fortnite, 1v1.lol or other game's names, logos, models, textures, sounds, maps, UI art or phrases (for example "Victory Royale").
   - Genre mechanics like building, editing and box fights are fine.
   - Assets are made in code (canvas textures, geometry, WebAudio). Don't add downloaded asset packs unless they are CC0 and the source is noted in README.md.
9. **No secrets or personal data in the repo.** The repository is public.
10. **Keep the `window.__bf` hook working.** The tests use it. If you rename something, update the tests in the same change.
11. **Performance matters.** Players use Chromebooks.
    - Keep draw calls low: static scenery is merged by `bake()` in `bf_art.js`.
    - Respect the graphics-quality setting (`high`/`medium`/`low`, `auto` steps down).
    - Don't allocate new geometries or materials every frame.
12. **Don't deploy, don't SSH anywhere, don't change server or hosting config.** The owner deploys after review.

## How it works (key facts)

- **World:**
  - 4 m grid; the arena covers cells -12..11 on x and z (±48 m); build levels 0..9.
  - Wall keys: `w:i:l:j:o`, where `o` is 0 for a wall on the z = j*4 line and 1 for the x = i*4 line.
  - Floor, ramp and cone keys: `k:i:l:j`.
- **Pieces on the wire:** `[key, k, i, l, j, o, v, hp, owner]`.
- **Edits (`v`):**
  - wall: 9-bit mask of *removed* tiles, bit = row*3+col, row 0 at the bottom (18 = door; 511 is not allowed);
  - floor: 4-bit mask, bit = row*2+col (15 not allowed);
  - ramp: the direction is stored in `o` (0 +z, 1 +x, 2 -z, 3 -x);
  - cone: `v` 0 = pyramid, 1 = ridge along z, 2 = ridge along x.
- **Client → server messages:**
  - `hello{v,mode:create|join|resume,room,name,token}`;
  - `i{s,p,yw,pt,w,a,r}` (20 Hz; `w`: 0 rifle, 1 pump, 2 building, 3 editing; `a` flags: 1 aim, 2 reloading, 4 editing, 8 sprint);
  - `f{w,o,d}` shot, `rl{w}` reload, `b{k,i,l,j,o,key}` build, `e{k,v}` edit, `rm` rematch, `p{c}` ping.
- **Server → client messages:**
  - setup and phases: `welcome`, `ph` (phase, score, names, online, rematch flags), `reset` (new round), `fix` (movement snap-back);
  - builds and edits: `b+` (pieces, `sync` flag on join), `bx` (build rejected), `b-` (destroyed), `bh` (build hp), `be` (edit result or correction);
  - snapshots: `s` (20 Hz rows `[slot,x,y,z,yaw,pitch,weapon,hp,shield,alive,online,ammo0,ammo1,flags]`, time `tm`);
  - combat: `sh` (opponent shot, for effects), `hit`, `ko`;
  - other: `err`, `P` (pong).
- **Client prediction:**
  - Own movement is predicted locally with AABB collision and ramp/cone surface snapping.
  - The opponent is drawn about 110 ms in the past (interpolated).
  - Builds and edits show immediately; the server confirms them, or rejects with `bx` / corrects with `be`.
- **Hits:** the server does lag-compensated hitscan. It rewinds the target by `min(0.6, rtt/2 + 0.1)` seconds and ray-tests crates, builds and the player (head box ×1.5). The client only shows effects.
- **Practice mode is fully local:** bot, damage, builds. Nothing is sent to the server.

## Run and test (all must pass before you finish)

```
pip install flask uvicorn asgiref websockets
npm install playwright && npx playwright install chromium

python buildfight/dev_server.py 8000 &           # leave running
python buildfight/tests/protocol_test.py          # every check must pass
node buildfight/tests/settings_test.js
node buildfight/tests/e2e_test.js                 # slow under software rendering (a few minutes)
```

- Screenshots go to `buildfight/tests/shots/`, which is gitignored. Look at them after visual changes.
- Headless Chromium uses software rendering and may run at about 5–10 fps. That is expected, and the game's physics handles low frame rates.
- If you change the WebGL options, keep launch args such as `--use-gl=angle --use-angle=swiftshader` working.
- **Add tests for each new feature,** in the same style.
- If you can't run the browser tests in your environment, say so clearly in your summary. Don't claim they passed.

## When you finish

Commit on a new branch (not `main`) and write a summary listing:
- what changed, per file;
- any protocol, `VERSION` or shared-rule changes;
- any new static files, and confirmation that they were added to `STATIC_FILES` and the installer;
- the test results (exact pass counts) and any manual checks;
- anything unfinished or risky.
