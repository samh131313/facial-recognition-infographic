#!/usr/bin/env bash
# Nightly backup of the website's /data volume (code, chat.db and other databases, media, packs).
# Runs on the VPS host as root, from cron. Keeps the newest KEEP archives in DEST (root-only).
#
#   install:  cp scripts/site_backup.sh /opt/backups/site_backup.sh && chmod 700 /opt/backups/site_backup.sh
#   cron:     echo '45 9 * * * root /opt/backups/site_backup.sh >> /var/log/liquidity-site-backup.log 2>&1' > /etc/cron.d/liquidity-site-backup
#   restore:  see the end of this file
#
# SQLite databases are copied with SQLite's own backup API inside the container, so the copy is
# consistent even while the site is writing. Everything else is copied as-is. Safe to re-run.
set -euo pipefail

CONTAINER=${CONTAINER:-liquidity_web}
DEST=${DEST:-/opt/backups/site}
KEEP=${KEEP:-7}
STAMP=$(date -u +%Y-%m-%d_%H%M)
OUT="$DEST/site-$STAMP.tar.gz"

umask 077
mkdir -p "$DEST"
chmod 700 "$DEST"
WORK=$(mktemp -d "$DEST/.work-XXXXXX")
trap 'rm -rf "$WORK"; docker exec "$CONTAINER" rm -rf /tmp/lq-dbcopy >/dev/null 2>&1 || true' EXIT

echo "[$(date -u +%FT%TZ)] backup start"

# 1. Consistent copies of every SQLite database under /data, made inside the container.
DBLOG=$(docker exec -i "$CONTAINER" python - <<'PY'
import os, sqlite3
out = '/tmp/lq-dbcopy'
os.makedirs(out, exist_ok=True)
n = 0
for root, dirs, files in os.walk('/data'):
    for f in files:
        if f.endswith(('.db', '.sqlite', '.sqlite3')):
            src = os.path.join(root, f)
            dst = os.path.join(out, os.path.relpath(src, '/data'))
            os.makedirs(os.path.dirname(dst), exist_ok=True)
            s = sqlite3.connect('file:%s?mode=ro' % src, uri=True)
            d = sqlite3.connect(dst)
            s.backup(d)
            ok = d.execute('PRAGMA integrity_check').fetchone()[0]
            d.close(); s.close()
            print('db', os.path.relpath(src, '/data'), ok)
            if ok != 'ok':
                raise SystemExit('integrity check failed for ' + src)
            n += 1
print('databases copied:', n)
PY
)
echo "$DBLOG"
# Without that output the step didn't run; never archive live databases silently.
echo "$DBLOG" | grep -q '^databases copied: ' || { echo "database copy step did not run, stopping"; exit 1; }

# 2. Copy /data out, then put the consistent database copies over the live-copied ones.
docker cp "$CONTAINER:/data/." "$WORK/data"
docker cp "$CONTAINER:/tmp/lq-dbcopy/." "$WORK/data"
find "$WORK/data" \( -name '*.db-wal' -o -name '*.db-shm' -o -name '__pycache__' \) -prune -exec rm -rf {} +

# 3. Archive, then keep only the newest KEEP.
tar -C "$WORK" -czf "$OUT.tmp" data
mv "$OUT.tmp" "$OUT"
ls -1 "$DEST"/site-*.tar.gz | sort | head -n -"$KEEP" | xargs -r rm -f
echo "[$(date -u +%FT%TZ)] backup OK: $OUT ($(du -h "$OUT" | cut -f1)); kept newest $KEEP"

# Restore (by hand, only when needed):
#   docker stop liquidity_web
#   mkdir /tmp/restore && tar -C /tmp/restore -xzf /opt/backups/site/site-<date>.tar.gz
#   docker cp /tmp/restore/data/. liquidity_web:/data      # overwrites /data with the backup
#   docker start liquidity_web
