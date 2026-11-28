# Agents: read this first

This repository runs a live website (Liquidity) and its Minecraft setup. Most folders deploy straight to
production, so treat everything outside your task as off limits.

- Working on the **Build Fight** game? Read `buildfight/AGENTS.md` and change only files under `buildfight/`
  (plus the file list in `scripts/buildfight_install.py` if you add a static file).
- Don't modify `app/`, `appliku/`, `mirror/`, `azure-mirror/`, `minecraft-packs/`, `Dockerfile`,
  `requirements.txt` or other `scripts/` unless the owner explicitly asks for that folder.
- Never commit secrets, databases, exports or personal data. This repository is public.
- Don't deploy, SSH into servers, or change hosting settings. Commit to a branch and summarize; the owner deploys.
