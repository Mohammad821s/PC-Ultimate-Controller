"""Stands in for the PC app in the streaming test: the same messages, and the real pairing code against a real Sunshine."""
import asyncio, hashlib, json, sys, tempfile
sys.path.insert(0, "pc")
import websockets, secure, stream

LOGIN = ("tester", "testing-only")

PHONE = {"token": hashlib.sha256(b"0123456789abcdef0123456789abcdef").hexdigest()}   # paired before, see run.sh
CTX, FINGERPRINT = secure.identity(tempfile.mkdtemp())

async def serve(ws):
    first = json.loads(await ws.recv())
    why = await secure.greet(ws, first, FINGERPRINT, lambda kid: PHONE if kid == secure.key_id(PHONE["token"]) else None, None, None, lambda p, k: p.update(lan=k))
    print("signed in" if not why else f"refused: {why}", flush=True)
    if why:
        return
    await ws.send(json.dumps({"t": "hello", "name": "TEST-PC", "version": "0", "os": "windows", "play": True, "monitor": True, "power": True}))
    async for raw in ws:
        m = json.loads(raw); t = m.get("t"); print("<", t, flush=True)
        if t == "stream_info":
            await ws.send(json.dumps({"t": "stream_info", "on": True, "port": 47989, "hosts": ["10.0.2.2"]}))
        elif t == "stream_pair":
            why = await asyncio.get_running_loop().run_in_executor(None, lambda: stream.approve(LOGIN, m["name"], m["device"], m["pin"]))
            print("pairing:", why or "ok", flush=True)
            await ws.send(json.dumps({"t": "stream_pair", "name": m["name"], "ok": not why, "error": why}))
        elif t == "power":
            print("power", m.get("a"), flush=True)
            await ws.send(json.dumps({"t": "power", "a": m.get("a"), "ok": True, "in": 0}))

async def main():
    async with websockets.serve(serve, "0.0.0.0", 8768, ssl=CTX):
        await asyncio.Future()
asyncio.run(main())
