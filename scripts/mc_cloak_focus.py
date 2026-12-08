"""about:blank (Cloak) game: give the game keyboard focus and the mouse lock (1.9.4, 1.12.2 and 26.3 launchers).

  python /tmp/mc_cloak_focus.py [/data/mysite]        then: docker restart liquidity_web

Bug: in the about:blank window the outer page kept keyboard focus and a click inside the game did not move it
(the game cancels the browser's default click), so chat could not be typed into and the mouse could not be
re-captured after Esc. Embedded play works because the launcher calls frame.focus(); new-tab play is top-level.
Fix: the about:blank window focuses the game frame when it loads, whenever that window gets focus, and on every
click or key press; the frame also allows pointer-lock and keyboard-map.
Safe to re-run. Backup: flask_app.py.bak-cloakfocus
"""
import ast
import os
import py_compile
import shutil
import sys

SITE = sys.argv[1] if len(sys.argv) > 1 else '/data/mysite'
APP = os.path.join(SITE, 'flask_app.py')
NAMES = ('MINECRAFT_LAUNCHER', 'MINECRAFT_112_LAUNCHER', 'MINECRAFT_263_LAUNCHER')
OLD = ("child.allow='autoplay; fullscreen; gamepad; clipboard-write';child.allowFullscreen=true;"
       "tab.document.body.append(child);tab.focus();")
NEW = ("child.allow='autoplay; fullscreen; gamepad; clipboard-write; pointer-lock; keyboard-map';child.allowFullscreen=true;"
       "tab.document.body.append(child);"
       "const fw=()=>{try{if(tab.document.activeElement!==child)child.focus();child.contentWindow.focus();}catch(e){}};"
       "child.addEventListener('load',()=>{fw();try{child.contentDocument.addEventListener('pointerdown',fw,true);}catch(e){}});"
       "tab.addEventListener('focus',fw);tab.document.addEventListener('pointerdown',fw,true);"
       "tab.document.addEventListener('keydown',fw,true);tab.focus();fw();")


def main():
    s = open(APP, encoding='utf-8').read()
    out, changed = s, []
    for name in NAMES:
        key = '\n' + name + ' = '
        if out.count(key) != 1:
            sys.exit('%s not found exactly once. Nothing changed.' % name)
        i = out.index(key) + 1
        j = out.index('\n', i)
        val = ast.literal_eval(out[i:j].split('=', 1)[1].strip())
        if NEW in val:
            continue
        if val.count(OLD) != 1:
            sys.exit('Cloak code not found exactly once in %s. Nothing changed.' % name)
        out = out[:i] + name + ' = ' + repr(val.replace(OLD, NEW)) + out[j:]
        changed.append(name)
    if not changed:
        print('already up to date')
        return
    if not os.path.exists(APP + '.bak-cloakfocus'):
        shutil.copy2(APP, APP + '.bak-cloakfocus')
    with open(APP + '.tmp', 'w', encoding='utf-8') as fh:
        fh.write(out)
    py_compile.compile(APP + '.tmp', doraise=True)
    st = os.stat(APP)
    shutil.move(APP + '.tmp', APP)
    try:
        os.chown(APP, st.st_uid, st.st_gid)
    except OSError:
        pass
    print('cloak focus fix added to: ' + ', '.join(changed))


if __name__ == '__main__':
    main()
    print('Done. Now run: docker restart liquidity_web')
