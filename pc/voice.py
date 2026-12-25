"""Voice commands: what the phone heard or recorded -> steps -> done on the PC, with a short answer to speak.

The words are tried first (voice_words.py). Only a sentence they can't read goes to the optional AI
(voice_ai.py), and never while a game is running. Turning the PC off, restarting and sleeping always ask first.
"""
import asyncio
import base64
import time

import voice_ai
import voice_words as words

MAX_SOUND = 16000 * 2 * 30  # half a minute
ASK_FIRST = ("shutdown", "restart", "sleep")
SAY = {
    "done": ("تم", "Done"),
    "shutdown": ("متأكد تريد تطفي الحاسبة؟", "Shut down the computer?"),
    "restart": ("متأكد تريد تعيد تشغيل الحاسبة؟", "Restart the computer?"),
    "sleep": ("متأكد تريد تنوّم الحاسبة؟", "Put the computer to sleep?"),
    "cancelled": ("تمام، ألغيته", "Okay, cancelled"),
    "nothing": ("ما سمعت شي", "I didn't hear anything"),
    "unknown": ("ما فهمت الأمر", "I didn't understand that"),
    "game": ("الذكاء متوقف لأن اللعبة شغالة", "The AI is off while your game runs"),
    "missing": ("ما لقيت", "I couldn't find"),
    "error": ("صار خطأ بالحاسبة", "Something went wrong on the PC"),
    "searching": ("فتحت نتائج البحث", "Here are the results"),
}


def say(key, arabic, extra=""):
    return SAY[key][0 if arabic else 1] + (" " + extra if extra else "")


class NotFound(Exception):
    pass


class Desk:
    """One per PC. [do] runs one step (async, may raise NotFound); [tell] sends a message to every phone (async)."""

    def __init__(self, config, save, tell, do, names, log=print, brain=None):
        self.config, self.save, self.tell, self.do, self.names, self.log = config, save, tell, do, names, log
        self.sound = {}      # id -> [language, bytearray, time]
        self.asked = {}      # id -> (steps, arabic, by the AI, time)
        self.loop = None
        self.brain = brain or voice_ai.Brain(log)
        self.brain.changed = self._changed
        self.brain.lists = lambda: (self._set("heavy", []), self._set("light", []))
        self.running = asyncio.Lock()

    def _mine(self):
        return self.config.setdefault("voice", {})

    def _set(self, k, default):
        return self._mine().get(k, default)

    def _changed(self):
        if self.loop:
            self.loop.call_soon_threadsafe(lambda: asyncio.ensure_future(self.tell(self.state())))

    def state(self):
        s = self.brain.state()
        return {"t": "voice_state", "ai": self._set("ai", True), "ready": s["ready"], "setup": s["setup"], "game": s["game"], "dir": s["dir"],
                "phrases": self._set("phrases", []), "heavy": self._set("heavy", []), "light": self._set("light", [])}

    def _pc_hears(self):
        return self.brain.state()["ready"] and self._set("ai", True)

    async def handle(self, m):
        """A message that starts with "voice". Returns a reply for this phone or None."""
        self.loop = loop = asyncio.get_running_loop()
        t, vid = m.get("t"), str(m.get("id") or "")[:40]
        if t == "voice_audio":
            s = self.sound.get(vid)
            if s and len(s[1]) < MAX_SOUND:
                s[1] += base64.b64decode(str(m.get("s") or ""))
            return None
        if t == "voice_start":
            return await self._start(vid, m)
        if t == "voice_end":
            s = self.sound.pop(vid, None)
            if s:
                asyncio.ensure_future(self._heard(vid, bytes(s[1]), s[0]))
            return None
        if t == "voice_cancel":
            self.sound.pop(vid, None)
            self.asked.pop(vid, None)
            return None
        if t == "voice_text":
            asyncio.ensure_future(self._understand(vid, str(m.get("s") or "")[:2000], bool(m.get("force")), quiet=True))
            return None
        if t == "voice_yes":
            asyncio.ensure_future(self._answer(vid, bool(m.get("yes"))))
            return None
        if t == "voice_read":
            # what a sentence would do, without doing it: for putting a phrase together on the phone
            steps, lost = await loop.run_in_executor(None, self._read, str(m.get("s") or "")[:500])
            return {"t": "voice_read", "s": m.get("s"), "steps": [dict(s, label=words.label(s)) for s in steps or []], "lost": lost}
        if t == "voice_try":
            steps = [s for s in m.get("steps") or [] if words.valid(s)][:12]
            if steps:
                asyncio.ensure_future(self._run(vid, "", steps, False, False))
            return None
        if t == "voice_set":
            return await self._settings(m)
        if t == "voice_setup":
            self.brain.setup(str(m.get("dir") or ""))
            return self.state()
        if t == "voice_info":
            why, drives = await loop.run_in_executor(None, lambda: (voice_ai.why_not(), voice_ai.drives()))
            open_now = await loop.run_in_executor(None, voice_ai.windows)
            seen = list(dict.fromkeys(p.rsplit("\\", 1)[-1] for _, p in open_now))
            return {**self.state(), "why": why, "drives": drives, "need": voice_ai.NEED_GB, "open": seen[:30]}
        return self.state() if t == "voice_state" else None

    async def _settings(self, m):
        mine = self._mine()
        if isinstance(m.get("ai"), bool):
            mine["ai"] = m["ai"]
            if not m["ai"]:
                await self.loop.run_in_executor(None, self.brain.free, "switched off")
        for k in ("heavy", "light"):
            if isinstance(m.get(k), list):
                mine[k] = [str(x)[:80] for x in m[k]][:60]
        if isinstance(m.get("phrases"), list):
            out = []
            for p in m["phrases"][:100]:
                says = [str(x).strip()[:80] for x in p.get("say") or [] if str(x).strip()][:5]
                steps = [s for s in p.get("steps") or [] if words.valid(s)][:12]
                if says and steps:
                    out.append({"id": str(p.get("id") or time.time())[:40], "say": says, "steps": [dict(s, label=str(s.get("label") or words.label(s))[:120]) for s in steps]})
            mine["phrases"] = out
        self.save()
        await self.tell(self.state())
        return None

    # ---------------------------------------------------------------- hearing

    async def _start(self, vid, m):
        now = time.time()
        for d in (self.sound, self.asked):
            for k in [k for k, v in d.items() if now - v[-1] > 60]:
                d.pop(k)
        want = m.get("by") or "auto"
        game = await self.loop.run_in_executor(None, self.brain.look)
        pc = want != "phone" and self._pc_hears() and not game and not getattr(self.brain, "deaf", False)
        if pc:
            self.sound[vid] = [m.get("lang") if m.get("lang") in ("ar", "en") else "auto", bytearray(), now]
            self.loop.run_in_executor(None, self._warm)
        self.loop.run_in_executor(None, self.names)  # the list of programs takes a moment the first time
        return {"t": "voice", "id": vid, "stage": "listen", "by": "pc" if pc else "phone", "game": game}

    def _warm(self):
        try:
            self.brain.hear_start()
        except Exception as e:
            self.log(f"voice: whisper didn't start {e!r}")

    async def _heard(self, vid, pcm, lang):
        arabic = lang != "en"
        if len(pcm) < 16000 * 2 * 0.25:
            return await self._fail(vid, "nothing", arabic)
        t = time.time()
        try:
            text = await self.loop.run_in_executor(None, lambda: self.brain.hear(pcm, lang, self.names()[2]))
        except Exception as e:
            self.log(f"voice: hearing failed {type(e).__name__}")
            return await self._fail(vid, "error", arabic)
        self.log(f"voice: heard {len(text)} characters ({len(pcm) / 32000:.1f}s of sound in {time.time() - t:.1f}s)")
        if not text:
            return await self._fail(vid, "nothing", arabic)
        await self._understand(vid, text)

    async def _send(self, vid, stage, **more):
        await self.tell({"t": "voice", "id": vid, "stage": stage, **more})

    async def _fail(self, vid, why, arabic, text="", extra=""):
        await self._send(vid, "fail", why=why, text=text, say=say(why, arabic, extra))

    # ---------------------------------------------------------------- understanding

    def _read(self, text):
        """The words alone. Every "open" must name something that exists here, or the reading doesn't count."""
        shortcuts, apps, _ = self.names()
        lost = ""
        for steps in (words.read(text, self._set("phrases", [])), words.open_by_ear(text, shortcuts, apps), words.by_ear(text)):
            if not steps:
                continue
            for s in steps:  # by its real name from here on: "روكيت ليك" is shown as Rocket League
                found = words.find(s["name"], shortcuts, apps) if s["do"] == "open" and not s.get("id") else None
                if found and found[0] != "site":
                    s["name"] = found[2]
            missing = [s["name"] for s in steps if s["do"] == "open" and not s.get("id") and not words.find(s["name"], shortcuts, apps)]
            if not missing:
                return steps, ""
            lost = lost or missing[0]
        return None, lost

    async def _understand(self, vid, text, force=False, quiet=False):
        arabic = words.is_arabic(text)
        text = text.strip()
        if not text:
            return await self._fail(vid, "nothing", arabic)
        if quiet:
            self.log(f"voice: text of {len(text)} characters")
        waiting = self.asked.get(vid)
        if waiting:
            answer = words.yes_or_no(text)
            if answer is not None:
                return await self._answer(vid, answer)
            self.asked.pop(vid, None)
        await self._send(vid, "heard", text=text)
        try:
            steps, lost = await self.loop.run_in_executor(None, self._read, text)
            ai = False
            if steps is None and self._pc_hears():
                game = await self.loop.run_in_executor(None, self.brain.look)
                if game and not force:
                    return await self._fail(vid, "game", arabic, text)
                await self._send(vid, "thinking", text=text, cold=not getattr(self.brain, "ollama", None))
                steps = await self.loop.run_in_executor(None, lambda: self._think(text, force))
                ai = steps is not None
                if steps:
                    shortcuts, apps, _ = self.names()
                    gone = [s["name"] for s in steps if s["do"] == "open" and not words.find(s["name"], shortcuts, apps)]
                    if gone:
                        return await self._fail(vid, "missing", arabic, text, gone[0])
            if steps is None:
                return await self._fail(vid, "missing", arabic, text, lost) if lost else await self._fail(vid, "unknown", arabic, text)
        except Exception as e:
            self.log(f"voice: understanding failed {type(e).__name__}")
            return await self._fail(vid, "error", arabic, text)
        first = next((s["a"] for s in steps if s["do"] == "power" and s["a"] in ASK_FIRST), None)
        if first:
            self.asked[vid] = (steps, arabic, ai, text, time.time())
            return await self._send(vid, "ask", text=text, steps=[words.label(s) for s in steps], say=say(first, arabic))
        await self._run(vid, text, steps, arabic, ai)

    def _think(self, text, force):
        shortcuts, apps, _ = self.names()
        try:
            return self.brain.think(text, [s["name"] for s in shortcuts] + [a["name"] for a in apps if len(a["name"]) < 28][:40])
        finally:
            if force:
                self.brain.free("asked for once during a game")

    async def _answer(self, vid, yes):
        waiting = self.asked.pop(vid, None)
        if waiting is None:
            return
        steps, arabic, ai, text, at = waiting
        if not yes or time.time() - at > 45:
            return await self._send(vid, "done", ok=True, text=text, steps=[], raw=[], ai=False, say=say("cancelled", arabic))
        await self._run(vid, text, steps, arabic, ai)

    # ---------------------------------------------------------------- doing

    async def _run(self, vid, text, steps, arabic, ai):
        steps = [dict(s) for s in steps]
        async with self.running:
            for n, s in enumerate(steps):
                try:
                    await self.do(s, steps[n - 1] if n else None)
                except NotFound as e:
                    return await self._fail(vid, "missing", arabic, text, str(e))
                except Exception as e:
                    self.log(f"voice: step {s['do']} failed {type(e).__name__}")
                    return await self._fail(vid, "error", arabic, text)
        steps = [{k: v for k, v in s.items() if k[0] != "_"} for s in steps]
        key = "searching" if steps[-1]["do"] == "search" else "done"
        self.log(f"voice: did {[s['do'] for s in steps]}{' (AI)' if ai else ''}")
        await self._send(vid, "done", ok=True, text=text, steps=[words.label(s) for s in steps], raw=steps, ai=ai, say=say(key, arabic))
