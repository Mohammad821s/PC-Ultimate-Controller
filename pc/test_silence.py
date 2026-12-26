"""A relay line that dies without closing (no pongs) is dropped and opened again."""
import asyncio, os

import websockets

import remote


async def main():
    assert remote.AVAILABLE
    opened = []

    async def relay(ws, *_):
        opened.append(ws)
        try:
            async for _ in ws:  # reads the pings, never answers
                pass
        except websockets.ConnectionClosed:
            pass

    async with websockets.serve(relay, "127.0.0.1", 0) as srv:
        port = srv.sockets[0].getsockname()[1]
        said = []
        a = remote.RemoteAgent(f"ws://127.0.0.1:{port}", "room1", "k", is_paired=lambda t: False, handle=None, fast=None,
                               hello_messages=lambda: [], add_client=None, remove_client=None, log=said.append)
        a.silence = 1
        t = asyncio.ensure_future(a.run())
        while len(opened) < 2:
            await asyncio.sleep(0.1)
        t.cancel()
    assert any("offline" in m for m in said), said
    print("ok")

asyncio.run(asyncio.wait_for(main(), 30))
os._exit(0)
