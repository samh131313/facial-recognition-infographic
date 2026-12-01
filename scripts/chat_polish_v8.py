"""Website: AI name, private nicknames, GIF favorites, cloak tab icon.

* Global AI: always shown as "AI" with the same avatar colour, including the "thinking" row
  that used to say "Liquidity AI" with a different colour.
* Private nicknames: on someone's profile, "Set private nickname". Only you see it, and it replaces
  their display name everywhere in your chat (messages, member list, DMs, profile). Their username
  doesn't change. Saved on your account, so it follows you to other devices.
* GIF favorites: a star on GIFs (in the GIF picker and when hovering a GIF in chat) saves a private
  copy to "Your favorites" at the top of the GIF picker. Only you see your favorites.
* Cloak: the about:blank tab shows the Canvas icon as an embedded image, so it can't fall back.

Run inside the app container:  python /tmp/chat_polish_v8.py   then: docker restart liquidity_web
Safe to re-run (replaces its own section). Backup: flask_app.py.bak-polish8 (made once, before the first run)
"""
import os
import py_compile
import shutil
import sys

SITE = sys.argv[1] if len(sys.argv) > 1 else '/data/mysite'
APP = SITE + '/flask_app.py'
START, END = '# --- chat polish v8 (chat_polish_v8.py) ---', '# --- end chat polish v8 ---'
ANCHOR = '\nif __name__ == "__main__":'

CODE = START + r"""
import os as _v8_os
import re as _v8_re
import time as _v8_time
from contextlib import closing as _v8_closing
from flask import send_file as _v8_send_file

_V8_FAV_DIR = _v8_os.path.join(_v8_os.path.dirname(_v8_os.path.abspath(__file__)), 'gif_favorites')
_V8_FAV_MAX = 200
_V8_FAV_TYPES = {'image/gif': 'gif', 'image/png': 'png', 'image/jpeg': 'jpg', 'image/webp': 'webp'}


def _v8_tables(conn):
    conn.executescript('''
        CREATE TABLE IF NOT EXISTS private_nicknames(owner TEXT, target TEXT, nickname TEXT, updated REAL, PRIMARY KEY(owner, target));
        CREATE TABLE IF NOT EXISTS gif_favorites(id TEXT PRIMARY KEY, owner TEXT, file TEXT, title TEXT, mime TEXT, size INTEGER, created REAL);
        CREATE INDEX IF NOT EXISTS gif_favorites_owner ON gif_favorites(owner, created);
    ''')


# The global AI is always called "AI", whatever older messages stored.
_v8_message = slate_message
def slate_message(row):
    result = _v8_message(row)
    if result.get('key') == 'room_ai':
        result['nickname'] = 'AI'
    return result


@app.route('/api/v8/nicknames', methods=['GET', 'POST'])
def v8_nicknames():
    with _v8_closing(slate_db()) as conn:
        user = slate_auth(conn)
        _v8_tables(conn)
        if request.method == 'POST':
            data = request.get_json(silent=True) or {}
            target = str(data.get('target', ''))[:64]
            nickname = clean(str(data.get('nickname', '')), 32)
            if not target or target == user['key'] or target == 'room_ai':
                _abort(400, description='Pick another member to nickname.')
            if not conn.execute('SELECT 1 FROM slate_users WHERE key=?', (target,)).fetchone():
                _abort(404, description='That member no longer exists.')
            if nickname:
                if conn.execute('SELECT COUNT(*) FROM private_nicknames WHERE owner=? AND target<>?', (user['key'], target)).fetchone()[0] >= 500:
                    _abort(400, description='You can have up to 500 private nicknames.')
                conn.execute('INSERT OR REPLACE INTO private_nicknames VALUES(?,?,?,?)', (user['key'], target, nickname, _v8_time.time()))
            else:
                conn.execute('DELETE FROM private_nicknames WHERE owner=? AND target=?', (user['key'], target))
            conn.commit()
        rows = conn.execute('SELECT target, nickname FROM private_nicknames WHERE owner=?', (user['key'],)).fetchall()
        return jsonify(ok=True, nicknames={r['target']: r['nickname'] for r in rows})


def _v8_fav_payload(row):
    return {'id': row['id'], 'title': row['title'], 'mime': row['mime'], 'url': '/api/v8/gif-favorites/' + row['id'] + '/file'}


def _v8_media_bytes(conn, user, ident):
    # Same visibility rules as /media/<name>: only media this member could already open.
    if not _v8_re.fullmatch(r'[a-f0-9]{40}\.[a-z0-9]{1,8}', ident):
        _abort(404)
    row = conn.execute('SELECT * FROM chat_media WHERE id=?', (ident,)).fetchone()
    if not row:
        _abort(404)
    shared = conn.execute('SELECT 1 FROM media_library WHERE media_id=? UNION SELECT 1 FROM custom_emojis WHERE media_id=?', (ident, ident)).fetchone()
    if row['message_id'] is not None:
        msg = conn.execute('SELECT channel,deleted FROM slate_messages WHERE id=?', (row['message_id'],)).fetchone()
        if (not msg or msg['deleted']) and not shared:
            _abort(404)
        if msg and msg['channel'].startswith(('dm:', 'group:')) and not shared:
            slate_channel(conn, user, msg['channel'])
    elif not shared and row['owner'] != user['key']:
        _abort(404)
    if row['mime'] not in _V8_FAV_TYPES:
        _abort(400, description='Only GIFs and images can be favorited.')
    with open(_v8_os.path.join(MEDIA_DIR, row['id']), 'rb') as fh:
        return fh.read(), row['mime'], row['name']


@app.route('/api/v8/gif-favorites', methods=['GET', 'POST', 'DELETE'])
def v8_gif_favorites():
    with _v8_closing(slate_db()) as conn:
        user = slate_auth(conn)
        _v8_tables(conn)
        if request.method == 'POST':
            check_timeout(conn, user)
            data = request.get_json(silent=True) or {}
            ident = str(data.get('media', '')).rsplit('/', 1)[-1]
            blob, mime, name = _v8_media_bytes(conn, user, ident)
            if len(blob) > 15 * 1024 * 1024:
                _abort(400, description='That GIF is too large to favorite (15 MB max).')
            if conn.execute('SELECT COUNT(*) FROM gif_favorites WHERE owner=?', (user['key'],)).fetchone()[0] >= _V8_FAV_MAX:
                _abort(400, description='You can have up to 200 favorite GIFs. Remove some first.')
            _v8_os.makedirs(_V8_FAV_DIR, exist_ok=True)
            fav = _secrets.token_hex(16)
            path = _v8_os.path.join(_V8_FAV_DIR, fav + '.' + _V8_FAV_TYPES[mime])
            with open(path, 'xb') as fh:
                fh.write(blob)
            try:
                conn.execute('INSERT INTO gif_favorites VALUES(?,?,?,?,?,?,?)',
                             (fav, user['key'], _v8_os.path.basename(path), clean(str(data.get('title') or name or 'GIF'), 80), mime, len(blob), _v8_time.time()))
                conn.commit()
            except Exception:
                _v8_os.remove(path)
                raise
        elif request.method == 'DELETE':
            data = request.get_json(silent=True) or {}
            row = conn.execute('SELECT * FROM gif_favorites WHERE id=? AND owner=?', (str(data.get('id', '')), user['key'])).fetchone()
            if not row:
                _abort(404)
            conn.execute('DELETE FROM gif_favorites WHERE id=?', (row['id'],))
            conn.commit()
            try:
                _v8_os.remove(_v8_os.path.join(_V8_FAV_DIR, row['file']))
            except FileNotFoundError:
                pass
        rows = conn.execute('SELECT * FROM gif_favorites WHERE owner=? ORDER BY created DESC', (user['key'],)).fetchall()
        return jsonify(ok=True, items=[_v8_fav_payload(r) for r in rows])


def _v8_fav_row(conn, user, fav):
    row = conn.execute('SELECT * FROM gif_favorites WHERE id=? AND owner=?', (fav, user['key'])).fetchone()
    if not row:
        _abort(404)
    return row


@app.get('/api/v8/gif-favorites/<fav>/file')
def v8_gif_favorite_file(fav):
    with _v8_closing(slate_db()) as conn:
        user = slate_auth(conn)
        _v8_tables(conn)
        row = _v8_fav_row(conn, user, fav)
    response = _v8_send_file(_v8_os.path.join(_V8_FAV_DIR, row['file']), mimetype=row['mime'], conditional=True)
    response.headers['Content-Security-Policy'] = "default-src 'none'; sandbox"
    response.headers['Cache-Control'] = 'private, no-cache'
    return response


@app.post('/api/v8/gif-favorites/<fav>/use')
def v8_gif_favorite_use(fav):
    # Copies the favorite into a normal chat upload, exactly like reusing a library item.
    with _v8_closing(slate_db()) as conn:
        user = slate_auth(conn)
        check_timeout(conn, user)
        _v8_tables(conn)
        row = _v8_fav_row(conn, user, fav)
        with open(_v8_os.path.join(_V8_FAV_DIR, row['file']), 'rb') as fh:
            blob = fh.read()
        return persist_chat_media(conn, user, blob, _V8_FAV_TYPES[row['mime']], row['mime'], row['title'][:90] + '.' + _V8_FAV_TYPES[row['mime']])


_V8_JS = r'''
  /* ---- chat polish v8 (chat_polish_v8.py): private nicknames, GIF favorites, cloak icon ---- */
  const v8={nicks:{},loadedFor:null};
  const v8Api=api;
  async function v8LoadNicks(){try{const d=await v8Api('/api/v8/nicknames');v8.nicks=d.nicknames||{};}catch{v8.nicks={};}}
  const v8Own=(o,k)=>Object.prototype.hasOwnProperty.call(o,k);
  function v8Apply(obj,depth){
    if(!obj||typeof obj!=='object'||depth>7)return;
    if(Array.isArray(obj)){for(const x of obj)v8Apply(x,depth+1);return;}
    const k=obj.key;
    if(typeof k==='string'&&typeof obj.nickname==='string'&&v8Own(v8.nicks,k)){if(obj.realNickname===undefined)obj.realNickname=obj.nickname;obj.nickname=v8.nicks[k];}
    for(const v of Object.values(obj))if(v&&typeof v==='object')v8Apply(v,depth+1);
  }
  api=async function(path,options){
    if(state.token&&v8.loadedFor!==state.token){v8.loadedFor=state.token;await v8LoadNicks();}
    const data=await v8Api(path,options);
    if(!String(path).startsWith('/api/v8/')&&Object.keys(v8.nicks).length)v8Apply(data,0);
    return data;
  };
  function v8Refresh(key){
    const nick=v8.nicks[key];
    const fix=o=>{if(!o||o.key!==key)return;if(o.realNickname===undefined)o.realNickname=o.nickname;o.nickname=nick||o.realNickname;};
    (state.users||[]).forEach(fix);(state.dms||[]).forEach(fix);
    document.querySelectorAll('.msg').forEach(row=>{const m=row.liquidityMessage;if(!m||m.key!==key)return;fix(m);const a=row.querySelector('.msg__author');if(a)a.textContent=m.nickname;});
    try{renderPeople();}catch{}try{renderDms();}catch{}
  }
  async function v8SaveNick(key,nickname){
    const d=await v8Api('/api/v8/nicknames',{method:'POST',body:JSON.stringify({target:key,nickname})});
    v8.nicks=d.nicknames||{};v8Refresh(key);toast(nickname?'Nickname saved. Only you can see it.':'Nickname removed.');
    if(currentProfile&&currentProfile.key===key){if(currentProfile.realNickname===undefined)currentProfile.realNickname=currentProfile.nickname;currentProfile.nickname=nickname||currentProfile.realNickname;paintProfile(currentProfile);}
  }
  function v8ProfileNick(profile){
    let box=document.getElementById('v8NickBox');
    if(!box){box=element('div',undefined,'v8-nick-box');box.id='v8NickBox';el.profileName.after(box);}
    box.replaceChildren();
    if(!profile||profile.key===state.key||profile.key==='room_ai'){box.hidden=true;return;}
    box.hidden=false;
    const has=v8Own(v8.nicks,profile.key);
    if(has&&profile.realNickname)box.append(element('p','Display name: '+profile.realNickname,'v8-nick-note'));
    box.append(action(has?'Change private nickname':'Set private nickname',async()=>{const value=prompt('Private nickname for '+(profile.realNickname||profile.nickname)+' (only you will see it). Leave empty to remove.',has?v8.nicks[profile.key]:'');if(value===null)return;await v8SaveNick(profile.key,value.trim());}));
    if(has)box.append(action('Remove nickname',()=>v8SaveNick(profile.key,'')));
    box.append(element('p','Only you can see nicknames you set.','v8-nick-note'));
  }
  const v8Paint=paintProfile;
  paintProfile=function(profile){v8Paint(profile);try{v8ProfileNick(profile);}catch{}};

  /* GIF favorites */
  const v8MediaId=src=>{try{const u=new URL(src,location.href);const m=/^\/media\/([a-f0-9]{40}\.[a-z0-9]{1,8})$/.exec(u.pathname);return m?m[1]:'';}catch{return '';}};
  async function v8Favorite(media,title){await v8Api('/api/v8/gif-favorites',{method:'POST',body:JSON.stringify({media,title})});toast('Added to your favorite GIFs.');document.querySelectorAll('.v8-fav-section').forEach(s=>s.v8Paint?.());}
  function v8StarCards(dialog){
    dialog.querySelectorAll('.v5-media-card').forEach(card=>{
      if(card.querySelector('.v8-star'))return;const img=card.querySelector('img');const media=img&&v8MediaId(img.src);if(!media)return;
      const star=action('★ Favorite',()=>v8Favorite(media,img.alt||'GIF'),'ghost v8-star');star.title='Save to your favorite GIFs (only you see them)';card.append(star);
    });
  }
  function v8FavSection(dialog){
    if(dialog.querySelector('.v8-fav-section'))return;
    const section=element('section',undefined,'v8-fav-section'),grid=element('div',undefined,'v5-media-grid v8-fav-grid'),note=element('p','','v8-nick-note');
    section.append(element('h3','Your favorites'),note,grid);
    section.v8Paint=async()=>{
      let data;try{data=await v8Api('/api/v8/gif-favorites');}catch(e){note.textContent=e.message;return;}
      grid.replaceChildren();note.textContent=data.items.length?'Only you can see your favorites.':'Star a GIF here or in chat to save it here. Only you can see your favorites.';
      for(const item of data.items){
        const card=element('div',undefined,'v5-media-card'),image=element('img');image.src=item.url;image.alt=item.title;image.loading='lazy';
        card.append(image,element('p',item.title),action('Send',async()=>{const r=await v8Api('/api/v8/gif-favorites/'+item.id+'/use',{method:'POST'});await postMessage({channel:state.channel,body:'',media:[r.media.id],spoiler:v5.spoiler});dialog.close();await sync();}),
          action('Unfavorite',async()=>{await v8Api('/api/v8/gif-favorites',{method:'DELETE',body:JSON.stringify({id:item.id})});section.v8Paint();}));
        grid.append(card);
      }
    };
    const head=dialog.querySelector('.v5-panel-head');(head||dialog.firstChild).after(section);section.v8Paint();
  }
  new MutationObserver(()=>{
    for(const d of document.querySelectorAll('dialog.v5-panel[aria-label="GIFs and shared media"]')){v8FavSection(d);v8StarCards(d);}
  }).observe(document.body,{childList:true,subtree:true});
  const v8ChatStar=element('button','★','v8-chat-star');v8ChatStar.type='button';v8ChatStar.title='Save to your favorite GIFs';v8ChatStar.hidden=true;document.body.append(v8ChatStar);
  let v8Target=null;
  document.addEventListener('mouseover',event=>{
    const img=event.target.closest?.('#streamInner .msg img.chat-media');
    if(img&&v8MediaId(img.src)&&img.getBoundingClientRect().width>=48){v8Target=img;const r=img.getBoundingClientRect();v8ChatStar.style.left=(r.right-34)+'px';v8ChatStar.style.top=(r.top+6)+'px';v8ChatStar.hidden=false;}
    else if(event.target!==v8ChatStar)v8ChatStar.hidden=true;
  },true);
  document.addEventListener('scroll',()=>{v8ChatStar.hidden=true;},true);
  v8ChatStar.onclick=async()=>{if(!v8Target)return;try{await v8Favorite(v8MediaId(v8Target.src),v8Target.alt||'GIF');}catch(e){toast(e.message);}v8ChatStar.hidden=true;};
  const v8Style=element('style');v8Style.textContent='.v8-nick-box{display:flex;flex-wrap:wrap;gap:6px;align-items:center;margin:6px 0}.v8-nick-note{font-size:12px;color:var(--ink-faint,#8a919c);margin:4px 0;width:100%}.v8-fav-section{margin:4px 0 14px;padding-bottom:10px;border-bottom:1px solid var(--line,#2a2e35)}.v8-fav-section h3{margin:0 0 4px;font-size:14px}#streamInner img.chat-media{max-width:min(340px,100%);max-height:300px}.v8-chat-star{position:fixed;z-index:50;width:28px;height:28px;border-radius:50%;border:1px solid var(--line,#2a2e35);background:rgba(15,17,20,.85);color:#f5c542;font-size:15px;cursor:pointer}';document.head.append(v8Style);

  /* Cloak: embed the Canvas icon so an about:blank tab can't fall back to another icon. */
  if(window.__liquidityCloaked){fetch('/canvas-tab.ico').then(r=>r.blob()).then(b=>new Promise((ok,no)=>{const f=new FileReader();f.onload=()=>ok(f.result);f.onerror=no;f.readAsDataURL(b);})).then(url=>{document.querySelectorAll('link[rel~="icon"]').forEach(n=>n.remove());const l=document.createElement('link');l.rel='icon';l.type='image/x-icon';l.href=url;document.head.append(l);if(document.title!=='Dashboard')document.title='Dashboard';}).catch(()=>{});}
'''

_V8_BOOT = "\n\n  boot();\n})();\n</script>"
_V8_PENDING_OLD = "avatar=element('span','AI','avatar'),main=element('div',undefined,'msg__main');main.append(element('strong','Liquidity AI','msg__author')"
_V8_PENDING_NEW = "avatar=element('span','A','avatar msg__avatar'),main=element('div',undefined,'msg__main');avatar.style.setProperty('--av',tone('room_ai'));main.append(element('strong','AI','msg__author')"
if SLATE_PAGE.count(_V8_BOOT) == 1 and 'chat polish v8 (chat_polish_v8.py)' not in SLATE_PAGE:
    SLATE_PAGE = SLATE_PAGE.replace(_V8_BOOT, '\n' + _V8_JS + _V8_BOOT, 1)
else:
    print('chat_polish_v8: chat page anchor not found; nicknames/favorites UI not added', flush=True)
if SLATE_PAGE.count(_V8_PENDING_OLD) == 1:
    SLATE_PAGE = SLATE_PAGE.replace(_V8_PENDING_OLD, _V8_PENDING_NEW, 1)
""" + END + '\n'


def main():
    s = open(APP, encoding='utf-8').read()
    orig = s
    if START in s:
        a = s.index(START); b = s.index(END, a) + len(END) + 1
        s = s[:a] + CODE + s[b:]
    else:
        if s.count(ANCHOR) != 1:
            sys.exit('anchor (if __name__ == "__main__") not found exactly once. Nothing changed.')
        s = s.replace(ANCHOR, '\n' + CODE + ANCHOR, 1)
    for needle in ("SLATE_PAGE = '", 'def persist_chat_media(', '_base_message=slate_message', "def slate_auth("):
        if needle not in s:
            sys.exit('expected code not found (' + needle + '). Nothing changed.')
    if s == orig:
        print('already up to date'); return
    if not os.path.exists(APP + '.bak-polish8'):  # keep the pre-v8 file as the undo point
        shutil.copy2(APP, APP + '.bak-polish8')
    open(APP + '.tmp', 'w', encoding='utf-8').write(s)
    py_compile.compile(APP + '.tmp', doraise=True)
    shutil.move(APP + '.tmp', APP)
    print('added: AI name fix, private nicknames, GIF favorites, cloak icon')


if __name__ == '__main__':
    main()
    print('Done. Now run: docker restart liquidity_web')
