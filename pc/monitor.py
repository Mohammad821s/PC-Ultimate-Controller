"""The monitor's own power, over the cable (DDC/CI), like pressing its button.

Windows' "turn off the display" ends as soon as the mouse moves. This one doesn't: the PC keeps
running and drawing, only the monitor is dark, until the phone (or the button on the monitor)
turns it back on.
"""
import ctypes
import sys
import threading
import time
from ctypes import wintypes

IS_WIN = sys.platform == "win32"
POWER = 0xD6
ON, OFF = 1, 4   # 4 is "off" as Windows does it; 5 is the button itself, and many monitors stop listening after that


class PHYSICAL_MONITOR(ctypes.Structure):
    _fields_ = [("handle", wintypes.HANDLE), ("name", wintypes.WCHAR * 128)]


class Ddc:
    """Windows' monitor calls. Handles are kept: a monitor that is off may not be listed again."""

    pause = 0.8

    def __init__(self):
        self.held = []

    def monitors(self):
        u, d = ctypes.windll.user32, ctypes.windll.dxva2
        screens = []
        proc = ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HMONITOR, wintypes.HDC, ctypes.POINTER(wintypes.RECT), wintypes.LPARAM)
        cb = proc(lambda h, dc, r, p: screens.append(h) or True)
        u.EnumDisplayMonitors(None, None, cb, 0)
        out = []
        for h in screens:
            n = wintypes.DWORD()
            if not d.GetNumberOfPhysicalMonitorsFromHMONITOR(wintypes.HMONITOR(h), ctypes.byref(n)) or not n.value:
                continue
            arr = (PHYSICAL_MONITOR * n.value)()
            if d.GetPhysicalMonitorsFromHMONITOR(wintypes.HMONITOR(h), n, arr):
                out += [m.handle for m in arr]
        return out

    def get(self, h):
        now, top = wintypes.DWORD(), wintypes.DWORD()
        for _ in range(3):
            if ctypes.windll.dxva2.GetVCPFeatureAndVCPFeatureReply(wintypes.HANDLE(h), ctypes.c_ubyte(POWER), None,
                                                                   ctypes.byref(now), ctypes.byref(top)):
                return now.value
            time.sleep(0.1)
        return None

    def set(self, h, v):
        for _ in range(4):
            if ctypes.windll.dxva2.SetVCPFeature(wintypes.HANDLE(h), ctypes.c_ubyte(POWER), wintypes.DWORD(v)):
                return True
            time.sleep(0.15)
        return False

    def wake(self):
        # brings back a picture signal that Windows has stopped
        ctypes.windll.user32.SendNotifyMessageW(0xFFFF, 0x0112, 0xF170, -1)
        ctypes.windll.user32.mouse_event(1, 1, 0, 0, 0)
        ctypes.windll.user32.mouse_event(1, -1, 0, 0, 0)

    def sleep(self):
        ctypes.windll.user32.SendNotifyMessageW(0xFFFF, 0x0112, 0xF170, 2)

    _awake = None

    def keep_signal(self, on):
        """While the monitor is off by hand, Windows may not stop the picture signal: many monitors
        turn themselves on when it returns, and the next mouse move would light up the room."""
        if self._awake:
            self._awake.set()
            self._awake = None
        if on:
            done = self._awake = threading.Event()

            def hold():   # the request belongs to the thread that makes it
                ctypes.windll.kernel32.SetThreadExecutionState(0x80000000 | 0x2)
                done.wait()
                ctypes.windll.kernel32.SetThreadExecutionState(0x80000000)
            threading.Thread(target=hold, daemon=True).start()


_ddc = None


def _backend():
    global _ddc
    if _ddc is None:
        _ddc = Ddc()
    return _ddc


def off(ddc=None):
    """Returns (ok, error)."""
    ddc = ddc or _backend()
    able = [h for h in ddc.monitors() if ddc.get(h) is not None]
    if not able:
        # a monitor that Windows has put to sleep doesn't answer: wake it first
        ddc.wake()
        for _ in range(6):
            time.sleep(ddc.pause)
            able = [h for h in ddc.monitors() if ddc.get(h) is not None]
            if able:
                break
    if not able:
        return False, "This monitor can't be turned off from the PC. Look for DDC/CI in its own menu, or use Screen off"
    ddc.held = able
    done = [h for h in able if ddc.set(h, OFF)]
    if done:
        ddc.keep_signal(True)
    return bool(done), "" if done else "The monitor didn't answer"


def on(ddc=None, wait=False):
    """Returns (ok, error) at once; a monitor that needs the longer way comes on within about 15 seconds."""
    ddc = ddc or _backend()
    ddc.keep_signal(False)
    handles = list(dict.fromkeys(list(ddc.held) + ddc.monitors()))
    for h in handles:
        ddc.set(h, ON)
    ddc.held = []
    ddc.wake()
    t = threading.Thread(target=_make_sure, args=(ddc,), daemon=True)
    t.start()
    if wait:
        t.join()
    return True, ""


def _make_sure(ddc):
    """Some monitors hear "on" and stay dark. They do come back when the picture signal goes and returns."""
    for _ in range(2):
        time.sleep(ddc.pause * 2)
        if any(ddc.get(h) == ON for h in ddc.monitors()):
            return
        if ddc._awake:
            return   # switched off again meanwhile
        ddc.sleep()
        time.sleep(ddc.pause * 4)
        ddc.wake()
        for _ in range(20):
            time.sleep(ddc.pause)
            if any(ddc.get(h) == ON for h in ddc.monitors()):
                return
