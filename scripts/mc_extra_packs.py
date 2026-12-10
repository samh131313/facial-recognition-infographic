"""Build extra resource packs for BOTH games from the game files on this server, and list them on
the Minecraft pages.  Run inside the app container:
    python /tmp/mc_extra_packs.py          then: docker restart liquidity_web

Packs (each built twice: 1.9.4 = pack_format 1, 1.12.2 = pack_format 3):
  Liquidity-OreHighlight  bright colored outlines on ores, only on faces touching air (no x-ray)
  Liquidity-FPS-Lite      half-resolution block textures, animations frozen (weak Chromebooks)
  Liquidity-FPS-UltraLite quarter-resolution block textures, animations frozen (very weak ones)
  Liquidity-PvP-QoL       low fire, clearer water, no pumpkin blur, smaller lower shield (1.12)
  Liquidity-HideOres      add-on: makes every ore invisible (normal inventory icons), for loot-only hunting
  Liquidity-LootFinder    add-on for the x-ray packs: neon chests, chest minecarts, dispensers, item frames and
                          spawners; strongholds, temples, monuments, fortresses, dungeons, End cities in soft
                          colours; dim rails and cobwebs for mineshafts. Drawn here, no game art.

The texture-based packs are derived from the game's own textures, so they are generated here from
minecraft_game/client.html.gz (1.9.4) and client112.html.gz (1.12.2) instead of being stored in git.
Safe to re-run. Backup: flask_app.py.bak-extrapacks
"""
import base64
import gzip
import io
import json
import lzma
import os
import py_compile
import re
import shutil
import struct
import sys
import zipfile
import zlib

from PIL import Image, ImageDraw

SITE = sys.argv[1] if len(sys.argv) > 1 else '/data/mysite'
GAME = SITE + '/minecraft_game'
PACKS = GAME + '/packs'
APP = SITE + '/flask_app.py'

# ----------------------------------------------------------------- reading game assets
def read_epk(raw):
    if raw[:8] != b'EAGPKG$$':
        raise ValueError('not an EPK')
    p = 8
    p += 1 + raw[p]; p += 1 + raw[p]
    p += 2 + struct.unpack('>H', raw[p:p + 2])[0]
    p += 8 + 4
    comp = chr(raw[p]); p += 1
    body = raw[p:]
    if comp == 'G': body = zlib.decompressobj(16 + zlib.MAX_WBITS).decompress(body)
    elif comp == 'Z': body = zlib.decompressobj().decompress(body)
    files, q = {}, 0
    while q < len(body):
        tag = body[q:q + 4]; q += 4
        if tag == b'END$': break
        n = body[q]; q += 1; name = body[q:q + n].decode('utf-8'); q += n
        ln = struct.unpack('>i', body[q:q + 4])[0]; q += 4
        if tag == b'FILE':
            files[name] = body[q + 4:q + ln - 1]
        q += ln + 1
    return files


def assets_19(html):
    """1.9.4 client: gzip'd JS bundle in a <style> tag, which contains base64 EPKs."""
    m = re.search(r'id="eaglercraftXClientBundle">data:application/octet-stream;base64,([A-Za-z0-9+/=]+)<', html)
    bundle = gzip.decompress(base64.b64decode(m.group(1)))
    files = {}
    for mm in re.finditer(rb'RUFHUEtH[A-Za-z0-9+/=]+', bundle):
        try: files.update(read_epk(base64.b64decode(mm.group(0))))
        except Exception: pass
    return files


def assets_112(html):
    """1.12.2 client: base64 EPW whose xz sections contain EPKs."""
    m = re.search(r'assetsURI = "data:application/octet-stream;base64,([A-Za-z0-9+/=]+)"', html)
    epw = base64.b64decode(m.group(1))
    files = {}
    for mm in re.finditer(rb'\xfd7zXZ', epw):
        try: sec = lzma.LZMADecompressor().decompress(epw[mm.start():])
        except Exception: continue
        if sec[:8] == b'EAGPKG$$':
            try: files.update(read_epk(sec))
            except Exception: pass
    return files


def load(version):
    path = GAME + ('/client.html.gz' if version == '1.9' else '/client112.html.gz')
    html = gzip.decompress(open(path, 'rb').read()).decode('utf-8')
    a = assets_19(html) if version == '1.9' else assets_112(html)
    return {k[len('assets/minecraft/'):]: v for k, v in a.items() if k.startswith('assets/minecraft/')}


# ----------------------------------------------------------------- helpers
def png(im):
    b = io.BytesIO(); im.save(b, 'PNG'); return b.getvalue()


def icon(label, color, badge):
    im = Image.new('RGBA', (64, 64), color + (255,)); d = ImageDraw.Draw(im)
    for i, (x, y) in enumerate([(8, 8), (36, 8), (8, 30), (36, 30)]):
        d.rectangle([x, y, x + 19, y + 17], outline=(255, 255, 255, 180))
    if badge: d.rectangle([38, 0, 63, 11], fill=(30, 120, 220, 255)); d.text((40, 0), '1.12', fill=(255, 255, 255, 255))
    d.rectangle([0, 50, 63, 63], fill=(0, 0, 0, 200)); d.text((3, 51), label, fill=(255, 255, 255, 255))
    return png(im)


def write_pack(name, version, desc, files, ico):
    fmt = 3 if version == '1.12' else 1
    suffix = '-1.12' if version == '1.12' else ''
    out = '%s/%s%s.zip' % (PACKS, name, suffix)
    with zipfile.ZipFile(out + '.tmp', 'w', zipfile.ZIP_DEFLATED) as z:
        z.writestr('pack.mcmeta', json.dumps({'pack': {'pack_format': fmt, 'description': desc + (' (1.12)' if version == '1.12' else '')}}, indent=1))
        z.writestr('pack.png', ico)
        for k, v in sorted(files.items()):
            z.writestr('assets/minecraft/' + k, v)
    os.replace(out + '.tmp', out)
    open('%s/%s%s.png' % (PACKS, name, suffix), 'wb').write(ico)
    print('built %-40s %4d files' % (os.path.basename(out), len(files)))


def frames(im):
    w, h = im.size
    return (h // w) if (h > w and h % w == 0) else 1


# ----------------------------------------------------------------- packs
ORES = {'coal_ore': (40, 40, 40), 'iron_ore': (226, 192, 170), 'gold_ore': (255, 215, 0),
        'diamond_ore': (80, 240, 255), 'emerald_ore': (40, 230, 90), 'lapis_ore': (40, 90, 255),
        'redstone_ore': (255, 40, 40), 'lit_redstone_ore': (255, 80, 80), 'quartz_ore': (245, 245, 245)}
ORE_ITEMS = ('coal_ore', 'iron_ore', 'gold_ore', 'diamond_ore', 'emerald_ore', 'lapis_ore', 'redstone_ore', 'quartz_ore')


# 26.3 server blocks that old clients are sent as these (ViaBackwards): ancient debris / crying obsidian -> obsidian,
# amethyst -> purpur block. Outlined in Ore Highlight only (Hide Ores must not hide portals or End cities).
HL_EXTRA = {'obsidian': (190, 110, 255), 'purpur_block': (255, 120, 230)}


def ore_highlight(a):
    files = {}
    W, E = 0.6, 0.02          # line width (1/16 block units) and how far it sits outside the block
    for ore, col in list(ORES.items()) + list(HL_EXTRA.items()):
        if 'models/block/%s.json' % ore not in a: continue
        tex = 'blocks/liquidity_hl_' + ore
        files['textures/' + tex + '.png'] = png(Image.new('RGBA', (16, 16), col + (255,)))
        els = [{'from': [0, 0, 0], 'to': [16, 16, 16], 'faces': {
            f: {'uv': [0, 0, 16, 16], 'texture': '#ore', 'cullface': f} for f in ('down', 'up', 'north', 'south', 'west', 'east')}}]
        for face, axis, val in (('north', 2, -E), ('south', 2, 16 + E), ('west', 0, -E), ('east', 0, 16 + E), ('down', 1, -E), ('up', 1, 16 + E)):
            o = [x for x in (0, 1, 2) if x != axis]
            for a0, a1, b0, b1 in ((0, 16, 0, W), (0, 16, 16 - W, 16), (0, W, W, 16 - W), (16 - W, 16, W, 16 - W)):
                frm, to = [0, 0, 0], [0, 0, 0]
                frm[axis] = to[axis] = val
                frm[o[0]], to[o[0]], frm[o[1]], to[o[1]] = a0, a1, b0, b1
                els.append({'from': frm, 'to': to, 'faces': {face: {'uv': [0, 0, 16, 16], 'texture': '#line', 'cullface': face}}})
        src = 'redstone_ore' if ore == 'lit_redstone_ore' else ore
        files['models/block/%s.json' % ore] = json.dumps({'textures': {'ore': 'blocks/' + src, 'line': tex, 'particle': 'blocks/' + src}, 'elements': els}).encode()
    for it in ORE_ITEMS:
        if 'models/item/%s.json' % it in a:
            files['models/item/%s.json' % it] = json.dumps({'parent': 'block/cube_all', 'textures': {'all': 'blocks/' + it}}).encode()
    return files


def hide_ores(a):
    """Every ore block becomes invisible, like the x-ray filler; inventory icons stay normal."""
    files = {}
    for ore in ORES:
        if 'models/block/%s.json' % ore not in a: continue
        src = 'redstone_ore' if ore == 'lit_redstone_ore' else ore
        files['models/block/%s.json' % ore] = json.dumps({'textures': {'particle': 'blocks/' + src, 'x': 'blocks/' + src},
            'elements': [{'from': [8, 8, 8], 'to': [8, 8, 8], 'faces': {'up': {'uv': [0, 0, 0, 0], 'texture': '#x'}}}]}).encode()
    for it in ORE_ITEMS:
        if 'models/item/%s.json' % it in a:
            files['models/item/%s.json' % it] = json.dumps({'parent': 'block/cube_all', 'textures': {'all': 'blocks/' + it}}).encode()
    return files


def fps(a, factor):
    files = {}
    for k, v in a.items():
        if not (k.startswith('textures/blocks/') and k.endswith('.png')): continue
        try: im = Image.open(io.BytesIO(v)).convert('RGBA')
        except Exception: continue
        w, h = im.size
        if w < 4: continue
        if frames(im) > 1: im = im.crop((0, 0, w, w)); h = w      # freeze animation: first frame only
        nw = max(1, w // factor)
        small = im.resize((nw, max(1, h * nw // w)), Image.NEAREST)
        files[k] = png(small)        # no .mcmeta in this pack -> the frozen frame is used as-is
    return files


def qol(a):
    files = {}
    for layer in ('textures/blocks/fire_layer_0.png', 'textures/blocks/fire_layer_1.png'):
        if layer not in a: continue
        im = Image.open(io.BytesIO(a[layer])).convert('RGBA'); w, h = im.size
        n = frames(im); px = im.load()
        for f in range(n):
            for y in range(int(w * 0.55)):                      # clear the top 55% of each frame
                for x in range(w): px[x, f * w + y] = (0, 0, 0, 0)
        files[layer[len(''):]] = png(im)
        if layer + '.mcmeta' in a: files[layer + '.mcmeta'] = a[layer + '.mcmeta']
    for water in ('textures/blocks/water_still.png', 'textures/blocks/water_flow.png'):
        if water not in a: continue
        im = Image.open(io.BytesIO(a[water])).convert('RGBA')
        r, g, b, al = im.split(); im = Image.merge('RGBA', (r, g, b, al.point(lambda v: v * 45 // 100)))
        files[water] = png(im)
        if water + '.mcmeta' in a: files[water + '.mcmeta'] = a[water + '.mcmeta']
    # Smaller, lower first-person shield (1.12 only; the 1.9.4 game has no shield model). Everything else as in the game.
    for item, pose in (('shield', {'firstperson_righthand': ([0, 180, 5], [-12, -4, -10]), 'firstperson_lefthand': ([0, 180, 5], [12, -6, -10])}),
                       ('shield_blocking', {'firstperson_righthand': ([0, 180, -5], [-16, 0, -11]), 'firstperson_lefthand': ([0, 180, -5], [8, 0, -11])})):
        key = 'models/item/%s.json' % item
        if key not in a: continue
        m = json.loads(a[key].decode('utf-8'))
        for hand, (rot, tr) in pose.items():
            m.setdefault('display', {})[hand] = {'rotation': rot, 'translation': tr, 'scale': [0.95, 0.95, 0.95]}
        files[key] = json.dumps(m, indent=1).encode()
    if 'textures/misc/pumpkinblur.png' in a:
        w, h = Image.open(io.BytesIO(a['textures/misc/pumpkinblur.png'])).size
        files['textures/misc/pumpkinblur.png'] = png(Image.new('RGBA', (w, h), (0, 0, 0, 0)))
    return files



# Loot Finder: colours picked to differ from Ore Highlight's ore colours.
# Loot (chests, minecarts, dispensers, item frames, spawners) is the loudest thing on screen. Structure blocks
# get soft, greyed colours, mineshaft wood is left alone (mineshafts are huge), and rails/cobwebs are dim hints.
LOOT = {'loot': (255, 0, 255), 'spawner': (255, 120, 0), 'dungeon': (130, 160, 70),
        'rail': (150, 110, 60), 'web': (120, 105, 150), 'stronghold': (110, 90, 160), 'monument': (60, 130, 120),
        'temple': (180, 110, 140), 'fortress': (170, 70, 100), 'endcity': (190, 150, 190)}


def _dark(c, f=0.45): return tuple(int(v * f) for v in c)
def _light(c, f=0.5): return tuple(int(v + (255 - v) * f) for v in c)


def _tile(col, style):
    im = Image.new('RGBA', (16, 16), col + (255,)); d = ImageDraw.Draw(im)
    if style == 'brick':
        for y in (0, 8): d.line([(0, y), (15, y)], fill=_dark(col, .7) + (255,))
        for x, y0 in ((4, 1), (12, 1), (0, 9), (8, 9)): d.line([(x, y0), (x, y0 + 6)], fill=_dark(col, .7) + (255,))
    elif style == 'stripes':
        for i in range(-16, 16, 4): d.line([(i, 0), (i + 16, 16)], fill=_light(col, .35) + (255,))
    elif style == 'dots':
        for x in range(2, 16, 4):
            for y in range(2, 16, 4): d.point((x, y), fill=_light(col, .6) + (255,))
    elif style == 'loot':
        d.rectangle([5, 5, 10, 10], fill=(255, 255, 255, 255)); d.rectangle([6, 6, 9, 9], fill=col + (255,))
    d.rectangle([0, 0, 15, 15], outline=_dark(col) + (255,))
    return im


def _shape(kind, col):
    im = Image.new('RGBA', (16, 16), (0, 0, 0, 0)); d = ImageDraw.Draw(im); c = col + (255,)
    if kind == 'rail':
        for y in range(1, 16, 3): d.rectangle([1, y, 14, y + 1], fill=_dark(col, .6) + (255,))
        d.rectangle([2, 0, 3, 15], fill=c); d.rectangle([12, 0, 13, 15], fill=c)
    elif kind == 'rail_turned':
        d.arc([2, 2, 30, 30], 180, 270, fill=c, width=2); d.arc([12, 12, 20, 20], 180, 270, fill=c, width=2)
        d.arc([3, 3, 28, 28], 180, 270, fill=_dark(col, .6) + (255,), width=1)
    elif kind == 'web':
        for ln in ((0, 0, 15, 15), (15, 0, 0, 15), (8, 0, 8, 15), (0, 8, 15, 8)): d.line(ln, fill=c)
        for r in (3, 6): d.rectangle([8 - r, 8 - r, 8 + r, 8 + r], outline=c)
    elif kind == 'bars':
        for x in (1, 5, 9, 13): d.rectangle([x, 0, x + 1, 15], fill=c)
        d.rectangle([0, 0, 15, 1], fill=c); d.rectangle([0, 14, 15, 15], fill=c)
    elif kind == 'cage':
        for v in (0, 5, 10, 15): d.line([(v, 0), (v, 15)], fill=c); d.line([(0, v), (15, v)], fill=c)
        d.rectangle([6, 6, 9, 9], fill=_light(col, .5) + (255,))
    return im


def _sheet(w, h, col):
    im = Image.new('RGBA', (w, h), col + (255,)); d = ImageDraw.Draw(im)
    for x in range(0, w, 4):
        for y in range(0, h, 4):
            if (x // 4 + y // 4) % 2: d.rectangle([x, y, x + 3, y + 3], fill=_light(col, .6) + (255,))
    return im


def loot_finder(a):
    """Stack ABOVE an x-ray pack. Only touches blocks this game has (no purpur on 1.9.4)."""
    T = {}
    def tex(name, im):
        if 'textures/blocks/%s.png' % name in a: T['textures/blocks/%s.png' % name] = im
    tex('cobblestone_mossy', _tile(LOOT['dungeon'], 'brick'))
    for n in ('stonebrick', 'stonebrick_mossy', 'stonebrick_cracked', 'stonebrick_carved'): tex(n, _tile(LOOT['stronghold'], 'brick'))
    tex('bookshelf', _tile(LOOT['stronghold'], 'stripes')); tex('iron_bars', _shape('bars', LOOT['stronghold']))
    for n in ('endframe_side', 'endframe_top'): tex(n, _tile(LOOT['stronghold'], 'dots'))
    tex('endframe_eye', _tile((0, 255, 200), 'dots'))
    tex('rail_normal', _shape('rail', LOOT['rail'])); tex('rail_normal_turned', _shape('rail_turned', LOOT['rail']))
    tex('web', _shape('web', LOOT['web'])); tex('mob_spawner', _shape('cage', LOOT['spawner']))
    for n in ('prismarine_rough', 'prismarine_bricks', 'prismarine_dark', 'sea_lantern', 'sponge', 'sponge_wet'):
        tex(n, _tile(LOOT['monument'], 'brick' if 'brick' in n else 'dots'))
    for n in ('tnt_side', 'tnt_top', 'tnt_bottom', 'sandstone_carved'): tex(n, _tile(LOOT['temple'], 'stripes'))
    tex('nether_brick', _tile(LOOT['fortress'], 'brick'))
    for n in ('purpur_block', 'purpur_pillar', 'purpur_pillar_top'): tex(n, _tile(LOOT['endcity'], 'brick'))
    for n in ('dispenser_front_horizontal', 'dispenser_front_vertical', 'itemframe_background'): tex(n, _tile(LOOT['loot'], 'loot'))
    for n in ('normal', 'trapped', 'christmas'):
        if 'textures/entity/chest/%s.png' % n in a: T['textures/entity/chest/%s.png' % n] = _sheet(64, 64, LOOT['loot'])
        if 'textures/entity/chest/%s_double.png' % n in a: T['textures/entity/chest/%s_double.png' % n] = _sheet(128, 64, LOOT['loot'])
    if 'textures/entity/minecart.png' in a: T['textures/entity/minecart.png'] = _sheet(64, 32, LOOT['loot'])
    files = {k: png(v) for k, v in T.items()}
    # Full cubes without cullface or shading, so they show through the invisible x-ray filler from every side.
    cubes = {'mossy_cobblestone': 'cobblestone_mossy', 'stonebrick_normal': 'stonebrick', 'stonebrick_mossy': 'stonebrick_mossy',
             'stonebrick_cracked': 'stonebrick_cracked', 'stonebrick_chiseled': 'stonebrick_carved',
             'prismarine_rough': 'prismarine_rough', 'prismarine_bricks': 'prismarine_bricks', 'prismarine_dark': 'prismarine_dark',
             'sea_lantern': 'sea_lantern', 'sponge': 'sponge', 'sponge_wet': 'sponge_wet', 'tnt': 'tnt_side',
             'sandstone_chiseled': 'sandstone_carved', 'nether_brick': 'nether_brick', 'bookshelf': 'bookshelf',
             'mob_spawner_cage': 'mob_spawner', 'purpur_block': 'purpur_block'}
    faces = {f: {'uv': [0, 0, 16, 16], 'texture': '#all'} for f in ('down', 'up', 'north', 'south', 'west', 'east')}
    for m, t in cubes.items():
        if 'models/block/%s.json' % m not in a or 'textures/blocks/%s.png' % t not in files: continue
        els = [{'from': [0, 0, 0], 'to': [16, 16, 16], 'shade': False, 'faces': faces}]
        if m == 'mob_spawner_cage':
            els.append({'from': [0.2, 0.2, 0.2], 'to': [15.8, 15.8, 15.8], 'shade': False,
                        'faces': {f: {'uv': [16, 0, 0, 16], 'texture': '#all'} for f in faces}})
        files['models/block/%s.json' % m] = json.dumps({'parent': 'block/block', 'ambientocclusion': False,
                                                        'textures': {'all': 'blocks/' + t, 'particle': 'blocks/' + t}, 'elements': els}).encode()
    return files


PACKLIST = [  # name, title, description, builder, icon label, icon color
    ('Liquidity-OreHighlight', 'Ore Highlight', 'Bright colored outlines on ores you can actually see. No x-ray, fair for PvP.',
     ore_highlight, 'ORES', (40, 34, 60)),
    ('Liquidity-FPS-Lite', 'FPS Lite', 'Half-resolution block textures and frozen animations. For weak Chromebooks.',
     lambda a: fps(a, 2), 'FPS', (20, 60, 40)),
    ('Liquidity-FPS-UltraLite', 'FPS Ultra Lite', 'Quarter-resolution block textures and frozen animations. For very weak Chromebooks.',
     lambda a: fps(a, 4), 'FPS++', (10, 80, 30)),
    ('Liquidity-PvP-QoL', 'PvP Quality of Life', 'Low fire, clearer water and no pumpkin blur. On 1.12 also a smaller, lower shield.',
     qol, 'PVP QOL', (90, 30, 30)),
    ('Liquidity-LootFinder', 'Loot Finder (x-ray add-on)', 'Neon chests and spawners; structures in soft colours. Put it ABOVE an x-ray pack.',
     loot_finder, 'LOOT', (70, 10, 70)),
    ('Liquidity-HideOres', 'Hide Ores (x-ray add-on)', 'Makes every ore invisible so only loot and structures show. Put it at the TOP; take it off to see ores again.',
     hide_ores, 'NO ORES', (60, 60, 60)),
]


# ----------------------------------------------------------------- website
def row(href_base, title, desc):
    return ('<div style="display:flex;gap:12px;align-items:flex-start;padding:10px;margin:10px 0;'
            'background:rgba(0,0,0,.35);border:1px solid rgba(255,255,255,.12);border-radius:8px">'
            '<img src="/minecraft/packs/' + href_base + '.png" width="64" height="64" alt="" style="image-rendering:pixelated;flex:none">'
            '<div style="flex:1"><strong>' + title + '</strong><div class="muted">' + desc + '</div>'
            '<a class="button" href="/minecraft/packs/' + href_base + '.zip" download style="display:inline-block;margin-top:8px">'
            'Download ' + href_base + '.zip</a></div></div>')


def block(version):
    sfx = '-1.12' if version == '1.12' else ''
    return ('<!--extra-packs--><h3 style="margin:16px 0 4px">More packs</h3>'
            '<p class="muted" style="margin-top:0">Install them the same way as the x-ray packs. Several can be on at once '
            '(for example FPS Lite + PvP Quality of Life); packs higher in the Selected list win. '
            'Ore Highlight shows ores on cave walls, not through stone. Loot Finder goes above X-Ray Classic or Outlines; '
            'your own builds made of the highlighted blocks turn neon too while it is on. Add Hide Ores at the top for loot only.</p>'
            + ''.join(row(n + sfx, t, d) for n, t, d, *_ in PACKLIST) + '<!--/extra-packs-->')


def const(s, name):
    i = s.index('\n' + name + ' = ') + 1; j = s.index('\n', i)
    import ast
    return i, j, ast.literal_eval(s[i:j].split('=', 1)[1].strip())


def update_site():
    s = open(APP, encoding='utf-8').read(); orig = s
    allowed = set()
    for f in os.listdir(PACKS):
        if f.endswith(('.zip', '.png')): allowed.add(f)
    s = re.sub(r"    if name not in \([^)]*\):\n        abort\(404\)",
               "    if name not in %r:\n        abort(404)" % (tuple(sorted(allowed)),), s, count=1)
    for name, version in (('MINECRAFT_PAGE', '1.9'), ('MINECRAFT_112_PAGE', '1.12')):
        if ('\n' + name + ' = ') not in s:
            print('note: %s not found (skipped)' % name); continue
        i, j, P = const(s, name)
        P = re.sub(r'<!--extra-packs-->.*?<!--/extra-packs-->', '', P, flags=re.S)
        anchor = '<p class="muted">Works best with Fullbright on.'
        if anchor not in P:
            sys.exit('Resource packs card not found on %s. Nothing changed.' % name)
        P = P.replace(anchor, block(version) + anchor, 1)
        s = s[:i] + name + ' = ' + repr(P) + s[j:]
    if s == orig:
        print('website: already up to date'); return
    shutil.copy2(APP, APP + '.bak-extrapacks')
    open(APP + '.tmp', 'w', encoding='utf-8').write(s)
    py_compile.compile(APP + '.tmp', doraise=True)
    shutil.move(APP + '.tmp', APP)
    print('website: packs listed on both Minecraft pages')


def main():
    os.makedirs(PACKS, exist_ok=True)
    for version in ('1.9', '1.12'):
        try:
            a = load(version)
        except FileNotFoundError:
            print('skip %s: game file not installed' % version); continue
        print('%s: %d game assets read' % (version, len(a)))
        for name, title, desc, fn, lab, col in PACKLIST:
            write_pack(name, version, desc, fn(a), icon(lab, col, version == '1.12'))
    if '--no-site' not in sys.argv:
        update_site()


if __name__ == '__main__':
    main()
    print('Done. Now run: docker restart liquidity_web')
