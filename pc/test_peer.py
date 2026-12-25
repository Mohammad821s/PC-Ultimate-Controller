"""The PC's side for the app's own test (HomeLinkTest.kt): the real server code on the ports given, telling on its output what it does.
python test_peer.py <tls port> <udp port> <token hash of a paired phone>"""
import asyncio, os, sys, tempfile

import paths
paths.DATA = tempfile.mkdtemp()
import server


def tell(*a):
    sys.stdout.buffer.write((" ".join(str(x) for x in a) + "\n").encode())
    sys.stdout.buffer.flush()


async def main():
    server.SECURE_PORT, server.INPUT_PORT = int(sys.argv[1]), int(sys.argv[2])
    server.CONFIG["allow_unencrypted"] = False
    server.add_device(sys.argv[3], "Paired")
    server.ask_approval = lambda name, ip, code="": tell("ask", code, name) or name != "Unwanted"
    server.mouse_move = lambda x, y: tell("move", x, y)
    server.type_text = lambda s: tell("text", s)

    async def mic(ws, peer):
        tell("mic", len(await ws.recv()))
    server.mic_session = mic
    await asyncio.get_running_loop().create_datagram_endpoint(server.FastInput, local_addr=("127.0.0.1", server.INPUT_PORT))
    async with server.home_connections():
        tell("ready", server.fingerprint)
        await asyncio.sleep(120)

asyncio.run(main())
