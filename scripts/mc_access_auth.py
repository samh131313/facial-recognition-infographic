"""Website-only Minecraft access: a check endpoint for nginx `auth_request` on /mc.

  python /tmp/mc_access_auth.py [/data/mysite]        then: docker restart liquidity_web

Adds GET /minecraft/mc-auth: 204 when the request carries a valid site-access cookie (the same check the site's
login guard and /eagler-relay use), 401 otherwise. The path is added to the login guard's public list so the
guard does not turn a missing cookie into a redirect; the route does the cookie check itself. nginx calls it for each /mc WebSocket upgrade (see the /mc block in
scripts/README.md, "Website-only Minecraft access"), on top of the existing Origin check.
Safe to re-run. Backup: flask_app.py.bak-mcauth
"""
import os
import py_compile
import shutil
import sys

SITE = sys.argv[1] if len(sys.argv) > 1 else '/data/mysite'
APP = os.path.join(SITE, 'flask_app.py')
ANCHOR = "@app.get('/minecraft/health')"
PUBLIC_OLD = "_SITE_PUBLIC=frozenset(('/site-access','/canvas-tab.ico','/favicon.ico'))"
PUBLIC_NEW = "_SITE_PUBLIC=frozenset(('/site-access','/canvas-tab.ico','/favicon.ico','/minecraft/mc-auth'))"
MARK = '# --- mc access check (mc_access_auth.py) ---'
BLOCK = MARK + '''
@app.get('/minecraft/mc-auth')
def minecraft_mc_auth():
    ok = _site_valid(request.cookies.get(_SITE_COOKIE))
    r = app.response_class('', status=204 if ok else 401)
    r.headers['Cache-Control'] = 'no-store'
    return r
# --- end mc access check ---


'''


def main():
    s = open(APP, encoding='utf-8').read()
    if MARK in s:
        print('already installed')
        return
    if 'def site_access_guard(' not in s or 'def _site_valid(' not in s or s.count(PUBLIC_OLD) != 1:
        sys.exit('Site login guard not found as expected. Nothing changed.')
    if s.count(ANCHOR) != 1:
        sys.exit('Route anchor not found exactly once. Nothing changed.')
    s = s.replace(PUBLIC_OLD, PUBLIC_NEW).replace(ANCHOR, BLOCK + ANCHOR)
    if not os.path.exists(APP + '.bak-mcauth'):
        shutil.copy2(APP, APP + '.bak-mcauth')
    with open(APP + '.tmp', 'w', encoding='utf-8') as fh:
        fh.write(s)
    py_compile.compile(APP + '.tmp', doraise=True)
    shutil.move(APP + '.tmp', APP)
    print('added /minecraft/mc-auth')


if __name__ == '__main__':
    main()
    print('Done. Now run: docker restart liquidity_web')
