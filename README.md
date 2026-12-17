# Liquidity

Liquidity is a private website: chat, apps, Eaglercraft (browser Minecraft), a 24/7 Minecraft SMP and
the Build Fight game. This repository holds everything **except** the website's main code, which
lives on the server.

> **Agents and new maintainers:** read [`AGENTS.md`](AGENTS.md) before changing anything. Several
> paths in this repo are used directly by the live site and server.

## How production works

**Server:** one VPS (moved off the original Hetzner box in Dec 2026; 3 vCPU, ~12 GB RAM). It runs three separate things:

| Part | Where it lives on the server | Built or updated from this repo by |
|---|---|---|
| **Website.** Flask app `flask_app.py` (about 900 KB) under uvicorn, behind a site password. Chat, apps, Minecraft pages, Eaglercraft relay (`/eagler-relay`), multiplayer tests, Build Fight. | Docker container `liquidity_web`, managed by **Appliku**. Code and data are on the persistent volume `/data` (`/data/mysite/flask_app.py`, `/data/chat.db`, ...). | **Container:** Appliku builds this repo's `Dockerfile` (with `appliku/`, `app/`, `requirements.txt`). **Website features:** the patch scripts in `scripts/`, run inside the container. |
| **Minecraft SMP.** Paper 26.3 behind a Velocity proxy, with EaglerXServer (Eaglercraft), Geyser + Floodgate (Bedrock) and ViaVersion/ViaBackwards/ViaRewind, so Java 1.12 to 26.3, Bedrock and Eaglercraft play together. Browsers connect at `wss://<site>/server` (open to any page) or `wss://<site>/mc` (site pages only); Java on port 25565, Bedrock on 19132. Server plugins: AuthMe, EssentialsX, LuckPerms, GrimAC, LiquidityGuard, WorldEdit, WorldGuard, SkinsRestorer, Chunky (spark is built into Paper). | On the host at `/opt/minecraft26/` (systemd services `minecraft26` and `minecraft26-velocity`; JVM flags in the `minecraft26.service.d` drop-in: 6 GB fixed heap + Aikar G1 flags). A separate test copy runs only on demand. | `scripts/mc_*.sh` and `minecraft-plugins/` (run on the host as root; test copy first) |
| **Helpers.** TURN server for voice and shared worlds, WireGuard VPN, SMP stats timer. | On the host. | `scripts/turn_setup.sh`, `wireguard_setup.sh`, `mc_features_setup.sh` |

Other things to know:
- **Why `flask_app.py` isn't in git:** the repo is **public** and the app was imported from PythonAnywhere. Website features were added with small, re-runnable patch scripts. Each one finds an exact piece of text in `flask_app.py`, edits it, checks that the result compiles, and keeps a backup as `flask_app.py.bak-<name>`. See [`scripts/README.md`](scripts/README.md) for the catalog and the order they were applied.
- **Secrets** (API keys, the site password, the push key) live only on the server: in `secret.py` on the volume, and as `LIQ_SECRET_*` variables in Appliku. Never commit them.
- **Backup addresses:** `mirror/` (Cloud Run) and `azure-mirror/` (Azure) are tiny forwarders to the main site. They store nothing.

## Repository map

| Path | What it is | Changing it affects |
|---|---|---|
| `Dockerfile`, `requirements.txt`, `appliku/` | The website container: Python 3.12, uvicorn start-up, first-run import, secrets file build, HTTPS wrapper | **Production, on the next Appliku deploy** |
| `app/` | Empty on purpose. It would hold `flask_app.py` only if the repo were private. | Production (copied over the volume on deploy) |
| `scripts/` | Patch scripts for the website, plus Minecraft and server setup scripts. See [`scripts/README.md`](scripts/README.md). | Nothing until someone runs them. **Some are downloaded by URL from this branch, so don't rename or move them.** |
| `buildfight/` | The Build Fight game: server module, client, tests, dev server. See [`buildfight/README.md`](buildfight/README.md). | Nothing until `scripts/buildfight_install.py` is run on the server |
| `minecraft-plugins/` | Custom Minecraft server plugins (prebuilt jars + source + tests). See `minecraft-plugins/liquidity-guard/README.md`. | Nothing until a jar is copied to the server |
| `minecraft-packs/` | X-ray resource packs (zips are prebuilt) and the scripts that build them | Nothing until copied to the site |
| `mirror/`, `azure-mirror/` | Backup-address forwarders | Only those mirrors, when redeployed |

**The branch name `claude/pythonanywhwre-chromebook-migration-yo2dk7` is load-bearing.**
`scripts/mc_features_setup.sh` and the guides below download files from it by URL.

## Testing

- **Build Fight:** `python buildfight/dev_server.py`, then the three suites in `buildfight/tests/`. See `buildfight/AGENTS.md`.
- **Scripts:** at least `python -m py_compile` and `bash -n` before committing. Patch scripts can be tried on a *copy* of `flask_app.py`: they take the site folder as an argument, e.g. `python scripts/x.py /path/to/copy`.
- **Website:** it can only be exercised with a copy of `flask_app.py` from the server, which this repo doesn't contain.

---

# Rebuilding from scratch: the original migration guide

These are the steps that first moved Liquidity from PythonAnywhere to Appliku on Hetzner. You only need
them to rebuild the server. The live server today is a Hetzner CX23 in Helsinki at `liquidity.applikuapp.com`.

This moves the Liquidity chat (Flask + Eaglercraft relay WebSockets) from
`gerbilzillo.pythonanywhere.com` to **`yourname.applikuapp.com`**, which opens on the Chromebook.

- **Hetzner** rents you the server (about €4–5/month).
- **Appliku** (free plan) builds this repo's `Dockerfile` on that server and serves it over HTTPS.
- One **persistent volume at `/data`** holds everything, laid out like your PythonAnywhere home folder:

```
/data/chat.db  /data/gpt.db  /data/.flask_session_key
/data/mysite/  flask_app.py  gpt_router.py  secret.py
               media/  pages/  downloads/  minecraft_game/  fps_test/
```

`flask_app.py` runs **unchanged** through its ASGI entry point (`multiplayer_asgi`) under uvicorn.
`appliku/asgi_entry.py` only tells it that visitors are on HTTPS, so the site-password form and the
Eaglercraft relay's origin checks pass behind Appliku's proxy.

Your secrets, databases and uploads are never committed. They travel inside `liquidity-export.tar.gz`
straight onto the server volume.

---

## Step 1: Hetzner server

1. Sign up at <https://www.hetzner.com/cloud> and add your card. They may ask for ID verification.
2. Create a **project**, then **Add Server**:
   - **Location:** Ashburn or Hillsboro (US), or whichever is closest to you.
   - **Image:** Ubuntu (the LTS version Appliku lists as supported).
   - **Type:** shared vCPU, the smallest x86 option (CX22 / CPX11, 2 vCPU / 2–4 GB).
   - **SSH key:** skip it unless you have one. Hetzner then emails you the root password.
   - Create it and note the **IP address**.

## Step 2: Appliku

1. Sign up at <https://appliku.com> and connect your **GitHub** account.
2. **Servers → Add server**. Choose Hetzner or a custom server and follow the prompts to connect the
   server from step 1. Appliku installs its tools on it, which takes a few minutes.
3. **Create application**:
   - **Repository:** `samh131313/facial-recognition-infographic`
   - **Branch:** `claude/pythonanywhwre-chromebook-migration-yo2dk7`
   - **Build:** *Dockerfile* (`Dockerfile` in the repo root)
   - **Web process / port:** container listens on **8000** (it also honours `$PORT`)
   - **Volume:** add one with **target / container path `/data`**. *This is essential: without it,
     every deploy wipes your data.*
   - **Name:** this becomes `NAME.applikuapp.com`.
4. **Deploy.** The app starts and *waits* for your data. Its logs say
   `waiting for liquidity-export.tar.gz`.

## Step 3: Move your data from PythonAnywhere

1. In a PythonAnywhere **Bash console**:
   ```bash
   curl -fsSL https://raw.githubusercontent.com/samh131313/facial-recognition-infographic/claude/pythonanywhwre-chromebook-migration-yo2dk7/scripts/export_from_pythonanywhere.sh | bash
   ```
   Then download `liquidity-export.tar.gz` from the **Files** page (home folder). Stop using the old
   site from this point.
2. On your Windows PC, in **PowerShell** (from the folder holding the download):
   ```powershell
   scp liquidity-export.tar.gz root@SERVER_IP:/root/
   ssh root@SERVER_IP
   ```
3. Now on the server:
   ```bash
   curl -fsSL https://raw.githubusercontent.com/samh131313/facial-recognition-infographic/claude/pythonanywhwre-chromebook-migration-yo2dk7/scripts/server_import.sh | bash
   ```
   Within 10 seconds the app imports everything and starts. Open `https://NAME.applikuapp.com`
   and enter your usual site password.

## Step 4: Check it on the Chromebook

- `https://NAME.applikuapp.com` loads; log in and see your old messages.
- `https://NAME.applikuapp.com/multiplayer-test`, join a room: **this confirms WebSockets (wss) get
  through your Chromebook's filter.**
- Upload a file of about 10 MB in chat. If that fails, raise the upload / body size limit in Appliku's
  app settings (Liquidity sends up to 8 MB chunks, and single uploads up to 72 MB).
- Eaglercraft relay address: `wss://NAME.applikuapp.com/eagler-relay`.

---

## Backup address on Cloud Run (`*.run.app`)

`mirror/` is a tiny nginx service for Google Cloud Run. It forwards every request and WebSocket
to the Appliku site, so if `applikuapp.com` is ever blocked you can use `https://liquidity-mirror-….run.app`.
All data stays on the Hetzner server. It costs pennies, because it only runs while forwarding.

1. Install the Google Cloud SDK, run `gcloud auth login`, and create a project with billing.
2. Run this from the repo folder:
   ```powershell
   powershell -ExecutionPolicy Bypass -File mirror\deploy-mirror.ps1 -ProjectId YOUR-PROJECT -Target liquidity.applikuapp.com
   ```
3. In Appliku, add the printed secret as the environment variable `LIQ_PROXY_SECRET`, then redeploy.
   Without it, the site password form and games refuse the mirror's address.

Limits through the mirror: WebSockets reconnect every 60 minutes, single uploads over 32 MB fail,
and you sign in separately on each address (cookies are per address).

## Backup address on Azure (`*.azurewebsites.net`)

`azure-mirror/` is a tiny Node.js forwarder for Azure App Service (free F1 plan works). It forwards
every request and WebSocket to the Appliku site. All data stays on the Hetzner server.

1. Sign up for **Azure for Students** (college email, no card), then open **Cloud Shell** (`>_` icon, choose Bash) in portal.azure.com.
2. Run:
   ```bash
   git clone -b claude/pythonanywhwre-chromebook-migration-yo2dk7 --depth 1 https://github.com/samh131313/facial-recognition-infographic liq
   bash liq/azure-mirror/deploy.sh liquidity.applikuapp.com
   ```
3. Put the printed secret in Appliku as `LIQ_PROXY_SECRET`, then click Deploy Now. (Use the same secret for every mirror: pass it as the 2nd argument.)

## Changing API keys

In Appliku, open the app's **Environment variables** and add `LIQ_SECRET_<NAME>`, e.g.
`LIQ_SECRET_GROQ_KEY`, `LIQ_SECRET_OPENROUTER_KEY`, `LIQ_SECRET_CHAT_PASSWORD`. Then restart or redeploy.
These override the matching values from your old `secret.py`.

## Editing the code

Right now the code comes from the PythonAnywhere export (stored on the volume). To edit it through
GitHub, make this repo **private**, then put `flask_app.py` and `gpt_router.py` in `app/` and push.
Every deploy copies them over the volume's copy.

> **Warning:** never do this while the repo is public. Also, start from the *current* server copy
> (`/data/mysite/flask_app.py`), because it includes every patch from `scripts/`. An older copy
> would silently undo them on the next deploy.

## Files (migration kit)

- `Dockerfile`: Python 3.12 plus your requirements
- `appliku/start.sh`: runs `prepare.py`, then uvicorn on port 8000
- `appliku/prepare.py`: first-time import, code install and `secret.py` build
- `appliku/asgi_entry.py`: HTTPS-aware wrapper around `flask_app:multiplayer_asgi` (also trusts the mirror's host when `LIQ_PROXY_SECRET` matches)
- `azure-mirror/`: Azure App Service backup address (Node forwarder plus `deploy.sh` for Cloud Shell)
- `mirror/`: Cloud Run backup address (nginx forwarder plus `deploy-mirror.ps1`)
- `scripts/export_from_pythonanywhere.sh`: run on PythonAnywhere
- `scripts/server_import.sh`: run on the Hetzner server

A Cloud Run version of this kit is in this branch's history (commit `Cloud Run migration kit…`), if you ever need it.
