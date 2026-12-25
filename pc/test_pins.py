"""Guessing the PIN: five tries from one address, a limit for everybody together, and paired phones never notice."""
import asyncio, os, tempfile

import paths
paths.DATA = tempfile.mkdtemp()
import pins
import server

now = [1000.0]


async def attempt(ip, **auth):
    return await server.authorize(None, {"t": "auth", **auth}, ip)


async def main():
    server.pin_guard = pins.PinGuard(lambda: now[0])
    server.CONFIG["pin"] = "123456"
    server.add_device(server.token_hash("paired-token"), "My phone")
    asked = []

    async def ask(th, name, peer, wait):
        asked.append(name)
        return "denied"
    server.request_pairing = ask

    # five wrong ones, then even the right one is refused, for 15 minutes
    for _ in range(5):
        assert await attempt("10.0.0.5", pin="000000") == (False, "wrong_pin")
    assert await attempt("10.0.0.5", pin="123456") == (False, "locked")
    now[0] += 14 * 60 + 59
    assert await attempt("10.0.0.5", pin="123456") == (False, "locked")
    # the paired phone gets in from the same address, also with a wrong PIN along
    assert await attempt("10.0.0.5", token="paired-token") == (True, "")
    assert await attempt("10.0.0.5", token="paired-token", pin="999999") == (True, "")
    # another address isn't affected
    assert await attempt("10.0.0.6", pin="123456") == (True, "")
    now[0] += 2
    assert await attempt("10.0.0.5", pin="123456") == (True, "")

    # a right one starts the count again
    for _ in range(4):
        await attempt("10.0.0.7", pin="1")
    assert (await attempt("10.0.0.7", pin="123456"))[0]
    for _ in range(4):
        assert await attempt("10.0.0.7", pin="1") == (False, "wrong_pin")
    assert (await attempt("10.0.0.7", pin="123456"))[0]

    # many addresses with a few tries each: stopped together
    now[0] += 16 * 60
    results = [(await attempt(f"10.1.0.{i // 2}", pin="1"))[1] for i in range(30)]
    assert results == ["wrong_pin"] * 20 + ["locked"] * 10, results
    assert await attempt("10.2.0.1", pin="123456") == (False, "locked")
    assert await attempt("10.2.0.1", token="paired-token") == (True, "")
    # a new phone without a PIN can still ask at the PC
    assert await attempt("10.2.0.1", token="new", device="New") == (False, "denied") and asked == ["New"]
    # a wrong PIN with an unknown token counts too
    now[0] += 16 * 60
    for _ in range(5):
        await attempt("10.3.0.1", token="x", pin="1")
    assert await attempt("10.3.0.1", token="x", pin="123456") == (False, "locked")

    # strange input
    assert (await attempt("10.4.0.1", pin="١٢٣٤٥٦")) == (False, "wrong_pin")
    os.remove(server.CONFIG_PATH)
    cfg, new = server.load_config()
    assert new and len(cfg["pin"]) == 6 and cfg["pin"].isdigit()
    print("ok")

asyncio.run(main())
os._exit(0)
