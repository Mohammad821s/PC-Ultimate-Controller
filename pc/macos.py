"""macOS side of the server: pointer, keys, text, media keys, volume and dialogs.

Needs pyobjc (pip install pyobjc-framework-Quartz pyobjc-framework-Cocoa) and, once, the
Accessibility permission for the Python app that runs the server
(System Settings > Privacy & Security > Accessibility).
"""
import os
import subprocess
import threading
import time

import keys

try:
    import Quartz as Q
    AVAILABLE = True
except Exception:  # pragma: no cover
    Q = None
    AVAILABLE = False

_FLAG = {}
if Q is not None:
    _FLAG = {
        "shift": Q.kCGEventFlagMaskShift,
        "ctrl": Q.kCGEventFlagMaskControl,
        "alt": Q.kCGEventFlagMaskAlternate,
        "meta": Q.kCGEventFlagMaskCommand,
        "caps": Q.kCGEventFlagMaskAlphaShift,
    }

# keys that act as Fn keys on a Mac keyboard need the function flag
_FN_KEYS = {"f1", "f2", "f3", "f4", "f5", "f6", "f7", "f8", "f9", "f10", "f11", "f12",
            "home", "end", "pageup", "pagedown", "delete", "insert", "left", "right", "up", "down"}

_lock = threading.Lock()
_mods = set()          # modifiers held through the phone keyboard
_buttons = set()       # mouse buttons held (drag)
_last_click = {"t": 0.0, "b": "", "n": 0}


def _flags():
    f = 0
    for m in _mods:
        f |= _FLAG.get(m, 0)
    return f


def _post(ev):
    Q.CGEventPost(Q.kCGHIDEventTap, ev)


# ---------------------------------------------------------------- keys

class MacKeys:
    def down(self, name):
        self._key(name, True)

    def up(self, name):
        self._key(name, False)

    def _key(self, name, down):
        if Q is None:
            return
        code = keys.KEYS[name][2]
        if code is None:
            return
        with _lock:
            if name in _FLAG:
                (_mods.add if down else _mods.discard)(name)
            ev = Q.CGEventCreateKeyboardEvent(None, code, down)
            flags = _flags()
            if name in _FN_KEYS:
                flags |= Q.kCGEventFlagMaskSecondaryFn
            Q.CGEventSetFlags(ev, flags)
            if name in _FLAG:
                Q.CGEventSetType(ev, Q.kCGEventFlagsChanged)
            _post(ev)


def type_text(text):
    """Types any characters, Arabic included, without touching the keyboard layout."""
    if Q is None:
        return
    data = text.replace("\r\n", "\n")
    chunk = []

    def flush():
        if not chunk:
            return
        s = "".join(chunk)
        for down in (True, False):
            ev = Q.CGEventCreateKeyboardEvent(None, 0, down)
            Q.CGEventSetFlags(ev, 0)
            Q.CGEventKeyboardSetUnicodeString(ev, len(s.encode("utf-16-le")) // 2, s)
            _post(ev)
        chunk.clear()

    for ch in data:
        if ch == "\n":
            flush()
            for down in (True, False):
                _post(Q.CGEventCreateKeyboardEvent(None, keys.KEYS["enter"][2], down))
            continue
        chunk.append(ch)
        if len(chunk) >= 16:
            flush()
            time.sleep(0.004)
    flush()


# ---------------------------------------------------------------- pointer

_BTN = {}
if Q is not None:
    _BTN = {
        "left": (Q.kCGEventLeftMouseDown, Q.kCGEventLeftMouseUp, Q.kCGEventLeftMouseDragged, Q.kCGMouseButtonLeft),
        "right": (Q.kCGEventRightMouseDown, Q.kCGEventRightMouseUp, Q.kCGEventRightMouseDragged, Q.kCGMouseButtonRight),
        "middle": (Q.kCGEventOtherMouseDown, Q.kCGEventOtherMouseUp, Q.kCGEventOtherMouseDragged, Q.kCGMouseButtonCenter),
    }


def _pos():
    return Q.CGEventGetLocation(Q.CGEventCreate(None))


def _clamp(x, y):
    err, ids, count = Q.CGGetActiveDisplayList(16, None, None)
    if err or not count:
        return x, y
    best = None
    for d in ids[:count]:
        b = Q.CGDisplayBounds(d)
        x0, y0 = b.origin.x, b.origin.y
        x1, y1 = x0 + b.size.width - 1, y0 + b.size.height - 1
        cx, cy = min(max(x, x0), x1), min(max(y, y0), y1)
        dist = (cx - x) ** 2 + (cy - y) ** 2
        if best is None or dist < best[0]:
            best = (dist, cx, cy)
    return best[1], best[2]


def mouse_move(dx, dy):
    if Q is None:
        return
    p = _pos()
    x, y = _clamp(p.x + dx, p.y + dy)
    kind, button = Q.kCGEventMouseMoved, Q.kCGMouseButtonLeft
    for b in ("left", "right", "middle"):
        if b in _buttons:
            kind, button = _BTN[b][2], _BTN[b][3]
            break
    ev = Q.CGEventCreateMouseEvent(None, kind, (x, y), button)
    Q.CGEventSetFlags(ev, _flags())
    _post(ev)


def move_to(x, y):
    if Q is None:
        return
    ev = Q.CGEventCreateMouseEvent(None, Q.kCGEventMouseMoved, _clamp(x, y), Q.kCGMouseButtonLeft)
    _post(ev)


def center():
    """The pointer to the middle of the display it is on."""
    if Q is None:
        return
    at = Q.CGEventGetLocation(Q.CGEventCreate(None))
    err, ids, n = Q.CGGetDisplaysWithPoint(at, 1, None, None)
    r = Q.CGDisplayBounds(ids[0] if not err and n else Q.CGMainDisplayID())
    move_to(r.origin.x + r.size.width / 2, r.origin.y + r.size.height / 2)


def mouse_button(button, pressed):
    if Q is None:
        return
    down_t, up_t, _, btn = _BTN.get(button, _BTN["left"])
    now = time.time()
    if pressed:
        if _last_click["b"] == button and now - _last_click["t"] < 0.45:
            _last_click["n"] = min(_last_click["n"] + 1, 3)
        else:
            _last_click["n"] = 1
        _last_click.update(t=now, b=button)
        _buttons.add(button)
    else:
        _buttons.discard(button)
    ev = Q.CGEventCreateMouseEvent(None, down_t if pressed else up_t, _pos(), btn)
    Q.CGEventSetIntegerValueField(ev, Q.kCGMouseEventClickState, _last_click["n"] or 1)
    Q.CGEventSetFlags(ev, _flags())
    _post(ev)


def mouse_click(button):
    mouse_button(button, True)
    time.sleep(0.02)
    mouse_button(button, False)


def mouse_scroll(steps, horizontal=False):
    if Q is None or not steps:
        return
    if horizontal:
        ev = Q.CGEventCreateScrollWheelEvent(None, Q.kCGScrollEventUnitLine, 2, 0, int(steps))
    else:
        ev = Q.CGEventCreateScrollWheelEvent(None, Q.kCGScrollEventUnitLine, 1, int(steps))
    _post(ev)


# ---------------------------------------------------------------- media keys and volume

_NX = {"volup": 0, "voldown": 1, "mute": 7, "playpause": 16, "next": 17, "prev": 18}


def media_key(name):
    """Play/pause, next, previous and volume through the system media keys."""
    code = _NX.get(name)
    if code is None:
        return False
    try:
        from AppKit import NSEvent
    except Exception:
        return False
    for down in (True, False):
        flags = 0xA00 if down else 0xB00
        ev = NSEvent.otherEventWithType_location_modifierFlags_timestamp_windowNumber_context_subtype_data1_data2_(
            14, (0, 0), flags, 0, 0, None, 8, (code << 16) | ((0xA if down else 0xB) << 8), -1)
        Q.CGEventPost(Q.kCGHIDEventTap, ev.CGEvent())
    return True


def _osascript(script, timeout=5):
    try:
        r = subprocess.run(["osascript", "-e", script], capture_output=True, text=True, timeout=timeout)
        return r.stdout.strip()
    except Exception:
        return ""


def get_volume():
    out = _osascript("set v to get volume settings\nreturn (output volume of v as text) & \",\" & (output muted of v as text)")
    try:
        level, muted = out.split(",")
        return int(level) / 100.0, muted.strip() == "true"
    except Exception:
        return None


def set_volume(level):
    _osascript(f"set volume output volume {int(max(0.0, min(1.0, float(level))) * 100)}")


# ---------------------------------------------------------------- dialogs

def _quote(s):
    return '"' + str(s).replace("\\", "\\\\").replace('"', '\\"') + '"'


def message_box(text, title="PC Ultimate Controller"):
    threading.Thread(
        target=lambda: _osascript(f"display dialog {_quote(text)} with title {_quote(title)} "
                                  "buttons {\"OK\"} default button \"OK\"", timeout=600),
        daemon=True,
    ).start()


def ask_yes_no(text, title, timeout_s):
    out = _osascript(
        f"display dialog {_quote(text)} with title {_quote(title)} "
        f"buttons {{\"Don't Allow\", \"Allow\"}} default button \"Allow\" giving up after {int(timeout_s)}",
        timeout=timeout_s + 10)
    return "button returned:Allow" in out and "gave up:true" not in out


# ---------------------------------------------------------------- apps

APP_DIRS = ("/Applications", "/System/Applications", "/Applications/Utilities",
            os.path.expanduser("~/Applications"))


def list_apps():
    items = {}
    for d in APP_DIRS:
        try:
            for f in os.listdir(d):
                if f.endswith(".app"):
                    items.setdefault(f[:-4], os.path.join(d, f))
        except OSError:
            continue
    return [{"name": n, "id": p} for n, p in sorted(items.items(), key=lambda a: a[0].lower())]


def open_target(target, app=None):
    args = ["open"]
    if app:
        args += ["-a", app]
    if target:
        args.append(target)
    subprocess.Popen(args)
