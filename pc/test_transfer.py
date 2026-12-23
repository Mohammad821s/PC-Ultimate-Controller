"""Sends files the way the phone does, over a WebSocket and over WebRTC, into a temporary folder.
Checks names, resuming after a dropped connection, and that nothing can be written outside the folder."""
import faulthandler
import asyncio
import hashlib
import json
import os
import tempfile
import time

import websockets

import transfer

faulthandler.dump_traceback_later(90, exit=True)

TMP = tempfile.mkdtemp()
finished = []


async def finish(paths, paste):
    finished.append((paths, paste))
    return True, paste


def receiver(send):
    return transfer.Receiver(send, finish, print, TMP)


class Phone:
    """tx: async (str|bytes), rx: async () -> dict"""

    def __init__(self, tx, rx, chunk, window):
        self.tx, self.rx, self.chunk, self.window = tx, rx, chunk, window

    async def wait(self, t):
        while True:
            m = await asyncio.wait_for(self.rx(), 20)
            if m["t"] == t:
                return m
            assert m["t"] == "file_ack", m

    async def send(self, fid, name, data, stop_at=None):
        await self.tx(json.dumps({"t": "file_start", "id": fid, "name": name, "size": len(data)}))
        pos = acked = have = (await self.wait("file_ok"))["have"]
        while pos < len(data):
            if stop_at is not None and pos >= stop_at:
                return have
            while pos - acked >= self.window:
                acked = (await self.wait_ack())["got"]
            c = data[pos:pos + self.chunk]
            await self.tx(c)
            pos += len(c)
        await self.tx(json.dumps({"t": "file_end", "id": fid, "size": len(data)}))
        return have, (await self.wait("file_done"))["name"]

    async def wait_ack(self):
        m = await asyncio.wait_for(self.rx(), 20)
        assert m["t"] == "file_ack", m
        return m


def same(name, data):
    with open(os.path.join(TMP, name), "rb") as f:
        assert hashlib.sha256(f.read()).digest() == hashlib.sha256(data).digest(), name


async def home():
    async def serve(ws):
        r = receiver(lambda m: ws.send(json.dumps(m)))
        await ws.send(json.dumps({"t": "files_ready"}))
        try:
            async for raw in ws:
                await (r.data(raw) if isinstance(raw, bytes) else r.text(json.loads(raw)))
        except websockets.ConnectionClosed:
            pass
        finally:
            await r.close()

    async with websockets.serve(serve, "127.0.0.1", 18765, compression=None, max_size=2 ** 22):
        def phone(ws):
            async def rx():
                return json.loads(await ws.recv())
            return Phone(ws.send, rx, 256 * 1024, 8 * 2 ** 20)

        big = os.urandom(60_000_000)
        async with websockets.connect("ws://127.0.0.1:18765", compression=None) as ws:
            p = phone(ws)
            await p.wait("files_ready")
            await p.send("a" * 32, "فيديو.mp4", big, stop_at=30_000_000)
            ws.transport.abort()  # the Wi-Fi drops
        await asyncio.sleep(0.5)
        async with websockets.connect("ws://127.0.0.1:18765", compression=None) as ws:
            p = phone(ws)
            await p.wait("files_ready")
            t = time.time()
            have, name = await p.send("a" * 32, "فيديو.mp4", big)
            assert have > 20_000_000 and name == "فيديو.mp4", (have, name)
            print(f"home: resumed from {have}, rest at {(len(big) - have) / (time.time() - t) / 1e6:.0f} MB/s")
            same(name, big)
            _, name = await p.send("b" * 32, "..\\..\\evil/../a.txt", b"one")
            assert name == "a.txt"
            _, name = await p.send("c" * 32, "a.txt", b"")
            assert name == "a (1).txt"
            same(name, b"")
            await p.tx(json.dumps({"t": "batch_end", "ids": ["b" * 32, "c" * 32], "paste": True}))
            m = await p.wait("batch_done")
            assert m["names"] == ["a.txt", "a (1).txt"] and m["clipboard"] and m["pasted"], m
            await p.tx(json.dumps({"t": "file_start", "id": "../../x", "name": "x", "size": 1}))
            assert (await p.wait("file_error"))["reason"] == "bad_request"
            await p.tx(json.dumps({"t": "file_start", "id": "d" * 32, "name": "x", "size": 10 ** 16}))
            assert (await p.wait("file_error"))["reason"] == "disk_full"
            # cancelled half way: nothing is left behind
            await p.send("e" * 32, "half.bin", big, stop_at=3_000_000)
            await p.tx(json.dumps({"t": "file_cancel"}))
            await asyncio.sleep(0.5)


async def outside():
    from aiortc import RTCPeerConnection, RTCSessionDescription
    import remote
    agent = remote.RemoteAgent("ws://x", "r", "k", is_paired=lambda t: True, handle=None, fast=None,
                               hello_messages=lambda: [], add_client=None, remove_client=lambda c: None, log=print)
    agent.file_receiver = receiver
    agent.ice, agent.ice_at = [], time.time()

    async def no_servers():
        return []
    agent._ice_servers = no_servers
    answers = asyncio.Queue()
    agent._send_relay = answers.put
    pc = RTCPeerConnection()
    ch = pc.createDataChannel("ctl")
    inbox = asyncio.Queue()
    ch.on("message", lambda m: inbox.put_nowait(json.loads(m)))
    await pc.setLocalDescription(await pc.createOffer())
    task = asyncio.create_task(agent._answer({"from": "s", "token": "t", "mode": "files", "sdp": pc.localDescription.sdp}))
    m = await answers.get()
    await pc.setRemoteDescription(RTCSessionDescription(sdp=m["sdp"], type="answer"))

    async def tx(x):
        ch.send(x)
        await asyncio.sleep(0)
    p = Phone(tx, inbox.get, 16 * 1024, 2 * 2 ** 20)
    await p.wait("files_ready")
    data = os.urandom(12_000_000)
    t = time.time()
    _, name = await p.send("f" * 32, "photo.jpg", data)
    print(f"outside: {len(data) / (time.time() - t) / 1e6:.1f} MB/s (both ends on this computer)")
    same(name, data)
    task.cancel()


assert transfer.safe_name("CON.txt") == "_CON.txt"
assert transfer.safe_name("a\u202egpj.exe") == "a_gpj.exe"
assert transfer.safe_name("...") == "File" and transfer.safe_name(None) == "File"
assert transfer.safe_name("x" * 400 + ".jpeg").endswith("x.jpeg")
asyncio.run(home())
asyncio.run(outside())
left = [f for f in os.listdir(TMP) if f.endswith(transfer.PART)]
assert not left, left
print("transfer: ok", flush=True)
os._exit(0)  # on Windows, closing both ends of a WebRTC connection in one program can wait forever
