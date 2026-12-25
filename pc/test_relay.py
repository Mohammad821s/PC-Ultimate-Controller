"""From outside home: a paired phone's signed offer is accepted, a changed or foreign one isn't, and the relay sees no token or name."""
import asyncio, json, os, secrets, tempfile

import paths
paths.DATA = tempfile.mkdtemp()
import remote
import secure
import server

PHONE = secrets.token_hex(16)


async def main():
    assert remote.AVAILABLE
    th, lan = server.token_hash(PHONE), secure.lan_key(PHONE)
    server.add_device(th, "Private name", lan)
    sent = []

    class Relay:
        async def send(self, s): sent.append(json.loads(s))

    async def handle(m): return None
    a = remote.RemoteAgent("wss://x", "room1", "k", is_paired=lambda t: server.known_device(server.token_hash(t)) is not None, handle=handle, fast=lambda t: None,
                           hello_messages=lambda: [{"t": "hello"}], add_client=lambda c: None, remove_client=lambda c: None, log=lambda m: None)
    a.find_phone, a.ws = server.phone_by_id, Relay()
    a.ice, a.ice_at = [{"urls": ["stun:127.0.0.1:9"]}], 1e12

    phone = remote.RTCPeerConnection()
    opened = asyncio.Event()
    ch = phone.createDataChannel("ctl")
    got = []
    ch.on("message", lambda m: (got.append(m), opened.set()))
    await phone.setLocalDescription(await phone.createOffer())
    sdp = phone.localDescription.sdp
    offer = {"t": "offer", "from": "s1", "mode": "control", "sdp": sdp, "kid": secure.key_id(th), "p": secure.offer_proof(lan, "room1", sdp)}
    assert PHONE not in json.dumps(offer) and th not in json.dumps(offer) and lan not in json.dumps(offer)

    # changed on the way, another room, another phone, no proof
    for bad in ({"sdp": sdp + "a=x\r\n"}, {"p": secure.offer_proof(lan, "room2", sdp)}, {"kid": "0" * 64}, {"p": None}, {"p": "é"}):
        sent.clear()
        await a._answer({**offer, **bad})
        assert sent == [{"t": "auth_fail", "reason": "not_paired", "to": "s1"}], sent
    # the real one, all the way to a message
    sent.clear()
    t = asyncio.ensure_future(a._answer(offer))
    while not sent:
        await asyncio.sleep(0.05)
    r = sent[0]
    assert r["t"] == "answer" and r["p"] == secure.answer_proof(lan, sdp, r["sdp"]) and "Private name" not in json.dumps(sent)
    await phone.setRemoteDescription(remote.RTCSessionDescription(sdp=r["sdp"], type="answer"))
    await asyncio.wait_for(opened.wait(), 20)
    assert json.loads(got[0]) == {"t": "hello"}
    t.cancel()
    # what a new installation starts with has nobody's name or profile in it
    assert server.DEFAULT_CONFIG["chrome_profile"] == "" and server.DEFAULT_CONFIG["devices"] == []
    print("ok")

asyncio.run(asyncio.wait_for(main(), 60))
os._exit(0)
