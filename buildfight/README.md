# Build Fight

A 1v1 build battle for the Liquidity site. All code, models, textures, icons and sounds are original.

- `bf_server.py`: the game server (WebSocket `/buildfight/ws`) plus Flask routes (`/buildfight/`, `/buildfight/health`).
  - It's authoritative for health/shields, ammo, fire rate, lag-compensated hits, builds, edits, rounds, rematches and reconnects.
- `static/bf_core.js`: shared rules (grid, weapons, build geometry, edit masks, ray tests). Must match `bf_server.py`.
- `static/bf_art.js`: the stylized world and assets, all generated in code:
  - toon materials, outlines, sky, clouds, terrain and arena;
  - the character rig with procedural animation, weapons and build pieces;
  - particles, debris and synthesized sounds.
- `static/bf_game.js`, `static/index.html`: the client.
  - Movement, over-the-shoulder camera with build collision, rifle and pump shotgun.
  - Walls, floors, ramps and cones with a snapped translucent preview.
  - Tile edit mode: wall 3x3, floor 2x2, ramp direction, cone shape.
  - HUD, settings with rebindable controls, graphics quality.
  - Offline practice against a bot; private-room online 1v1.
- `static/three.min.js`: Three.js r159 (MIT License, © 2010-2023 three.js authors), bundled so the game doesn't depend on a CDN.

Edit values:
- Wall `v` is a 9-bit mask of removed tiles (bit = row*3+col, row 0 at the bottom; 18 = door).
- Floor `v` is a 4-bit mask (bit = row*2+col).
- Ramp direction is stored in `o` (0 +z, 1 +x, 2 -z, 3 -x).
- Cone `v` is 0 pyramid, 1 ridge along z, 2 ridge along x.

Install and update with `scripts/buildfight_install.py` (see that file).

Development: `python buildfight/dev_server.py` runs the game alone; tests live in `tests/`. Coding agents: see `AGENTS.md`.

Controls: build keys select a piece and keep it selected, including repeated presses or the alternate mouse bind. Select a weapon to leave building or editing. Losing focus or pausing releases movement, shooting, and tile dragging without confirming the edit.

Browser tests select the existing low graphics preset for software rendering. The rebound movement check waits up to five seconds for actual movement rather than assuming a fixed frame rate.
