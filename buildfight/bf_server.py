"""Build Fight: online 1v1 build-battle server for the Liquidity site.

Runs inside the site's existing ASGI app (single uvicorn process):
  * WebSocket  /buildfight/ws   (the site password cookie is checked before this is reached)
  * Flask      /buildfight/     page + static files, /buildfight/health

The server is authoritative for everything that decides a match: health, shields, ammo,
fire rate, hits (lag-compensated hitscan against builds and players), build placement,
edits, build health, rounds, winners and rematches. Clients predict their own movement;
the server rejects impossible movement (speed/bounds) and snaps the player back.
Each room is isolated; rooms survive a brief disconnect (reconnect with a token).
"""
import asyncio
import json
import math
import os
import re
import secrets
import time
from collections import deque

VERSION = 3
CELL = 4.0                 # build grid size (metres)
GRID = 12                  # arena spans cells -GRID..GRID-1 -> x,z in [-48, 48]
ARENA = CELL * GRID
MAX_LEVEL = 9              # build levels 0..9 (y up to 40)
EYE = 1.6
TICK = 0.05                # 20 snapshots per second
MAX_ROOMS = 30
MAX_BUILDS = 700
RECONNECT_GRACE = 45.0
ROOM_MAX_AGE = 3 * 3600
SPAWNS = [(-14.0, 0.0, 2.0, math.pi / 2), (14.0, 0.0, 2.0, -math.pi / 2)]

# --- weapons (shared with the client) -------------------------------------------------
WEAPONS = {
    0: dict(name='rifle', interval=0.18, mag=30, reload=2.0, range=130.0, dmg=24, head=1.5, struct=30, pellets=None),
    1: dict(name='shotgun', interval=0.85, mag=5, reload=2.6, range=45.0, dmg=11, head=1.5, struct=12,
            pellets=[(0, 0), (3, 0), (-3, 0), (0, 3), (0, -3), (2.2, 2.2), (-2.2, 2.2), (2.2, -2.2), (-2.2, -2.2)]),
}
BUILD_HP = {'w': 150, 'f': 140, 'r': 140, 'c': 140}
BUILD_START, BUILD_TIME = 0.1, 3.0  # pieces start at 10% and fill up over 3 s (same as bf_core.js)
# Edits: wall = 9-bit mask of removed tiles (3x3 grid, bit = row*3+col, row 0 at the bottom),
# floor = 4-bit mask (2x2, bit = row*2+col), ramp = direction 0..3, cone = 0 pyramid / 1 ridge-z / 2 ridge-x.
EDIT_MAX = {'w': 510, 'f': 14, 'r': 3, 'c': 2}

# --- build geometry (identical to bf_game.js) ------------------------------------------
PROPS = [(-7.5, 0, -9, -5, 2.5, -6.5), (5, 0, 6.5, 7.5, 2.5, 9), (-1.5, 0, -1.5, 1.5, 1.6, 1.5),
         (-20, 0, 8, -17, 3, 11), (17, 0, -11, 20, 3, -8)]   # crates (identical to bf_core.js)
HALF = 0.1     # half thickness of walls/floors
SHELL = 0.3    # solid thickness under ramp/cone surfaces


def piece_key(k, i, l, j, o=0):
    return '%s:%d:%d:%d:%d' % (k, i, l, j, o) if k == 'w' else '%s:%d:%d:%d' % (k, i, l, j)


def mask_rects(mask, cols, rows, size):
    """Remaining tiles of an edit mask as merged row strips (u0, u1, v0, v1)."""
    out, t = [], size / cols
    for r in range(rows):
        c = 0
        while c < cols:
            if mask >> (r * cols + c) & 1:
                c += 1
                continue
            c0 = c
            while c < cols and not (mask >> (r * cols + c) & 1):
                c += 1
            out.append((c0 * t, c * t, r * (size / rows), (r + 1) * (size / rows)))
    return out


def piece_boxes(p):
    """Axis-aligned boxes (x0,y0,z0,x1,y1,z1) for walls and floors."""
    k, i, l, j, o, v = p['k'], p['i'], p['l'], p['j'], p['o'], p['v']
    out = []
    if k == 'w':
        for u0, u1, v0, v1 in mask_rects(v, 3, 3, CELL):
            y0, y1 = l * CELL + v0, l * CELL + v1
            if o == 0:
                out.append((i * CELL + u0, y0, j * CELL - HALF, i * CELL + u1, y1, j * CELL + HALF))
            else:
                out.append((i * CELL - HALF, y0, j * CELL + u0, i * CELL + HALF, y1, j * CELL + u1))
    elif k == 'f':
        for a0, a1, b0, b1 in mask_rects(v, 2, 2, CELL):
            out.append((i * CELL + a0, l * CELL - HALF, j * CELL + b0, i * CELL + a1, l * CELL + HALF, j * CELL + b1))
    return out


def surface_height(p, lx, lz):
    """Surface height above the cell base for ramps and cones (lx, lz in 0..4)."""
    if p['k'] == 'r':
        o = p['o']
        t = lz / CELL if o == 0 else lx / CELL if o == 1 else 1 - lz / CELL if o == 2 else 1 - lx / CELL
        return CELL * t
    v = p['v']
    if v == 0:
        d = max(abs(lx - 2), abs(lz - 2)) / 2
    elif v == 1:
        d = abs(lx - 2) / 2
    else:
        d = abs(lz - 2) / 2
    return 2.0 * (1 - d)


def ray_box(o, d, b, tmax):
    t0, t1 = 0.0, tmax
    for a in range(3):
        lo, hi = b[a], b[a + 3]
        if abs(d[a]) < 1e-9:
            if o[a] < lo or o[a] > hi:
                return None
            continue
        ta, tb = (lo - o[a]) / d[a], (hi - o[a]) / d[a]
        if ta > tb:
            ta, tb = tb, ta
        t0, t1 = max(t0, ta), min(t1, tb)
        if t0 > t1:
            return None
    return t0


def ray_piece(o, d, p, tmax):
    if p['k'] in ('w', 'f'):
        best = None
        for b in piece_boxes(p):
            t = ray_box(o, d, b, tmax)
            if t is not None and (best is None or t < best):
                best = t
        return best
    x0, z0, y0 = p['i'] * CELL, p['j'] * CELL, p['l'] * CELL
    t = ray_box(o, d, (x0, y0 - SHELL, z0, x0 + CELL, y0 + CELL, z0 + CELL), tmax)
    if t is None:
        return None
    end = min(tmax, t + 8.0)
    while t <= end:
        x, y, z = o[0] + d[0] * t, o[1] + d[1] * t, o[2] + d[2] * t
        lx, lz = x - x0, z - z0
        if 0 <= lx <= CELL and 0 <= lz <= CELL:
            s = y0 + surface_height(p, lx, lz)
            if s - SHELL <= y <= s:
                return t
        t += 0.05
    return None


def ray_player(o, d, pos, tmax):
    """Returns (t, headshot) against a standing player's body/head boxes."""
    x, y, z = pos
    hits = []
    th = ray_box(o, d, (x - 0.28, y + 1.42, z - 0.28, x + 0.28, y + 1.92, z + 0.28), tmax)
    if th is not None:
        hits.append((th, True))
    tb = ray_box(o, d, (x - 0.42, y, z - 0.42, x + 0.42, y + 1.42, z + 0.42), tmax)
    if tb is not None:
        hits.append((tb, False))
    return min(hits) if hits else None


def pellet_dirs(d, pattern):
    if not pattern:
        return [d]
    rx, rz = -d[2], d[0]                       # right = d x up
    n = math.hypot(rx, rz) or 1.0
    rx, rz = rx / n, rz / n
    ux, uy, uz = -rz * d[1], rz * d[0] - rx * d[2], rx * d[1]   # up' = right x d
    out = []
    for a, b in pattern:
        ta, tb = math.tan(math.radians(a)), math.tan(math.radians(b))
        v = (d[0] + rx * ta + ux * tb, d[1] + uy * tb, d[2] + rz * ta + uz * tb)
        m = math.sqrt(v[0] ** 2 + v[1] ** 2 + v[2] ** 2)
        out.append((v[0] / m, v[1] / m, v[2] / m))
    return out


# --- rooms ----------------------------------------------------------------------------
ROOMS = {}
CODE_ALPHABET = 'ABCDEFGHJKMNPQRSTUVWXYZ23456789'
NAME_RE = re.compile(r'[^A-Za-z0-9 _\-]')


def _now():
    return time.monotonic()


class Player:
    def __init__(self, slot, name):
        self.slot = slot
        self.name = name
        self.token = secrets.token_urlsafe(18)
        self.conn = None
        self.left_at = None
        self.wins = 0
        self.rematch = False
        self.reset(slot)

    def reset(self, slot):
        x, y, z, yaw = SPAWNS[slot]
        self.pos = [x, y, z]
        self.yaw, self.pitch = yaw, 0.0
        self.weapon = 0
        self.flags = 0
        self.hp, self.shield = 100, 100
        self.alive = True
        self.ammo = {w: WEAPONS[w]['mag'] for w in WEAPONS}
        self.reload_until = {w: 0.0 for w in WEAPONS}
        self.last_fire = {w: -9.0 for w in WEAPONS}
        self.history = deque(maxlen=40)
        self.budget = 4.0
        self.rise_budget = 6.0
        self.last_move = _now()
        self.last_seq = -1
        self.build_tokens = 20.0
        self.build_refill = _now()
        self.rtt = 0.15
        self.history.append((_now(), tuple(self.pos)))


class Room:
    def __init__(self, code):
        self.code = code
        self.created = _now()
        self.players = [None, None]
        self.builds = {}
        self.phase = 'wait'           # wait -> count -> fight -> over
        self.phase_until = 0.0
        self.winner = None
        self.round = 0
        self.t0 = _now()
        self.task = None
        self.note = ''

    def ms(self):
        return int((_now() - self.t0) * 1000)

    def others(self, slot):
        return [p for p in self.players if p is not None and p.slot != slot]

    def broadcast(self, msg, exclude=None):
        for p in self.players:
            if p is not None and p.conn is not None and p is not exclude:
                p.conn.emit(msg)

    def set_phase(self, phase, until=0.0, winner=None, note=''):
        self.phase, self.phase_until, self.note = phase, until, note
        if winner is not None or phase != 'over':
            self.winner = winner
        self.broadcast(self.phase_msg())

    def phase_msg(self):
        return {'t': 'ph', 'ph': self.phase, 'in': max(0, round(self.phase_until - _now(), 2)) if self.phase_until else 0,
                'win': self.winner, 'note': self.note, 'round': self.round,
                'score': [p.wins if p else 0 for p in self.players],
                'names': [p.name if p else None for p in self.players],
                'online': [bool(p and p.conn) for p in self.players],
                'rm': [bool(p and p.rematch) for p in self.players]}

    def start_round(self):
        self.round += 1
        self.builds.clear()
        for p in self.players:
            if p is not None:
                p.reset(p.slot)
                p.rematch = False
        self.broadcast({'t': 'reset', 'round': self.round})
        for p in self.players:
            if p is not None and p.conn is not None:
                p.conn.emit({'t': 'fix', 'p': [round(v, 3) for v in p.pos], 'yw': p.yaw, 'hard': True})
        self.set_phase('count', _now() + 3.0)

    def end_round(self, winner, note):
        if self.phase == 'over':
            return
        if winner is not None and self.players[winner] is not None:
            self.players[winner].wins += 1
        self.set_phase('over', 0, winner, note)

    def snapshot(self):
        pl = []
        for p in self.players:
            if p is None:
                continue
            pl.append([p.slot, round(p.pos[0], 2), round(p.pos[1], 2), round(p.pos[2], 2), round(p.yaw, 3),
                       round(p.pitch, 3), p.weapon, p.hp, p.shield, 1 if p.alive else 0, 1 if p.conn else 0,
                       p.ammo[0], p.ammo[1], p.flags])
        return {'t': 's', 'tm': self.ms(), 'pl': pl}


async def room_loop(room):
    try:
        while True:
            await asyncio.sleep(TICK)
            now = _now()
            if now - room.created > ROOM_MAX_AGE or all(p is None for p in room.players):
                break
            for p in room.players:
                if p is not None and p.conn is None and p.left_at and now - p.left_at > RECONNECT_GRACE:
                    slot = p.slot
                    room.players[slot] = None
                    others = room.others(slot)
                    if room.phase in ('count', 'fight'):
                        room.end_round(others[0].slot if others else None, p.name + ' left the match.')
                    else:
                        room.set_phase('wait' if others else room.phase, note=p.name + ' left the match.')
                    for o in others:
                        o.wins = 0
            if all(p is None for p in room.players):
                break
            for p in room.players:      # finish reloads
                if p is not None:
                    for w in WEAPONS:
                        if p.reload_until[w] and now >= p.reload_until[w]:
                            p.reload_until[w] = 0.0
                            p.ammo[w] = WEAPONS[w]['mag']
            full = all(p is not None for p in room.players)
            if room.phase == 'wait' and full:
                room.start_round()
            elif room.phase == 'count' and now >= room.phase_until:
                room.set_phase('fight')
            elif room.phase == 'over' and full and all(p.rematch for p in room.players):
                room.start_round()
            room.broadcast(room.snapshot())
    finally:
        for p in room.players:
            if p is not None and p.conn is not None:
                p.conn.close(1000, 'Room closed.')
        ROOMS.pop(room.code, None)


# --- connection handling --------------------------------------------------------------
class Conn:
    def __init__(self, send):
        self.send = send
        self.queue = asyncio.Queue(maxsize=256)
        self.closing = False
        self.room = None
        self.player = None
        self.tokens = 80.0
        self.refill = _now()

    def emit(self, msg):
        if self.closing:
            return
        try:
            self.queue.put_nowait({'type': 'websocket.send', 'text': json.dumps(msg, separators=(',', ':'))})
        except asyncio.QueueFull:
            self.close(1013, 'Connection too slow.', drop=True)

    def close(self, code=1000, reason='', drop=False):
        if self.closing:
            return
        self.closing = True
        if drop or self.queue.full():
            while not self.queue.empty():
                self.queue.get_nowait()
        self.queue.put_nowait({'type': 'websocket.close', 'code': code, 'reason': reason[:100]})

    async def writer(self):
        while True:
            ev = await self.queue.get()
            await asyncio.wait_for(self.send(ev), 10)
            if ev['type'] == 'websocket.close':
                return

    def allow(self):
        now = _now()
        self.tokens = min(80.0, self.tokens + (now - self.refill) * 60.0)
        self.refill = now
        if self.tokens < 1:
            return False
        self.tokens -= 1
        return True


def _origin_ok(scope):
    headers = dict((k.lower(), v.decode('latin1')) for k, v in scope.get('headers', []))
    origin, host = headers.get(b'origin', ''), headers.get(b'host', '').lower()
    m = re.match(r'^(https?)://([^/]+)$', origin)
    if not m or m.group(2).lower() != host:
        return False
    return m.group(1) == ('https' if scope.get('scheme') == 'wss' else 'http')


def _num(v, lo, hi):
    return isinstance(v, (int, float)) and not isinstance(v, bool) and math.isfinite(v) and lo <= v <= hi


def _int(v, lo, hi):
    return isinstance(v, int) and not isinstance(v, bool) and lo <= v <= hi


def _vec(v, lo, hi):
    return isinstance(v, list) and len(v) == 3 and all(_num(a, lo, hi) for a in v)


def send_state(conn, room, player):
    conn.emit({'t': 'welcome', 'v': VERSION, 'room': room.code, 'you': player.slot, 'token': player.token,
               'tm': room.ms(), 'p': [round(a, 3) for a in player.pos], 'yw': player.yaw})
    pieces = [_piece_out(p) for p in room.builds.values()]
    for n in range(0, len(pieces), 40):
        conn.emit({'t': 'b+', 'b': pieces[n:n + 40], 'sync': True})
    conn.emit(room.phase_msg())


def _piece_out(p):
    return [p['key'], p['k'], p['i'], p['l'], p['j'], p['o'], p['v'], piece_hp(p), p['owner'], grow_left(p)]


def grow_left(p):
    """Seconds until the piece stops growing (0 when fully built)."""
    return round(max(0.0, p.get('born', 0.0) + BUILD_TIME - _now()), 2)


def piece_hp(p, now=None):
    """Current health: grows from BUILD_START to full over BUILD_TIME, minus damage taken."""
    full = BUILD_HP[p['k']]
    age = (now if now is not None else _now()) - p.get('born', 0.0)
    grown = full * min(1.0, BUILD_START + (1 - BUILD_START) * max(0.0, age) / BUILD_TIME)
    return max(0, int(round(grown - p.get('dmg', 0))))


def handle_hello(conn, msg):
    if conn.room is not None:
        raise ValueError('Already joined.')
    if msg.get('v') != VERSION:
        raise ValueError('Please reload the page (new version).')
    name = NAME_RE.sub('', str(msg.get('name', '')))[:16].strip() or 'Player'
    mode = msg.get('mode')
    if mode == 'create':
        if len(ROOMS) >= MAX_ROOMS:
            raise ValueError('Too many matches running. Try again soon.')
        code = ''.join(secrets.choice(CODE_ALPHABET) for _ in range(6))
        while code in ROOMS:
            code = ''.join(secrets.choice(CODE_ALPHABET) for _ in range(6))
        room = Room(code)
        ROOMS[code] = room
        room.task = asyncio.get_event_loop().create_task(room_loop(room))
        player = Player(0, name)
        room.players[0] = player
    elif mode in ('join', 'resume'):
        code = str(msg.get('room', '')).upper()
        room = ROOMS.get(code)
        if room is None:
            raise ValueError('Room %s not found.' % code if re.fullmatch(r'[A-Z0-9]{6}', code) else 'Enter a 6-character room code.')
        player = None
        token = msg.get('token')
        if isinstance(token, str):
            for p in room.players:
                if p is not None and secrets.compare_digest(p.token, token):
                    player = p
        if player is None:
            if mode == 'resume':
                raise ValueError('Your spot in that match expired.')
            free = [s for s in (0, 1) if room.players[s] is None]
            if not free:
                raise ValueError('That room is full.')
            player = Player(free[0], name)
            room.players[free[0]] = player
            for p in room.players:          # a new opponent resets the series
                if p is not None:
                    p.wins = 0
            if room.phase == 'over':
                room.phase = 'wait'
    else:
        raise ValueError('Unknown request.')
    if player.conn is not None and player.conn is not conn:
        player.conn.close(4000, 'Opened in another tab.')
    player.conn, player.left_at = conn, None
    conn.room, conn.player = room, player
    send_state(conn, room, player)
    room.broadcast(room.phase_msg(), exclude=player)


def handle_input(room, p, msg):
    seq = msg.get('s')
    if not _int(seq, 0, 2 ** 40) or seq <= p.last_seq:
        return
    p.last_seq = seq
    if not (_vec(msg.get('p'), -200, 200) and _num(msg.get('yw'), -1e4, 1e4) and _num(msg.get('pt'), -2, 2)):
        return
    if _num(msg.get('r'), 0, 2):
        p.rtt = float(msg['r'])
    w = msg.get('w')
    if _int(w, 0, 6):
        p.weapon = w
    if _int(msg.get('a'), 0, 255):
        p.flags = msg['a']
    p.yaw, p.pitch = float(msg['yw']) % (2 * math.pi), float(msg['pt'])
    now = _now()
    dt = now - p.last_move
    p.last_move = now
    p.budget = min(5.0, p.budget + dt * 9.5)
    p.rise_budget = min(7.0, p.rise_budget + dt * 9.0)
    if room.phase == 'count' or not p.alive:
        return
    x, y, z = msg['p']
    dx, dz = x - p.pos[0], z - p.pos[2]
    horiz = math.hypot(dx, dz)
    rise = max(0.0, y - p.pos[1])
    lim = ARENA - 0.3
    bad = (horiz > p.budget or rise > p.rise_budget or abs(x) > lim or abs(z) > lim or y < -1 or y > (MAX_LEVEL + 2) * CELL)
    if bad:
        p.conn.emit({'t': 'fix', 'p': [round(a, 3) for a in p.pos]})
        p.budget = min(p.budget, 2.0)
        return
    p.budget -= horiz
    p.rise_budget -= rise
    p.pos = [float(x), float(max(0.0, y)), float(z)]
    p.history.append((now, tuple(p.pos)))


def rewind(p, t):
    best = p.history[-1][1] if p.history else tuple(p.pos)
    for ht, pos in reversed(p.history):
        best = pos
        if ht <= t:
            break
    return best


def handle_fire(room, p, msg):
    w = msg.get('w')
    if room.phase != 'fight' or not p.alive or not _int(w, 0, 1):
        return
    if not (_vec(msg.get('o'), -200, 200) and _vec(msg.get('d'), -1.01, 1.01)):
        return
    spec, now = WEAPONS[w], _now()
    if p.reload_until[w] or p.ammo[w] <= 0 or now - p.last_fire[w] < spec['interval'] * 0.6:
        return
    o = [float(a) for a in msg['o']]
    d = [float(a) for a in msg['d']]
    n = math.sqrt(sum(a * a for a in d))
    if n < 0.9:
        return
    d = [a / n for a in d]
    eye = (p.pos[0], p.pos[1] + EYE, p.pos[2])
    if math.dist(o, eye) > 2.5:
        return
    p.last_fire[w] = now
    p.ammo[w] -= 1
    room.broadcast({'t': 'sh', 'by': p.slot, 'w': w, 'o': [round(a, 2) for a in o], 'd': [round(a, 3) for a in d]}, exclude=p)
    opp = room.others(p.slot)
    target = opp[0] if opp and opp[0].alive else None
    back = min(0.6, p.rtt / 2 + 0.1)
    tpos = rewind(target, now - back) if target else None
    dmg_total, head_any, build_hits = 0, False, {}
    for pd in pellet_dirs(d, spec['pellets']):
        best, kind, ref = spec['range'], None, None
        if pd[1] < -1e-6:
            tg = -o[1] / pd[1]
            if tg < best:
                best, kind = tg, 'ground'
        for prop in PROPS:
            t = ray_box(o, pd, prop, best)
            if t is not None and t < best:
                best, kind = t, 'prop'
        for piece in room.builds.values():
            t = ray_piece(o, pd, piece, best)
            if t is not None and t < best:
                best, kind, ref = t, 'build', piece
        if tpos is not None:
            r = ray_player(o, pd, tpos, best)
            if r is not None and r[0] < best:
                best, kind, ref = r[0], 'player', r[1]
        if kind == 'player':
            dmg = spec['dmg'] * (spec['head'] if ref else 1)
            if w == 1 and best > 12:
                dmg *= max(0.35, 1 - (best - 12) / 30)
            dmg_total += dmg
            head_any = head_any or ref
        elif kind == 'build':
            build_hits[ref['key']] = build_hits.get(ref['key'], 0) + spec['struct']
    for key, dmg in build_hits.items():
        piece = room.builds.get(key)
        if piece is None:
            continue
        piece['dmg'] = piece.get('dmg', 0) + dmg
        hp = piece_hp(piece)
        if hp <= 0:
            room.builds.pop(key, None)
            room.broadcast({'t': 'b-', 'k': [key], 'by': p.slot})
        else:
            room.broadcast({'t': 'bh', 'k': key, 'hp': hp, 'g': grow_left(piece)})
    if dmg_total > 0 and target is not None:
        dmg = int(round(dmg_total))
        absorbed = min(target.shield, dmg)
        target.shield -= absorbed
        target.hp = max(0, target.hp - (dmg - absorbed))
        room.broadcast({'t': 'hit', 'by': p.slot, 'to': target.slot, 'dmg': dmg, 'head': head_any,
                        'hp': target.hp, 'sh': target.shield})
        if target.hp <= 0:
            target.alive = False
            room.broadcast({'t': 'ko', 'by': p.slot, 'to': target.slot})
            room.end_round(p.slot, p.name + ' eliminated ' + target.name + '.')


def handle_reload(room, p, msg):
    w = msg.get('w')
    if _int(w, 0, 1) and not p.reload_until[w] and p.ammo[w] < WEAPONS[w]['mag']:
        p.reload_until[w] = _now() + WEAPONS[w]['reload']


def _reach_ok(p, piece):
    cx = piece['i'] * CELL + (2 if not (piece['k'] == 'w' and piece['o'] == 1) else 0)
    cz = piece['j'] * CELL + (2 if not (piece['k'] == 'w' and piece['o'] == 0) else 0)
    cy = piece['l'] * CELL + 2
    return math.dist((cx, cy, cz), (p.pos[0], p.pos[1] + 1, p.pos[2])) <= 11.0


def handle_build(room, p, msg):
    k = msg.get('k')
    i, l, j, o = msg.get('i'), msg.get('l'), msg.get('j'), msg.get('o', 0)
    ok = (room.phase in ('fight', 'over', 'count') and p.alive and k in BUILD_HP and _int(l, 0, MAX_LEVEL)
          and _int(i, -GRID, GRID) and _int(j, -GRID, GRID) and _int(o, 0, 3))
    if ok:
        if k == 'w':
            ok = o in (0, 1) and ((o == 0 and -GRID <= i < GRID) or (o == 1 and -GRID <= j < GRID))
        else:
            ok = -GRID <= i < GRID and -GRID <= j < GRID
        if k != 'r':
            o = o if k == 'w' else 0
    key = piece_key(k, i, l, j, o) if ok else None
    now = _now()
    p.build_tokens = min(20.0, p.build_tokens + (now - p.build_refill) * 14.0)
    p.build_refill = now
    piece = None
    if ok:
        piece = {'key': key, 'k': k, 'i': i, 'l': l, 'j': j, 'o': o, 'v': 0, 'hp': BUILD_HP[k], 'owner': p.slot,
                 'born': now, 'dmg': 0}
        ok = key not in room.builds and len(room.builds) < MAX_BUILDS and p.build_tokens >= 1 and _reach_ok(p, piece)
    if not ok:
        if key or isinstance(msg.get('key'), str):
            p.conn.emit({'t': 'bx', 'k': key or str(msg.get('key'))[:40]})
        return
    p.build_tokens -= 1
    room.builds[key] = piece
    room.broadcast({'t': 'b+', 'b': [_piece_out(piece)]})


def handle_edit(room, p, msg):
    key, v = msg.get('k'), msg.get('v')
    piece = room.builds.get(key) if isinstance(key, str) else None
    if piece is None:
        return
    if piece['owner'] != p.slot or not p.alive or not _reach_ok(p, piece) or not _int(v, 0, EDIT_MAX[piece['k']]):
        p.conn.emit({'t': 'be', 'k': key, 'v': piece['v'], 'o': piece['o']})   # undo the client's guess
        return
    if piece['k'] == 'r':
        piece['o'] = v
    else:
        piece['v'] = v
    room.broadcast({'t': 'be', 'k': key, 'v': piece['v'], 'o': piece['o']})


def handle_rematch(room, p, msg):
    if room.phase == 'over':
        p.rematch = True
        room.broadcast(room.phase_msg())


HANDLERS = {'i': handle_input, 'f': handle_fire, 'rl': handle_reload, 'b': handle_build,
            'e': handle_edit, 'rm': handle_rematch}


async def socket(scope, receive, send):
    """ASGI WebSocket endpoint: /buildfight/ws"""
    event = await receive()
    if event.get('type') != 'websocket.connect':
        return
    if not _origin_ok(scope):
        await send({'type': 'websocket.close', 'code': 1008})
        return
    await send({'type': 'websocket.accept'})
    conn = Conn(send)
    writer = asyncio.get_event_loop().create_task(conn.writer())
    try:
        while not conn.closing:
            event = await receive()
            if event['type'] == 'websocket.disconnect':
                break
            if event['type'] != 'websocket.receive':
                continue
            text = event.get('text')
            if not isinstance(text, str) or len(text) > 2048:
                conn.close(1009, 'Message too large.')
                break
            if not conn.allow():
                conn.close(1008, 'Too many messages.')
                break
            try:
                msg = json.loads(text)
                if not isinstance(msg, dict):
                    raise ValueError('Bad message.')
                t = msg.get('t')
                if t == 'hello':
                    handle_hello(conn, msg)
                elif t == 'p':
                    if _num(msg.get('c'), 0, 1e15):
                        conn.emit({'t': 'P', 'c': msg['c']})
                elif conn.room is not None and t in HANDLERS and conn.player.conn is conn:
                    HANDLERS[t](conn.room, conn.player, msg)
            except ValueError as e:
                conn.emit({'t': 'err', 'm': str(e)})
                if conn.room is None:
                    conn.close(1000, str(e))
    except Exception:
        import traceback
        traceback.print_exc()
        conn.close(1011, 'Server error.')
    finally:
        p = conn.player
        if p is not None and p.conn is conn:
            p.conn, p.left_at = None, _now()
            if conn.room is not None:
                conn.room.broadcast(conn.room.phase_msg())
        conn.close()
        try:
            await asyncio.wait_for(writer, 2)
        except Exception:
            writer.cancel()


def health():
    return {'ok': True, 'game': 'buildfight', 'version': VERSION, 'rooms': len(ROOMS), 'maxRooms': MAX_ROOMS}


STATIC_DIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'static')
STATIC_FILES = {'bf_game.js': 'application/javascript', 'bf_core.js': 'application/javascript',
                'bf_art.js': 'application/javascript', 'three.min.js': 'application/javascript'}


def register(app):
    """Adds the page, static files and health route to the Flask app."""
    from flask import redirect, send_from_directory, jsonify, abort

    @app.get('/buildfight')
    def buildfight_redirect():
        return redirect('/buildfight/', code=308)

    @app.get('/buildfight/')
    def buildfight_page():
        r = send_from_directory(STATIC_DIR, 'index.html', mimetype='text/html', max_age=0)
        r.headers['Cache-Control'] = 'no-cache'
        return r

    @app.get('/buildfight/health')
    def buildfight_health():
        return jsonify(health())

    @app.get('/buildfight/<name>')
    def buildfight_static(name):
        if name not in STATIC_FILES:
            abort(404)
        r = send_from_directory(STATIC_DIR, name, mimetype=STATIC_FILES[name], max_age=600)
        r.headers['Cache-Control'] = 'no-cache'
        return r
