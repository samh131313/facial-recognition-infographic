# Agents: read this first

This repository supports a **live** website (Liquidity) and a **live** Minecraft server, both
used by real people. Read `README.md` ("How production works" and "Repository map") before you
start.

## Ground rules

1. **Stay inside the folder your task is about.** For Build Fight, read `buildfight/AGENTS.md` and change only
   `buildfight/`. If you add a new static file, also update the file list in `scripts/buildfight_install.py`.
2. **These paths deploy straight to production** when Appliku rebuilds: `Dockerfile`, `requirements.txt`,
   `appliku/`, `app/`. Don't change them unless the owner explicitly asks for that.
3. **Don't rename or move files, and don't rename the branch** `claude/pythonanywhwre-chromebook-migration-yo2dk7`.
   Server scripts and guides download files from it by URL (see `scripts/README.md`).
4. **The website's main code (`flask_app.py`) isn't in this repo.** You can't edit it directly.
   - Website changes ship as patch scripts in `scripts/`, following the pattern described in
     `scripts/README.md`: exact-text anchors, a backup, a compile check, safe to re-run.
   - Never put `flask_app.py` in `app/`. The repo is public, and an old copy would undo the live patches.
5. **Never commit secrets** (keys, passwords, tokens, cookies), databases, exports, server IPs or personal data.
6. **Don't deploy, SSH into servers, run scripts against the live site, or change hosting settings.**
   Commit to a new branch, summarize what changed and how you tested it, and let the owner deploy.
7. **Test before you finish.**
   - Build Fight: the suites in `buildfight/tests/`.
   - Scripts: `python -m py_compile` / `bash -n`, and try patch scripts on a copy of the site folder.
   - Report exact results. If you couldn't run something, say so instead of claiming it passed.
