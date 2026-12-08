"""Add a "Minecraft 26.3" tab: the official Eaglercraft 26.3 client at /minecraft/263/ (1.12 and 1.9 untouched).

  python /tmp/mc_263_page.py /tmp/eaglercraft-26.3-d1f498e8-660812af.zip [/data/mysite] [--live]
  then: docker restart liquidity_web            (no Appliku deploy needed)

* Accepts ONLY the official CDN zip
  https://cdn.eaglercraft.net/objects/dl/26.3/eaglercraft-26.3-d1f498e8-660812af.zip
  (zip sha256 660812af..., exactly one file eaglercraft-26.3-d1f498e8.html, 78,104,158 bytes, html sha256 9384a809...).
  Anything else: nothing changes.
* Launch options (patched into the client's own eaglercraftXOpts block, exact-text anchor):
  SEPARATE browser storage (localStorage namespace, worlds DB, resource-pack DB) so 26.3 can never touch the
  1.12 or 1.9 saves on the same site; the site's own relay (/eagler-relay) as the only relay.
  Without --live: no server is pre-filled and the page shows "Liquidity SMP 26.3 coming soon" (singleplayer only).
  With --live (only once the 26.3 server is live): Liquidity SMP (wss://<site>/mc) is pre-filled and the banner goes.
* The route sends a Content-Security-Policy that only allows this site: connect-src 'self' + the site's own
  wss:// /eagler-relay (and /mc when live). That blocks the client's analytics call, its default outside
  servers (ArchMC, Hypixel) and outside relays.
* Saves the game as minecraft_game/client263.html.gz, adds the /minecraft/263/ route, a "Minecraft 26.3"
  sidebar row next to the 1.12.2 / 1.9.4 rows, and lets it open inside the chat like the other game pages.
Safe to re-run (re-running with or without --live switches the mode). Backup: flask_app.py.bak-mc263
"""
import gzip
import hashlib
import io
import os
import py_compile
import shutil
import sys
import zipfile

ARGS = [a for a in sys.argv[1:] if not a.startswith('--')]
LIVE = '--live' in sys.argv[1:]
SRC = ARGS[0] if len(ARGS) > 0 else '/tmp/eaglercraft-26.3-d1f498e8-660812af.zip'
SITE = ARGS[1] if len(ARGS) > 1 else '/data/mysite'

ZIP_SHA = '660812afe064de1da9d535652ec267c9291317a89e78b43b57554965088a7fda'
HTML_NAME = 'eaglercraft-26.3-d1f498e8.html'
HTML_SIZE = 78104158
HTML_SHA = '9384a8093cbd67ad17c04d21af52d784ed31063b391c3e576ad93611f1e51276'

OPTS_ANCHOR = '\t\t\tworldsDB: "worlds",\n\t\t\tresourcePacksDB: "resourcePacks",\n'
SERVER_LINE = ('\t\t\tservers: [{ addr: new URL("/mc", document.baseURI).href.replace(/^http/, "ws"), '
               'name: "Liquidity SMP", hideAddr: false }],\n')
OPTS = ('\t\t\tworldsDB: "worlds_263",\n'
        '\t\t\tresourcePacksDB: "resourcePacks_263",\n'
        '\t\t\tlocalStorageNamespace: "_eaglercraft263",\n'
        '__SERVERS__'
        '\t\t\trelays: [{ addr: new URL("/eagler-relay", document.baseURI).href.replace(/^http/, "ws"), '
        'comment: "Liquidity", primary: true }],\n'
        '\t\t\tcheckRelaysForUpdates: false,\n'
        '\t\t\tallowServerRedirects: false,\n')

BANNER = ('<div id="lq263_soon" role="status" style="position:fixed;top:0;left:0;right:0;z-index:2147483647;'
          'background:#1f2937;color:#fff;font:14px/1.4 system-ui,sans-serif;padding:8px 40px 8px 12px;'
          'text-align:center">Liquidity SMP 26.3 coming soon &mdash; for now this tab is singleplayer only. '
          'To play on Liquidity SMP, use Minecraft 1.12.2 or 1.9.4.'
          '<button type="button" aria-label="Close" onclick="this.parentNode.remove()" style="position:absolute;'
          'right:8px;top:4px;background:none;border:0;color:#fff;font-size:20px;cursor:pointer">&times;</button></div>\n')
BANNER_ANCHOR = '</body>'

ROUTE = '''MINECRAFT_263_LIVE = __LIVE__


@app.get('/minecraft/263')
def minecraft_263_redirect():
    from flask import redirect
    return redirect('/minecraft/263/', code=301)


@app.get('/minecraft/263/')
def minecraft_263():
    from pathlib import Path
    from flask import send_file, abort
    asset = Path(__file__).resolve().parent / 'minecraft_game' / 'client263.html.gz'
    if not asset.is_file():
        abort(503, description='Minecraft 26.3 is not installed.')
    host = request.host
    wss = ["wss://" + host + "/eagler-relay"]
    if MINECRAFT_263_LIVE:
        wss.append("wss://" + host + "/mc")
    r = send_file(asset, mimetype='text/html', conditional=True, max_age=3600)
    r.headers['Content-Encoding'] = 'gzip'
    r.headers['X-Content-Type-Options'] = 'nosniff'
    r.headers['Referrer-Policy'] = 'no-referrer'
    # Only this site: blocks the client's analytics, its default outside servers and outside relays.
    r.headers['Content-Security-Policy'] = (
        "default-src 'none'; "
        "script-src 'self' 'unsafe-inline' 'unsafe-eval' 'wasm-unsafe-eval' blob: data:; "
        "worker-src 'self' blob: data:; "
        "connect-src 'self' " + " ".join(wss) + " blob: data:; "
        "img-src 'self' blob: data:; media-src 'self' blob: data:; font-src 'self' data:; "
        "style-src 'self' 'unsafe-inline'; "
        "frame-ancestors 'self'; base-uri 'none'; form-action 'none'")
    return r


'''
ROUTE_ANCHOR = "@app.get('/minecraft/health')"
ROW_ANCHOR = '<a class="row" href="/minecraft-1.12">Minecraft 1.12.2</a>'
ROW = '<a class="row" href="/minecraft/263/">Minecraft 26.3</a>'
EMBED_ANCHOR = r"\'/minecraft-1.12\',"
EMBED = r"\'/minecraft/263/\',"


def load_game():
    raw = open(SRC, 'rb').read()
    if hashlib.sha256(raw).hexdigest() != ZIP_SHA:
        sys.exit('Fingerprint mismatch: not the official eaglercraft-26.3-d1f498e8-660812af.zip. Nothing changed.')
    z = zipfile.ZipFile(io.BytesIO(raw))
    infos = z.infolist()
    if len(infos) != 1 or infos[0].filename != HTML_NAME or infos[0].file_size != HTML_SIZE:
        sys.exit('Zip contents are not exactly %s (%d bytes). Nothing changed.' % (HTML_NAME, HTML_SIZE))
    html = z.read(infos[0])
    if len(html) != HTML_SIZE or hashlib.sha256(html).hexdigest() != HTML_SHA:
        sys.exit('Game file fingerprint mismatch. Nothing changed.')
    return html.decode('utf-8')


def patch_game(html):
    if html.count(OPTS_ANCHOR) != 1:
        sys.exit('Launch options anchor not found exactly once. Nothing changed.')
    html = html.replace(OPTS_ANCHOR, OPTS.replace('__SERVERS__', SERVER_LINE if LIVE else '\t\t\tservers: [],\n'))
    if not LIVE:
        if html.count(BANNER_ANCHOR) != 1:
            sys.exit('</body> not found exactly once. Nothing changed.')
        html = html.replace(BANNER_ANCHOR, BANNER + BANNER_ANCHOR)
    return html


def patch_app(s):
    if 'def minecraft_263(' in s:
        # Re-run: only switch the live flag.
        want = 'MINECRAFT_263_LIVE = %s' % LIVE
        other = 'MINECRAFT_263_LIVE = %s' % (not LIVE)
        if s.count(want) == 1:
            return s, 'route already present (live=%s)' % LIVE
        if s.count(other) != 1:
            sys.exit('MINECRAFT_263_LIVE flag not found exactly once. Game saved, app unchanged.')
        return s.replace(other, want), 'switched live flag to %s' % LIVE
    for name, anchor in (('route', ROUTE_ANCHOR), ('sidebar row', ROW_ANCHOR), ('chat embed list', EMBED_ANCHOR)):
        if s.count(anchor) != 1:
            sys.exit('%s anchor not found exactly once. Game saved, app unchanged.' % name)
    s = s.replace(ROUTE_ANCHOR, ROUTE.replace('__LIVE__', str(LIVE)) + ROUTE_ANCHOR)
    s = s.replace(ROW_ANCHOR, ROW + ROW_ANCHOR)
    s = s.replace(EMBED_ANCHOR, EMBED + EMBED_ANCHOR)
    return s, 'added /minecraft/263/ route, sidebar row and chat embed entry (live=%s)' % LIVE


def main():
    html = patch_game(load_game())
    app = os.path.join(SITE, 'flask_app.py')
    s = open(app, encoding='utf-8').read()
    new, msg = patch_app(s)   # validate anchors before writing anything
    out = os.path.join(SITE, 'minecraft_game', 'client263.html.gz')
    with open(out + '.tmp', 'wb') as fh:
        fh.write(gzip.compress(html.encode('utf-8'), compresslevel=6, mtime=0))
    shutil.move(out + '.tmp', out)
    print('game: patched and saved', out, '(live=%s)' % LIVE)
    if new == s:
        print('app:', msg)
        return
    if not os.path.exists(app + '.bak-mc263'):
        shutil.copy2(app, app + '.bak-mc263')
    with open(app + '.tmp', 'w', encoding='utf-8') as fh:
        fh.write(new)
    py_compile.compile(app + '.tmp', doraise=True)
    shutil.move(app + '.tmp', app)
    print('app:', msg)


if __name__ == '__main__':
    main()
    print('Done. Now run: docker restart liquidity_web')
