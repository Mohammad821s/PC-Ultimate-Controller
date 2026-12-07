"""Keyboard keys by name, for Windows and macOS.

The phone sends key names ("ctrl", "a", "f5", "left"...) with down/up events, so shortcuts and held
keys work the same on both systems. "meta" is the Windows key on a PC and Command on a Mac.
"""
import sys
import threading
import time

IS_MAC = sys.platform == "darwin"

# name: (Windows virtual-key code, extended key on Windows, macOS key code or None)
KEYS = {
    "a": (0x41, False, 0x00), "b": (0x42, False, 0x0B), "c": (0x43, False, 0x08), "d": (0x44, False, 0x02),
    "e": (0x45, False, 0x0E), "f": (0x46, False, 0x03), "g": (0x47, False, 0x05), "h": (0x48, False, 0x04),
    "i": (0x49, False, 0x22), "j": (0x4A, False, 0x26), "k": (0x4B, False, 0x28), "l": (0x4C, False, 0x25),
    "m": (0x4D, False, 0x2E), "n": (0x4E, False, 0x2D), "o": (0x4F, False, 0x1F), "p": (0x50, False, 0x23),
    "q": (0x51, False, 0x0C), "r": (0x52, False, 0x0F), "s": (0x53, False, 0x01), "t": (0x54, False, 0x11),
    "u": (0x55, False, 0x20), "v": (0x56, False, 0x09), "w": (0x57, False, 0x0D), "x": (0x58, False, 0x07),
    "y": (0x59, False, 0x10), "z": (0x5A, False, 0x06),
    "0": (0x30, False, 0x1D), "1": (0x31, False, 0x12), "2": (0x32, False, 0x13), "3": (0x33, False, 0x14),
    "4": (0x34, False, 0x15), "5": (0x35, False, 0x17), "6": (0x36, False, 0x16), "7": (0x37, False, 0x1A),
    "8": (0x38, False, 0x1C), "9": (0x39, False, 0x19),
    "f1": (0x70, False, 0x7A), "f2": (0x71, False, 0x78), "f3": (0x72, False, 0x63), "f4": (0x73, False, 0x76),
    "f5": (0x74, False, 0x60), "f6": (0x75, False, 0x61), "f7": (0x76, False, 0x62), "f8": (0x77, False, 0x64),
    "f9": (0x78, False, 0x65), "f10": (0x79, False, 0x6D), "f11": (0x7A, False, 0x67), "f12": (0x7B, False, 0x6F),
    "esc": (0x1B, False, 0x35), "tab": (0x09, False, 0x30), "caps": (0x14, False, 0x39),
    "shift": (0xA0, False, 0x38), "ctrl": (0xA2, False, 0x3B), "alt": (0xA4, False, 0x3A),
    "meta": (0x5B, True, 0x37), "menu": (0x5D, True, None),
    "space": (0x20, False, 0x31), "enter": (0x0D, False, 0x24), "backspace": (0x08, False, 0x33),
    "delete": (0x2E, True, 0x75), "insert": (0x2D, True, 0x72),
    "home": (0x24, True, 0x73), "end": (0x23, True, 0x77), "pageup": (0x21, True, 0x74), "pagedown": (0x22, True, 0x79),
    "left": (0x25, True, 0x7B), "up": (0x26, True, 0x7E), "right": (0x27, True, 0x7C), "down": (0x28, True, 0x7D),
    "grave": (0xC0, False, 0x32), "minus": (0xBD, False, 0x1B), "equal": (0xBB, False, 0x18),
    "lbracket": (0xDB, False, 0x21), "rbracket": (0xDD, False, 0x1E), "backslash": (0xDC, False, 0x2A),
    "semicolon": (0xBA, False, 0x29), "quote": (0xDE, False, 0x27), "comma": (0xBC, False, 0x2B),
    "period": (0xBE, False, 0x2F), "slash": (0xBF, False, 0x2C),
    "printscreen": (0x2C, True, None),
}

ALIASES = {
    "cmd": "meta", "command": "meta", "win": "meta", "super": "meta",
    "option": "alt", "opt": "alt", "control": "ctrl",
    "return": "enter", "escape": "esc", "del": "delete", "ins": "insert",
    "pgup": "pageup", "pgdn": "pagedown", "capslock": "caps", "prtsc": "printscreen",
}

MODIFIERS = ("ctrl", "alt", "shift", "meta")


def norm(name):
    n = str(name or "").strip().lower()
    n = ALIASES.get(n, n)
    return n if n in KEYS else None


class Keyboard:
    """Tracks which keys the phone holds down, so none stays stuck after a dropped connection.

    backend needs down(name) and up(name). Keys held longer than hold_limit seconds are released
    by expire(), which the server calls every second.
    """

    def __init__(self, backend, hold_limit=20.0, clock=time.monotonic, gap=0.015):
        self.backend = backend
        self.hold_limit = hold_limit
        self.clock = clock
        self.gap = gap
        self.held = {}
        self.lock = threading.Lock()

    def down(self, name):
        n = norm(name)
        if n is None:
            return False
        with self.lock:
            self.held[n] = self.clock()
        self.backend.down(n)  # a second down while held is an auto-repeat, as on a real keyboard
        return True

    def up(self, name):
        n = norm(name)
        if n is None:
            return False
        with self.lock:
            self.held.pop(n, None)
        self.backend.up(n)
        return True

    def tap(self, name):
        if not self.down(name):
            return False
        self._pause()
        self.up(name)
        return True

    def combo(self, names):
        """Presses the keys in order and releases them in reverse, like Ctrl+Shift+T.
        Keys the phone is already holding stay down."""
        keys = []
        for name in names or []:
            n = norm(name)
            if n is not None and n not in keys:
                keys.append(n)
        if not keys:
            return False
        keys.sort(key=lambda k: 0 if k in MODIFIERS else 1)  # modifiers first
        with self.lock:
            already = set(self.held)
        pressed = [k for k in keys if k not in already]
        for k in pressed:
            self.backend.down(k)
            self._pause()
        for k in reversed(pressed):
            self.backend.up(k)
            self._pause()
        return True

    def release_all(self):
        with self.lock:
            names = list(self.held)
            self.held.clear()
        for n in reversed(names):
            self.backend.up(n)
        return names

    def expire(self):
        now = self.clock()
        with self.lock:
            old = [n for n, t in self.held.items() if now - t > self.hold_limit]
            for n in old:
                self.held.pop(n, None)
        for n in old:
            self.backend.up(n)
        return old

    def _pause(self):
        if self.gap:
            time.sleep(self.gap)


class WindowsKeys:
    """Key events through keybd_event: it works on PCs where SendInput keyboard events are rejected."""

    def __init__(self):
        import ctypes
        from ctypes import wintypes
        self.user32 = ctypes.WinDLL("user32", use_last_error=True)
        self.user32.keybd_event.argtypes = (wintypes.BYTE, wintypes.BYTE, wintypes.DWORD, ctypes.c_size_t)
        self.user32.MapVirtualKeyW.argtypes = (wintypes.UINT, wintypes.UINT)
        self.user32.MapVirtualKeyW.restype = wintypes.UINT

    def _send(self, name, up):
        vk, ext, _ = KEYS[name]
        scan = self.user32.MapVirtualKeyW(vk, 0) & 0xFF
        flags = (0x0001 if ext else 0) | (0x0002 if up else 0)
        self.user32.keybd_event(vk, scan, flags, 0)

    def down(self, name):
        self._send(name, False)

    def up(self, name):
        self._send(name, True)


class NullKeys:
    def down(self, name):
        pass

    def up(self, name):
        pass


def make_backend():
    if IS_MAC:
        import macos
        return macos.MacKeys()
    if sys.platform == "win32":
        return WindowsKeys()
    return NullKeys()
