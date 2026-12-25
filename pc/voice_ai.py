"""The optional AI of the voice commands. It runs on this PC's own graphics card; nothing leaves the PC.

Two programs are started only when they are needed and stopped again soon after:
  whisper  writes down what was said (whisper.cpp, large-v3-turbo)
  ollama   turns a free sentence into the app's own steps when the words alone weren't enough (Qwen3 8B)
Both live in one folder that the person picks, start nothing with Windows and add nothing to PATH.
As soon as a game or another heavy program runs, both are ended, which gives the whole card back.

    python voice_ai.py --setup B:\\PC-Controller-AI     downloads and prepares everything
    python voice_ai.py --test                          tries it and prints how long it takes
"""
import ctypes
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import threading
import time
import urllib.request
import zipfile

import paths
import voice_words as words

IS_WIN = sys.platform == "win32"
NO_WINDOW = 0x08000000
DIR_FILE = os.path.join(paths.DATA, "voice_dir.txt")
MODEL = "qwen3:8b"
OLLAMA_PORT, WHISPER_PORT = 11435, 11436  # not Ollama's usual port, so another Ollama is left alone
IDLE_S = 120
NEED_GB = 11.0   # while setting up; about 8.5 stay
NEED_VRAM = 7000

OLLAMA = ("https://github.com/ollama/ollama/releases/download/v0.40.25/ollama-windows-amd64.zip",
          "200af8fb0c11526e1f35fff6302edd18908e571da77d30a228eeed49a73b0ec1", 1808745969)
WHISPER = ("https://github.com/ggml-org/whisper.cpp/releases/download/v1.9.2/whisper-cublas-12.4.0-bin-x64.zip",
           "443110ddaad70d4290ab2e77179e31cf712035bbc4fad56bb4519a90c917b39c", 670611449)
SPEECH = ("https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-large-v3-turbo-q5_0.bin",
          "394221709cd5ad1f40c46e6031ca61bce88931e6e088c188294c6d5a55ffa7e2", 574041195)


def folder():
    try:
        with open(DIR_FILE, encoding="utf-8") as f:
            return f.read().strip()
    except OSError:
        return ""


def _p(*names):
    return os.path.join(folder(), *names)


def ready():
    return bool(folder()) and os.path.exists(_p("ready.json")) and os.path.exists(_p("whisper", "cublas64_12.dll"))


# ---------------------------------------------------------------- the graphics card


def _smi(query):
    exe = shutil.which("nvidia-smi") or r"C:\Windows\System32\nvidia-smi.exe"
    try:
        out = subprocess.run([exe, f"--query-gpu={query}", "--format=csv,noheader,nounits"], capture_output=True, text=True,
                             timeout=6, creationflags=NO_WINDOW if IS_WIN else 0).stdout
        return [x.strip() for x in out.strip().splitlines()[0].split(",")]
    except Exception:
        return None


def card():
    """{"name", "driver", "total", "free", "busy"} (MB and percent) or None without an NVIDIA card."""
    r = _smi("name,driver_version,memory.total,memory.free,utilization.gpu")
    try:
        return {"name": r[0], "driver": r[1], "total": int(r[2]), "free": int(r[3]), "busy": int(r[4])}
    except (TypeError, ValueError, IndexError):
        return None


_drive_cache = {"at": 0.0, "items": []}


def drives():
    """Fixed drives with their free space, for choosing where it goes."""
    if not IS_WIN:
        return []
    if time.time() - _drive_cache["at"] < 20:
        return _drive_cache["items"]
    out = []
    mask = ctypes.windll.kernel32.GetLogicalDrives()
    for i in range(26):
        root = f"{chr(65 + i)}:\\"
        if mask >> i & 1 and ctypes.windll.kernel32.GetDriveTypeW(root) == 3:
            try:
                out.append({"drive": root, "free": round(shutil.disk_usage(root).free / 1e9, 1)})
            except OSError:
                pass
    _drive_cache.update(at=time.time(), items=out)
    return out


def why_not():
    """"" when this PC can run it, else the reason for the phone."""
    if not IS_WIN:
        return "Only on Windows with an NVIDIA card"
    c = card()
    if c is None:
        return "Needs an NVIDIA graphics card"
    if c["total"] < 7500:
        return "Needs a graphics card with 8 GB"
    if float(c["driver"].split(".")[0]) < 551:
        return "Update the NVIDIA driver first"
    return ""


# ---------------------------------------------------------------- games and other heavy programs

_GAME_DIRS = re.compile(r"\\(steamapps\\common|epic games|xboxgames|riot games|gog galaxy\\games|gog games|ea games|origin games|ubisoft game launcher\\games|rockstar games|battle\.net games|netmarble|games)\\", re.I)
# programs that live in those folders and aren't games
_NOT_GAMES = {"epicgameslauncher.exe", "epicwebhelper.exe", "unrealcefsubprocess.exe", "wallpaper32.exe", "wallpaper64.exe", "ui32.exe", "steamwebhelper.exe", "steam.exe", "launcher.exe", "socialclubhelper.exe",
              "rockstarservice.exe", "netmarble launcher.exe", "eadesktop.exe", "eabackgroundservice.exe", "upc.exe", "riotclientservices.exe", "riotclientux.exe", "desktopmate.exe", "crashreportclient.exe",
              "eossdk-win64-shipping.exe", "easyanticheat_eos.exe", "vgtray.exe"}


def is_game(path, more=(), less=()):
    exe = path.rsplit("\\", 1)[-1].lower()
    if exe in {x.lower() for x in less}:
        return False
    if exe in {x.lower() for x in more}:
        return True
    return exe not in _NOT_GAMES and bool(_GAME_DIRS.search(path))


def windows():
    """[(title, path of its program)] of the visible windows, the one in front first."""
    if not IS_WIN:
        return []
    from ctypes import wintypes
    u, k = ctypes.WinDLL("user32"), ctypes.WinDLL("kernel32")
    u.GetWindowThreadProcessId.argtypes = (wintypes.HWND, ctypes.POINTER(wintypes.DWORD))
    u.GetWindowTextW.argtypes = (wintypes.HWND, wintypes.LPWSTR, ctypes.c_int)
    u.IsWindowVisible.argtypes = (wintypes.HWND,)
    k.OpenProcess.restype = wintypes.HANDLE
    k.QueryFullProcessImageNameW.argtypes = (wintypes.HANDLE, wintypes.DWORD, wintypes.LPWSTR, ctypes.POINTER(wintypes.DWORD))
    k.CloseHandle.argtypes = (wintypes.HANDLE,)
    out, known = [], {}

    @ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)
    def each(h, _):
        if not u.IsWindowVisible(h):
            return True
        t = ctypes.create_unicode_buffer(256)
        u.GetWindowTextW(h, t, 256)
        if not t.value:
            return True
        pid = wintypes.DWORD()
        u.GetWindowThreadProcessId(h, ctypes.byref(pid))
        if pid.value not in known:
            path = ""
            p = k.OpenProcess(0x1000, False, pid.value)
            if p:
                buf, n = ctypes.create_unicode_buffer(1024), wintypes.DWORD(1024)
                if k.QueryFullProcessImageNameW(p, 0, buf, ctypes.byref(n)):
                    path = buf.value
                k.CloseHandle(p)
            known[pid.value] = path
        if known[pid.value]:
            out.append((t.value, known[pid.value]))
        return True

    u.EnumWindows(each, 0)
    return out


# ---------------------------------------------------------------- programs that end with us


class Child:
    """A program without a window. It and everything it starts end together, also when this server is killed."""

    def __init__(self, args, env=None, log=None, quiet=False):
        """[quiet]: only its messages about itself are kept, not what it prints as its result."""
        self.out = open(log, "w", encoding="utf-8", errors="replace") if log else subprocess.DEVNULL
        self.p = subprocess.Popen(args, env=env, stdout=subprocess.DEVNULL if quiet else self.out, stderr=self.out, stdin=subprocess.DEVNULL, cwd=os.path.dirname(args[0]),
                                  creationflags=NO_WINDOW if IS_WIN else 0)
        self.job = self._job() if IS_WIN else None

    def _job(self):
        from ctypes import wintypes
        k = ctypes.WinDLL("kernel32", use_last_error=True)
        k.CreateJobObjectW.restype = wintypes.HANDLE
        k.CreateJobObjectW.argtypes = (ctypes.c_void_p, wintypes.LPCWSTR)
        k.SetInformationJobObject.argtypes = (wintypes.HANDLE, ctypes.c_int, ctypes.c_void_p, wintypes.DWORD)
        k.AssignProcessToJobObject.argtypes = (wintypes.HANDLE, wintypes.HANDLE)
        k.TerminateJobObject.argtypes = (wintypes.HANDLE, wintypes.UINT)
        k.CloseHandle.argtypes = (wintypes.HANDLE,)

        class Basic(ctypes.Structure):
            _fields_ = [("a", ctypes.c_int64), ("b", ctypes.c_int64), ("LimitFlags", wintypes.DWORD), ("c", ctypes.c_size_t), ("d", ctypes.c_size_t),
                        ("e", wintypes.DWORD), ("f", ctypes.c_size_t), ("g", wintypes.DWORD), ("h", wintypes.DWORD)]

        class Extended(ctypes.Structure):
            _fields_ = [("basic", Basic), ("io", ctypes.c_uint64 * 6), ("m", ctypes.c_size_t * 4)]

        job = k.CreateJobObjectW(None, None)
        info = Extended()
        info.basic.LimitFlags = 0x2000  # everything in it ends when the last handle closes
        k.SetInformationJobObject(job, 9, ctypes.byref(info), ctypes.sizeof(info))
        k.AssignProcessToJobObject(job, int(self.p._handle))
        self.k = k
        return job

    def alive(self):
        return self.p.poll() is None

    def end(self):
        try:
            if self.job:
                self.k.TerminateJobObject(self.job, 0)
                self.k.CloseHandle(self.job)
                self.job = None
            elif self.alive():
                self.p.kill()
            self.p.wait(5)
        except Exception:
            pass
        if self.out is not subprocess.DEVNULL:
            self.out.close()


def _get(url, data=None, headers=None, timeout=10):
    r = urllib.request.Request(url, data=data, headers=headers or {})
    with urllib.request.build_opener(urllib.request.ProxyHandler({})).open(r, timeout=timeout) as x:
        return x.read()


def _wait(url, child, limit):
    end = time.time() + limit
    while time.time() < end:
        if not child.alive():
            raise RuntimeError("it closed right away")
        try:
            _get(url, timeout=1)
            return
        except urllib.error.HTTPError:
            return
        except Exception:
            time.sleep(0.1)
    raise RuntimeError("it didn't start in time")


def _exe(kind):
    """The program's path; the environment may point to another build for tests."""
    return os.environ.get("PCU_" + kind.upper()) or _p(kind, {"ollama": "ollama.exe", "whisper": "whisper-server.exe"}[kind])


SCHEMA = {"type": "object", "properties": {"steps": {"type": "array", "maxItems": 8, "items": {
    "type": "object", "properties": {
        "do": {"type": "string", "enum": ["open", "close", "search_youtube", "search_google", "search_netflix", "type_text", "press_keys", "volume_set", "volume_up", "volume_down", "mute", "unmute", "play", "pause", "next", "previous",
                                          "forward", "back", "full_screen", "exit_full_screen", "scroll_down", "scroll_up", "click", "close_tab", "new_tab", "close_window", "desktop", "switch_app",
                                          "screen_off", "lock", "sleep", "shutdown", "restart", "unknown"]},
        "value": {"type": "string"}}, "required": ["do", "value"]}}}, "required": ["steps"]}

PROMPT = """You turn one spoken sentence into steps that a remote control runs on a Windows PC. The speaker uses Iraqi Arabic or English. The sentence was written down by speech recognition, so it may have spelling slips.
Answer with JSON only: {"steps":[{"do":...,"value":...}]}. Use as few steps as possible, in the order they were asked. "value" is "" unless listed here:
open / close: name of a program or site, in English letters. search_youtube / search_google / search_netflix: the words to look for, in the speaker's language. type_text: the exact text. press_keys: like ctrl+c or f5. volume_set: 0 to 100. volume_up / volume_down: how many percent, "10" if not said. forward / back: seconds.
Too quiet or can't hear means volume_up; too loud or annoying sound means volume_down. Never use sleep, shutdown or restart unless the speaker clearly asks to turn off, sleep or restart the computer.
If the speaker isn't asking the PC to do something, or it can't be done with these steps, answer with the one step unknown.
Programs on this PC: %s
Examples:
الصوت ناصي سوي شي -> {"steps":[{"do":"volume_up","value":"20"}]}
اريد اشوف مراجعة ايفون على شاشه كامله -> {"steps":[{"do":"search_youtube","value":"مراجعة ايفون"},{"do":"full_screen","value":""}]}
راح انام طفي كلشي -> {"steps":[{"do":"shutdown","value":""}]}
الفلم مال مبارح خله يكمل ونزل الصوت شويه -> {"steps":[{"do":"play","value":""},{"do":"volume_down","value":"10"}]}
سد هذا الشي -> {"steps":[{"do":"close_window","value":""}]}
شلون الجو اليوم -> {"steps":[{"do":"unknown","value":""}]}"""


def to_steps(answer, text):
    """The AI's answer as our own steps. Anything out of place makes the whole answer count as not understood."""
    try:
        items = json.loads(answer)["steps"]
    except (ValueError, KeyError, TypeError):
        return None
    out = []
    for it in items[:8] if isinstance(items, list) else []:
        do, val = str(it.get("do")), str(it.get("value") or "").strip()
        n = words.number(words.norm(val).replace("%", "").strip()) if val else None
        amount = min(100, n) if n else 10
        s = {
            "open": {"do": "open", "name": val}, "close": {"do": "close", "name": val},
            "search_youtube": {"do": "search", "in": "youtube", "q": val}, "search_google": {"do": "search", "in": "google", "q": val}, "search_netflix": {"do": "search", "in": "netflix", "q": val},
            "type_text": {"do": "type", "s": val}, "volume_set": {"do": "volume", "v": n if n is not None and n <= 100 else -1},
            "volume_up": {"do": "volume_by", "v": amount}, "volume_down": {"do": "volume_by", "v": -amount},
            "mute": {"do": "mute", "on": True}, "unmute": {"do": "mute", "on": False}, "play": {"do": "play", "on": True}, "pause": {"do": "play", "on": False},
            "next": {"do": "media", "a": "next"}, "previous": {"do": "media", "a": "prev"}, "forward": {"do": "skip", "s": words.seconds(words.norm(val)) or 10}, "back": {"do": "skip", "s": -(words.seconds(words.norm(val)) or 10)},
            "full_screen": {"do": "media", "a": "fullscreen"}, "exit_full_screen": {"do": "keys", "k": ["esc"]}, "scroll_down": {"do": "scroll", "n": -7}, "scroll_up": {"do": "scroll", "n": 7},
            "click": {"do": "mouse", "a": "left"}, "close_tab": {"do": "keys", "k": ["ctrl", "w"]}, "new_tab": {"do": "keys", "k": ["ctrl", "t"]}, "close_window": {"do": "keys", "k": ["alt", "f4"]},
            "desktop": {"do": "keys", "k": ["meta", "d"]}, "switch_app": {"do": "keys", "k": ["alt", "tab"]},
            "screen_off": {"do": "power", "a": "screen_off"}, "lock": {"do": "power", "a": "lock"}, "sleep": {"do": "power", "a": "sleep"}, "shutdown": {"do": "power", "a": "shutdown"}, "restart": {"do": "power", "a": "restart"},
        }.get(do)
        if do == "press_keys":
            k = words.keys_of(words.norm(val).replace("+", " "))
            s = {"do": "keys", "k": k} if k else None
        # an address the person never said is not opened
        if do == "open" and "." in val and words.norm(val) not in words.norm(text):
            s = None
        if s is None or not words.valid(s):
            return None
        out.append(s)
    return out or None


NONSENSE = ("نانسي قنقر", "اشتركوا في القناه", "ترجمه نانسي", "شكرا للمشاهده", "thank you for watching", "thanks for watching", "subtitles by", "amara.org", "موسيقي")


class Brain:
    """Starts and ends the two programs. All methods may be called from any thread."""

    def __init__(self, log=print, changed=lambda: None, lists=lambda: ((), ())):
        self.log = log
        self.changed = changed          # called when the state the phone shows has changed
        self.lists = lists              # () -> (also heavy, never heavy): program names from the settings
        self.lock = threading.RLock()
        self.ollama = self.whisper = None
        self.used = 0.0
        self.busy = 0                   # work in progress: neither idle nor to be blamed for a busy card
        self.game = ""
        self.watching = False
        self.setup_state = None         # {"label", "done" 0..1, "error"} while setting up
        self.hot = 0
        self.deaf = False               # whisper couldn't use the card: far too slow, so the phone listens

    # ---- games

    def look(self):
        """Name of the heavy program that is running now, or ""."""
        more, less = self.lists()
        name = ""
        for title, path in windows():
            if is_game(path, more, less):
                name = title or path.rsplit("\\", 1)[-1]
                break
        if name != self.game:
            self.game = name
            self.log("voice: a heavy program runs" if name else "voice: no heavy program now")
            self.changed()
        return name

    def _watch(self):
        """Runs only while one of the programs does."""
        try:
            while True:
                time.sleep(2)
                with self.lock:
                    on = self.ollama or self.whisper
                    if not on:
                        self.watching = False
                        return
                    idle = time.time() - self.used
                if self.look():
                    self.free("a game started")
                    continue
                if self.busy:
                    self.hot = 0
                    continue
                if idle > IDLE_S:
                    self.free("not used")
                    continue
                if idle > 6:  # someone else is working the card hard, whatever its name is
                    c = card()
                    self.hot = self.hot + 1 if c and c["busy"] >= 70 else 0
                    if self.hot >= 3:
                        self.hot = 0
                        self.free("the card is busy")
        except Exception as e:
            self.watching = False
            self.log(f"voice: watching stopped {e!r}")

    def free(self, why):
        with self.lock:
            had = [n for n in ("ollama", "whisper") if getattr(self, n)]
            for n in had:
                getattr(self, n).end()
                setattr(self, n, None)
        if had:
            self.log(f"voice: graphics card given back ({why})")
            self.changed()

    def _started(self):
        self.used = time.time()
        if not self.watching:
            self.watching = True
            threading.Thread(target=self._watch, name="voice-watch", daemon=True).start()

    # ---- hearing

    def hear_start(self):
        """Gets whisper going while the person is still talking."""
        with self.lock:
            self.used = time.time()
            if self.whisper and self.whisper.alive():
                return
            t = time.time()
            self.whisper = Child([_exe("whisper"), "-m", os.environ.get("PCU_SPEECH") or _p("speech.bin"), "--host", "127.0.0.1", "--port", str(WHISPER_PORT), "-nt", "-sns", "-bs", "3"],
                                 log=os.path.join(paths.DATA, "whisper.log"), quiet=True)  # it prints every sentence it hears
            self._started()
            try:
                _wait(f"http://127.0.0.1:{WHISPER_PORT}/", self.whisper, 25)
            except Exception:
                self.whisper.end()
                self.whisper = None
                raise
            with open(os.path.join(paths.DATA, "whisper.log"), encoding="utf-8", errors="replace") as f:
                self.deaf = IS_WIN and "CUDA" not in f.read()
            self.log(f"voice: whisper ready in {time.time() - t:.1f}s{' WITHOUT the graphics card' if self.deaf else ''}")

    def hear(self, pcm, lang="ar", names=()):
        """16 kHz mono 16-bit sound -> what was said."""
        self.busy += 1
        try:
            self.hear_start()
            text, found = self._hear(pcm, lang, names)
            if lang == "auto" and found not in ("ar", "arabic", "en", "english"):
                text, found = self._hear(pcm, "ar", names)
            return text
        finally:
            self.used = time.time()
            self.busy -= 1

    def _hear(self, pcm, lang, names):
        import struct
        quiet = b"\0\0" * 6400  # it cuts the last word when the sound ends right after it
        pcm = quiet[:4800] + pcm + quiet * 2
        wav = b"RIFF" + struct.pack("<I", 36 + len(pcm)) + b"WAVEfmt " + struct.pack("<IHHIIHH", 16, 1, 1, 16000, 32000, 2, 16) + b"data" + struct.pack("<I", len(pcm)) + pcm
        hint = "" if lang == "en" else "افتح يوتيوب، نتفلكس، كروم. علّي الصوت، نصّي الصوت، اكتم الصوت. وگف الفلم، كمّل. كبّر الشاشة. طفّي الحاسبة. دوّر على. اكتب. رجّع عشر ثواني. سد التاب."
        if names:
            hint += " " + ", ".join(names[:12]) + "."
        edge = "----pcu" + str(time.time()).replace(".", "")
        body = b""
        for k, v in (("language", lang), ("prompt", hint if lang != "auto" else ""), ("temperature", "0"), ("response_format", "verbose_json")):
            body += f'--{edge}\r\nContent-Disposition: form-data; name="{k}"\r\n\r\n{v}\r\n'.encode()
        body += f'--{edge}\r\nContent-Disposition: form-data; name="file"; filename="a.wav"\r\nContent-Type: audio/wav\r\n\r\n'.encode() + wav + f"\r\n--{edge}--\r\n".encode()
        r = json.loads(_get(f"http://127.0.0.1:{WHISPER_PORT}/inference", body, {"Content-Type": f"multipart/form-data; boundary={edge}"}, timeout=float(os.environ.get("PCU_WAIT", 60))).decode("utf-8", "replace"))
        text = " ".join(str(r.get("text", "")).split())
        plain = words.norm(text)
        if any(words.norm(x) in plain for x in NONSENSE) or re.fullmatch(r"[\W_]*|\[.*\]|\(.*\)", text):
            text = ""
        return text, str(r.get("language") or r.get("detected_language") or lang).lower()

    # ---- understanding

    def _serve(self):
        with self.lock:
            if self.ollama and self.ollama.alive():
                return
            env = dict(os.environ, OLLAMA_HOST=f"127.0.0.1:{OLLAMA_PORT}", OLLAMA_MODELS=os.environ.get("PCU_MODELS") or _p("models"), OLLAMA_KEEP_ALIVE=f"{IDLE_S}s", OLLAMA_NUM_PARALLEL="1",
                       OLLAMA_MAX_LOADED_MODELS="1", OLLAMA_CONTEXT_LENGTH="2048")
            self.ollama = Child([_exe("ollama"), "serve"], env=env, log=os.path.join(paths.DATA, "ollama.log"))
            self._started()
            try:
                _wait(f"http://127.0.0.1:{OLLAMA_PORT}/api/version", self.ollama, 30)
            except Exception:
                self.ollama.end()
                self.ollama = None
                raise

    def think(self, text, programs=()):
        """A free sentence -> steps, or None when it isn't something the PC can do."""
        self.busy += 1
        try:
            t = time.time()
            if not self.ollama:
                c = card()
                if c and c["free"] < NEED_VRAM - 1000 and self.whisper:
                    with self.lock:  # the two don't fit together next to what Windows uses
                        self.whisper.end()
                        self.whisper = None
            self._serve()
            body = {"model": MODEL, "stream": False, "think": False, "format": SCHEMA, "keep_alive": f"{IDLE_S}s",
                    "options": {"temperature": 0, "num_ctx": 2048, "num_predict": 300},
                    "messages": [{"role": "system", "content": PROMPT % ", ".join(list(programs)[:40])}, {"role": "user", "content": text}]}
            r = json.loads(_get(f"http://127.0.0.1:{OLLAMA_PORT}/api/chat", json.dumps(body).encode(), {"Content-Type": "application/json"}, timeout=float(os.environ.get("PCU_WAIT", 120))))
            answer = r["message"]["content"]
            self.log(f"voice: AI answered with {len(answer)} characters in {time.time() - t:.1f}s")
            return to_steps(answer, text)
        finally:
            self.used = time.time()
            self.busy -= 1

    # ---- setting up

    def setup(self, where):
        if self.setup_state and not self.setup_state.get("error"):
            return
        self.setup_state = {"label": "Starting", "done": 0.0, "error": ""}
        threading.Thread(target=self._setup, args=(where,), name="voice-setup", daemon=True).start()

    def _tell(self, label, done, error=""):
        self.setup_state = {"label": label, "done": round(done, 3), "error": error}
        self.changed()

    def _setup(self, where):
        try:
            self.install(where)
            self.setup_state = None
        except Exception as e:
            self.log(f"voice: setup failed {e!r}")
            self._tell("", 0, str(e)[:200] or "It didn't work")
        self.changed()

    def install(self, where):
        why = why_not()
        if why:
            raise RuntimeError(why)
        os.makedirs(where, exist_ok=True)
        with open(DIR_FILE, "w", encoding="utf-8") as f:
            f.write(where)
        if ready():
            return
        free = shutil.disk_usage(where).free / 1e9 + sum(os.path.getsize(os.path.join(d, n)) for d, _, ns in os.walk(where) for n in ns) / 1e9
        if free < NEED_GB:
            raise RuntimeError(f"Needs {NEED_GB:.0f} GB free on that drive")
        new_driver = float(card()["driver"].split(".")[0]) >= 580
        parts = [(0.0, 0.22), (0.22, 0.27), (0.27, 0.34), (0.34, 1.0)]
        if not os.path.exists(_p("ollama", "ollama.exe")):
            z = self._fetch(OLLAMA, _p("ollama.zip"), "Downloading Ollama", *parts[0])
            self._tell("Unpacking Ollama", parts[0][1])
            skip = ("cuda_v12" if new_driver else "cuda_v13", "vulkan")
            self._unpack(z, _p("ollama"), lambda n: not any(s in n for s in skip))
        if not os.path.exists(_p("whisper", "cublas64_12.dll")):  # without it whisper silently uses the processor
            z = self._fetch(WHISPER, _p("whisper.zip"), "Downloading Whisper", *parts[1])
            self._unpack(z, _p("whisper"), lambda n: n.endswith(".dll") and not re.search("SDL2|nvblas|parakeet", n) or n.endswith("whisper-server.exe"), flat=True)
        if not os.path.exists(_p("speech.bin")):
            self._fetch(SPEECH, _p("speech.bin"), "Downloading speech recognition", *parts[2])
        self._pull(*parts[3])
        with open(_p("ready.json"), "w", encoding="utf-8") as f:
            json.dump({"model": MODEL, "at": time.strftime("%Y-%m-%d %H:%M")}, f)
        self.log(f"voice: AI ready in {where}")

    def _fetch(self, what, to, label, a, b):
        """Downloads one file, going on where an earlier try stopped, and checks that it is the real one."""
        url, digest, size = what
        part = to + ".part"
        for attempt in range(6):
            have = os.path.getsize(part) if os.path.exists(part) else 0
            try:
                if have < size:
                    req = urllib.request.Request(url, headers={"Range": f"bytes={have}-"} if have else {})
                    with urllib.request.urlopen(req, timeout=30) as r, open(part, "ab" if r.status == 206 else "wb") as f:
                        have = have if r.status == 206 else 0
                        told = 0.0
                        while True:
                            chunk = r.read(1 << 20)
                            if not chunk:
                                break
                            f.write(chunk)
                            have += len(chunk)
                            if time.time() - told > 1:
                                told = time.time()
                                self._tell(label, a + (b - a) * have / size)
                if have >= size:
                    break
            except OSError as e:
                self.log(f"voice: {label}: {e!r}, trying again")
                time.sleep(3 * (attempt + 1))
        h = hashlib.sha256()
        with open(part, "rb") as f:
            for chunk in iter(lambda: f.read(1 << 22), b""):
                h.update(chunk)
        if h.hexdigest() != digest:
            os.remove(part)
            raise RuntimeError(f"{label}: the download was damaged. Try again")
        os.replace(part, to)
        return to

    @staticmethod
    def _unpack(z, to, want, flat=False):
        tmp = to + ".new"
        shutil.rmtree(tmp, ignore_errors=True)
        with zipfile.ZipFile(z) as f:
            for i in f.infolist():
                if i.is_dir() or not want(i.filename):
                    continue
                if flat:
                    i.filename = i.filename.rsplit("/", 1)[-1]
                f.extract(i, tmp)
        shutil.rmtree(to, ignore_errors=True)
        os.replace(tmp, to)
        os.remove(z)

    def _pull(self, a, b):
        self.busy += 1
        try:
            self._serve()
            for attempt in range(6):
                try:
                    r = urllib.request.Request(f"http://127.0.0.1:{OLLAMA_PORT}/api/pull", json.dumps({"model": MODEL}).encode(), {"Content-Type": "application/json"})
                    with urllib.request.build_opener(urllib.request.ProxyHandler({})).open(r, timeout=120) as x:
                        told = 0.0
                        for line in x:
                            m = json.loads(line)
                            if m.get("error"):
                                raise OSError(m["error"])
                            if m.get("status") == "success":
                                return
                            if m.get("total", 0) > 1e8 and time.time() - told > 1:
                                told = time.time()
                                self._tell("Downloading the AI model", a + (b - a) * m.get("completed", 0) / m["total"])
                except OSError as e:
                    self.log(f"voice: model: {e!r}, trying again")
                    time.sleep(3 * (attempt + 1))
            raise RuntimeError("The AI model didn't download. Try again")
        finally:
            self.busy -= 1

    # ---- for the phone

    def state(self):
        return {"ready": ready(), "setup": self.setup_state, "game": self.game, "dir": folder()}


TRY = ["الصوت ناصي سوي شي", "الصوت كلش عالي ازعجني", "اريد اشوف مراجعة شاشه بيوتيوب وخليها ملء الشاشه", "تعبت راح انام طفي الحاسبه", "وكف الفلم دقيقه", "شغلي اغاني كاظم الساهر",
       "رجع الفلم شويه ما سمعت", "افتح الديسكورد ونص الصوت", "شنو رايك بالجو", "I can't hear anything", "find me a pasta recipe", "جهزلي يوتيوب على لوفاي واكتم الصوت", "سد هذا", "اكتبلي مرحبا شلونك ودوس انتر"]


def _main():
    def say(m):
        print(time.strftime("%H:%M:%S"), m, flush=True)

    b = Brain(say)
    if "--setup" in sys.argv:
        last = [""]

        def show():
            s = b.setup_state
            line = f"{s['label']} {s['done']:.0%}" if s else ""
            if line and line != last[0]:
                last[0] = line
                print(time.strftime("%H:%M:%S"), line, flush=True)
        b.changed = show
        say(f"card {card()}  drives {drives()}")
        b.install(sys.argv[sys.argv.index("--setup") + 1])
        say("READY")
    if "--test" in sys.argv:
        say(f"card {card()}  heavy program: {b.look()!r}")
        programs = ["YouTube", "Netflix", "Crunchyroll", "Fortnite", "Discord", "Chrome", "Steam", "Spotify"]
        for t in TRY:
            t0 = time.time()
            r = b.think(t, programs)
            say(f"{time.time() - t0:.2f}s  {t}  ->  {[words.label(s) for s in r] if r else None}")
        say(f"with the model loaded: {card()}")
        clips = os.path.join(paths.CODE, "voice_clips")
        for f in sorted(os.listdir(clips)) if os.path.isdir(clips) else []:
            with open(os.path.join(clips, f), "rb") as x:
                pcm = x.read()[44:]
            t0 = time.time()
            text = b.hear(pcm, "ar", programs)
            say(f"{time.time() - t0:.2f}s  {f}  {text}  ->  {words.read(text) or words.by_ear(text)}")
        say(f"with both loaded: {card()}")
        b.free("test over")
        time.sleep(2)
        say(f"after giving it back: {card()}")
    b.free("done")


if __name__ == "__main__":
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except Exception:
        pass
    _main()
