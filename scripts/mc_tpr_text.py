"""Updates the /tpr line in the "Liquidity SMP commands" help on both Minecraft pages
(LiquidityGuard 1.7 sends /tpr 7,500 to 100,000 blocks out).

Run inside the app container:  python /tmp/mc_tpr_text.py   then: docker restart liquidity_web
Safe to re-run. Backup: flask_app.py.bak-tprtext
"""
import py_compile
import shutil
import sys

SITE = sys.argv[1] if len(sys.argv) > 1 else '/data/mysite'
APP = SITE + '/flask_app.py'
OLD = 'random spot 500 to 10,000 blocks away'
NEW = 'random safe spot 7,500 to 100,000 blocks away'


def main():
    s = open(APP, encoding='utf-8').read()
    n = s.count(OLD)
    if n == 0:
        print('already up to date' if NEW in s else 'old /tpr text not found. Nothing changed.')
        return
    shutil.copy2(APP, APP + '.bak-tprtext')
    open(APP + '.tmp', 'w', encoding='utf-8').write(s.replace(OLD, NEW))
    py_compile.compile(APP + '.tmp', doraise=True)
    shutil.move(APP + '.tmp', APP)
    print('updated the /tpr line in %d place(s)' % n)


if __name__ == '__main__':
    main()
    print('Done. Now run: docker restart liquidity_web')
