"""The encrypted home connection, with a real TLS server on this machine and a phone written here:
a phone paired before, a new one, somebody in the middle, every kind of connection, the pointer's packets, the old port."""
import asyncio, hashlib, json, os, secrets, socket, ssl, tempfile

import paths
paths.DATA = tempfile.mkdtemp()
import websockets
import secure
import server

server.PORT, server.SECURE_PORT, server.INPUT_PORT = 18765, 18768, 18767
moved, said = [], []


class Refused(Exception):
    pass


def open_tls():
    c = ssl.create_default_context()
    c.check_hostname, c.verify_mode = False, ssl.CERT_NONE
    return c


class Phone:
    """What the app does. [pin]: the fingerprint it remembers."""

    def __init__(self, token=None, pin=""):
        self.token = token or secrets.token_hex(16)
        self.th = hashlib.sha256(self.token.encode()).hexdigest()
        self.lan = secure.lan_key(self.token)
        self.pin, self.sent, self.code = pin, [], ""

    async def connect(self, port=None, mode="", yes=True, **more):
        ws = await websockets.connect(f"wss://127.0.0.1:{port or server.SECURE_PORT}", ssl=open_tls(), max_size=2 ** 23)
        try:
            fp = hashlib.sha256(ws.transport.get_extra_info("ssl_object").getpeercert(True)).hexdigest()
            if self.pin and fp != self.pin:
                raise Refused("another certificate")

            async def say(m):
                self.sent.append(json.dumps(m))
                await ws.send(self.sent[-1])

            async def hear(kind):
                m = json.loads(await asyncio.wait_for(ws.recv(), 5))
                if m["t"] == "auth_fail":
                    raise Refused(m["reason"])
                assert m["t"] == kind, m
                return m
            mine = secrets.token_hex(32)
            await say({"t": "auth", "v": 2, "kid": secure.key_id(self.th), "commit": hashlib.sha256(bytes.fromhex(mine)).hexdigest(),
                       "device": "Test phone", **({"mode": mode} if mode else {}), **more})
            n = await hear("nonce")
            await say({"t": "reveal", "n": mine})
            if n["known"]:
                key = self.lan if n["key"] == "lan" else self.th
                if (await hear("prove"))["p"] != secure.proof("pc", key, fp, mine, n["n"]):
                    raise Refused("not my PC")
                await say({"t": "prove", "p": secure.proof("phone", key, fp, mine, n["n"]), "lan": self.lan})
            else:
                await hear("pair_code")
                self.code = secure.code(fp, mine, n["n"])
                await hear("pair_yes")
                if not yes:
                    raise Refused("the person said no on the phone")
                await say({"t": "pair", "token": self.th, "lan": self.lan})
            self.pin = fp
            return ws
        except BaseException:
            await ws.close()
            raise


async def refused(what, why=""):
    try:
        ws = await what
    except Refused as e:
        assert not why or str(e) == why, e
        return
    # the PC may only notice at the end
    m = json.loads(await asyncio.wait_for(ws.recv(), 5))
    assert m["t"] == "auth_fail", m


async def until(ws, kind):
    while True:
        m = json.loads(await asyncio.wait_for(ws.recv(), 5))
        if m["t"] == kind:
            return m


async def main():
    server.ask_approval = lambda name, ip, code="": said.append(code) or answer[0]
    server.mouse_move = lambda x, y: moved.append((x, y))
    server.mouse_scroll = lambda n, h=False: moved.append(n)
    server.type_text = lambda s: moved.append(s)
    answer = [True]
    loop = asyncio.get_running_loop()
    await loop.create_datagram_endpoint(server.FastInput, local_addr=("127.0.0.1", server.INPUT_PORT))

    async with server.home_connections():
        first = server.fingerprint
        assert len(first) == 64
        # nothing about the certificate changes at the next start
        assert secure.identity(paths.DATA)[1] == first
        if os.name == "posix":
            assert os.stat(os.path.join(paths.DATA, "tls_key.pem")).st_mode & 0o77 == 0

        # ---- a phone that was paired before this version: no question, and its token stays with it
        old = Phone()
        server.add_device(old.th, "Old phone")
        ws = await old.connect()
        hello = await until(ws, "hello")
        assert not said
        everything = " ".join(old.sent)
        assert old.token not in everything and old.th not in everything
        await ws.send(json.dumps({"t": "text", "s": "hi"}))
        await ws.send(json.dumps({"t": "waker_state"}))
        await until(ws, "waker_state")
        assert moved == ["hi"]
        assert server.known_device(old.th)["lan"] == old.lan
        moved.clear()

        # ---- its pointer
        udp = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)

        async def packets(*all):
            moved.clear()
            for p in all:
                udp.sendto(p, ("127.0.0.1", server.INPUT_PORT))
            await asyncio.sleep(0.15)
            return list(moved)
        n, key = hello["udp_id"], hello["udp_key"]
        p1, p2, p3 = (secure.seal(key, n, i, f"m,{i},0") for i in (1, 2, 3))
        assert b"m,1" not in p1
        assert await packets(p1, p3, p2) == [(1, 0), (3, 0), (2, 0)]     # late ones still count
        assert await packets(p1, p2, p3) == []                           # not twice
        bad = bytearray(secure.seal(key, n, 4, "m,9,9")); bad[-1] ^= 1
        assert await packets(bytes(bad), secure.seal(secrets.token_hex(32), n, 5, "m,9,9"), secure.seal(key, n ^ 1, 6, "m,9,9"),
                             b"m,9,9", b"", b"\x02") == []               # changed, another key, another phone, in the clear
        assert await packets(secure.seal(key, n, 400, "s,-2")) == [-2]
        assert await packets(secure.seal(key, n, 100, "m,9,9")) == []    # far too old
        await ws.close()
        await asyncio.sleep(0.1)
        assert await packets(secure.seal(key, n, 401, "m,9,9")) == []    # the phone is gone, so is its key

        # ---- it comes back, now with its own key for home
        ws = await old.connect()
        await until(ws, "hello")
        await ws.close()

        # ---- a new phone: the same six digits on both sides
        new = Phone()
        ws = await new.connect()
        await until(ws, "hello")
        assert said == [new.code] and len(new.code) == 7
        await ws.close()
        ws = await new.connect()   # known from now on
        await until(ws, "hello")
        await ws.close()
        assert len(said) == 1
        # no on the PC, no on the phone: neither is paired
        answer[0] = False
        await refused(Phone().connect(), "denied")
        answer[0] = True
        no = Phone()
        await refused(no.connect(yes=False), "the person said no on the phone")
        await asyncio.sleep(0.1)
        assert not server.known_device(no.th)
        # only the main connection asks
        await refused(Phone().connect(mode="mic"), "not_paired")

        # ---- somebody who says they are a phone that is paired
        thief = Phone()
        thief.th, thief.lan = old.th, "0" * 64          # knows who, not the key
        real = secure.proof
        secure.proof, keep = (lambda who, *a: real(who, *a)), None
        try:
            await refused(thief.connect(), "not my PC")
        finally:
            secure.proof = real

        # ---- somebody in the middle, with a certificate of their own, passing everything on
        other = tempfile.mkdtemp()
        ctx, their = secure.identity(other)
        assert their != first

        async def middle(ws):
            async with websockets.connect(f"wss://127.0.0.1:{server.SECURE_PORT}", ssl=open_tls()) as pc:
                async def pump(a, b):
                    async for m in a:
                        await b.send(m)
                await asyncio.wait([asyncio.ensure_future(pump(ws, pc)), asyncio.ensure_future(pump(pc, ws))], return_when=asyncio.FIRST_COMPLETED)
        async with websockets.serve(middle, "127.0.0.1", 18769, ssl=ctx):
            await refused(old.connect(18769), "another certificate")       # it remembers its PC
            await refused(Phone(old.token).connect(18769), "not my PC")     # also when it doesn't yet
            said.clear()
            fooled = Phone()
            ws = await fooled.connect(18769)
            assert said and said[0] != fooled.code                          # a new one: the digits differ
            await ws.close()

        # ---- the PC notices a phone that can't prove itself
        async def liar():
            ws = await websockets.connect(f"wss://127.0.0.1:{server.SECURE_PORT}", ssl=open_tls())
            mine = secrets.token_hex(32)
            await ws.send(json.dumps({"t": "auth", "v": 2, "kid": secure.key_id(old.th), "commit": hashlib.sha256(bytes.fromhex(mine)).hexdigest()}))
            await until(ws, "nonce")
            await ws.send(json.dumps({"t": "reveal", "n": mine}))
            await until(ws, "prove")
            await ws.send(json.dumps({"t": "prove", "p": "0" * 64}))
            return ws
        await refused(liar())
        # changing the number after the commitment, the old way of signing in, and nonsense
        for msgs in ([{"t": "auth", "v": 2, "kid": "", "commit": "0" * 64}, {"t": "reveal", "n": "1" * 64}],
                     [{"t": "auth", "token": old.token}], [{"t": "auth", "pin": server.CONFIG["pin"]}], [{"t": "text", "s": "x"}],
                     [{"t": "auth", "v": 2, "kid": 5, "commit": "0" * 64}, []]):
            ws = await websockets.connect(f"wss://127.0.0.1:{server.SECURE_PORT}", ssl=open_tls())
            for m in msgs:
                await ws.send(json.dumps(m))
            assert (await until(ws, "auth_fail"))["reason"] == "bad_request"
            await ws.close()

        # ---- screen, microphone, camera and files go through it too
        ran = []
        for name in ("stream_session", "mic_session", "cam_session"):
            async def session(ws, *a, name=name):
                ran.append((name, len(await ws.recv())))
            setattr(server, name, session)
        for mode in ("stream", "mic", "cam"):
            ws = await old.connect(mode=mode, quality="auto")
            await ws.send(b"x" * 300_000)
            await ws.wait_closed()
        assert ran == [("stream_session", 300_000), ("mic_session", 300_000), ("cam_session", 300_000)]
        ws = await old.connect(mode="files")
        await until(ws, "files_ready")
        await ws.close()

        # ---- an app from before still works on the old port, and its pointer
        ws = await websockets.connect(f"ws://127.0.0.1:{server.PORT}")
        await ws.send(json.dumps({"t": "auth", "token": old.token}))
        assert "udp_key" not in await until(ws, "hello")
        assert await packets(b"m,4,4") == [(4, 4)]
        await ws.close()

    # ---- and is gone when switched off
    server.CONFIG["allow_unencrypted"] = False
    async with server.home_connections():
        assert server.fingerprint == first
        try:
            await websockets.connect(f"ws://127.0.0.1:{server.PORT}")
            raise AssertionError("the old port is open")
        except OSError:
            pass
        ws = await old.connect()
        await until(ws, "hello")
        await ws.close()
    # what was sent is nowhere in the log
    log = open(server.LOG_PATH, encoding="utf-8").read()
    assert old.token not in log and old.th not in log and new.lan not in log
    print("ok")

asyncio.run(asyncio.wait_for(main(), 90))
os._exit(0)
