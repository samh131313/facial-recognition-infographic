# Build Fight

A 1v1 build battle for the Liquidity site. All code, models, textures, icons and sounds are original.

It has two modes:
- **Practice:** solo against a bot, fully local, works offline once loaded.
- **Online 1v1:** private rooms with a 6-letter code. The server is authoritative, with reconnects and rematches.

Coding agents: read [`AGENTS.md`](AGENTS.md) first.

## Files

| File | Role |
|---|---|
| `bf_server.py` | Game server: WebSocket `/buildfight/ws` and Flask routes (`/buildfight/`, `/buildfight/health`, static files). Authoritative for health/shields, ammo, fire rate, lag-compensated hits, builds, edits, rounds, rematches and reconnects. |
| `static/bf_core.js` | Shared rules (grid, weapons, build geometry, edit masks, ray tests). **Must match `bf_server.py`.** |
| `static/bf_art.js` | World and assets, all generated in code: toon materials, sky, terrain, character rig and animation, weapons, build pieces, particles, synthesized sounds |
| `static/bf_game.js` | Client: input and keybinds, settings, movement, camera, building, edit mode, weapons, practice bot, networking, HUD |
| `static/index.html` | Page, HUD and menus (scripts load in order: three, core, art, game) |
| `static/three.min.js` | Three.js r159 (MIT License, © 2010-2023 three.js authors), bundled so there's no CDN dependency |
| `dev_server.py` | Runs the game alone for development (imitates the site's password gate with the cookie `liq_site_access=dev`) |
| `tests/` | Protocol, end-to-end (two browsers) and settings tests |

## Controls (defaults, all rebindable, 2 binds each)

| Action | Keys |
|---|---|
| Move, jump, sprint | W A S D / arrows · Space · Left Shift |
| Shoot / place / select edit tiles | Left click |
| Aim / reset an edit | Right click |
| Rifle, pump shotgun, reload | 1 · 2 · R |
| Wall, floor, ramp, cone | Q (or mouse 5) · F · E (or mouse 4) · C |
| Edit, and confirm the edit | G |

- Build keys keep the piece selected, even on repeated presses. Choose a weapon to leave building or editing.
- Losing focus or pausing releases held keys and tile dragging without confirming an edit.

## Edit encoding

- **Wall:** `v` is a 9-bit mask of removed tiles (bit = row*3+col, row 0 at the bottom; 18 = door).
- **Floor:** `v` is a 4-bit mask (bit = row*2+col).
- **Ramp:** the direction is stored in `o` (0 +z, 1 +x, 2 −z, 3 −x).
- **Cone:** `v` is 0 pyramid, 1 ridge along z, 2 ridge along x.

## Develop and test

```bash
pip install flask uvicorn asgiref websockets
npm install playwright && npx playwright install chromium
python buildfight/dev_server.py 8000 &        # http://127.0.0.1:8000/buildfight/
python buildfight/tests/protocol_test.py
node buildfight/tests/settings_test.js
node buildfight/tests/e2e_test.js
```
- Each suite prints `N/N passed` and exits non-zero on any failure.
- The browser tests use the low graphics preset, because headless Chromium renders in software (slowly).

## Install on the live site

Run on the VPS host. Replace `<commit>` with the full commit hash to deploy.
```bash
cd /tmp && rm -rf bfdeploy && mkdir bfdeploy && cd bfdeploy
curl -sL https://codeload.github.com/samh131313/facial-recognition-infographic/tar.gz/<commit> | tar xz --strip-components=1
docker cp buildfight liquidity_web:/tmp/ && docker cp scripts/buildfight_install.py liquidity_web:/tmp/
docker exec liquidity_web python /tmp/buildfight_install.py /tmp/buildfight /data/mysite
docker restart liquidity_web
```
- The installer copies the folder to `/data/mysite/buildfight/`.
- It patches `flask_app.py` once: routes, the `/buildfight/ws` dispatch line, and the sidebar link. Its backup is `flask_app.py.bak-buildfight`.
- Re-running it only refreshes the game files.
- The restart briefly drops anyone on the site, including the Eaglercraft relay.
