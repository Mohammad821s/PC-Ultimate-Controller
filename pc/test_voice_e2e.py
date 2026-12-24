"""Acts as a phone against the running server: speaks recorded commands and prints what came back.
Only touches the volume, and puts it back."""
import asyncio
import base64
import json
import os
import time

import websockets

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = open(os.path.join(HERE, "test_voice_e2e.txt"), "w", encoding="utf-8")


def log(*a):
    print(time.strftime("%H:%M:%S"), *a, file=OUT, flush=True)


async def main():
    with open(os.path.join(HERE, "config.json"), encoding="utf-8") as f:
        pin = json.load(f)["pin"]
    async with websockets.connect("ws://127.0.0.1:8765", max_size=2 ** 22) as ws:
        await ws.send(json.dumps({"t": "auth", "pin": pin}))
        volume = None

        async def until(match, limit=150):
            nonlocal volume
            end = time.time() + limit
            while time.time() < end:
                m = json.loads(await asyncio.wait_for(ws.recv(), limit))
                if m.get("t") == "hello":
                    log("server", m.get("version"), "voice:", m.get("voice"))
                if m.get("t") == "volume":
                    volume = m.get("v")
                if match(m):
                    return m

        async def send(**m):
            await ws.send(json.dumps(m, ensure_ascii=False))

        await until(lambda m: m.get("t") == "volume" and m.get("v") is not None, 15)
        first = volume
        log("volume", first)
        await send(t="voice_info")
        info = await until(lambda m: m.get("t") == "voice_state" and "why" in m)
        log("ready", info["ready"], "game", repr(info["game"]), "why not", repr(info["why"]), "open", info["open"])
        for s in ("افتح فورتنايت", "شغل كرانشي رول", "افتح ديسكورد", "افتح بلندر", "افتح ستيم", "روكيت ليك", "افتح روكيت ليك", "افتح سايبربنك", "افتح الاعدادات", "افتح الملفات", "افتح تيكن", "افتح كراند", "افتح شي ماموجود"):
            await send(t="voice_read", s=s)
            r = await until(lambda m: m.get("t") == "voice_read")
            log(s, "->", [x["label"] for x in r["steps"]] or "nothing", r["lost"])

        async def result(vid, t0):
            while True:
                m = await until(lambda m: m.get("t") == "voice" and m.get("id") == vid)
                log(f"   {time.time() - t0:.2f}s", {k: v for k, v in m.items() if k not in ("t", "id", "raw")})
                if m["stage"] in ("done", "fail", "ask"):
                    return m

        clips = os.path.join(HERE, "voice_clips")
        for n, f in enumerate(["ar13R.wav", "ar13R.wav", "ar03B.wav", "ar21B.wav"]):
            vid = "shut" if n >= 2 else f"clip{n}"  # "turn off the computer", then "no"
            with open(os.path.join(clips, f), "rb") as x:
                pcm = x.read()[44:]
            log("speaking", f)
            await send(t="voice_start", id=vid, lang="ar")
            r = await until(lambda m: m.get("t") == "voice" and m.get("stage") == "listen")
            log("   listens:", r["by"])
            for i in range(0, len(pcm), 6400):
                await send(t="voice_audio", id=vid, s=base64.b64encode(pcm[i:i + 6400]).decode())
                await asyncio.sleep(0.2)  # as fast as somebody speaks
            t0 = time.time()
            await send(t="voice_end", id=vid)
            await result(vid, t0)
        await send(t="voice_cancel", id="shut")
        for n, s in enumerate(["الصوت ناصي سوي شي", "الصوت صار كلش عالي", "شنو رايك بالجو اليوم"]):
            log("AI:", s)
            t0 = time.time()
            await send(t="voice_text", id=f"ai{n}", s=s)
            await result(f"ai{n}", t0)
        if first is not None:
            await send(t="volume", v=first)
        await asyncio.sleep(1)
        log("volume put back to", first)
        log("ALL DONE")


try:
    asyncio.run(main())
except Exception as e:
    log("FAILED", repr(e))
