"""C11: the 'favourite GIF' star (v8-chat-star) must not appear over reaction pills / custom emoji.

  python /tmp/mc_reaction_star_fix.py [/data/mysite]        then: docker restart liquidity_web

Cause: the chat hover handler shows the star over ANY '#streamInner .msg img' whose URL looks like saved media; a reaction
pill's custom-emoji image matches. The handler now ignores images inside reactions, reaction lists and inline custom emoji.
Safe to re-run. Backup: flask_app.py.bak-reactstar
"""
import os
import py_compile
import shutil
import sys

SITE = sys.argv[1] if len(sys.argv) > 1 else '/data/mysite'
APP = os.path.join(SITE, 'flask_app.py')
OLD = "if(img&&v8MediaId(img.src)){v8Target=img;"
NEW = "if(img&&!img.closest('.msg__reacts,.react,.v5-custom-emoji,.v7-react-person,.reaction-hover-tip')&&v8MediaId(img.src)){v8Target=img;"


def main():
    s = open(APP, encoding='utf-8').read()
    if NEW in s:
        print('already installed')
        return
    if s.count(OLD) != 1:
        sys.exit('Star hover code found %d times (expected 1). Nothing changed.' % s.count(OLD))
    s = s.replace(OLD, NEW)
    if not os.path.exists(APP + '.bak-reactstar'):
        shutil.copy2(APP, APP + '.bak-reactstar')
    with open(APP + '.tmp', 'w', encoding='utf-8') as fh:
        fh.write(s)
    py_compile.compile(APP + '.tmp', doraise=True)
    shutil.move(APP + '.tmp', APP)
    print('reaction star fix installed')


if __name__ == '__main__':
    main()
    print('Done. Now run: docker restart liquidity_web')
