"""Clean game URLs: /minecraft/1.9/, /minecraft/1.12/, /minecraft/26.3/

  python /tmp/mc_clean_urls.py [/data/mysite]        then: docker restart liquidity_web

* The same three game views (and the same CSP/headers) are also served at the clean paths; the no-slash forms redirect.
* The three launchers (embedded / new tab / about:blank) now open the clean paths.
* The old paths (/minecraft/play/, /minecraft/beta/, /minecraft/263/) keep working. A top-level visit to one of them
  (browser address bar / bookmark, Sec-Fetch-Dest: document) gets a temporary 302 to the clean path with the query kept;
  frames, fetches and old cached launchers are served as before. Same origin, so saves/settings are untouched.
Safe to re-run. Backup: flask_app.py.bak-cleanurls
"""
import os
import py_compile
import shutil
import sys

SITE = sys.argv[1] if len(sys.argv) > 1 else '/data/mysite'
APP = os.path.join(SITE, 'flask_app.py')
ANCHOR = "@app.get('/minecraft/health')"
MARK = '# --- clean game urls (mc_clean_urls.py) ---'
BLOCK = MARK + '''
_CLEAN_GAME = (('/minecraft/1.9', minecraft_play), ('/minecraft/1.12', minecraft_beta), ('/minecraft/26.3', minecraft_263))
for _path, _view in _CLEAN_GAME:
    app.add_url_rule(_path + '/', 'clean_' + _view.__name__, _view, methods=['GET'])
    app.add_url_rule(_path, 'cleanslash_' + _view.__name__, (lambda p: (lambda: redirect(p + '/', code=301)))(_path), methods=['GET'])
_OLD_GAME = {'/minecraft/play/': '/minecraft/1.9/', '/minecraft/beta/': '/minecraft/1.12/', '/minecraft/263/': '/minecraft/26.3/'}


@app.before_request
def _old_game_url_redirect():
    new = _OLD_GAME.get(request.path)
    if new and request.method == 'GET' and request.headers.get('Sec-Fetch-Dest') == 'document':
        qs = request.query_string.decode('latin-1')
        return redirect(new + ('?' + qs if qs else ''), code=302)
# --- end clean game urls ---


'''
REPS = [
    ("new URL('/minecraft/play/?v=input-brand-3',location.href)", "new URL('/minecraft/1.9/?v=input-brand-3',location.href)"),
    ("new URL('/minecraft/beta/',location.href)", "new URL('/minecraft/1.12/',location.href)"),
    ("new URL('/minecraft/263/',location.href)", "new URL('/minecraft/26.3/',location.href)"),
]


def main():
    s = open(APP, encoding='utf-8').read()
    if MARK in s:
        print('already installed')
        return
    for fn in ('def minecraft_play(', 'def minecraft_beta(', 'def minecraft_263('):
        if s.count(fn) != 1:
            sys.exit('View %s not found exactly once. Nothing changed.' % fn)
    if s.count(ANCHOR) != 1 or 'redirect' not in s:
        sys.exit('Route anchor not found exactly once. Nothing changed.')
    for a, b in REPS:
        if s.count(a) != 1:
            sys.exit('Launcher URL %r found %d times (expected 1). Nothing changed.' % (a, s.count(a)))
        s = s.replace(a, b)
    s = s.replace(ANCHOR, 'from flask import redirect\n' + BLOCK + ANCHOR)
    if not os.path.exists(APP + '.bak-cleanurls'):
        shutil.copy2(APP, APP + '.bak-cleanurls')
    with open(APP + '.tmp', 'w', encoding='utf-8') as fh:
        fh.write(s)
    py_compile.compile(APP + '.tmp', doraise=True)
    shutil.move(APP + '.tmp', APP)
    print('clean game URLs installed')


if __name__ == '__main__':
    main()
    print('Done. Now run: docker restart liquidity_web')
