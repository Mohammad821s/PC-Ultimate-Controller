"""The real server's file session for the phone app's own test (SendTest.kt), with the connection cut once
half way. Run it, then: SEND_E2E=127.0.0.1:18766 gradle :app:testDebugUnitTest --tests '*SendTest*'"""
import asyncio
import os
import tempfile

import server
import transfer
import websockets

TMP = tempfile.mkdtemp()
transfer.downloads = lambda: TMP
server.clip.set_files = lambda files: print("clipboard", [os.path.basename(f) for f in files], flush=True)
server.press_paste = lambda: print("ctrl+v", flush=True)
server.log = lambda m: print(m, flush=True)
cut = {"done": False}
data = transfer.Receiver.data


async def allow(*a):
    return True, ""


async def cutting(self, chunk):
    await data(self, chunk)
    if self.got > 15_000_000 and not cut["done"]:
        cut["done"] = True
        print("cutting the connection at", self.got, flush=True)
        cut["ws"].transport.abort()


async def handler(ws):
    cut["ws"] = ws
    await server.client_handler(ws)

server.authorize = allow
transfer.Receiver.data = cutting


async def main():
    async with websockets.serve(handler, "127.0.0.1", 18766, compression=None, max_size=2 ** 22):
        await asyncio.sleep(400)

asyncio.run(main())
