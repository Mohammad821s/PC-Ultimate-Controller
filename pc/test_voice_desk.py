"""The talk between the phone and the PC about voice commands, without a phone, a microphone or an AI."""
import asyncio
import base64

import voice
import voice_ai
import voice_words

SHORT = [{"id": "s1", "name": "YouTube"}]
APPS = [{"name": "Discord", "id": "d"}, {"name": "Netflix", "id": "n"}]


class Brain:
    ready, game, text, steps, thought, freed = True, "", "افتح يوتيوب", None, 0, 0
    def state(self): return {"ready": self.ready, "setup": None, "game": self.game, "dir": "B:\\x"}
    def look(self): return self.game
    def hear_start(self): pass
    def hear(self, pcm, lang, names): return self.text
    def think(self, text, programs): self.thought += 1; return self.steps
    def free(self, why): self.freed += 1


async def main():
    told, did, brain, conf = [], [], Brain(), {}
    async def tell(m): told.append(m)
    async def do(s, before): did.append({k: v for k, v in s.items()})
    d = voice.Desk(conf, lambda: None, tell, do, lambda: (SHORT, APPS, ["YouTube"]), lambda m: None, brain)

    async def ask(*msgs):
        told.clear(); did.clear()
        out = [await d.handle(m) for m in msgs]
        for _ in range(40):
            await asyncio.sleep(0.005)
        return out, [m.get("stage") for m in told], list(did), told[-1] if told else {}

    sound = [{"t": "voice_audio", "id": "1", "s": base64.b64encode(b"\1\0" * 3200).decode()}] * 5
    out, stages, done, last = await ask({"t": "voice_start", "id": "1", "lang": "ar"}, *sound, {"t": "voice_end", "id": "1"})
    assert out[0]["by"] == "pc" and stages == ["heard", "done"] and done[0]["do"] == "open" and last["say"] == "تم", (out, told)
    out, stages, _, last = await ask({"t": "voice_start", "id": "2"}, {"t": "voice_end", "id": "2"})
    assert last["why"] == "nothing"
    out, *_ = await ask({"t": "voice_read", "s": "افتح ديسكورد"})
    assert out[0]["steps"][0]["label"] == "Open Discord" and out[0]["lost"] == ""
    # turning off asks first, and "no" or silence never does it
    _, stages, done, last = await ask({"t": "voice_text", "id": "3", "s": "طفي الحاسبة"})
    assert stages == ["heard", "ask"] and not done
    _, stages, done, last = await ask({"t": "voice_text", "id": "3", "s": "لا"})
    assert not done and last["say"].startswith("تمام")
    await ask({"t": "voice_text", "id": "4", "s": "shut down the computer"})
    _, stages, done, last = await ask({"t": "voice_yes", "id": "4", "yes": True})
    assert done == [{"do": "power", "a": "shutdown"}] and last["say"] == "Done"
    _, _, done, _ = await ask({"t": "voice_yes", "id": "4", "yes": True})
    assert not done  # once
    # the AI only when the words aren't enough
    assert brain.thought == 0
    brain.steps = [{"do": "volume_by", "v": 20}]
    _, stages, done, last = await ask({"t": "voice_text", "id": "5", "s": "الصوت ناصي سوي شي"})
    assert stages == ["heard", "thinking", "done"] and last["ai"] and last["raw"] == [{"do": "volume_by", "v": 20}]
    brain.steps = [{"do": "power", "a": "shutdown"}]
    _, stages, done, last = await ask({"t": "voice_text", "id": "6", "s": "راح انام خلص اليوم"})
    assert stages[-1] == "ask" and not done
    # a game: the phone listens itself, words still work, the AI waits unless asked for
    brain.game, brain.steps, brain.thought = "Fortnite", [{"do": "volume_by", "v": 20}], 0
    out, *_ = await ask({"t": "voice_start", "id": "7"})
    assert out[0]["by"] == "phone"
    _, _, done, _ = await ask({"t": "voice_text", "id": "7", "s": "اكتم الصوت"})
    assert done == [{"do": "mute", "on": True}]
    _, _, done, last = await ask({"t": "voice_text", "id": "8", "s": "الصوت ناصي سوي شي"})
    assert last["why"] == "game" and brain.thought == 0
    _, _, done, last = await ask({"t": "voice_text", "id": "8", "s": "الصوت ناصي سوي شي", "force": True})
    assert last["stage"] == "done" and brain.freed == 1
    # switched off, or not there
    brain.game = ""
    await ask({"t": "voice_set", "ai": False, "phrases": [{"say": ["وضع الفلم"], "steps": [{"do": "media", "a": "fullscreen"}, {"do": "run", "cmd": "bad"}]}, {"say": [], "steps": []}]})
    assert len(conf["voice"]["phrases"]) == 1 and len(conf["voice"]["phrases"][0]["steps"]) == 1
    _, _, done, _ = await ask({"t": "voice_text", "id": "9", "s": "وضع الفلم"})
    assert done[0]["a"] == "fullscreen"
    _, _, done, last = await ask({"t": "voice_text", "id": "10", "s": "الصوت ناصي سوي شي"})
    assert last["why"] == "unknown"
    _, _, done, last = await ask({"t": "voice_text", "id": "11", "s": "افتح شي ماموجود"})
    assert last["why"] == "missing" and not done, last
    for slip, name in {"افتحني تفلك": "Netflix", "شادغ يوتيوب": "YouTube"}.items():
        _, _, done, last = await ask({"t": "voice_text", "id": "12", "s": slip})
        assert done and done[0]["name"] == name, (slip, last)

    steps = voice_ai.to_steps
    assert steps('{"steps":[{"do":"volume_up","value":"20"}]}', "") == [{"do": "volume_by", "v": 20}]
    assert steps('{"steps":[{"do":"unknown","value":""}]}', "") is None and steps("nonsense", "") is None and steps('{"steps":[]}', "") is None
    assert steps('{"steps":[{"do":"open","value":"evil.com"}]}', "افتح شي") is None and steps('{"steps":[{"do":"open","value":"bbc.com"}]}', "افتح bbc.com")
    assert steps('{"steps":[{"do":"press_keys","value":"ctrl+c"}]}', "")[0]["k"] == ["ctrl", "c"] and steps('{"steps":[{"do":"press_keys","value":"format c"}]}', "") is None
    g = voice_ai.is_game
    assert g(r"D:\Steam\steamapps\common\Cyberpunk 2077\bin\x64\Cyberpunk2077.exe") and g(r"C:\Program Files\Epic Games\Fortnite\FortniteClient-Win64-Shipping.exe")
    assert not g(r"C:\Program Files (x86)\Epic Games\Launcher\Portal\Binaries\Win64\EpicGamesLauncher.exe") and not g(r"D:\Steam\steamapps\common\wallpaper_engine\wallpaper64.exe")
    assert not g(r"C:\Program Files\Google\Chrome\Application\chrome.exe") and g(r"C:\Blender\blender.exe", more=["blender.exe"]) and not g(r"D:\Games\x\tool.exe", less=["tool.exe"])
    assert not g(r"C:\Program Files\Netmarble\Netmarble Launcher\Netmarble Launcher.exe")
    print("voice desk: all right")

asyncio.run(main())
