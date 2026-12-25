"""Stands in for the PC app in the streaming test: the same messages, and the real pairing code against a real Sunshine."""
import asyncio, json, sys
sys.path.insert(0, "pc")
import websockets, stream

LOGIN = ("tester", "testing-only")

async def serve(ws):
    async for raw in ws:
        m = json.loads(raw); t = m.get("t"); print("<", t, flush=True)
        if t == "auth":
            await ws.send(json.dumps({"t": "hello", "name": "TEST-PC", "version": "0", "os": "windows", "play": True, "monitor": True, "power": True}))
        elif t == "stream_info":
            await ws.send(json.dumps({"t": "stream_info", "on": True, "port": 47989, "hosts": ["10.0.2.2"]}))
        elif t == "stream_pair":
            why = await asyncio.get_running_loop().run_in_executor(None, lambda: stream.approve(LOGIN, m["name"], m["device"], m["pin"]))
            print("pairing:", why or "ok", flush=True)
            await ws.send(json.dumps({"t": "stream_pair", "name": m["name"], "ok": not why, "error": why}))
        elif t == "power":
            print("power", m.get("a"), flush=True)
            await ws.send(json.dumps({"t": "power", "a": m.get("a"), "ok": True, "in": 0}))

async def main():
    async with websockets.serve(serve, "0.0.0.0", 8765):
        await asyncio.Future()
asyncio.run(main())
