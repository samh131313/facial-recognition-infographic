"""26.3 page: add an "In-game tips" card (show FPS, /fullbright, /coords) and drop the outdated
"Fullbright is not available on 26.3" sentence. LiquidityGuard has had /fullbright (/fb, /nv) and /coords
for every player since 26.3 went live.

Run inside the app container:  python /tmp/mc_263_tips.py [/data/mysite]   then: docker restart liquidity_web
Safe to re-run. Backup: flask_app.py.bak-263tips
"""
import py_compile
import shutil
import sys

APP = (sys.argv[1] if len(sys.argv) > 1 else '/data/mysite') + '/flask_app.py'

OLD = (' Fullbright is not available on 26.3 either: 26.3 resets the '
       'brightness to its normal maximum.</p></section>')
NEW_END = '</p></section>'
TIPS = ('<section class="card" id="tipsCard"><h2>In-game tips</h2><ul>'
        '<li><strong>Show your FPS:</strong> press Esc, then <strong>Options</strong> &rarr; '
        '<strong>Video Settings</strong> &rarr; <strong>Preferences</strong> tab and turn '
        '<strong>Show FPS &amp; TPS</strong> ON. F3 shows it too, with much more detail.</li>'
        '<li><strong>Fullbright (see in the dark):</strong> on Liquidity SMP, after you log in, type '
        '<code>/fullbright</code> (short: <code>/fb</code> or <code>/nv</code>). Type it again to turn it off. '
        'It stays on when you rejoin, shows no particles or icon, and never cuts a real Night Vision potion short.</li>'
        '<li><strong>Coordinates:</strong> <code>/coords</code> shows your X/Y/Z and facing above the hotbar. '
        'Type it again to hide them.</li></ul>'
        '<p class="muted">Everyone on Liquidity SMP can use these commands.</p></section>')
ANCHOR = '<section id="guideCard" class="card">'


def main():
    s = open(APP, encoding='utf-8').read()
    i = s.index('MINECRAFT_263_PAGE = ')
    j = s.index('\n', i)
    page = s[i:j]
    if 'id="tipsCard"' in page:
        print('already done')
        return
    if page.count(OLD) != 1 or page.count(ANCHOR) != 1:
        sys.exit('26.3 page text not found exactly once; nothing changed')
    page = page.replace(OLD, NEW_END).replace(ANCHOR, TIPS + ANCHOR)
    shutil.copy2(APP, APP + '.bak-263tips')
    open(APP + '.tmp', 'w', encoding='utf-8').write(s[:i] + page + s[j:])
    py_compile.compile(APP + '.tmp', doraise=True)
    shutil.move(APP + '.tmp', APP)
    print('26.3 page: tips card added, old Fullbright sentence removed')


if __name__ == '__main__':
    main()
