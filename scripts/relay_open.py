"""Open the shared-world relay (/eagler-relay) to every client again (undoes relay_lockdown.py).

Before: only the Liquidity website's own Minecraft pages could use the relay.
After: any website, Eaglercraft opened from a downloaded .html file (null origin) and apps that
send no Origin header can host and join shared worlds through the relay.
Run inside the app container:  python /tmp/relay_open.py   then: docker restart liquidity_web
Safe to re-run. Backup: flask_app.py.bak-relayopen
"""
import py_compile
import shutil
import sys

APP = (sys.argv[1] if len(sys.argv) > 1 else '/data/mysite') + '/flask_app.py'
OLD = ("    if len(origins) != 1 or len(hosts) != 1:\n"
       "        return False\n"
       "    # Locked down (relay_lockdown.py): downloaded/offline clients send the null origin.\n"
       "    if origins[0] == 'null':\n"
       "        return False\n")
NEW = ("    if len(hosts) != 1:\n"
       "        return False\n"
       "    # Opened (relay_open.py): relay accepts any site, downloaded HTML (null origin) and apps.\n"
       "    return True\n")

s = open(APP, encoding='utf-8').read()
if "    return True\n    origin = _er_urlsplit(origins[0])" in s:
    print('already open'); sys.exit(0)
if s.count(OLD) != 1:
    sys.exit('Locked relay origin check not found (run relay_lockdown.py first?). Nothing changed.')
shutil.copy2(APP, APP + '.bak-relayopen')
open(APP + '.tmp', 'w', encoding='utf-8').write(s.replace(OLD, NEW))
py_compile.compile(APP + '.tmp', doraise=True)
shutil.move(APP + '.tmp', APP)
print('relay now accepts every origin')
print('Done. Now run: docker restart liquidity_web')
