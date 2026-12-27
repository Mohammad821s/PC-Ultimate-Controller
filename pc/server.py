"""PC Ultimate Controller - Windows server.

Runs on the PC. The Android app connects to it over the local network and
sends mouse, keyboard, media and shortcut commands. The server sends back
what is currently playing (title, app, cover) for the phone's media controls.
"""
import asyncio
import base64
import contextlib
import hashlib
import ctypes
import faulthandler
import json
import os
import re
import secrets
import socket
import subprocess
import sys
import threading
import time
from ctypes import wintypes

import websockets

import cam
import health
import mic

VERSION = "dev"  # replaced with the build number by the release workflow
PORT = 8765         # not encrypted, for versions of the app before the encrypted connection
SECURE_PORT = 8768
DISCOVERY_PORT = 8766
INPUT_PORT = 8767  # fast UDP channel for pointer movement
HERE = os.path.dirname(os.path.abspath(__file__))
import paths  # noqa: E402

MIGRATED_FROM = paths.migrate_legacy()
CONFIG_PATH = os.path.join(paths.DATA, "config.json")
CREATE_NO_WINDOW = 0x08000000
LOG_PATH = os.path.join(paths.DATA, "server.log")


def log(msg):
    try:
        if os.path.exists(LOG_PATH) and os.path.getsize(LOG_PATH) > 200_000:
            os.remove(LOG_PATH)
        with open(LOG_PATH, "a", encoding="utf-8") as f:
            f.write(time.strftime("%H:%M:%S ") + str(msg) + "\n")
    except Exception:
        pass



def wipe_old_log(config, save):
    """Older versions wrote typed text into server.log and spoken text into whisper.log. Deleted once; the settings remember that it was done."""
    if config.get("log_wiped"):
        return False
    try:
        for old in (LOG_PATH, os.path.join(paths.DATA, "whisper.log")):
            if os.path.exists(old):
                os.remove(old)
    except OSError:
        return False  # in use: again at the next start
    config["log_wiped"] = True
    save()
    return True


def what(msg):
    """A message for the log: its type and length, never what is in it."""
    t = str(msg.get("t"))
    return f"{t if re.fullmatch(r'[a-z_]{1,30}', t) else 'unknown'} ({len(json.dumps(msg, ensure_ascii=False))} characters)"


DEFAULT_CONFIG = {
    "pin": "",
    "allow_unencrypted": True,  # false: only the encrypted connection, phones with an older app stay out
    "devices": [],
    "chrome_profile": "",
    "shortcuts": {
        "youtube": {"type": "chrome", "url": "https://www.youtube.com"},
        "netflix": {"type": "chrome", "url": "https://www.netflix.com"},
        "crunchyroll": {"type": "app", "name": "Crunchyroll"},
        "fortnite": {
            "type": "uri",
            "uri": "com.epicgames.launcher://apps/fn%3A4fe75bbc5a674f4f9b356b5c90567da5%3AFortnite?action=launch&silent=true",
        },
    },
}


# ---------------------------------------------------------------- config

def load_config():
    cfg = json.loads(json.dumps(DEFAULT_CONFIG))
    new_pin = False
    if os.path.exists(CONFIG_PATH):
        try:
            with open(CONFIG_PATH, encoding="utf-8") as f:
                user = json.load(f)
            cfg.update({k: v for k, v in user.items() if k != "shortcuts"})
            cfg["shortcuts"].update(user.get("shortcuts", {}))
        except Exception as e:
            print("config.json could not be read:", e)
    if not cfg.get("pin"):
        cfg["pin"] = "".join(secrets.choice("0123456789") for _ in range(6))
        new_pin = True
    with open(CONFIG_PATH, "w", encoding="utf-8") as f:
        json.dump(cfg, f, ensure_ascii=False, indent=2)
    return cfg, new_pin


CONFIG, NEW_PIN = load_config()


def save_config():
    with open(CONFIG_PATH, "w", encoding="utf-8") as f:
        json.dump(CONFIG, f, ensure_ascii=False, indent=2)


import library  # noqa: E402
import waker  # noqa: E402
import keys  # noqa: E402
import pins  # noqa: E402
import power  # noqa: E402
import secure  # noqa: E402
import clip  # noqa: E402
import transfer  # noqa: E402
import stream  # noqa: E402
import voice  # noqa: E402
import voice_words  # noqa: E402

IS_MAC = sys.platform == "darwin"
if IS_MAC:
    import macos  # noqa: E402
KEYBOARD = keys.Keyboard(keys.make_backend())

library.set_logger(lambda m: log(m))
SHORTCUTS = library.Shortcuts(CONFIG, save_config)


def local_ip():
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(("8.8.8.8", 80))
        return s.getsockname()[0]
    except Exception:
        return "127.0.0.1"
    finally:
        s.close()


def message_box(text, title="PC Ultimate Controller"):
    if IS_MAC:
        macos.message_box(text, title)
        return
    threading.Thread(
        target=lambda: ctypes.windll.user32.MessageBoxW(0, text, title, 0x40),
        daemon=True,
    ).start()


# ---------------------------------------------------------------- input (SendInput)

ULONG_PTR = ctypes.c_size_t


class MOUSEINPUT(ctypes.Structure):
    _fields_ = [("dx", wintypes.LONG), ("dy", wintypes.LONG), ("mouseData", wintypes.DWORD),
                ("dwFlags", wintypes.DWORD), ("time", wintypes.DWORD), ("dwExtraInfo", ULONG_PTR)]


class KEYBDINPUT(ctypes.Structure):
    _fields_ = [("wVk", wintypes.WORD), ("wScan", wintypes.WORD), ("dwFlags", wintypes.DWORD),
                ("time", wintypes.DWORD), ("dwExtraInfo", ULONG_PTR)]


class HARDWAREINPUT(ctypes.Structure):
    _fields_ = [("uMsg", wintypes.DWORD), ("wParamL", wintypes.WORD), ("wParamH", wintypes.WORD)]


class _INPUTUNION(ctypes.Union):
    _fields_ = [("mi", MOUSEINPUT), ("ki", KEYBDINPUT), ("hi", HARDWAREINPUT)]


class INPUT(ctypes.Structure):
    _fields_ = [("type", wintypes.DWORD), ("u", _INPUTUNION)]


INPUT_MOUSE, INPUT_KEYBOARD = 0, 1
MOUSE_MOVE, MOUSE_WHEEL, MOUSE_HWHEEL = 0x0001, 0x0800, 0x1000
BUTTONS = {"left": (0x0002, 0x0004), "right": (0x0008, 0x0010), "middle": (0x0020, 0x0040)}
KEYUP, UNICODE, EXTENDED = 0x0002, 0x0004, 0x0001

VK = {
    "enter": 0x0D, "backspace": 0x08, "esc": 0x1B, "space": 0x20, "tab": 0x09,
    "left": 0x25, "up": 0x26, "right": 0x27, "down": 0x28, "f": 0x46,
    "playpause": 0xB3, "next": 0xB0, "prev": 0xB1,
    "volup": 0xAF, "voldown": 0xAE, "mute": 0xAD,
}
EXTENDED_KEYS = {0x25, 0x26, 0x27, 0x28, 0xB3, 0xB0, 0xB1, 0xAF, 0xAE, 0xAD}

if sys.platform == "win32":
    _user32 = ctypes.WinDLL("user32", use_last_error=True)
    _send_input = _user32.SendInput
    _send_input.argtypes = (wintypes.UINT, ctypes.POINTER(INPUT), ctypes.c_int)
    _send_input.restype = wintypes.UINT
    _user32.mouse_event.argtypes = (wintypes.DWORD, wintypes.DWORD, wintypes.DWORD, wintypes.DWORD, ULONG_PTR)
    _user32.keybd_event.argtypes = (wintypes.BYTE, wintypes.BYTE, wintypes.DWORD, ULONG_PTR)
    _user32.FindWindowW.restype = wintypes.HWND
    _user32.FindWindowW.argtypes = (wintypes.LPCWSTR, wintypes.LPCWSTR)
    _user32.GetForegroundWindow.restype = wintypes.HWND
    _user32.SendMessageW.argtypes = (wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM)
    _user32.PostMessageW.argtypes = (wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM)
    _user32.GetGUIThreadInfo.argtypes = (wintypes.DWORD, ctypes.c_void_p)
    _user32.GetClassNameW.argtypes = (wintypes.HWND, wintypes.LPWSTR, ctypes.c_int)
    _user32.WindowFromPoint.argtypes = (wintypes.POINT,)
    _user32.WindowFromPoint.restype = wintypes.HWND
    _user32.GetAncestor.argtypes = (wintypes.HWND, wintypes.UINT)
    _user32.GetAncestor.restype = wintypes.HWND
    _user32.MapVirtualKeyW.argtypes = (wintypes.UINT, wintypes.UINT)
    _user32.MapVirtualKeyW.restype = wintypes.UINT
    _user32.GetShellWindow.restype = wintypes.HWND
    _user32.SwitchToThisWindow.argtypes = (wintypes.HWND, wintypes.BOOL)
    _user32.GetCursorPos.argtypes = (ctypes.POINTER(wintypes.POINT),)
else:
    _user32 = _send_input = None


def _legacy(i):
    """Fallback through the older mouse_event/keybd_event APIs."""
    if i.type == INPUT_MOUSE:
        m = i.u.mi
        _user32.mouse_event(m.dwFlags, m.dx & 0xFFFFFFFF, m.dy & 0xFFFFFFFF, m.mouseData, 0)
    else:
        k = i.u.ki
        if k.dwFlags & UNICODE:
            return
        _user32.keybd_event(k.wVk & 0xFF, 0, k.dwFlags, 0)


def _raw_send(inputs):
    arr = (INPUT * len(inputs))(*inputs)
    return _send_input(len(inputs), arr, ctypes.sizeof(INPUT))


def _send(*inputs):
    if not _send_input:
        return 0
    n = _raw_send(inputs)
    if n != len(inputs):
        for i in inputs[n:]:
            _legacy(i)
    return n


def _mouse(flags, dx=0, dy=0, data=0):
    i = INPUT(type=INPUT_MOUSE)
    i.u.mi = MOUSEINPUT(dx, dy, data & 0xFFFFFFFF, flags, 0, 0)
    return i


def _key(vk=0, scan=0, flags=0):
    i = INPUT(type=INPUT_KEYBOARD)
    i.u.ki = KEYBDINPUT(vk, scan, flags, 0, 0)
    return i


def mouse_move(dx, dy):
    if IS_MAC:
        macos.mouse_move(int(dx), int(dy))
        return
    _send(_mouse(MOUSE_MOVE, int(dx), int(dy)))


TASKBAR_CLASSES = {"Shell_TrayWnd", "Shell_SecondaryTrayWnd", "NotifyIconOverflowWindow",
                   "TopLevelWindowForOverflowXamlIsland"}

import queue
import threading as _threading

_uia_jobs = queue.Queue()
_uia_ready = _threading.Event()
_uia_ok = False


def _uia_worker():
    """UI Automation and other COM work (volume) happens on this one thread, which owns its own COM apartment."""
    global _uia_ok
    auto = None
    try:
        import comtypes
        comtypes.CoInitialize()
    except Exception:
        pass
    try:
        import uiautomation as auto
        init = auto.UIAutomationInitializerInThread()
        init.__enter__()
        auto.ControlFromPoint(1, 1)  # warm up: the first call is slow
        _uia_ok = True
    except Exception as e:
        log(f"uiautomation unavailable: {e}")
        auto = None
    _uia_ready.set()
    while True:
        fn, done, result = _uia_jobs.get()
        try:
            result.append(fn(auto))
        except Exception as e:
            log(f"COM job error: {e}")
            result.append(None)
        done.set()


def run_com(fn, timeout=10):
    """Runs fn(auto) on the COM thread and returns its result (None on timeout)."""
    _uia_ready.wait(10)
    done, result = _threading.Event(), []
    _uia_jobs.put((fn, done, result))
    if not done.wait(timeout):
        log("COM job timed out")
        return None
    return result[0]


_threading.Thread(target=_uia_worker, daemon=True).start()


def _root_class_at_cursor():
    pt = wintypes.POINT()
    _user32.GetCursorPos(ctypes.byref(pt))
    hwnd = _user32.WindowFromPoint(pt)
    root = _user32.GetAncestor(hwnd, 2) if hwnd else None
    buf = ctypes.create_unicode_buffer(128)
    if root:
        _user32.GetClassNameW(root, buf, 128)
    return buf.value, pt


def _invoke_with(auto, pt):
    ctl = auto.ControlFromPoint(pt.x, pt.y)
    for _ in range(4):
        if ctl is None:
            break
        for how in ("invoke", "toggle", "expand", "legacy"):
            try:
                if how == "invoke":
                    ctl.GetInvokePattern().Invoke()
                elif how == "toggle":
                    ctl.GetTogglePattern().Toggle()
                elif how == "expand":
                    ctl.GetExpandCollapsePattern().Expand()
                else:
                    ctl.GetLegacyIAccessiblePattern().DoDefaultAction()
                log(f"taskbar {how}")
                return True
            except Exception:
                continue
        ctl = ctl.GetParentControl()
    log("taskbar: nothing to activate under the pointer")
    return False


def invoke_at(pt):
    """Activates the taskbar item under the pointer without a simulated click.
    Simulated clicks on the taskbar make Windows block all further simulated input."""
    _uia_ready.wait(10)
    if not _uia_ok:
        log("taskbar click skipped (uiautomation not available)")
        return False
    return bool(run_com(lambda auto: _invoke_with(auto, pt)))


def mouse_click(button):
    if IS_MAC:
        macos.mouse_click(button)
        return
    if not _user32:
        return
    # Plain clicks work on the taskbar too now (the special UI Automation path was only needed
    # while 360 Total Security blocked simulated input after a taskbar click; tested 2026-11-27).
    # mouse_event is accepted on this PC where SendInput button events are rejected
    down, up = BUTTONS.get(button, BUTTONS["left"])
    _user32.mouse_event(down, 0, 0, 0, 0)
    time.sleep(0.03)
    _user32.mouse_event(up, 0, 0, 0, 0)


def mouse_button(button, pressed):
    if IS_MAC:
        macos.mouse_button(button, pressed)
        return
    down, up = BUTTONS.get(button, BUTTONS["left"])
    if _user32:
        _user32.mouse_event(down if pressed else up, 0, 0, 0, 0)


def mouse_scroll(steps, horizontal=False):
    if IS_MAC:
        macos.mouse_scroll(steps, horizontal)
        return
    _send(_mouse(MOUSE_HWHEEL if horizontal else MOUSE_WHEEL, data=int(steps) * 120))


def press_key(name):
    if IS_MAC:
        if not macos.media_key(name):
            KEYBOARD.tap(name)
        return
    vk = VK.get(name)
    if vk is None:
        return
    ext = EXTENDED if vk in EXTENDED_KEYS else 0
    if not _user32:
        return
    scan = _user32.MapVirtualKeyW(vk, 0) & 0xFF
    if _raw_send([_key(vk, scan, ext)]) == 0:
        post_key(vk)
        return
    time.sleep(0.02)
    _raw_send([_key(vk, scan, ext | KEYUP)])


WM_APPCOMMAND = 0x0319
APPCOMMANDS = {"mute": 8, "voldown": 9, "volup": 10, "next": 11, "prev": 12, "playpause": 14}


def app_command(name):
    """Media/volume through WM_APPCOMMAND to the taskbar: no simulated key press needed."""
    cmd = APPCOMMANDS.get(name)
    if cmd is None or not _user32:
        return False
    hwnd = _user32.FindWindowW("Shell_TrayWnd", None)
    if not hwnd:
        return False
    _user32.SendMessageW(hwnd, WM_APPCOMMAND, hwnd, cmd << 16)
    return True


PLAYER_CLASSES = {"Chrome_WidgetWin_1", "ApplicationFrameWindow", "MozillaWindowClass", "Windows.UI.Core.CoreWindow"}


def player_windows(limit=4):
    """Foreground window first, then other visible browser/app windows, top to bottom."""
    out = []
    fg = _user32.GetForegroundWindow()
    if fg:
        out.append(fg)
    buf = ctypes.create_unicode_buffer(64)

    @ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)
    def cb(h, _):
        if len(out) >= limit:
            return False
        if h != fg and _user32.IsWindowVisible(h) and not _user32.IsIconic(h):
            _user32.GetClassNameW(h, buf, 64)
            if buf.value in PLAYER_CLASSES and _user32.GetWindowTextLengthW(h) > 0:
                out.append(h)
        return True

    _user32.EnumWindows(cb, 0)
    return out


def key_combo(mod_vk, vk):
    """Shift/Ctrl + key through keybd_event (works where SendInput is blocked on this PC)."""
    kb = _user32.keybd_event
    kb(mod_vk, 0, 0, 0)
    kb(vk, 0, 0, 0)
    time.sleep(0.03)
    kb(vk, 0, 2, 0)
    kb(mod_vk, 0, 2, 0)


WM_INPUTLANGCHANGEREQUEST, HKL_NEXT = 0x0050, 1


def current_language():
    """Short name of the keyboard language of the window in front, like EN or AR."""
    if IS_MAC or not _user32:
        return ""
    try:
        u, k = _user32, ctypes.windll.kernel32
        u.GetWindowThreadProcessId.argtypes = (wintypes.HWND, ctypes.c_void_p)
        u.GetWindowThreadProcessId.restype = wintypes.DWORD
        u.GetKeyboardLayout.argtypes = (wintypes.DWORD,)
        u.GetKeyboardLayout.restype = ctypes.c_void_p
        hkl = u.GetKeyboardLayout(u.GetWindowThreadProcessId(u.GetForegroundWindow(), None)) or 0
        buf = ctypes.create_unicode_buffer(85)
        k.LCIDToLocaleName(wintypes.DWORD(hkl & 0xFFFF), buf, 85, 0)
        return buf.value.split("-")[0].upper()
    except Exception as e:
        log(f"language read failed: {e!r}")
        return ""


def switch_language():
    """Next keyboard language, like Win+Space. Windows ignores a simulated Win+Space,
    so the window in front is asked to change its language directly."""
    if IS_MAC:
        KEYBOARD.combo(["ctrl", "space"])
        return ""
    before = current_language()
    target = _user32.GetForegroundWindow()
    if target:
        _user32.PostMessageW(target, WM_INPUTLANGCHANGEREQUEST, 0, HKL_NEXT)
    for _ in range(10):
        time.sleep(0.05)
        now = current_language()
        if now != before:
            break
    log(f"language {before} -> {now}")
    return now


def window_title(hwnd):
    buf = ctypes.create_unicode_buffer(256)
    _user32.GetWindowTextW(hwnd, buf, 256)
    return buf.value


def skip_episode(which):
    """Next/previous episode for players that don't expose it to Windows (Crunchyroll, Netflix, YouTube in a browser)."""
    fg = _user32.GetForegroundWindow()
    title = window_title(fg).lower() if fg else ""
    if "youtube" in title:
        key_combo(0x10, 0x4E if which == "next" else 0x50)  # Shift+N / Shift+P
        log(f"skip {which}: youtube shortcut")
        return True
    cls = ctypes.create_unicode_buffer(64)
    if fg:
        _user32.GetClassNameW(fg, cls, 64)
    if cls.value not in PLAYER_CLASSES:
        log(f"skip {which}: foreground is not a player ({cls.value})")
        return False
    t0 = time.time()
    name = run_com(lambda auto: library.press_skip_button(auto, which, [fg]), 5)
    log(f"skip {which}: button {name!r} in {time.time() - t0:.2f}s")
    return bool(name)


async def media_session_command(name):
    """Play/pause/next/previous on the current media session (Spotify, Chrome...)."""
    if MediaManager is None:
        return False
    try:
        mgr = await MediaManager.request_async()
        s = mgr.get_current_session()
        if s is None:
            return False
        if name == "playpause":
            return bool(await s.try_toggle_play_pause_async())
        controls = s.get_playback_info().controls
        if name == "next":
            return bool(controls.is_next_enabled) and bool(await s.try_skip_next_async())
        if name == "prev":
            return bool(controls.is_previous_enabled) and bool(await s.try_skip_previous_async())
    except Exception as e:
        log(f"media session error {e}")
    return False


class GUITHREADINFO(ctypes.Structure):
    _fields_ = [("cbSize", wintypes.DWORD), ("flags", wintypes.DWORD), ("hwndActive", wintypes.HWND),
                ("hwndFocus", wintypes.HWND), ("hwndCapture", wintypes.HWND), ("hwndMenuOwner", wintypes.HWND),
                ("hwndMoveSize", wintypes.HWND), ("hwndCaret", wintypes.HWND), ("rcCaret", wintypes.RECT)]


WM_KEYDOWN, WM_KEYUP, WM_CHAR = 0x0100, 0x0101, 0x0102


def focus_window():
    info = GUITHREADINFO(cbSize=ctypes.sizeof(GUITHREADINFO))
    if _user32.GetGUIThreadInfo(0, ctypes.byref(info)) and (info.hwndFocus or info.hwndActive):
        return info.hwndFocus or info.hwndActive
    return _user32.GetForegroundWindow()


def _key_lparam(vk, up):
    scan = _user32.MapVirtualKeyW(vk, 0) & 0xFF
    lp = 1 | (scan << 16)
    if vk in EXTENDED_KEYS:
        lp |= 1 << 24
    if up:
        lp |= (1 << 30) | (1 << 31)
    return lp


def post_key(vk):
    """Key press posted straight to the focused window (used where simulated input is blocked)."""
    target = focus_window()
    if not target:
        return
    _user32.PostMessageW(target, WM_KEYDOWN, vk, _key_lparam(vk, False))
    _user32.PostMessageW(target, WM_KEYUP, vk, _key_lparam(vk, True) & 0xFFFFFFFF)


def _class_name(hwnd):
    buf = ctypes.create_unicode_buffer(128)
    _user32.GetClassNameW(hwnd, buf, 128)
    return buf.value


def post_text(text):
    """Characters posted straight to the focused control."""
    target = focus_window()
    if not target:
        return
    for ch in text:
        if ch == "\n":
            post_key(VK["enter"])
        else:
            for unit in range(0, len(ch.encode("utf-16-le")), 2):
                code = int.from_bytes(ch.encode("utf-16-le")[unit:unit + 2], "little")
                _user32.PostMessageW(target, WM_CHAR, code, 1)


def type_text(text):
    if IS_MAC:
        macos.type_text(text)
        return
    data = text.encode("utf-16-le")
    events = []
    for i in range(0, len(data), 2):
        unit = int.from_bytes(data[i:i + 2], "little")
        if unit == 10:  # newline -> Enter
            events += [_key(VK["enter"]), _key(VK["enter"], 0, KEYUP)]
            continue
        events += [_key(0, unit, UNICODE), _key(0, unit, UNICODE | KEYUP)]
    if events and _raw_send(events) == 0:
        post_text(text)


# ---------------------------------------------------------------- shortcuts

def chrome_path():
    try:
        import winreg
        for root in (winreg.HKEY_CURRENT_USER, winreg.HKEY_LOCAL_MACHINE):
            try:
                with winreg.OpenKey(root, r"SOFTWARE\Microsoft\Windows\CurrentVersion\App Paths\chrome.exe") as k:
                    p = winreg.QueryValue(k, None)
                    if p and os.path.exists(p):
                        return p
            except OSError:
                pass
    except ImportError:
        pass
    for p in (r"C:\Program Files\Google\Chrome\Application\chrome.exe",
              r"C:\Program Files (x86)\Google\Chrome\Application\chrome.exe"):
        if os.path.exists(p):
            return p
    return None


def chrome_profile_dir(name):
    if not name:
        return None
    try:
        path = os.path.join(os.environ["LOCALAPPDATA"], "Google", "Chrome", "User Data", "Local State")
        with open(path, encoding="utf-8") as f:
            cache = json.load(f)["profile"]["info_cache"]
        for folder, info in cache.items():
            if folder.lower() == name.lower() or info.get("name", "").strip().lower() == name.lower():
                return folder
    except Exception:
        pass
    return None


_app_ids = {}


def launch_store_app(name):
    app_id = _app_ids.get(name)
    if not app_id:
        safe = name.replace("'", "")
        ps = f"(Get-StartApps | Where-Object {{ $_.Name -like '*{safe}*' }} | Select-Object -First 1).AppID"
        out = subprocess.run(["powershell", "-NoProfile", "-Command", ps],
                             capture_output=True, text=True, creationflags=CREATE_NO_WINDOW)
        app_id = out.stdout.strip()
        if app_id:
            _app_ids[name] = app_id
    if app_id:
        subprocess.Popen(["explorer.exe", f"shell:AppsFolder\\{app_id}"])
    else:
        print("App not found:", name)


def run_shortcut(sid):
    sc = SHORTCUTS.get(sid)
    if not sc:
        log("unknown shortcut")
        return
    library.run(sc)


# ---------------------------------------------------------------- now playing (optional)

MediaManager = DataReader = None
try:
    from winrt.windows.media.control import GlobalSystemMediaTransportControlsSessionManager as MediaManager
    from winrt.windows.storage.streams import DataReader
except Exception:
    try:
        from winsdk.windows.media.control import GlobalSystemMediaTransportControlsSessionManager as MediaManager
        from winsdk.windows.storage.streams import DataReader
    except Exception:
        MediaManager = None


def app_label(aumid):
    a = (aumid or "").lower()
    for key, label in (("chrome", "Chrome"), ("crunchyroll", "Crunchyroll"), ("netflix", "Netflix"),
                       ("spotify", "Spotify"), ("msedge", "Edge"), ("firefox", "Firefox"), ("vlc", "VLC")):
        if key in a:
            return label
    return (aumid or "").split("!")[0].split("\\")[-1].replace(".exe", "")


async def read_thumbnail(ref):
    try:
        stream = await ref.open_read_async()
        size = int(stream.size)
        if size <= 0 or size > 500_000:
            return ""
        reader = DataReader(stream.get_input_stream_at(0))
        await reader.load_async(size)
        buf = bytearray(size)
        reader.read_bytes(buf)
        return base64.b64encode(bytes(buf)).decode()
    except Exception:
        return ""


async def get_media():
    if MediaManager is None:
        return {"has": False}
    try:
        mgr = await MediaManager.request_async()
        s = mgr.get_current_session()
        if s is None:
            return {"has": False}
        props = await s.try_get_media_properties_async()
        playing = int(s.get_playback_info().playback_status) == 4
        state = {
            "has": True,
            "title": props.title or "",
            "artist": props.artist or "",
            "app": app_label(s.source_app_user_model_id),
            "playing": playing,
        }
        state["_thumbref"] = props.thumbnail
        return state
    except Exception:
        return {"has": False}


# ---------------------------------------------------------------- networking

clients = set()
authed_ips = {}  # ip -> number of open connections; only these may use the UDP input channel
last_media = {"has": False}
last_volume = None
last_thumb_key = None
last_thumb = ""


async def broadcast(msg):
    data = json.dumps(msg, ensure_ascii=False)
    for ws in list(clients):
        try:
            await ws.send(data)
        except Exception:
            clients.discard(ws)


def public_media(m, with_thumb):
    out = {k: v for k, v in m.items() if not k.startswith("_")}
    out["t"] = "media"
    if with_thumb:
        out["thumb"] = last_thumb
    return out


def volume_msg():
    v = last_volume
    return {"t": "volume", "v": v[0], "muted": v[1]} if v else {"t": "volume", "v": None}


async def media_watcher():
    global last_media, last_thumb_key, last_thumb, last_volume
    loop = asyncio.get_running_loop()
    while True:
        await asyncio.sleep(1.0)
        if not clients:
            continue
        if IS_MAC:
            vol = await loop.run_in_executor(None, macos.get_volume)
        else:
            vol = await loop.run_in_executor(None, run_com, lambda auto: library.get_volume(), 5)
        if vol is not None:
            vol = (round(vol[0], 3), vol[1])
        if vol != last_volume:
            last_volume = vol
            await broadcast(volume_msg())
        m = await get_media()
        key = (m.get("title"), m.get("app"))
        new_thumb = False
        if m.get("has") and key != last_thumb_key:
            last_thumb_key = key
            ref = m.get("_thumbref")
            last_thumb = await read_thumbnail(ref) if ref is not None else ""
            new_thumb = True
        if public_media(m, False) != public_media(last_media, False) or new_thumb:
            last_media = m
            await broadcast(public_media(m, new_thumb))


async def handle(msg):
    t = msg.get("t")
    loop = asyncio.get_running_loop()
    if str(t).startswith("voice"):
        return await voice_desk().handle(msg)
    if t != "move":
        log(f"cmd {what(msg)}")
    if t == "move":
        mouse_move(msg.get("dx", 0), msg.get("dy", 0))
    elif t == "click":
        await loop.run_in_executor(None, mouse_click, msg.get("b", "left"))
    elif t == "button":
        mouse_button(msg.get("b", "left"), bool(msg.get("down")))
    elif t == "center":
        center_pointer()
    elif t == "scroll":
        mouse_scroll(msg.get("n", 0), bool(msg.get("h")))
    elif t == "key":
        press_key(msg.get("k", ""))
    elif t == "kdown":
        KEYBOARD.down(msg.get("k", ""))
    elif t == "kup":
        KEYBOARD.up(msg.get("k", ""))
    elif t == "combo":
        await loop.run_in_executor(None, KEYBOARD.combo, list(msg.get("k") or []))
    elif t == "release_all":
        KEYBOARD.release_all()
    elif t == "lang":
        return {"t": "lang", "name": await loop.run_in_executor(None, switch_language)}
    elif t == "text":
        type_text(msg.get("s", ""))
    elif t == "media":
        a = msg.get("a", "")
        if IS_MAC:
            press_key("f" if a == "fullscreen" else a)
        elif a in ("playpause", "next", "prev") and await media_session_command(a):
            pass
        elif a in ("next", "prev") and await loop.run_in_executor(None, skip_episode, a):
            pass
        elif a in APPCOMMANDS and app_command(a):
            pass
        else:
            press_key("f" if a == "fullscreen" else a)
    elif t == "shortcut":
        await loop.run_in_executor(None, run_shortcut, msg.get("id", ""))
    elif t == "volume":
        global last_volume
        level = float(msg.get("v", 0))
        if IS_MAC:
            await loop.run_in_executor(None, macos.set_volume, level)
        else:
            await loop.run_in_executor(None, run_com, lambda auto: library.set_volume(level), 5)
        last_volume = (round(level, 3), False)
    elif t == "list_shortcuts":
        return {"t": "shortcuts", "items": await loop.run_in_executor(None, SHORTCUTS.public_list)}
    elif t == "list_apps":
        return {"t": "apps", "items": await loop.run_in_executor(None, library.list_apps, bool(msg.get("refresh")))}
    elif t == "list_browsers":
        return {"t": "browsers", "items": await loop.run_in_executor(None, library.list_browsers)}
    elif t == "save_shortcut":
        sid = await loop.run_in_executor(None, SHORTCUTS.save, dict(msg.get("item") or {}))
        await broadcast({"t": "shortcuts", "items": await loop.run_in_executor(None, SHORTCUTS.public_list)})
        return {"t": "saved", "id": sid}
    elif t == "delete_shortcut":
        await loop.run_in_executor(None, SHORTCUTS.delete, msg.get("id", ""))
        await broadcast({"t": "shortcuts", "items": await loop.run_in_executor(None, SHORTCUTS.public_list)})
    elif t == "reorder_shortcuts":
        await loop.run_in_executor(None, SHORTCUTS.reorder, list(msg.get("ids") or []))
        await broadcast({"t": "shortcuts", "items": await loop.run_in_executor(None, SHORTCUTS.public_list)})
    elif t == "test_shortcut":
        await loop.run_in_executor(None, library.run, dict(msg.get("item") or {}))
    elif t == "power":
        a = str(msg.get("a", ""))
        if a == "sleep":
            # answer first: once the PC sleeps the reply can't leave
            loop.call_later(1.0, lambda: loop.run_in_executor(None, power.run, a))
            return {"t": "power", "a": a, "ok": True, "error": "", "in": 0}
        try:
            ok, error, wait = await loop.run_in_executor(None, power.run, a)
        except Exception as e:
            ok, error, wait = False, str(e)[:200], 0
        log(f"power {a}: ok={ok} {error}")
        return {"t": "power", "a": a, "ok": ok, "error": error, "in": wait}
    elif t == "clip":
        return await phone_text(msg)
    elif t == "paste":
        await loop.run_in_executor(None, press_paste)
    elif t == "stream_info":
        return {"t": "stream_info", **await loop.run_in_executor(None, stream.info, local_ip())}
    elif t == "stream_pair":
        # takes a while (Sunshine, maybe a password box): the phone's other messages don't wait for it
        asyncio.create_task(stream_pair(msg))
    elif t == "waker_link":
        return await waker_link()
    elif t == "waker_unlink":
        return await waker_unlink()
    elif t == "waker_state":
        return {"t": "waker_state", "linked": bool(CONFIG.get("waker")), "online": waker_online}


stream_lock_pair = threading.Lock()


async def stream_pair(msg):
    """A paired phone or tablet wants to play: gives Sunshine the PIN it made."""
    loop = asyncio.get_running_loop()
    name = str(msg.get("name", ""))

    def work():
        if not stream_lock_pair.acquire(blocking=False):
            return "busy"
        try:
            def asking():
                asyncio.run_coroutine_threadsafe(broadcast({"t": "stream_pair", "name": name, "ask": True}), loop)
            return stream.pair(CONFIG, save_config, name, str(msg.get("device", ""))[:60] or "Phone",
                               str(msg.get("pin", "")), log, asking)
        except Exception as e:
            log(f"stream pairing: {e!r}")
            return "off"
        finally:
            stream_lock_pair.release()

    why = await loop.run_in_executor(None, work)
    log(f"stream pairing: {why or 'ok'}")
    await broadcast({"t": "stream_pair", "name": name, "ok": not why, "error": why})


# ---------------------------------------------------------------- pairing (approve the phone on the PC)

MB_YESNO, MB_ICONQUESTION, MB_TOPMOST, MB_SETFOREGROUND, MB_SYSTEMMODAL = 0x4, 0x20, 0x40000, 0x10000, 0x1000
IDYES = 6
PAIR_TIMEOUT_S = 60
pair_pending = {}  # token hash -> Future[bool]


def token_hash(token):
    return hashlib.sha256(str(token).encode("utf-8")).hexdigest()


def known_device(th):
    return next((d for d in CONFIG.get("devices", []) if d.get("token") == th), None)


def add_device(th, name, lan=""):
    devices = [d for d in CONFIG.get("devices", []) if d.get("token") != th]
    devices.append({"token": th, "name": name[:60], "added": time.strftime("%Y-%m-%d %H:%M"), **({"lan": lan} if lan else {})})
    CONFIG["devices"] = devices
    save_config()
    schedule_waker_sync()


# ---------------------------------------------------------------- PC Waker (turn the PC on from anywhere)

waker_online = False


def schedule_waker_sync():
    try:
        asyncio.get_running_loop().create_task(waker_sync())
    except RuntimeError:
        pass


async def waker_sync():
    """Tells the relay which phones may wake this PC (hashes only) and the MAC to wake."""
    w = CONFIG.get("waker")
    if not w or remote_agent is None:
        return
    await remote_agent.send_relay({"t": "waker_set", "key_hash": hashlib.sha256(w["key"].encode()).hexdigest(),
                                   "phones": [d["token"] for d in CONFIG.get("devices", []) if d.get("token")],
                                   "mac": w.get("mac", "")})


async def on_relay_message(m):
    global waker_online
    if m.get("t") == "waker_state":
        waker_online = bool(m.get("waker_online"))
        await broadcast({"t": "waker_state", "linked": bool(CONFIG.get("waker")), "online": waker_online})


async def waker_link():
    if remote_agent is None:
        return {"t": "waker_link", "ok": False, "error": "Remote access is off on this PC"}
    loop = asyncio.get_running_loop()
    found = await loop.run_in_executor(None, waker.discover)
    if not found:
        return {"t": "waker_link", "ok": False, "error": "No PC Waker found on the home network. Is it plugged in and on Wi-Fi?"}
    old = CONFIG.get("waker") or {}
    # prefer one that is not linked yet, else the one this PC linked before
    found.sort(key=lambda f: (f[1].get("linked", False), f[0] != old.get("ip")))
    ip, info = found[0]
    mac = await loop.run_in_executor(None, waker.pc_mac) or old.get("mac", "")
    if not mac:
        return {"t": "waker_link", "ok": False, "error": "Couldn't read this PC's network card address"}
    ident = remote_identity()
    host = relay_url().split("://", 1)[-1].split("/", 1)[0]
    key = waker.new_key()
    try:
        await loop.run_in_executor(None, waker.link, ip, {"host": host, "room": ident["id"], "key": key, "mac": mac,
                                                          "old_key": old.get("key", "")})
    except Exception as e:
        log(f"waker link failed: {e!r}")
        return {"t": "waker_link", "ok": False, "error": "The PC Waker refused the link (it may belong to another PC; hold its BOOT button 6 s to reset it)"}
    CONFIG["waker"] = {"key": key, "mac": mac, "ip": ip, "id": info.get("id", ""), "linked": time.strftime("%Y-%m-%d %H:%M")}
    save_config()
    await waker_sync()
    log(f"waker linked at {ip}")
    return {"t": "waker_link", "ok": True, "mac": mac}


async def waker_unlink():
    if CONFIG.pop("waker", None) is not None:
        save_config()
    if remote_agent is not None:
        await remote_agent.send_relay({"t": "waker_set", "key_hash": None})
    return {"t": "waker_link", "ok": True, "removed": True}


def ask_approval(name, ip, code=""):
    """Blocking Yes/No box on the PC; closes itself after PAIR_TIMEOUT_S (counts as No)."""
    only = f"The phone must show this code too:   {code}\n\nChoose Yes only if both are the same." if code else ""
    if IS_MAC:
        return macos.ask_yes_no(f'"{name}" wants to control this Mac.\n\nPhone address: {ip}\n\n'
                                + (only or "Allow it only if this is your phone."),
                                "PC Ultimate Controller - new phone", PAIR_TIMEOUT_S)
    text = (f'"{name}" wants to control this PC.\n\nPhone address: {ip}\n\n'
            + (only or "Allow it? Choose Yes only if this is your phone."))
    flags = MB_YESNO | MB_ICONQUESTION | MB_TOPMOST | MB_SETFOREGROUND | MB_SYSTEMMODAL
    try:
        fn = ctypes.windll.user32.MessageBoxTimeoutW
        fn.argtypes = [wintypes.HWND, wintypes.LPCWSTR, wintypes.LPCWSTR, wintypes.UINT, wintypes.WORD, wintypes.DWORD]
        r = fn(None, text, "PC Ultimate Controller - new phone", flags, 0, PAIR_TIMEOUT_S * 1000)
    except Exception:
        r = ctypes.windll.user32.MessageBoxW(None, text, "PC Ultimate Controller - new phone", flags)
    return r == IDYES


pin_guard = pins.PinGuard()


async def authorize(ws, first, peer):
    """Returns (ok, reason). Accepts a paired phone's token, or the old PIN, or asks on the PC."""
    if first.get("t") != "auth":
        return False, "bad_request"
    token = str(first.get("token") or "")
    name = str(first.get("device") or "Phone").strip() or "Phone"
    th = token_hash(token) if token else ""
    pin = str(first.get("pin") or "")
    if th and known_device(th):
        return True, ""  # a paired phone, whatever happens with PINs
    if pin:
        if not pin_guard.allowed(peer):
            return False, "locked"
        if secrets.compare_digest(pin.encode(), str(CONFIG.get("pin")).encode()):
            pin_guard.passed(peer)
            if th:
                add_device(th, name)
            return True, ""
        pin_guard.failed(peer)
    if not token:
        return False, "wrong_pin" if pin else "not_paired"
    reason = await request_pairing(th, name, peer,
                                   lambda: ws.send(json.dumps({"t": "pair_wait", "timeout": PAIR_TIMEOUT_S})))
    return (not reason), reason


async def request_pairing(th, name, peer, on_wait, code=""):
    """Asks on the PC whether a new phone may control it. Returns "" when allowed, else the reason.
    With a [code] the phone is added later, when it hands over its keys."""
    for k in [k for k, f in pair_pending.items() if f.done() and k != th]:
        pair_pending.pop(k, None)
    fut = pair_pending.get(th)
    if fut is None:
        if pair_pending:
            return "busy"
        loop = asyncio.get_running_loop()
        fut = loop.run_in_executor(None, ask_approval, name, peer, code)
        pair_pending[th] = fut
        log(f"pairing request from {name} {peer}")
    try:
        await on_wait()
        approved = await asyncio.shield(fut)
    finally:
        if fut.done():
            pair_pending.pop(th, None)
    if not approved:
        return "denied"
    if not code and not known_device(th):
        add_device(th, name)
        log(f"paired {name} {peer}")
    return ""


# ---------------------------------------------------------------- screen streaming

import concurrent.futures  # noqa: E402

import screen  # noqa: E402

import queue as _queue  # noqa: E402

import audio  # noqa: E402

_capture_pool = concurrent.futures.ThreadPoolExecutor(max_workers=1, thread_name_prefix="capture")
audio_hub = audio.AudioHub(log=lambda m: log(m)) if audio.AVAILABLE else None
_capturer = None
stream_lock = asyncio.Lock()
_active_stream = {"ws": None}


def _get_capturer():
    global _capturer
    if _capturer is None:
        _capturer = screen.Capturer()
    return _capturer


async def stream_session(ws, first, peer):
    """One phone watching the screen. Frames are binary JPEG messages; the phone acks each one.
    At most two frames are in flight, so a slow phone or network lowers the frame rate, not the delay."""
    loop = asyncio.get_running_loop()
    if not screen.AVAILABLE:
        await ws.send(json.dumps({"t": "stream_error", "reason": "missing_modules"}))
        return
    if stream_lock.locked() and _active_stream.get("ws") is not None:
        # a newer viewer (the same phone reconnecting, or another one) takes over
        try:
            await _active_stream["ws"].close()
        except Exception:
            pass
    try:
        await asyncio.wait_for(stream_lock.acquire(), timeout=4)
    except asyncio.TimeoutError:
        await ws.send(json.dumps({"t": "stream_error", "reason": "busy"}))
        return
    _active_stream["ws"] = ws
    try:
        await _stream_body(ws, first, peer, loop)
    finally:
        if _active_stream.get("ws") is ws:
            _active_stream["ws"] = None
        stream_lock.release()


async def _stream_body(ws, first, peer, loop):
    cap = await loop.run_in_executor(_capture_pool, _get_capturer)
    state = {"quality": str(first.get("quality") or "auto"), "inflight": [], "force": True, "open": True,
             "audio": bool(first.get("audio", True)) and audio_hub is not None}
    auto_q = screen.AutoQuality()
    wake = asyncio.Event()
    log(f"stream start {peer} quality={state['quality']}")

    def settings():
        if state["quality"] in screen.PRESETS:
            return screen.PRESETS[state["quality"]]
        return auto_q.current()

    async def info():
        h, q = settings()
        await ws.send(json.dumps({"t": "stream_info", "w": cap.width, "h": cap.height,
                                  "quality": state["quality"], "height": min(h, cap.height),
                                  "audio": audio_hub is not None}))

    async def receiver():
        async for raw in ws:
            if isinstance(raw, bytes):
                continue
            try:
                m = json.loads(raw)
                t = m.get("t")
                if t == "ack":
                    if state["inflight"]:
                        auto_q.acked(time.time() - state["inflight"].pop(0))
                    wake.set()
                elif t == "quality":
                    state["quality"] = str(m.get("q") or "auto")
                    state["force"] = True
                    await info()
                    wake.set()
                elif t == "audio":
                    state["audio"] = bool(m.get("on")) and audio_hub is not None
                elif t == "abs":
                    x, y = cap.to_screen(m.get("x", 0), m.get("y", 0))
                    _user32.SetCursorPos(x, y)
                elif t == "tap":
                    x, y = cap.to_screen(m.get("x", 0), m.get("y", 0))
                    _user32.SetCursorPos(x, y)
                    await loop.run_in_executor(None, mouse_click, m.get("b", "left"))
                else:
                    await handle(m)
            except Exception as e:
                log(f"stream command error: {type(e).__name__}")
        state["open"] = False
        wake.set()

    async def audio_sender():
        """PC sound as 'A' + raw 16-bit 48 kHz stereo PCM; capture runs only while it's on."""
        q = None
        try:
            while state["open"]:
                if not state["audio"]:
                    if q is not None:
                        audio_hub.unsubscribe(q)
                        q = None
                    await asyncio.sleep(0.2)
                    continue
                if q is None:
                    q = audio_hub.subscribe()
                try:
                    chunk = await loop.run_in_executor(None, q.get, True, 0.5)
                except _queue.Empty:
                    continue
                parts = [chunk]
                while len(parts) < 3:
                    try:
                        parts.append(q.get_nowait())
                    except _queue.Empty:
                        break
                await ws.send(b"A" + b"".join(parts))
        except Exception:
            pass
        finally:
            if q is not None:
                audio_hub.unsubscribe(q)

    rx = asyncio.create_task(receiver())
    ax = asyncio.create_task(audio_sender()) if audio_hub is not None else None
    try:
        await info()
        while state["open"]:
            if len(state["inflight"]) >= 2:
                wake.clear()
                try:
                    await asyncio.wait_for(wake.wait(), timeout=2.0)
                except asyncio.TimeoutError:
                    state["inflight"].clear()  # lost acks: start over
                continue
            h, q = settings()
            force, state["force"] = state["force"], False
            t0 = time.time()
            frame = await loop.run_in_executor(_capture_pool, cap.grab, h, q, force)
            if frame is None:
                await asyncio.sleep(0.03)
                continue
            state["inflight"].append(time.time())
            auto_q.sent()
            await ws.send(frame)
            if state["quality"] == "auto" and auto_q.step():
                state["force"] = True
                await info()
            # cap at ~30 fps
            await asyncio.sleep(max(0.0, 1 / 30 - (time.time() - t0)))
    except Exception as e:
        log(f"stream ended: {e}")
    finally:
        rx.cancel()
        state["open"] = False
        if ax is not None:
            ax.cancel()
        log(f"stream stop {peer}")


# ---------------------------------------------------------------- voice commands

_desk = None


def voice_desk():
    global _desk
    if _desk is None:
        _desk = voice.Desk(CONFIG, save_config, broadcast, voice_step, voice_names, log)
    return _desk


def voice_names():
    """(shortcuts, programs, the names worth telling the speech recognition)."""
    short = [{"id": s["id"], "name": s.get("name", "")} for s in SHORTCUTS.items]
    return short, library.list_apps() + desktop_icons(), [s["name"] for s in short]


def desktop_icons():
    """Programs and games that only have an icon on the desktop: Windows' own list leaves those out."""
    if IS_MAC or not _user32:
        return []
    out = []
    home = os.path.expanduser("~")
    for folder in (os.path.join(home, "Desktop"), os.path.join(home, "OneDrive", "Desktop"), os.path.join(os.environ.get("PUBLIC", r"C:\Users\Public"), "Desktop")):
        try:
            for f in os.listdir(folder):
                name, kind = os.path.splitext(f)
                if kind.lower() in (".lnk", ".url"):
                    out.append({"name": name.replace(" - Shortcut", "").replace(" - Copy", "").strip(), "id": os.path.join(folder, f)})
        except OSError:
            pass
    return out


def _front_title():
    if IS_MAC or not _user32:
        return ""
    h = _user32.GetForegroundWindow()
    return window_title(h).lower() if h else ""


def _voice_browser():
    """New pages open in the browser and profile of the person's own website shortcuts."""
    for s in SHORTCUTS.items:
        if s.get("type") == "website" and s.get("browser"):
            return {"browser": s["browser"], "profile": s.get("profile", "")}
    return {}


async def _wait_for_window(before):
    """After opening something: until another window is in front, then a moment for it to draw."""
    for _ in range(50):
        await asyncio.sleep(0.12)
        if _front_title() != before:
            break
    await asyncio.sleep(1.5)


def _close_named(name):
    """Asks one window to close, the way its X does, so a program can still offer to save."""
    said = " ".join(voice_words.Words(name).plain)
    said = voice_words.SPOKEN.get(said, said)
    if said in _front_title() and said in voice_words.SITES:
        KEYBOARD.combo(["ctrl", "w"])  # a site is a tab: the rest of the browser stays
        return True
    best = (0.0, None)
    from voice_ai import windows
    for title, path in windows():
        exe = path.rsplit("\\", 1)[-1].rsplit(".", 1)[0]
        if exe.lower() in ("explorer", "applicationframehost", "textinputhost", "pythonw", "python") and said not in title.lower():
            continue
        r = max(voice_words.closeness(said, exe), voice_words.closeness(said, title.rsplit(" - ", 1)[-1]))
        if r > best[0]:
            best = (r, title)
    if best[0] < 0.75:
        return False
    hwnd = _user32.FindWindowW(None, best[1])
    if hwnd:
        _user32.PostMessageW(hwnd, 0x0010, 0, 0)
    return bool(hwnd)


async def voice_step(s, before):
    """Does one step of a voice command. [before] is the step done just before it."""
    loop = asyncio.get_running_loop()
    d = s["do"]
    after_page = bool(before) and before["do"] in ("open", "search")
    if after_page:
        await _wait_for_window(before.get("_title", ""))
    elif before:
        await asyncio.sleep(0.35)

    async def run(**m):
        return await handle(m)

    if d in ("open", "search"):
        s["_title"] = _front_title()
        if d == "search":
            import urllib.parse
            await loop.run_in_executor(None, library.run, {"type": "website", "url": voice_words.SEARCH[s["in"]] + urllib.parse.quote(s["q"]), **_voice_browser()})
            return
        if s.get("id") and SHORTCUTS.get(s["id"]):
            return await run(t="shortcut", id=s["id"])
        short, apps, _ = await loop.run_in_executor(None, voice_names)
        what = voice_words.find(s["name"], short, apps)
        if what is None:
            raise voice.NotFound(s["name"])
        s["name"] = what[2]
        if what[0] == "shortcut":
            await run(t="shortcut", id=what[1])
        elif what[0] == "app" and what[1].lower().endswith((".lnk", ".url")):
            await loop.run_in_executor(None, os.startfile, what[1])
        elif what[0] == "app":
            await loop.run_in_executor(None, library.run, {"type": "app", "app_id": what[1], "name": what[2]})
        else:
            await loop.run_in_executor(None, library.run, {"type": "website", "url": what[1], **_voice_browser()})
    elif d == "close":
        if IS_MAC or not await loop.run_in_executor(None, _close_named, s["name"]):
            raise voice.NotFound(s["name"])
    elif d == "type":
        await run(t="text", s=s["s"])
    elif d == "keys":
        await run(t="combo", k=s["k"])
    elif d == "volume":
        await run(t="volume", v=s["v"] / 100)
    elif d == "volume_by":
        if last_volume:
            await run(t="volume", v=max(0.0, min(1.0, last_volume[0] + s["v"] / 100)))
        else:
            for _ in range(max(1, round(abs(s["v"]) / 2))):
                press_key("volup" if s["v"] > 0 else "voldown")
    elif d == "mute":
        if not last_volume or bool(last_volume[1]) != s["on"]:
            await run(t="media", a="mute")
    elif d == "play":
        if not last_media.get("has") or bool(last_media.get("playing")) != s["on"]:
            await run(t="media", a="playpause")
    elif d == "media":
        if s["a"] == "fullscreen" and after_page and not IS_MAC:
            await run(t="combo", k=["f11"])  # a page that just opened: the browser itself, there is no player yet
        else:
            await run(t="media", a=s["a"])
    elif d == "skip":
        tube = "youtube" in _front_title()  # its arrow keys are 5 seconds, J and L are 10
        for _ in range(max(1, min(60, round(abs(s["s"]) / 10)))):
            if tube:
                await run(t="combo", k=["l" if s["s"] > 0 else "j"])
            else:
                await run(t="media", a="right" if s["s"] > 0 else "left")
            await asyncio.sleep(0.06)
    elif d == "scroll":
        for _ in range(int(abs(s["n"]))):
            mouse_scroll(1 if s["n"] > 0 else -1)
            await asyncio.sleep(0.02)
    elif d == "mouse":
        for _ in range(2 if s["a"] == "double" else 1):
            await run(t="click", b="left" if s["a"] == "double" else s["a"])
    elif d == "lang":
        await run(t="lang")
    elif d == "power":
        reply = await run(t="power", a=s["a"])
        if reply:
            await broadcast(reply)  # the phone shows its Cancel button
            if not reply.get("ok"):
                raise RuntimeError(reply.get("error"))


def client_gone(ws):
    """A phone left: let go of any key it was holding so nothing stays stuck."""
    clients.discard(ws)
    released = KEYBOARD.release_all()
    if released:
        log(f"released {len(released)} held keys")


async def key_watchdog():
    while True:
        await asyncio.sleep(1.0)
        old = KEYBOARD.expire()
        if old:
            log(f"released {len(old)} keys held too long")


_mic = {"session": None}


class MicSession:
    """The one phone whose voice is playing into the virtual cable; a newer phone takes over."""

    def __init__(self, device, who, on_replaced):
        self.sink = mic.MicSink(device, log)
        self.write = self.sink.write
        self.who = who
        self.on_replaced = on_replaced
        log(f"mic start {who} -> {device.name}")

    def close(self):
        if not self.sink.open:
            return
        self.sink.open = False  # its thread ends by itself
        if _mic["session"] is self:
            _mic["session"] = None
        log(f"mic stop {self.who} ({self.sink.received} chunks)")


async def open_mic(who, on_replaced):
    """A MicSession, or None when the virtual cable isn't installed. on_replaced: async, called on takeover."""
    device = await asyncio.get_running_loop().run_in_executor(None, mic.find_cable)
    if device is None:
        log(f"mic: no virtual cable ({who})")
        return None
    old = _mic["session"]
    _mic["session"] = new = MicSession(device, who, on_replaced)
    if old is not None:
        old.close()
        asyncio.ensure_future(old.on_replaced())
    return new


async def mic_session(ws, peer):
    """The phone's microphone on the home network: binary PCM chunks over a WebSocket."""
    session = await open_mic(peer, ws.close)
    if session is None:
        await ws.send(json.dumps({"t": "mic_error", "reason": "no_cable"}))
        return
    try:
        await ws.send(json.dumps({"t": "mic_ready"}))
        async for raw in ws:
            if isinstance(raw, bytes):
                session.write(raw)
    except Exception:
        pass
    finally:
        session.close()


# ---------------------------------------------------------------- the phone as the PC's camera

_cam = {"session": None}


async def open_cam(who, send, close):
    """A CamSession, or None after telling the phone why not. send: async (dict); close: async, on takeover."""
    loop = asyncio.get_running_loop()
    reason = "mac" if IS_MAC else "no_av" if cam.av is None else \
        "" if await loop.run_in_executor(None, cam.install, log) else "no_driver"
    if reason:
        log(f"camera: {reason} ({who})")
        await send({"t": "cam_error", "reason": reason})
        return None

    async def quiet(m):
        try:
            await send(m)
        except Exception:
            pass  # the phone just left

    old = _cam["session"]
    if old is not None:
        await quiet_off(old)
    _cam["session"] = new = cam.CamSession(who, lambda m: asyncio.run_coroutine_threadsafe(quiet(m), loop), log)
    new.end = close

    def closed():
        if _cam["session"] is new:
            _cam["session"] = None
    new.on_close = closed
    log(f"camera start {who}")
    await send({"t": "cam_ready"})
    return new


async def quiet_off(session):
    """Another phone takes over the camera."""
    session.send({"t": "cam_off"})
    await asyncio.get_running_loop().run_in_executor(None, session.close)
    asyncio.ensure_future(session.end())


async def cam_session(ws, peer):
    """The phone's camera on the home network."""
    session = await open_cam(peer, lambda m: ws.send(json.dumps(m)), ws.close)
    if session is None:
        return
    try:
        async for raw in ws:
            session.feed(raw)
    except Exception as e:
        if not isinstance(e, websockets.exceptions.ConnectionClosed):
            log(f"camera: {e!r}")
    finally:
        await asyncio.get_running_loop().run_in_executor(None, session.close)


# ---------------------------------------------------------------- text and files from the phone

_clip_parts = []


def press_paste():
    KEYBOARD.combo(["meta" if IS_MAC else "ctrl", "v"])


async def phone_text(msg):
    """The text copied on the phone. A long one comes in parts, the last one without "more"."""
    if msg.get("first"):
        _clip_parts.clear()
    _clip_parts.append(str(msg.get("s", "")))
    if msg.get("more"):
        return None
    text = "".join(_clip_parts)
    _clip_parts.clear()
    loop = asyncio.get_running_loop()
    try:
        await loop.run_in_executor(None, clip.set_text, text)
        if msg.get("paste"):
            await loop.run_in_executor(None, press_paste)
        return {"t": "clip_done", "ok": True}
    except Exception as e:
        log(f"clipboard: {e!r}")
        return {"t": "clip_done", "ok": False}


async def files_arrived(files, paste):
    """All files of one sending are saved: ready for Ctrl+V, and pasted at once if the phone asked for it."""
    loop = asyncio.get_running_loop()
    try:
        await loop.run_in_executor(None, clip.set_files, files)
    except Exception as e:
        log(f"clipboard: {e!r}")
        return False, False
    if paste:
        await loop.run_in_executor(None, press_paste)
    return True, paste


async def files_session(ws, peer):
    """A phone sending files on the home network."""
    r = transfer.Receiver(lambda m: ws.send(json.dumps(m, ensure_ascii=False)), files_arrived, log)
    log(f"files from {peer}")
    try:
        await ws.send(json.dumps({"t": "files_ready"}))
        async for raw in ws:
            if isinstance(raw, bytes):
                await r.data(raw)
            else:
                await r.text(json.loads(raw))
    except Exception as e:
        if not isinstance(e, websockets.exceptions.ConnectionClosed):
            log(f"files: {e!r}")
    finally:
        await r.close()


def phone_by_id(kid):
    return next((d for d in CONFIG.get("devices", []) if d.get("token") and secure.key_id(d["token"]) == kid), None)


pointer_keys = secure.PointerKeys()
fingerprint = ""


async def greet(ws, first, peer):
    """The start of an encrypted connection. Returns (ok, reason) like authorize()."""
    name = str(first.get("device") or "Phone").strip() or "Phone"

    async def nothing():
        pass

    def remember(phone, lan):
        phone["lan"] = lan
        save_config()

    def add(token, lan):
        add_device(token, name, lan)
        log(f"paired {name[:60]} {peer}")

    try:
        reason = await asyncio.wait_for(secure.greet(
            ws, first, fingerprint,
            phone_by_id,
            lambda code: request_pairing("code " + code, name, peer, nothing, code), add, remember), PAIR_TIMEOUT_S * 2 + 20)
    except websockets.exceptions.ConnectionClosed:
        return False, "left"
    except (asyncio.TimeoutError, ValueError, TypeError, AttributeError):
        return False, "bad_request"
    return not reason, reason


async def secure_handler(ws, *_):
    await client_handler(ws, encrypted=True)


async def client_handler(ws, *_, encrypted=False):
    peer = getattr(ws, "remote_address", ("?",))[0]
    try:
        first = json.loads(await asyncio.wait_for(ws.recv(), timeout=10))
    except Exception:
        return
    if not isinstance(first, dict):
        return
    ok, reason = await (greet if encrypted else authorize)(ws, first, peer)
    if not ok:
        print("Refused", peer, reason)
        log(f"refused {peer}: {reason}")
        try:
            await ws.send(json.dumps({"t": "auth_fail", "reason": reason}))
        except Exception:
            pass
        await ws.close()
        return
    if first.get("mode") == "stream":
        await stream_session(ws, first, peer)
        return
    if first.get("mode") == "mic":
        await mic_session(ws, peer)
        return
    if first.get("mode") == "cam":
        await cam_session(ws, peer)
        return
    if first.get("mode") == "files":
        await files_session(ws, peer)
        return
    print("Phone connected:", peer)
    log(f"phone connected {peer}")
    pointer = None
    hello = hello_messages(remote_access=False)
    if encrypted:
        pointer, key = pointer_keys.new()
        hello[0].update(udp_id=pointer, udp_key=key, proof=True)  # proof: this phone can sign its offers from outside now
    else:
        authed_ips[peer] = authed_ips.get(peer, 0) + 1
    try:
        for m in hello:
            await ws.send(json.dumps(m, ensure_ascii=False))
        clients.add(ws)
        async for raw in ws:
            try:
                reply = await handle(json.loads(raw))
                if reply:
                    await ws.send(json.dumps(reply, ensure_ascii=False))
            except Exception as e:
                log(f"command error: {type(e).__name__}")
    except Exception:
        pass
    finally:
        client_gone(ws)
        if encrypted:
            pointer_keys.drop(pointer)
        else:
            authed_ips[peer] = authed_ips.get(peer, 1) - 1
            if authed_ips[peer] <= 0:
                authed_ips.pop(peer, None)
        print("Phone disconnected:", peer)


# ---------------------------------------------------------------- remote access (any network)

import remote  # noqa: E402

RELAY_URL = "wss://puc-relay.erenjeager078.workers.dev"
remote_agent = None


def relay_url():
    return CONFIG.get("relay_url") or RELAY_URL


def remote_identity():
    ident = CONFIG.get("remote")
    if not ident or not ident.get("id") or not ident.get("key"):
        ident = remote.new_identity()
        CONFIG["remote"] = ident
        save_config()
    return ident


def phone_link():
    """Address of the web app (works on iPhone too) that connects to this PC from any network."""
    if not remote.AVAILABLE or not relay_url():
        return ""
    base = relay_url().replace("wss://", "https://").replace("ws://", "http://").rstrip("/")
    return f"{base}/app#r={remote_identity()['id']}"


def write_phone_page(open_it=True):
    """phone_link.html: the web app link and a QR code to scan with the phone's camera."""
    link = phone_link()
    if not link:
        print("Remote access is off on this computer (aiortc missing), so the phone link isn't available.")
        return ""
    qr = ""
    try:
        sys.path.append(os.path.join(HERE, "vendor"))  # bundled copy, used when qrcode isn't installed
        import qrcode
        import qrcode.image.svg
        img = qrcode.make(link, image_factory=qrcode.image.svg.SvgPathFillImage, box_size=12, border=2)
        qr = img.to_string(encoding="unicode")
    except Exception as e:
        log(f"QR code unavailable: {e!r}")
    page = os.path.join(paths.DATA, "phone_link.html")
    with open(page, "w", encoding="utf-8") as f:
        f.write(f"""<!doctype html><html lang="en"><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>Connect your phone</title>
<style>
body{{font:16px/1.5 system-ui,sans-serif;background:#0E1116;color:#E9EDF3;margin:0;display:grid;place-items:center;min-height:100vh}}
main{{max-width:30rem;padding:2rem}} h1{{font-size:1.5rem;margin:0 0 .5rem}} p{{color:#9AA4B5;margin:.4rem 0}}
.qr{{background:#fff;border-radius:16px;padding:12px;width:240px;margin:1.5rem 0}} .qr svg{{width:100%;height:auto;display:block}}
a{{color:#7FA6FF;word-break:break-all}} ol{{color:#9AA4B5;padding-left:1.2rem}}
</style>
<main><h1>Connect your phone</h1>
<p>Scan this with the phone's camera. It works on iPhone and Android, at home or on any other network.</p>
{f'<div class="qr">{qr}</div>' if qr else ''}
<ol><li>Open the link that appears.</li>
<li>iPhone: tap Share, then Add to Home Screen. Android: menu, then Add to Home screen.</li>
<li>Open it from the home screen and allow the phone in the box that appears on this computer.</li></ol>
<p>Or send this link to the phone: <a href="{link}">{link}</a></p>
</main></html>""")
    print("Phone link:", link)
    if open_it:
        try:
            if IS_MAC:
                subprocess.Popen(["open", page])
            else:
                os.startfile(page)
        except Exception as e:
            print("Open this file to see the QR code:", page, e)
    return page


def hello_messages(remote_access):
    hello = {"t": "hello", "name": socket.gethostname(), "udp": INPUT_PORT, "version": VERSION,
             "os": "mac" if IS_MAC else "windows", "web": phone_link(),
             "remote": remote_access, "waker": bool(CONFIG.get("waker")), "power": True, "files": True, "voice": True,
             "monitor": True, "play": not IS_MAC}
    if remote.AVAILABLE:
        hello["relay"] = relay_url()
        hello["rid"] = remote_identity()["id"]
    return [hello, public_media(last_media, True), volume_msg()]


def start_remote():
    global remote_agent
    if not remote.AVAILABLE or not relay_url():
        log("remote access off (aiortc missing or no relay)")
        return
    ident = remote_identity()
    remote_agent = remote.RemoteAgent(
        relay_url(), ident["id"], ident["key"],
        is_paired=lambda token: known_device(token_hash(token)) is not None,
        approve=lambda token, name, on_wait: request_pairing(token_hash(token), name, "over the internet", on_wait),
        handle=handle,
        fast=lambda t: fast_input(t),
        hello_messages=lambda: hello_messages(remote_access=True),
        add_client=clients.add,
        remove_client=client_gone,
        log=log,
        screen_factory=make_rtc_screen,
    )
    remote_agent.find_phone = phone_by_id
    remote_agent.mic_factory = open_mic
    remote_agent.cam_factory = open_cam
    remote_agent.file_receiver = lambda send: transfer.Receiver(send, files_arrived, log)
    remote_agent.on_online = waker_sync
    remote_agent.on_message = on_relay_message
    asyncio.create_task(remote_agent.run())


# ---------------------------------------------------------------- screen over WebRTC (from outside home)

RTC_HEIGHTS = {"auto": 720, "1080": 1080, "720": 720, "480": 480}

try:
    from aiortc import VideoStreamTrack
    import av  # noqa: F401  (comes with aiortc)
    RTC_VIDEO = True
except Exception:  # pragma: no cover
    VideoStreamTrack = object
    RTC_VIDEO = False


class ScreenTrack(VideoStreamTrack):
    """Video track fed by screen captures; aiortc encodes it and adapts the bitrate to the network."""
    kind = "video"

    def __init__(self, session):
        super().__init__()
        self.session = session

    async def recv(self):
        pts, time_base = await self.next_timestamp()
        loop = asyncio.get_running_loop()
        img = await loop.run_in_executor(_capture_pool, self.session.cap.grab_image, self.session.height)
        frame = av.VideoFrame.from_image(img)
        frame.pts = pts
        frame.time_base = time_base
        return frame


try:
    from aiortc import MediaStreamTrack as _MediaStreamTrack
except Exception:  # pragma: no cover
    _MediaStreamTrack = object


class PcAudioTrack(_MediaStreamTrack):
    """PC sound for a remote phone; aiortc encodes it as Opus. Silence fills gaps."""
    kind = "audio"

    def __init__(self):
        super().__init__()
        self.q = audio_hub.subscribe()
        self.on = True
        self._start = None
        self._pts = 0

    async def recv(self):
        import fractions
        if self._start is None:
            self._start = time.time()
        else:
            self._pts += audio.FRAME
            wait = self._start + self._pts / audio.RATE - time.time()
            if wait > 0:
                await asyncio.sleep(wait)
        try:
            data = self.q.get_nowait()
        except _queue.Empty:
            data = audio.SILENCE
        if not self.on:
            data = audio.SILENCE
        frame = av.AudioFrame(format="s16", layout="stereo", samples=audio.FRAME)
        frame.planes[0].update(data)
        frame.sample_rate = audio.RATE
        frame.pts = self._pts
        frame.time_base = fractions.Fraction(1, audio.RATE)
        return frame

    def stop(self):
        audio_hub.unsubscribe(self.q)
        super().stop()


class RtcScreen:
    def __init__(self, cap, quality="auto"):
        self.cap = cap
        self.quality = quality if quality in RTC_HEIGHTS else "auto"
        self.height = min(RTC_HEIGHTS[self.quality], cap.height)
        self.track = ScreenTrack(self)
        self.audio_track = PcAudioTrack() if audio_hub is not None else None
        log(f"remote screen start {self.quality}")

    def info(self):
        return {"t": "stream_info", "w": self.cap.width, "h": self.cap.height,
                "quality": self.quality, "height": self.height, "audio": self.audio_track is not None}

    async def command(self, m):
        t = m.get("t")
        loop = asyncio.get_running_loop()
        if t == "quality":
            self.quality = str(m.get("q") or "auto")
            if self.quality not in RTC_HEIGHTS:
                self.quality = "auto"
            self.height = min(RTC_HEIGHTS[self.quality], self.cap.height)
            return self.info()
        if t == "abs":
            x, y = self.cap.to_screen(m.get("x", 0), m.get("y", 0))
            set_cursor(x, y)
            return None
        if t == "tap":
            x, y = self.cap.to_screen(m.get("x", 0), m.get("y", 0))
            set_cursor(x, y)
            await loop.run_in_executor(None, mouse_click, m.get("b", "left"))
            return None
        if t == "ack":
            return None
        if t == "audio":
            if self.audio_track is not None:
                self.audio_track.on = bool(m.get("on"))
            return None
        return await handle(m)

    def close(self):
        for tr in (self.track, self.audio_track):
            try:
                if tr is not None:
                    tr.stop()
            except Exception:
                pass
        log("remote screen stop")


async def make_rtc_screen():
    if not (screen.AVAILABLE and RTC_VIDEO):
        raise RuntimeError("screen capture or video encoder missing")
    loop = asyncio.get_running_loop()
    cap = await loop.run_in_executor(_capture_pool, _get_capturer)
    return RtcScreen(cap, "auto")


def set_cursor(x, y):
    if IS_MAC:
        macos.move_to(x, y)
    elif _user32:
        _user32.SetCursorPos(x, y)


class MONITORINFO(ctypes.Structure):
    _fields_ = [("cbSize", wintypes.DWORD), ("rcMonitor", wintypes.RECT), ("rcWork", wintypes.RECT), ("dwFlags", wintypes.DWORD)]


def center_pointer():
    """The pointer to the middle of the screen it is on: where aiming with the remote starts."""
    if IS_MAC:
        macos.center()
        return
    if not _user32:
        return
    pt = wintypes.POINT()
    _user32.GetCursorPos(ctypes.byref(pt))
    _user32.MonitorFromPoint.argtypes = (wintypes.POINT, wintypes.DWORD)
    _user32.MonitorFromPoint.restype = wintypes.HMONITOR
    _user32.GetMonitorInfoW.argtypes = (wintypes.HMONITOR, ctypes.POINTER(MONITORINFO))
    info = MONITORINFO(cbSize=ctypes.sizeof(MONITORINFO))
    if _user32.GetMonitorInfoW(_user32.MonitorFromPoint(pt, 2), ctypes.byref(info)):
        r = info.rcMonitor
        _user32.SetCursorPos((r.left + r.right) // 2, (r.top + r.bottom) // 2)


class FastInput(asyncio.DatagramProtocol):
    """Pointer movement and scrolling over UDP: no head-of-line blocking, lowest latency.
    The text is "m,dx,dy" or "s,steps", encrypted with the connection's own key (secure.py). Plain text is accepted
    only from phones that have an older, unencrypted connection open."""

    def datagram_received(self, data, addr):
        text = pointer_keys.read(data)
        if text is None:
            if addr[0] not in authed_ips:
                return
            text = data.decode("ascii", "replace")
        try:
            fast_input(text)
        except Exception:
            pass


def fast_input(text):
    parts = text.split(",")
    if parts[0] == "m":
        mouse_move(int(parts[1]), int(parts[2]))
    elif parts[0] == "s":
        mouse_scroll(int(parts[1]))


class Discovery(asyncio.DatagramProtocol):
    def connection_made(self, transport):
        self.transport = transport

    def datagram_received(self, data, addr):
        if data.strip() == b"PUC?":
            reply = json.dumps({"name": socket.gethostname(), "port": PORT, "tls": SECURE_PORT if fingerprint else 0}).encode()
            self.transport.sendto(reply, addr)


PID_PATH = os.path.join(paths.DATA, "server.pid")


def replace_old_instance():
    try:
        with open(PID_PATH) as f:
            old = int(f.read().strip())
        if old != os.getpid() and IS_MAC:
            import signal
            try:
                os.kill(old, signal.SIGTERM)
                time.sleep(1.0)
            except OSError:
                pass
        elif old != os.getpid():
            subprocess.run(["taskkill", "/PID", str(old), "/F"], capture_output=True, creationflags=CREATE_NO_WINDOW)
            time.sleep(1.0)
    except Exception:
        pass
    with open(PID_PATH, "w") as f:
        f.write(str(os.getpid()))


def mac_app_setup():
    """The installed Mac app: start at every login, and ask once for the Accessibility permission
    it needs to move the pointer and type."""
    if not (IS_MAC and paths.FROZEN):
        return
    try:
        label = "com.mohammad.pcultimate"
        plist = os.path.expanduser(f"~/Library/LaunchAgents/{label}.plist")
        body = f"""<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>Label</key><string>{label}</string>
<key>ProgramArguments</key><array><string>{sys.executable}</string></array>
<key>RunAtLoad</key><true/>
<key>KeepAlive</key><dict><key>SuccessfulExit</key><false/></dict>
</dict></plist>
"""
        old = open(plist, encoding="utf-8").read() if os.path.exists(plist) else ""
        if old != body:
            os.makedirs(os.path.dirname(plist), exist_ok=True)
            with open(plist, "w", encoding="utf-8") as f:
                f.write(body)
            log("login item written")
    except Exception as e:
        log(f"login item failed: {e!r}")
    try:
        from ApplicationServices import AXIsProcessTrustedWithOptions, kAXTrustedCheckOptionPrompt
        if not AXIsProcessTrustedWithOptions({kAXTrustedCheckOptionPrompt: True}):
            log("asked for the Accessibility permission")
    except Exception as e:
        log(f"accessibility check failed: {e!r}")


@contextlib.asynccontextmanager
async def home_connections():
    """The encrypted port, and the old one as long as the settings allow it."""
    global fingerprint
    servers = []
    try:
        if secure.AVAILABLE:
            try:
                ctx, fingerprint = secure.identity(paths.DATA)
                servers.append(await websockets.serve(secure_handler, "0.0.0.0", SECURE_PORT, ssl=ctx, compression=None, max_size=2 ** 22))
            except Exception as e:
                fingerprint = ""
                log(f"encrypted connection off: {e!r}")
        else:
            log("encrypted connection off: the cryptography package is missing (run setup)")
        if CONFIG.get("allow_unencrypted", True):
            servers.append(await websockets.serve(client_handler, "0.0.0.0", PORT, compression=None, max_size=2 ** 22))
        yield
    finally:
        for s in servers:
            s.close()


def raise_priority():
    """Task Scheduler starts programs below normal, so a game using every core starves us. Ask for above normal."""
    if sys.platform != "win32":
        return
    k = ctypes.WinDLL("kernel32", use_last_error=True)
    k.GetCurrentProcess.restype = wintypes.HANDLE
    k.SetPriorityClass.argtypes = [wintypes.HANDLE, wintypes.DWORD]
    if not k.SetPriorityClass(k.GetCurrentProcess(), 0x8000):  # ABOVE_NORMAL_PRIORITY_CLASS
        log(f"priority unchanged ({ctypes.get_last_error()})")


async def heartbeat():
    """If the program freezes for 45 s, what every thread was doing is written to hang.log (function names only)."""
    path = os.path.join(paths.DATA, "hang.log")
    try:
        if os.path.getsize(path) > 200_000:
            os.remove(path)
    except OSError:
        pass
    with open(path, "a") as f:
        try:
            while True:
                faulthandler.dump_traceback_later(45, file=f)
                await asyncio.sleep(10)
        finally:
            faulthandler.cancel_dump_traceback_later()


def start_watchdog():
    if IS_MAC:  # launchd already restarts it
        return
    port, tls = (SECURE_PORT, 1) if fingerprint else (PORT, 0)
    try:
        health.start(["--watch", str(os.getpid()), str(port), str(tls)])
    except OSError as e:
        log(f"watchdog off: {e!r}")


async def main():
    replace_old_instance()
    wipe_old_log(CONFIG, save_config)
    raise_priority()
    log("server started")
    threading.Thread(target=mic.recover, args=(log,), daemon=True).start()
    threading.Thread(target=transfer.clean_old_parts, daemon=True).start()
    if cam.IS_WIN and cam.av is not None:
        threading.Thread(target=cam.idle, args=(lambda: _cam["session"] is not None, log), daemon=True).start()
    if MIGRATED_FROM:
        log(f"settings brought over from {MIGRATED_FROM}")
    mac_app_setup()
    if IS_MAC and paths.FROZEN and not NEW_PIN and os.environ.get("XPC_SERVICE_NAME") != "com.mohammad.pcultimate":
        write_phone_page()  # opened from Applications by hand: show the phone QR code again
    loop = asyncio.get_running_loop()
    try:
        await loop.create_datagram_endpoint(Discovery, local_addr=("0.0.0.0", DISCOVERY_PORT))
    except OSError as e:
        print("Discovery disabled:", e)
    try:
        await loop.create_datagram_endpoint(FastInput, local_addr=("0.0.0.0", INPUT_PORT))
    except OSError as e:
        print("Fast input disabled:", e)
    async with home_connections():
        ip = local_ip()
        print(f"PC Ultimate Controller running on {ip}:{PORT}")   # not the PIN: on a Mac this goes to a file
        if not IS_MAC:
            print("Now-playing info:", "on" if MediaManager else "off (run setup.bat to install it)")
        if NEW_PIN:
            write_phone_page()
            message_box(f"PC Ultimate Controller is running.\n\nPC address: {ip}\n\n"
                        "On your phone open the app and tap Find my PC.\n"
                        "A box will appear here asking you to allow the phone - choose Yes.")
        asyncio.create_task(media_watcher())
        asyncio.create_task(key_watchdog())
        asyncio.create_task(heartbeat())
        start_watchdog()
        start_remote()
        await asyncio.Future()


if __name__ == "__main__":
    if "--watch" in sys.argv:  # the second process: see health.py
        pid, port, tls = map(int, sys.argv[sys.argv.index("--watch") + 1:][:3])
        log("watchdog ready")
        health.watch(pid, PID_PATH, port, tls, lambda: health.start([]), log)
        sys.exit(0)
    if "--phone-link" in sys.argv:
        write_phone_page()
        sys.exit(0)
    try:
        asyncio.run(main())
    except OSError as e:
        print("Could not start (is it already running?):", e)
