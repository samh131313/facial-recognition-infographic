"""Makes the "Liquidity SMP commands" help on both Minecraft pages match the server's real settings:
up to 6 homes, 5 s stand-still + 30 s cooldown for teleports, /tpa requests expire after 2 minutes,
and no teleports for 10 seconds after a PvP hit.

Run inside the app container:  python /tmp/mc_smp_help_numbers.py   then: docker restart liquidity_web
Safe to re-run. Backup: flask_app.py.bak-helpnumbers
"""
import py_compile
import shutil
import sys

SITE = sys.argv[1] if len(sys.argv) > 1 else '/data/mysite'
APP = SITE + '/flask_app.py'
CHANGES = [
    ('Homes (up to 3)', 'Homes (up to 6)'),
    ('Teleporting (5 s countdown, 45 s cooldown)', 'Teleporting (stand still 5 s, 30 s cooldown)'),
    ('ask to teleport to someone</li>', 'ask to teleport to someone (expires after 2 minutes)</li>'),
    ('Teleports need you to stand still 5 seconds, so you cannot escape a fight instantly.</li>',
     'Teleports need you to stand still 5 seconds, and none work for 10 seconds after a PvP hit, so you cannot escape a fight.</li>'),
]


def main():
    s = open(APP, encoding='utf-8').read()
    new = s
    for old, rep in CHANGES:
        n = new.count(old)
        if n:
            new = new.replace(old, rep)
            print('updated %d place(s): %s' % (n, rep))
        elif rep in new:
            print('already up to date: %s' % rep)
        else:
            print('not found (skipped): %s' % old)
    if new == s:
        print('nothing to change'); return
    shutil.copy2(APP, APP + '.bak-helpnumbers')
    open(APP + '.tmp', 'w', encoding='utf-8').write(new)
    py_compile.compile(APP + '.tmp', doraise=True)
    shutil.move(APP + '.tmp', APP)


if __name__ == '__main__':
    main()
    print('Done. Now run: docker restart liquidity_web')
