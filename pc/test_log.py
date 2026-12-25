"""The log never holds what was typed, said, pasted or opened. Runs anywhere, touches nothing on this PC's screen."""
import asyncio, os, sys, tempfile

import paths
paths.DATA = tempfile.mkdtemp()   # before the server is loaded: never the real settings or log
import server
import voice

SECRET = "Sekret-pässword-كلمة"


def read():
    return open(server.LOG_PATH, encoding="utf-8").read() if os.path.exists(server.LOG_PATH) else ""


class Hands:
    """Instead of a real keyboard."""
    def __getattr__(self, name):
        return lambda *a, **k: []


async def main():
    server.KEYBOARD = Hands()
    server.type_text = server.press_key = lambda *a: None
    server.library.run = lambda sc: None
    server.clip.set_text = lambda t: None
    server.switch_language = lambda: "EN"
    msgs = [{"t": "text", "s": SECRET}, {"t": "kdown", "k": SECRET}, {"t": "kup", "k": SECRET}, {"t": "combo", "k": ["ctrl", SECRET]},
            {"t": "key", "k": SECRET}, {"t": "clip", "s": SECRET}, {"t": "shortcut", "id": SECRET}, {"t": SECRET},
            {"t": "test_shortcut", "item": {"type": "website", "name": SECRET, "url": SECRET}},
            {"t": "save_shortcut", "item": {"id": "x", "type": "command", "name": SECRET, "command": SECRET, "icon": "AAAA"}},
            {"t": "voice_text", "id": "1", "s": SECRET}]
    for m in msgs:
        await server.handle(m)
    # a voice command that types, and one that fails
    done = []

    async def tell(m): done.append(m)
    async def do(s, before): raise RuntimeError(SECRET)
    d = voice.Desk({}, lambda: None, tell, do, lambda: ([], [], []), server.log)
    d.loop = asyncio.get_running_loop()
    await d._understand("2", "type " + SECRET, quiet=True)
    await d._run("3", SECRET, [{"do": "type", "s": SECRET}], False, False)

    async def ok(s, before): pass
    d.do = ok
    await d._run("4", SECRET, [{"do": "type", "s": SECRET}], False, False)
    await asyncio.sleep(0.3)
    text = read()
    print(text)
    assert SECRET not in text and "pässword" not in text and "كلمة" not in text
    assert "cmd text (" in text and "characters)" in text and "cmd unknown (" in text
    assert "voice: did ['type']" in text

    # the old log goes away once, and only once
    open(server.LOG_PATH, "w").write("cmd {'t': 'text', 's': 'old'}")
    cfg, saved = {}, []
    assert server.wipe_old_log(cfg, lambda: saved.append(1)) and not os.path.exists(server.LOG_PATH) and saved
    server.log("new")
    assert not server.wipe_old_log(cfg, lambda: None) and "new" in read()
    print("ok")

asyncio.run(main())
os._exit(0)
