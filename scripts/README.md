# scripts/

Every script here changes the live website or the server **only when someone runs it**. Committing a
change to this folder does nothing by itself.

> **Don't rename or move these files.** `mc_features_setup.sh` downloads `smp_stats_export.py` from
> this branch by URL, and the guides link to scripts by path.

## 1. Website patch scripts (run inside the website container)

`flask_app.py` isn't in git (see the root README), so website features were added as patch scripts.
They all follow the same pattern:

- They find an exact piece of text in `/data/mysite/flask_app.py`. If it isn't there, they change **nothing** and say so.
- They save a backup the first time they change something: `flask_app.py.bak-<name>`.
- They check that the new file compiles before replacing the old one.
- They detect a patch that is already applied, so re-running them is designed to be safe.

How to run one (on the VPS host):
```bash
docker cp scripts/<script>.py liquidity_web:/tmp/
docker exec liquidity_web python /tmp/<script>.py        # optional arg: site folder, default /data/mysite
docker restart liquidity_web                              # drops live connections for ~10 s
```
Argument exceptions:
- `fix_ice.py` takes the path of `flask_app.py` itself.
- `mc_beta112_install.py` takes the game `.html` first, then the site folder.
- `buildfight_install.py` takes the `buildfight/` folder first, then the site folder.

**Resource-pack sections:** `mc_packs_update.py` and `mc_112_page.py` rebuild their whole sections.
If you re-run either one, re-run `mc_extra_packs.py` afterwards, or the extra packs disappear from the
pages. Run in that order, the three scripts give exactly the same file as before.

To undo one, copy its `flask_app.py.bak-<name>` back over `flask_app.py` and restart. Backups are
whole-file copies, so restoring an old one also undoes every patch applied after it.

Applied in this order. Later scripts expect the text that earlier ones leave behind.

| # | Script | Backup suffix | What it does |
|---|---|---|---|
| 1 | `fix_ice.py` | `.bak-ice` | Accepts the escaped quotes Appliku puts in `LIQUIDITY_EAGLER_ICE_SERVERS` |
| 2 | `mc_web_update.py` | `.bak-mcweb` | Adds the 24/7 server (Liquidity SMP, `wss://<site>/mc`) to the Minecraft page and the game's server list |
| 3 | `mc_packs_update.py` | `.bak-packs` | "Resource packs" card on `/minecraft` (X-ray, Fullbright) |
| 4 | `mc_smp_help_update.py` | `.bak-smphelp` | "Liquidity SMP commands" help section |
| 5 | `mc_beta112_install.py` | `.bak-beta112` | Installs Eaglercraft 1.12.2 at `/minecraft/beta/` (takes the game `.html` as an argument) |
| 6 | `mc_112_page.py` | `.bak-112page` | Full `/minecraft-1.12` page; renames the old one to "Minecraft 1.9.4" |
| 7 | `mc_embed_apps.py` | `.bak-embed` | Opens the 1.12 page and the multiplayer test inside the chat |
| 8 | `mc_stats_site.py` | `.bak-stats` | SMP online widget and `/smp-stats` page (reads the file from `smp_stats_export.py`) |
| 9 | `mc_extra_packs.py` | `.bak-extrapacks` | Builds and lists extra resource packs for both game versions |
| 10 | `mobile_fix.py` | `.bak-mobile` | Phone layout fixes for the chat (≤ 800 px wide only) |
| 11 | `notify_fix.py` | `.bak-notify` | Push notifications signed for the new site, plus a notification self-check |
| 12 | `mc_fullbright_fix.py` | `.bak-fullbright` | Fixes "Failed to fetch" on the Fullbright button |
| 13 | `notify_apps_fix.py` | `.bak-notifyapps` | Notifications and pop-ups while an app is open inside the chat |
| 14 | `relay_lockdown.py` | `.bak-relaylock` | Only the site's own Minecraft pages may use `/eagler-relay` (undone by #20) |
| 15 | `buildfight_install.py` | `.bak-buildfight` | Installs or updates Build Fight. It copies the folder and adds the routes, WebSocket and sidebar link. Its arguments are the `buildfight/` folder and the site folder. See `buildfight/README.md`. |
| 16 | `chat_polish_v8.py` | `.bak-polish8` | Global AI always shown as "AI" (one colour); private per-viewer nicknames; per-user GIF favorites (files in `/data/mysite/gif_favorites/`); cloak tab uses an embedded Canvas icon |
| 17 | `mc_changelog_site.py` | `.bak-changelog` | "SMP updates" page (`/smp-updates`) and sidebar app: every changelog from the Minecraft server, newest first (data via `smp_stats_export.py`) |
| 18 | `mc_tpr_text.py` | `.bak-tprtext` | Updates the `/tpr` line in the SMP command help on both Minecraft pages to 7,500–100,000 blocks (LiquidityGuard 1.7) |
| 19 | `mc_smp_help_numbers.py` | `.bak-helpnumbers` | SMP command help matches the real settings: 6 homes, 5 s + 30 s teleports, /tpa expires in 2 min, no teleports 10 s after a hit |
| 20 | `relay_open.py` | `.bak-relayopen` | Undoes #14: `/eagler-relay` accepts every site, downloaded HTML (null origin) and apps (applied 17 Dec 2026) |

## 2. Server setup (run on the VPS host as root)

| Script | What it does | Re-run? |
|---|---|---|
| `wireguard_setup.sh` | Personal WireGuard VPN; `bash wireguard_setup.sh <device>` adds a device | yes, to add devices |
| `turn_setup.sh` | coturn TURN server for Eaglercraft shared worlds and voice | one-time |
| `mc_server_setup.sh` | The 24/7 Minecraft server: Paper 1.12.2 + EaglerXServer + Via*, in `/opt/minecraft/server`, systemd unit `minecraft` | one-time |
| `site_backup.sh` | Nightly backup of the website's `/data` (consistent SQLite copies, keeps the newest 7 in `/opt/backups/site`). Install steps at the top of the file. | cron, nightly |
| `mc_smp_setup.sh` | Survival settings: LuckPerms, EssentialsX teleport delays, homes, etc. (backups `*.bak-smp`) | careful: re-applies its settings |
| `mc_features_setup.sh` | Voice chat, plus the 5-minute `liquidity-smp-stats` timer (downloads `smp_stats_export.py` from this branch) | one-time |
| `server_tuneup.sh` | Swap file, Minecraft memory, other host tuning | safe |
| `smp_stats_export.py` | Runs every 5 minutes from that timer (installed as `/usr/local/bin/liquidity-smp-stats`). Summarizes player stats into the website's `smp_stats.json`, plus the LiquidityGuard changelog for the SMP updates page. `MC_DRYRUN=1` skips copying into the container. Optional `/var/lib/liquidity/smp_stats_adjust.json` corrects website numbers per player, e.g. `{"Ayanakoji": {"player_kills": -15}}` (never touches game files). | automatic |
| `mc_import_world.py` | Imports an Eaglercraft world (vanilla `.zip`) into the server | on demand |
| `mc_epk_players.py` | Recovers player inventories from an Eaglercraft `.epk` world export | on demand |

## 3. One-time migration (already done)

| Script | Where |
|---|---|
| `export_from_pythonanywhere.sh` | PythonAnywhere Bash console: packs the old site into `liquidity-export.tar.gz` |
| `server_import.sh` | VPS host: hands the export to the container's `/data` volume |

## Checks before committing a change here
```bash
python -m py_compile scripts/*.py
for f in scripts/*.sh; do bash -n "$f"; done
```
Try a patch script on a **copy** of the site folder first:
```bash
python scripts/<script>.py /path/to/copy-of-mysite
```
