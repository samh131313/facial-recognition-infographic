"""Website: "SMP updates" page (/smp-updates) listing every Liquidity SMP changelog, newest first.

* Reads the "changelog" list that smp_stats_export.py puts in /smp-stats/data.json (from the Minecraft
  server's plugins/LiquidityGuard/changelog.json). Only server-wide notes; nothing per player.
* Adds "SMP updates" under "SMP stats" in the chat's "Your apps" (opens inside the chat like the other apps).

Run inside the app container:  python /tmp/mc_changelog_site.py   then: docker restart liquidity_web
Needs mc_stats_site.py (applied earlier). Safe to re-run (replaces its own section).
Backup: flask_app.py.bak-changelog (made once, before the first run)
"""
import os
import py_compile
import shutil
import sys

SITE = sys.argv[1] if len(sys.argv) > 1 else '/data/mysite'
APP = SITE + '/flask_app.py'
START, END = '# --- smp updates page (mc_changelog_site.py) ---', '# --- end smp updates page ---'
ANCHOR = '\nif __name__ == "__main__":'

PAGE = r'''<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Liquidity SMP updates</title><style>
:root{color-scheme:dark;--bg:#111318;--card:#1b1e25;--line:#2b2f38;--ink:#e7e9ee;--mut:#9aa1ad;--acc:#7aa2ff;--new:#3ecf8e}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--ink);font:15px/1.55 system-ui,sans-serif;padding:16px}
main{max-width:760px;margin:auto}h1{font-size:22px;margin:4px 0 2px}.mut{color:var(--mut)}
header{margin-bottom:18px}header p{margin:0}
.update{background:var(--card);border:1px solid var(--line);border-radius:12px;padding:16px 18px;margin:14px 0}
.update h2{font-size:17px;margin:0 0 2px;display:flex;align-items:center;gap:8px;flex-wrap:wrap}
.badge{font-size:11px;font-weight:700;letter-spacing:.04em;background:var(--new);color:#08130d;border-radius:999px;padding:2px 8px}
.when{font-size:13px;color:var(--mut);margin-bottom:10px}
.update ul{margin:0;padding-left:20px}.update li{margin:6px 0}
.empty{text-align:center;padding:40px 10px}
code{background:#262a33;border-radius:5px;padding:0 4px;font-size:.92em}
</style></head><body><main>
<header><h1>Liquidity SMP updates</h1><p class="mut">What changed on the server, newest first. You'll also see each new update once when you join the server.</p></header>
<div id="list"><p class="mut">Loading…</p></div>
</main><script>
const list=document.getElementById('list');
function nice(d){const t=new Date(d+'T12:00:00');return isNaN(t)?d:t.toLocaleDateString(undefined,{year:'numeric',month:'long',day:'numeric'})}
function text(el,s){/* show /commands as code, everything else as plain text */
 String(s).split(/(\/[a-z]+)/g).forEach(part=>{if(/^\/[a-z]+$/.test(part)){const c=document.createElement('code');c.textContent=part;el.appendChild(c)}else el.appendChild(document.createTextNode(part))})}
fetch('/smp-stats/data.json',{cache:'no-store'}).then(r=>r.json()).then(d=>{
 const items=(d.changelog||[]).slice().sort((a,b)=>b.version-a.version);list.innerHTML='';
 if(!items.length){list.innerHTML='<div class="update empty mut">No updates posted yet.</div>';return}
 items.forEach((u,i)=>{const s=document.createElement('section');s.className='update';
  const h=document.createElement('h2');h.textContent=u.title||('Update '+u.version);
  if(i===0){const b=document.createElement('span');b.className='badge';b.textContent='LATEST';h.appendChild(b)}
  const w=document.createElement('div');w.className='when';w.textContent=u.date?nice(u.date):'';
  const ul=document.createElement('ul');(u.changes||[]).forEach(c=>{const li=document.createElement('li');text(li,c);ul.appendChild(li)});
  s.append(h,w,ul);list.appendChild(s)})
}).catch(()=>{list.innerHTML='<div class="update empty mut">Couldn\'t load updates. Try again in a minute.</div>'});
</script></body></html>'''

CODE = START + '''
SMP_UPDATES_PAGE = ''' + repr(PAGE) + '''


@app.get('/smp-updates')
@app.get('/smp-updates/')
def smp_updates_page():
    r = app.response_class(SMP_UPDATES_PAGE, mimetype='text/html'); r.headers['Cache-Control'] = 'no-store'; return r


# Chat sidebar: an "SMP updates" app under "SMP stats", opened inside the chat like the other apps.
_SU_ROW_OLD = '<a class="row" href="/smp-stats">SMP stats</a>'
_SU_ROW_NEW = _SU_ROW_OLD + '\\n<a class="row" href="/smp-updates">SMP updates</a>'
_SU_APPS_OLD = "'/smp-stats','/shooter-test/'"
_SU_APPS_NEW = "'/smp-stats','/smp-updates','/shooter-test/'"
if 'href="/smp-updates"' not in SLATE_PAGE and SLATE_PAGE.count(_SU_ROW_OLD) == 1:
    SLATE_PAGE = SLATE_PAGE.replace(_SU_ROW_OLD, _SU_ROW_NEW, 1)
if SLATE_PAGE.count(_SU_APPS_OLD) == 1:
    SLATE_PAGE = SLATE_PAGE.replace(_SU_APPS_OLD, _SU_APPS_NEW, 1)
''' + END + '\n'


def main():
    s = open(APP, encoding='utf-8').read()
    orig = s
    if "@app.get('/smp-stats/data.json')" not in s:
        sys.exit('mc_stats_site.py is not applied (no /smp-stats/data.json). Nothing changed.')
    if START in s:
        a = s.index(START); b = s.index(END, a) + len(END) + 1
        s = s[:a] + CODE + s[b:]
    else:
        if s.count(ANCHOR) != 1:
            sys.exit('anchor (if __name__ == "__main__") not found exactly once. Nothing changed.')
        s = s.replace(ANCHOR, '\n' + CODE + ANCHOR, 1)
    if s == orig:
        print('already up to date'); return
    if not os.path.exists(APP + '.bak-changelog'):
        shutil.copy2(APP, APP + '.bak-changelog')
    open(APP + '.tmp', 'w', encoding='utf-8').write(s)
    py_compile.compile(APP + '.tmp', doraise=True)
    shutil.move(APP + '.tmp', APP)
    print('added: /smp-updates page and "SMP updates" in Your apps')


if __name__ == '__main__':
    main()
    print('Done. Now run: docker restart liquidity_web')
