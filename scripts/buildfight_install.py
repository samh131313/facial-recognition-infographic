"""Install / update Build Fight on the Liquidity site.

Usage (inside the app container):
    python buildfight_install.py <path-to-buildfight-folder> [/data/mysite]

* Copies the buildfight/ folder (server module + static files) next to flask_app.py.
* Patches flask_app.py (backup: flask_app.py.bak-buildfight), each step only once:
    - imports buildfight/bf_server.py and registers /buildfight/ pages
    - routes the WebSocket path /buildfight/ws to the game server (same site-password check
      as every other socket; Minecraft, relay and chat sockets are untouched)
    - adds "Build Fight" to the chat sidebar and opens it inside the chat like the other apps
Then: docker restart liquidity_web
"""
import os
import py_compile
import shutil
import sys

SRC = os.path.abspath(sys.argv[1]) if len(sys.argv) > 1 else None
SITE = sys.argv[2] if len(sys.argv) > 2 else '/data/mysite'
APP = os.path.join(SITE, 'flask_app.py')
if not SRC or not os.path.isfile(os.path.join(SRC, 'bf_server.py')):
    sys.exit('Give the path to the buildfight folder (it must contain bf_server.py).')

DISPATCH_OLD = "        elif scope.get('path')=='/shooter-test/ws':await _s2_socket(scope,receive,send)\n"
DISPATCH_NEW = DISPATCH_OLD + "        elif scope.get('path')=='/buildfight/ws':await _bf.socket(scope,receive,send)\n"
ROW_OLD = '<a class="row" href="/shooter-test/">2D shooter test</a>'
ROW_NEW = ROW_OLD + '<a class="row" href="/buildfight/">Build Fight</a>'
EMBED_OLD = r"\'/shooter-test/\']"
EMBED_NEW = r"\'/shooter-test/\',\'/buildfight/\']"
FOOTER = """
# --- BUILD_FIGHT_V1 (buildfight_install.py) ---
import sys as _bf_sys
_bf_sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), 'buildfight'))
import bf_server as _bf
_bf.register(app)
# --- /BUILD_FIGHT_V1 ---
"""

# 1) files
dest = os.path.join(SITE, 'buildfight')
if os.path.abspath(dest) != SRC:
    os.makedirs(os.path.join(dest, 'static'), exist_ok=True)
    shutil.copy2(os.path.join(SRC, 'bf_server.py'), os.path.join(dest, 'bf_server.py'))
    for name in ('index.html', 'bf_game.js', 'bf_core.js', 'bf_art.js', 'three.min.js'):
        shutil.copy2(os.path.join(SRC, 'static', name), os.path.join(dest, 'static', name))
print('game files copied to', dest)

# 2) flask_app.py patches
s = open(APP, encoding='utf-8').read()
orig = s
changes = []
if 'BUILD_FIGHT_V1' not in s:
    s = s.rstrip('\n') + '\n' + FOOTER
    changes.append('routes')
if "/buildfight/ws'" not in s:
    if s.count(DISPATCH_OLD) != 1:
        sys.exit('Could not find the WebSocket dispatch line. Nothing changed.')
    s = s.replace(DISPATCH_OLD, DISPATCH_NEW)
    changes.append('websocket')
if 'href="/buildfight/"' not in s:
    if s.count(ROW_OLD) != 1:
        sys.exit('Could not find the sidebar app list. Nothing changed.')
    s = s.replace(ROW_OLD, ROW_NEW)
    changes.append('sidebar')
if r"\'/buildfight/\'" not in s:
    if s.count(EMBED_OLD) != 1:
        sys.exit('Could not find the in-chat app list. Nothing changed.')
    s = s.replace(EMBED_OLD, EMBED_NEW)
    changes.append('embed')
if s != orig:
    shutil.copy2(APP, APP + '.bak-buildfight')
    open(APP + '.tmp', 'w', encoding='utf-8').write(s)
    py_compile.compile(APP + '.tmp', doraise=True)
    shutil.move(APP + '.tmp', APP)
    print('flask_app.py updated:', ', '.join(changes))
else:
    print('flask_app.py already up to date')
print('Done. Now run: docker restart liquidity_web')
