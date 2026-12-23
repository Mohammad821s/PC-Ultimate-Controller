"""The phone's camera: pictures sent like the phone does, over a WebSocket and over WebRTC, and what the PC
would show. On Windows also the real camera: installed, then opened by an ordinary (not administrator) program."""
import asyncio
import ctypes
import faulthandler
import json
import os
import subprocess
import sys
import time
from fractions import Fraction

import av
import numpy as np

import cam

faulthandler.dump_traceback_later(150, exit=True)
RED, GREEN, BLUE, WHITE = (220, 30, 30), (30, 200, 30), (30, 30, 220), (235, 235, 235)


def card(w=1280, h=720):
    """Corners: red top left, green top right, blue bottom left, white bottom right."""
    p = np.zeros((h, w, 3), np.uint8)
    p[:h // 2, :w // 2], p[:h // 2, w // 2:], p[h // 2:, :w // 2], p[h // 2:, w // 2:] = RED, GREEN, BLUE, WHITE
    return p


def encode(pic, n):
    """[(is_key, bytes)] of n frames"""
    c = av.CodecContext.create("libx264", "w")
    c.width, c.height, c.pix_fmt = pic.shape[1], pic.shape[0], "yuv420p"
    c.framerate, c.time_base, c.bit_rate, c.gop_size, c.max_b_frames = 30, Fraction(1, 30), 4_000_000, 60, 0
    c.color_primaries = c.color_trc = c.colorspace = 1
    c.color_range = 1
    c.options = {"tune": "zerolatency", "preset": "ultrafast"}
    out = []
    for i in range(n):
        f = av.VideoFrame.from_ndarray(pic, "rgb24").reformat(format="yuv420p", dst_colorspace=1)
        f.pts = i
        out += [(p.is_keyframe, bytes(p)) for p in c.encode(f)]
    return out + [(p.is_keyframe, bytes(p)) for p in c.encode(None)]


def pieces(key, data, size):
    for i in range(0, len(data), size):
        yield bytes([(cam.KEY if key else 0) | (cam.MORE if i + size < len(data) else 0)]) + data[i:i + size]


def near(pixel, color):
    return all(abs(int(a) - b) < 25 for a, b in zip(pixel, color))


def corners(p, tl, tr, bl, br, inset=0.1, side=0.0):
    h, w = p.shape[:2]
    x0, x1 = int(w * (side + inset)), int(w * (1 - side - inset))
    y0, y1 = int(h * inset), int(h * (1 - inset))
    got = [tuple(int(v) for v in p[y, x][:3]) for y, x in ((y0, x0), (y0, x1), (y1, x0), (y1, x1))]
    assert all(near(g, c) for g, c in zip(got, (tl, tr, bl, br))), (got, (tl, tr, bl, br))


class Fake:
    def __init__(self):
        self.pics = []

    def used(self):
        return True

    def show(self, p):
        self.pics.append(p.copy())

    def close(self):
        pass


def pictures():
    f = av.VideoFrame.from_ndarray(card(), "rgb24").reformat(format="yuv420p", dst_colorspace=1)
    p = cam.compose(f)
    assert p.shape == (720, 1280, 4)
    corners(p, RED, GREEN, BLUE, WHITE)
    corners(cam.compose(f, mirror=True), GREEN, RED, WHITE, BLUE)
    corners(cam.compose(f, rot=180), WHITE, BLUE, GREEN, RED)
    up = cam.compose(f, rot=90)  # turned clockwise: the bottom left corner comes to the top left
    assert up.shape == (720, 1280, 4) and tuple(up[360, 20]) == (0, 0, 0, 255)
    corners(up, BLUE, RED, WHITE, GREEN, side=0.342)
    full = cam.compose(f, rot=270, fill=True)
    assert full.shape == (720, 1280, 4)
    corners(full, GREEN, WHITE, RED, BLUE)
    big = av.VideoFrame.from_ndarray(card(1920, 1080), "rgb24").reformat(format="yuv420p", dst_colorspace=1)
    assert cam.compose(big).shape == (1080, 1920, 4)
    assert cam.compose(av.VideoFrame.from_ndarray(card(640, 480), "rgb24")).shape == (720, 1280, 4)
    # only a part: the corners of the card seen from its middle, however the picture is turned
    for f2, size in ((f, (720, 1280, 4)), (big, (1080, 1920, 4))):
        corners(cam.compose(f2, view=(0.5, 0.5, 0.5)), RED, GREEN, BLUE, WHITE)
        corners(cam.compose(f2, rot=180, view=(0.5, 0.5, 0.5)), WHITE, BLUE, GREEN, RED)
        corners(cam.compose(f2, rot=90, view=(0.5, 0.5, 1)), BLUE, RED, WHITE, GREEN)
        corners(cam.compose(f2, rot=270, view=(0.5, 0.5, 0.8)), GREEN, WHITE, RED, BLUE)
        assert cam.compose(f2, rot=90, view=(0.3, 0.2, 0.7)).shape == size
    for rot, view, c in ((0, (0.2, 0.2, 0.3), RED), (0, (0.8, 0.8, 0.3), WHITE), (90, (0.25, 0.1, 0.4), BLUE), (90, (0.8, 0.9, 0.4), GREEN),
                         (180, (0.2, 0.9, 0.3), GREEN), (270, (0.2, 0.1, 0.4), GREEN), (270, (0.8, 0.9, 0.4), BLUE), (0, (0, 0, 0.3), RED)):
        corners(cam.compose(f, rot=rot, view=view), c, c, c, c)
    corners(cam.compose(f, mirror=True, view=(0.5, 0.5, 0.5)), GREEN, RED, WHITE, BLUE)
    assert cam._view([0.5, 0.5, 0.4]) == (0.5, 0.5, 0.4) and cam._view(None) is None and cam._view([1, 2]) is None and cam._view([0.5, 0.5, 9]) is None
    t = time.time()
    for _ in range(20):
        cam.compose(big, view=(0.4, 0.4, 0.5))
    print(f"following a face: ok, 1080p takes {(time.time() - t) * 50:.1f} ms each")
    t = time.time()
    for _ in range(20):
        cam.compose(big)
    print(f"pictures: ok, 1080p takes {(time.time() - t) * 50:.1f} ms each")


async def play(tx, rx, cameras, size):
    """The phone's side. tx: async(str|bytes), rx: async() -> dict"""
    async def wait(t):
        while True:
            m = await asyncio.wait_for(rx(), 15)
            if m["t"] == t:
                return m
            assert m["t"] in ("cam_stat", "cam_key"), m
    await wait("cam_ready")
    video = encode(card(), 60)
    await tx(json.dumps({"t": "cam", "rot": 0, "mirror": True, "fill": False}))
    for key, data in video[5:8]:  # starting in the middle: the PC must ask for a full picture
        for p in pieces(key, data, size):
            await tx(p)
    await wait("cam_key")
    for key, data in video:
        for p in pieces(key, data, size):
            await tx(p)
        await asyncio.sleep(1 / 60)
    m = await wait("cam_stat")
    while not m["fps"]:
        m = await wait("cam_stat")
    assert m["used"], m
    pics = cameras[-1].pics
    assert len(pics) > 40, len(pics)
    corners(pics[-1], GREEN, RED, WHITE, BLUE)
    await tx(bytes([cam.KEY]) + b"\x00\x00\x00\x01\x65garbage")
    await tx(bytes([0]) + os.urandom(3000))
    return m, len(pics)


async def connections():
    import websockets
    import server
    from aiortc import RTCPeerConnection, RTCSessionDescription
    server.log = print
    cameras = []

    def camera():
        cameras.append(Fake())
        return cameras[-1]
    real, cam.VirtualCamera, cam.install = (cam.VirtualCamera, cam.install), camera, lambda log=None: True
    server.IS_MAC = False

    async def allow(*a):
        return True, ""
    server.authorize = allow
    async with websockets.serve(server.client_handler, "127.0.0.1", 18767, compression=None, max_size=2 ** 22):
        async with websockets.connect("ws://127.0.0.1:18767", max_size=2 ** 22) as ws:
            await ws.send(json.dumps({"t": "auth", "mode": "cam"}))

            async def rx():
                return json.loads(await ws.recv())
            print("home: ok", await play(ws.send, rx, cameras, 2 ** 20))
            # a second phone takes over: the first is told
            async with websockets.connect("ws://127.0.0.1:18767") as other:
                await other.send(json.dumps({"t": "auth", "mode": "cam"}))
                while json.loads(await asyncio.wait_for(ws.recv(), 5))["t"] != "cam_off":
                    pass
                assert json.loads(await other.recv())["t"] == "cam_ready"
        await asyncio.sleep(1.5)
        assert server._cam["session"] is None

    import remote
    agent = remote.RemoteAgent("ws://x", "r", "k", is_paired=lambda t: True, handle=None, fast=None,
                               hello_messages=lambda: [], add_client=None, remove_client=lambda c: None, log=print)
    agent.cam_factory = server.open_cam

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
    task = asyncio.create_task(agent._answer({"from": "s", "token": "t", "mode": "cam", "device": "Phone", "sdp": pc.localDescription.sdp}))
    await pc.setRemoteDescription(RTCSessionDescription(sdp=(await answers.get())["sdp"], type="answer"))

    async def tx(x):
        ch.send(x)
        await asyncio.sleep(0)
    m, n = await play(tx, inbox.get, cameras, 16 * 1024)
    assert m["route"] == "direct"
    print("outside: ok", m, n)
    ch.close()
    await asyncio.sleep(1.5)
    assert server._cam["session"] is None
    task.cancel()
    cam.VirtualCamera, cam.install = real


def receiver(out):
    """An ordinary program with the camera open, like a browser."""
    said = []
    try:
        av.logging.set_level(av.logging.VERBOSE)
        with av.logging.Capture(local=False) as logs:
            try:
                c = av.open(f"video={cam.NAME}", format="dshow", options={"rtbufsize": "200M"})
            finally:
                said = [x[2].strip() for x in logs]
        last, n, end = None, 0, time.time() + 12
        for f in c.decode(video=0):
            last, n = f.to_ndarray(format="rgb24"), n + 1
            if time.time() > end:
                break
        np.save(out, last)
        text = f"{n} frames, administrator: {ctypes.windll.shell32.IsUserAnAdmin()}"
    except BaseException as e:
        text = repr(e)
    with open(out + ".txt", "w") as t:
        t.write(text + " " + " | ".join(said)[:3000])


def windows():
    import threading
    assert cam.install(), "not installed"
    assert cam._registered(32), "32 bit"
    out = os.path.join(os.environ["PUBLIC"], "cam_check")
    cmd = f'"{sys.executable}" "{os.path.abspath(__file__)}" receive "{out}"'
    subprocess.run(["runas", "/trustlevel:0x20000", cmd], check=True)  # without administrator rights
    busy = [False]
    threading.Thread(target=cam.idle, args=(lambda: busy[0],), daemon=True).start()
    time.sleep(5)
    busy[0] = True
    seen = []
    session = cam.CamSession("test", lambda m: seen.append(m))
    end = time.time() + 14
    session.feed(json.dumps({"t": "cam", "rot": 0}))
    while time.time() < end:
        for key, data in encode(card(), 30):
            for p in pieces(key, data, 2 ** 20):
                session.feed(p)
            time.sleep(1 / 32)
        if os.path.exists(out + ".txt"):
            break
    time.sleep(1)
    session.close()
    print("receiver:", open(out + ".txt").read(), "| server:", [m for m in seen if m["t"] == "cam_stat"][-3:], session.shown)
    corners(np.load(out + ".npy"), RED, GREEN, BLUE, WHITE)
    print("windows camera: ok", flush=True)


if sys.argv[1:2] == ["receive"]:
    receiver(sys.argv[2])
    os._exit(0)
pictures()
asyncio.run(connections())
if cam.IS_WIN:
    windows()
print("camera: ok", flush=True)
os._exit(0)
