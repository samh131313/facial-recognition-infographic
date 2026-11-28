"""Run Build Fight on its own for development (no Liquidity site needed).

    pip install flask uvicorn asgiref websockets
    python buildfight/dev_server.py            # http://127.0.0.1:8000/buildfight/

The real site puts a password gate in front of every page and WebSocket. This dev server imitates
that gate with a fixed cookie, `liq_site_access=dev`, so the tests exercise the same path:
- the page is open without it (handy in a browser);
- the WebSocket is refused without it.
In a browser, set the cookie once from the console before you click Create/Join:
    document.cookie = 'liq_site_access=dev; path=/'
Practice mode works without the cookie.
"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from asgiref.wsgi import WsgiToAsgi  # noqa: E402
from flask import Flask, redirect  # noqa: E402

import bf_server  # noqa: E402

DEV_COOKIE = 'dev'
app = Flask(__name__)
bf_server.register(app)


@app.get('/')
def index():
    return redirect('/buildfight/')


_http = WsgiToAsgi(app)


def _cookie_ok(scope):
    for k, v in scope.get('headers', []):
        if k.lower() == b'cookie':
            for part in v.decode('latin1').split(';'):
                name, _, value = part.strip().partition('=')
                if name == 'liq_site_access' and value == DEV_COOKIE:
                    return True
    return False


async def asgi(scope, receive, send):
    if scope['type'] == 'websocket':
        if scope.get('path') == '/buildfight/ws' and _cookie_ok(scope):
            await bf_server.socket(scope, receive, send)
        else:
            await receive()
            await send({'type': 'websocket.close', 'code': 1008})
        return
    if scope['type'] == 'http':
        await _http(scope, receive, send)


if __name__ == '__main__':
    import uvicorn
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8000
    # same incoming-message limit as the live site (uvicorn --ws-max-size 4096)
    uvicorn.run(asgi, host='127.0.0.1', port=port, ws_max_size=4096, lifespan='off')
