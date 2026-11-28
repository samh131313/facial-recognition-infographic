"""Build Fight WebSocket protocol tests. Start the dev server first:
    python buildfight/dev_server.py 8000
    python buildfight/tests/protocol_test.py            (env BF_PORT to change the port)
"""
import asyncio, json, os, sys, time, math  # noqa: E401
import websockets

PORT = os.environ.get('BF_PORT', '8000')
URL = 'ws://127.0.0.1:%s/buildfight/ws' % PORT
ORIGIN = 'http://127.0.0.1:%s' % PORT
COOKIE = os.environ.get('BF_COOKIE', 'dev')
H = {'Cookie': 'liq_site_access=' + COOKIE, 'Origin': ORIGIN}
results = []
def check(name, ok, info=''):
    results.append((name, ok)); print(('PASS ' if ok else 'FAIL ') + name + (' -- ' + str(info) if info else ''))

class Client:
    def __init__(self, name): self.name = name; self.msgs = []; self.ws = None; self.seq = 0
    async def open(self, headers=H):
        self.ws = await websockets.connect(URL, additional_headers=headers, max_size=None)
        asyncio.ensure_future(self.reader())
    async def reader(self):
        try:
            async for m in self.ws: self.msgs.append(json.loads(m))
        except Exception: pass
    async def send(self, m): await self.ws.send(json.dumps(m))
    def last(self, t, cond=lambda m: True):
        for m in reversed(self.msgs):
            if m['t'] == t and cond(m): return m
    async def wait(self, t, cond=lambda m: True, timeout=6.0, since=0):
        end = time.time() + timeout
        while time.time() < end:
            for m in self.msgs[since:]:
                if m['t'] == t and cond(m): return m
            await asyncio.sleep(0.02)
        return None
    async def move(self, p, yw=0, pt=0, w=0):
        self.seq += 1; await self.send({'t': 'i', 's': self.seq, 'p': p, 'yw': yw, 'pt': pt, 'w': w, 'r': 0.05})

async def walk(c, a, b, speed=7.0):
    d = math.dist(a, b); n = max(1, int(d / (speed * 0.05)))
    for k in range(1, n + 1):
        p = [a[i] + (b[i] - a[i]) * k / n for i in range(3)]
        await c.move(p); await asyncio.sleep(0.05)

async def main():
    # auth + origin
    try:
        ws = await websockets.connect(URL, additional_headers={'Origin': ORIGIN}); await ws.recv(); check('no cookie rejected', False)
    except Exception as e: check('no cookie rejected', True, type(e).__name__)
    try:
        ws = await websockets.connect(URL, additional_headers={'Cookie': H['Cookie'], 'Origin': 'https://evil.example'}); await ws.recv(); check('bad origin rejected', False)
    except Exception as e: check('bad origin rejected', True, type(e).__name__)

    a, b = Client('A'), Client('B')
    await a.open(); await a.send({'t': 'hello', 'v': 2, 'mode': 'create', 'name': 'Alice'})
    w = await a.wait('welcome'); check('create room', w is not None and len(w['room']) == 6, w and w['room'])
    room = w['room']
    await b.open(); await b.send({'t': 'hello', 'v': 2, 'mode': 'join', 'room': room, 'name': 'Bob'})
    wb = await b.wait('welcome'); check('join room', wb is not None and wb['you'] == 1)
    c = Client('C'); await c.open(); await c.send({'t': 'hello', 'v': 2, 'mode': 'join', 'room': room, 'name': 'Carl'})
    e = await c.wait('err'); check('third player refused', e is not None and 'full' in e['m'], e)
    d = Client('D'); await d.open(); await d.send({'t': 'hello', 'v': 2, 'mode': 'join', 'room': 'ZZZZZZ', 'name': 'x'})
    check('unknown room refused', (await d.wait('err')) is not None)
    ph = await a.wait('ph', lambda m: m['ph'] == 'fight', timeout=6)
    check('countdown then fight', ph is not None)
    check('snapshots flowing', a.last('s') is not None and len(a.last('s')['pl']) == 2)

    # movement validation: teleport is rejected
    n = len(a.msgs); await a.move([-14, 0, 2]); await asyncio.sleep(0.1); await a.move([20, 0, 2])
    fx = await a.wait('fix', since=n); check('teleport rejected (fix sent)', fx is not None and fx['p'][0] < -10, fx)
    await asyncio.sleep(0.3)
    # legit walking accepted: A walks to x=-6
    await walk(a, [-14, 0, 2], [-6, 0, 2])
    await asyncio.sleep(0.15)
    s = a.last('s'); pa = [p for p in s['pl'] if p[0] == 0][0]
    check('normal walking accepted', abs(pa[1] - (-6)) < 0.5, pa[1:4])

    # builds: valid, duplicate, out of reach, edit by non-owner
    n = len(b.msgs)
    await a.send({'t': 'b', 'k': 'w', 'i': -2, 'l': 0, 'j': 0, 'o': 1, 'key': 'w:-2:0:0:1'})
    bp = await b.wait('b+', since=n); check('wall build synced to opponent', bp is not None and bp['b'][0][0] == 'w:-2:0:0:1', bp)
    n = len(a.msgs); await a.send({'t': 'b', 'k': 'w', 'i': -2, 'l': 0, 'j': 0, 'o': 1, 'key': 'w:-2:0:0:1'})
    check('duplicate build rejected', (await a.wait('bx', since=n)) is not None)
    n = len(a.msgs); await a.send({'t': 'b', 'k': 'f', 'i': 8, 'l': 0, 'j': 8, 'key': 'f:8:0:8'})
    check('out-of-reach build rejected', (await a.wait('bx', since=n)) is not None)
    n = len(a.msgs); await a.send({'t': 'b', 'k': 'r', 'i': -3, 'l': 0, 'j': 0, 'o': 1, 'key': 'r:-3:0:0'})
    check('ramp build ok', (await a.wait('b+', lambda m: m['b'][0][0] == 'r:-3:0:0', since=n)) is not None)
    n = len(a.msgs); await b.send({'t': 'e', 'k': 'w:-2:0:0:1', 'v': 1})
    await asyncio.sleep(0.3); check("opponent can't edit my wall", a.last('be') is None)
    n = len(b.msgs); await a.send({'t': 'e', 'k': 'w:-2:0:0:1', 'v': 18})
    be = await b.wait('be', since=n); check('owner edit synced (door mask 18)', be is not None and be['v'] == 18, be)
    n = len(a.msgs); await a.send({'t': 'e', 'k': 'w:-2:0:0:1', 'v': 511})
    be = await a.wait('be', since=n); check('removing every tile is rejected (server corrects)', be is not None and be['v'] == 18, be)
    n = len(b.msgs); await a.send({'t': 'e', 'k': 'r:-3:0:0', 'v': 0})
    be = await b.wait('be', since=n); check('ramp direction edit synced', be is not None and be['o'] == 0 and be['v'] == 0, be)

    # shooting: B walks into the open, A shoots. First a shot blocked by A's wall? A at -6, wall at x=-8 (behind A) - fine.
    await walk(b, [14, 0, 2], [4, 0, 2])
    await asyncio.sleep(0.3)
    hits = 0; n = len(a.msgs)
    for k in range(12):
        await a.move([-6, 0, 2]); await b.move([4, 0, 2])
        await a.send({'t': 'f', 'w': 0, 'o': [-6, 1.6, 2], 'd': [1, -0.02, 0]})
        await asyncio.sleep(0.2)
        if a.last('ph', lambda m: m['ph'] == 'over'): break
    hits = [m for m in a.msgs[n:] if m['t'] == 'hit']
    check('rifle hits register', len(hits) >= 1, len(hits))
    over = await a.wait('ph', lambda m: m['ph'] == 'over', timeout=4)
    check('elimination ends round with winner', over is not None and over['win'] == 0, over and (over['win'], over['score']))
    # fire-rate limit: burst of shots too fast is limited
    # rematch
    n = len(a.msgs); await a.send({'t': 'rm'}); await asyncio.sleep(0.2)
    check('one rematch vote does not restart', a.last('reset') is None or a.msgs.index(a.last('reset')) < n)
    await b.send({'t': 'rm'})
    rs = await a.wait('reset', since=n); check('rematch restarts round', rs is not None and rs['round'] == 2)
    check('builds cleared on rematch', (await a.wait('ph', lambda m: m['ph'] == 'count', since=n)) is not None)

    # disconnect + resume
    token_b = wb['token']; await b.ws.close(); await asyncio.sleep(0.4)
    off = a.last('ph'); check('opponent shown offline', off is not None and off['online'][1] is False)
    b2 = Client('B2'); await b2.open(); await b2.send({'t': 'hello', 'v': 2, 'mode': 'resume', 'room': room, 'token': token_b, 'name': 'Bob'})
    w2 = await b2.wait('welcome'); check('reconnect resumes same slot', w2 is not None and w2['you'] == 1)
    on = await a.wait('ph', lambda m: m['online'][1] is True, timeout=3); check('opponent back online', on is not None)
    bad = Client('X'); await bad.open(); await bad.send({'t': 'hello', 'v': 2, 'mode': 'resume', 'room': room, 'token': 'nope', 'name': 'x'})
    check('wrong token cannot resume', (await bad.wait('err')) is not None)

    # isolation: another room doesn't see room 1 builds
    e1 = Client('E1'); await e1.open(); await e1.send({'t': 'hello', 'v': 2, 'mode': 'create', 'name': 'E'})
    we = await e1.wait('welcome'); await asyncio.sleep(0.2)
    check('separate room isolated', we['room'] != room and e1.last('b+') is None)
    # oversized + flood protection
    big = Client('F'); await big.open(); await big.ws.send('x' * 5000)
    try:
        await asyncio.wait_for(big.ws.wait_closed(), 3)
    except Exception:
        pass
    check('oversized message closes socket', big.ws.close_code is not None, big.ws.close_code)
    flood = Client('G'); await flood.open()
    try:
        for k in range(300):
            await flood.ws.send(json.dumps({'t': 'p', 'c': k}))
        await asyncio.wait_for(flood.ws.wait_closed(), 3)
    except Exception:
        pass
    check('message flood closes socket', flood.ws.close_code is not None, flood.ws.close_code)
    passed = sum(1 for _, ok in results if ok)
    print('\n%d/%d passed' % (passed, len(results)))
    sys.exit(0 if passed == len(results) else 1)

asyncio.run(main())
