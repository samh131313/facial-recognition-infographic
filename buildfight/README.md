# Build Fight

A box-fight style 1v1 build battle for the Liquidity site (original code and art).

- `bf_server.py`: game server (WebSocket `/buildfight/ws`) plus Flask routes (`/buildfight/`, `/buildfight/health`).
  - It's authoritative for health/shields, ammo, fire rate, lag-compensated hits, builds, edits, rounds, rematches and reconnects.
- `static/index.html`, `static/bf_game.js`: the client.
  - Third-person movement, sprint, jump, aim/zoom, rifle and shotgun, walls/floors/ramps/cones, edits.
  - Offline practice against a bot.
  - Private-room online 1v1.
- `static/three.min.js`: Three.js r159 (MIT License, © 2010-2023 three.js authors), bundled so the game doesn't depend on a CDN.

Install and update with `scripts/buildfight_install.py` (see that file).
