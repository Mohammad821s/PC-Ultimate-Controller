"""The phone as the PC's camera. The phone sends H.264; it is decoded here and shown in a virtual camera
called "Phone Camera" (Unity Capture, in the camera folder), which programs pick like any webcam.

What the phone sends, in order, over its own connection:
  {"t": "cam", "rot": 0|90|180|270, "mirror": bool, "fill": bool, "view": [x, y, w]}   how to show the pictures that
  follow. view (optional): the 16:9 part to show, its middle and width from 0 to 1 of the upright picture
  bytes: one flag byte, then a piece of an H.264 frame (MORE = the frame goes on in the next message)
What it gets back: cam_ready, cam_error, cam_key (send a full picture again), cam_stat, cam_off.
"""
import ctypes
import json
import os
import queue
import shutil
import subprocess
import sys
import threading
import time

try:
    import av
    import numpy as np
    from av.video.reformatter import Colorspace
except Exception:  # pragma: no cover - reported to the phone
    av = np = None

IS_WIN = sys.platform == "win32"
NAME = "Phone Camera"
KEY, MORE = 1, 2
MAX_FRAME = 4 * 2 ** 20
WIDE = 16 / 9

# ---------------------------------------------------------------- installing the camera

HERE = getattr(sys, "_MEIPASS", None) or os.path.dirname(os.path.abspath(__file__))
CLSID = r"SOFTWARE\Classes\CLSID\{5C2CD55C-92AD-4999-8666-912BD3E700%s}"
_install_lock = threading.Lock()


def _registered(bits):
    """The file Windows loads for the camera, if it is there."""
    import winreg
    view = winreg.KEY_WOW64_64KEY if bits == 64 else winreg.KEY_WOW64_32KEY
    try:
        with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, CLSID % ("10" if bits == 64 else "20") + r"\InprocServer32",
                            0, winreg.KEY_READ | view) as k:
            path = winreg.QueryValueEx(k, "")[0]
        return path if os.path.isfile(path) else None
    except OSError:
        return None


def installed():
    return IS_WIN and _registered(64) is not None


def install(log=print):
    """Registers the camera once. Needs administrator rights, which the server has."""
    if not IS_WIN:
        return False
    with _install_lock:
        if installed():
            return True
        try:
            # its own folder, outside the app: programs keep the file open, and it must not be writable by them
            folder = os.path.join(os.environ.get("ProgramW6432") or os.environ["ProgramFiles"], "PC Phone Camera")
            os.makedirs(folder, exist_ok=True)
            for f in os.listdir(os.path.join(HERE, "camera")):
                shutil.copy2(os.path.join(HERE, "camera", f), os.path.join(folder, f))
            regsvr = os.path.join(os.environ["SystemRoot"], "System32", "regsvr32.exe")
            for bits in (64, 32):
                subprocess.run([regsvr, "/s", f"/i:UnityCaptureName={NAME}",
                                os.path.join(folder, f"UnityCaptureFilter{bits}.dll")],
                               timeout=30, creationflags=0x08000000, check=False)
        except Exception as e:
            log(f"camera: couldn't install ({e!r})")
        ok = installed()
        log("camera: installed" if ok else "camera: not installed")
        return ok


# ---------------------------------------------------------------- the virtual camera's shared memory

HEADER = 32  # maxSize, width, height, stride, format, resizemode, mirrormode, timeout


class VirtualCamera:
    """Writes pictures where the camera filter reads them (see shared.inl of Unity Capture). The memory
    exists only once some program has opened the camera."""

    def __init__(self):
        self.mutex = self.want = self.sent = self.mapping = self.view = None
        self.wanted_at = 0.0
        if not IS_WIN:
            return
        from ctypes import wintypes as w
        k = self.k = ctypes.WinDLL("kernel32", use_last_error=True)
        for f in ("OpenMutexA", "OpenEventA", "OpenFileMappingA"):
            getattr(k, f).argtypes = [w.DWORD, w.BOOL, ctypes.c_char_p]
            getattr(k, f).restype = w.HANDLE
        k.CreateEventA.argtypes = [ctypes.c_void_p, w.BOOL, w.BOOL, ctypes.c_char_p]
        k.CreateEventA.restype = w.HANDLE
        k.MapViewOfFile.argtypes = [w.HANDLE, w.DWORD, w.DWORD, w.DWORD, ctypes.c_size_t]
        k.MapViewOfFile.restype = ctypes.c_void_p
        k.UnmapViewOfFile.argtypes = [ctypes.c_void_p]
        k.WaitForSingleObject.argtypes = [w.HANDLE, w.DWORD]
        k.WaitForSingleObject.restype = w.DWORD
        k.LocalFree.argtypes = [ctypes.c_void_p]
        for f in ("ReleaseMutex", "SetEvent", "CloseHandle"):
            getattr(k, f).argtypes = [w.HANDLE]

    def _make_want(self):
        """This event is ours to create. The server runs as administrator and the programs using the camera
        don't, so without these permissions they couldn't open it and would never get a picture."""
        class Attributes(ctypes.Structure):
            _fields_ = [("length", ctypes.c_uint32), ("descriptor", ctypes.c_void_p), ("inherit", ctypes.c_int)]
        a = ctypes.WinDLL("advapi32", use_last_error=True)
        a.ConvertStringSecurityDescriptorToSecurityDescriptorW.argtypes = [
            ctypes.c_wchar_p, ctypes.c_uint32, ctypes.POINTER(ctypes.c_void_p), ctypes.c_void_p]
        sd = ctypes.c_void_p()
        a.ConvertStringSecurityDescriptorToSecurityDescriptorW(
            "D:(A;;GA;;;WD)(A;;GA;;;AC)S:(ML;;NW;;;LW)", 1, ctypes.byref(sd), None)
        attr = Attributes(ctypes.sizeof(Attributes), sd, 0)
        try:
            return self.k.CreateEventA(ctypes.byref(attr), False, False, b"UnityCapture_Want")
        finally:
            self.k.LocalFree(sd)

    def open(self):
        """True once a program has the camera open (or has had it open since)."""
        if self.view is not None:
            return True
        if not IS_WIN:
            return False
        self.want = self.want or self._make_want()
        self.mutex = self.mutex or self.k.OpenMutexA(0x100000, False, b"UnityCapture_Mutx")  # SYNCHRONIZE
        if not self.mutex:
            return False
        self.sent = self.sent or self.k.OpenEventA(2, False, b"UnityCapture_Sent")           # EVENT_MODIFY_STATE
        self.mapping = self.mapping or self.k.OpenFileMappingA(2, False, b"UnityCapture_Data")  # FILE_MAP_WRITE
        if not self.want or not self.sent or not self.mapping:
            return False
        at = self.k.MapViewOfFile(self.mapping, 2, 0, 0, 0)
        if not at:
            return False
        size = ctypes.cast(at, ctypes.POINTER(ctypes.c_uint32))[0]
        self.address, self.size = at, size
        self.view = (ctypes.c_uint8 * (HEADER + size)).from_address(at)
        return True

    def used(self):
        """Whether a program is showing the camera right now: it asks for each new picture, once there
        has been a first one."""
        if self.open() and (self.k.WaitForSingleObject(self.want, 0) == 0 or
                            not ctypes.c_int32.from_address(self.address + 4).value):
            self.wanted_at = time.monotonic()
        return time.monotonic() - self.wanted_at < 1

    def show(self, rgba, keep_ms=5000):
        """rgba: height x width x 4. keep_ms: how long it stays when nothing newer comes."""
        h, w = rgba.shape[:2]
        if self.view is None or self.size < h * w * 4:
            return
        if self.k.WaitForSingleObject(self.mutex, 1000) not in (0, 0x80):
            return
        try:
            np.frombuffer(self.view, "<i4", 7, 4)[:] = (w, h, w, 0, 1, 0, keep_ms)
            # the filter wants the bottom row first
            np.frombuffer(self.view, np.uint8, h * w * 4, HEADER).reshape(h, w, 4)[:] = rgba[::-1]
        finally:
            self.k.ReleaseMutex(self.mutex)
        self.k.SetEvent(self.sent)

    def close(self):
        if self.view is not None:
            self.view = None
            self.k.UnmapViewOfFile(self.address)
        for h in (self.mutex, self.want, self.sent, self.mapping):
            if h:
                self.k.CloseHandle(h)
        self.mutex = self.want = self.sent = self.mapping = None


# ---------------------------------------------------------------- one picture, as the PC should see it

def _part(frame, view, rot):
    """The 16:9 part [view] of the upright picture, cut out of the frame as it came."""
    w, h = frame.width, frame.height
    uw, uh = (h, w) if rot % 180 else (w, h)
    pw = min(max(view[2] * uw, 64), uw, uh * 16 / 9)
    ph = pw * 9 / 16
    x = min(max(view[0] * uw - pw / 2, 0), uw - pw)
    y = min(max(view[1] * uh - ph / 2, 0), uh - ph)
    # from the upright picture back to the frame, which still has to be turned clockwise by rot
    if rot == 90:
        x, y, pw, ph = y, h - x - pw, ph, pw
    elif rot == 180:
        x, y = w - x - pw, h - y - ph
    elif rot == 270:
        x, y, pw, ph = w - y - ph, x, ph, pw
    x, y, pw, ph = int(x) // 2 * 2, int(y) // 2 * 2, int(pw) // 4 * 4, int(ph) // 4 * 4
    src = frame if frame.format.name in ("yuv420p", "yuvj420p") else frame.reformat(format="yuv420p")
    planes = []
    for i, p in enumerate(src.planes[:3]):
        k = 1 if i == 0 else 2
        a = np.frombuffer(p, np.uint8).reshape(-1, p.line_size)
        planes.append(a[y // k:(y + ph) // k, x // k:(x + pw) // k].reshape(-1, pw))
    out = av.VideoFrame.from_ndarray(np.concatenate(planes), src.format.name)
    out.colorspace, out.color_range = frame.colorspace, frame.color_range
    return out


def compose(frame, rot=0, mirror=False, fill=False, view=None):
    """A decoded frame, turned upright, on a 16:9 picture: whole with black sides, filling it, or only the part [view]."""
    w, h = frame.width, frame.height
    whole = min(w, h)
    if view:
        frame, fill = _part(frame, view, rot), True
        w, h = frame.width, frame.height
    if rot % 180:
        w, h = h, w
    out_h = 1080 if whole > 720 else 720
    out_w = out_h * 16 // 9
    scale = (max if fill else min)(out_w / w, out_h / h)
    w, h = max(2, round(w * scale / 2) * 2), max(2, round(h * scale / 2) * 2)
    size = (h, w) if rot % 180 else (w, h)
    space = frame.colorspace if frame.colorspace not in (0, 2) else Colorspace.ITU709  # 2 = not said
    pic = frame.reformat(width=size[0], height=size[1], format="rgba", src_colorspace=space,
                         dst_colorspace=Colorspace.ITU709).to_ndarray()
    if rot % 360:
        pic = np.rot90(pic, -(rot // 90) % 4)
    if mirror:
        pic = pic[:, ::-1]
    if (w, h) == (out_w, out_h):
        return pic
    if fill:
        x, y = max(0, (w - out_w) // 2), max(0, (h - out_h) // 2)
        pic = pic[y:y + out_h, x:x + out_w]
        if pic.shape[:2] == (out_h, out_w):
            return pic
        h, w = pic.shape[:2]
    out = np.zeros((out_h, out_w, 4), np.uint8)
    out[..., 3] = 255
    x, y = (out_w - w) // 2, (out_h - h) // 2
    out[y:y + h, x:x + w] = pic
    return out


def _view(v):
    """What the phone asked to show, or None when it makes no sense."""
    try:
        x, y, w = (float(a) for a in v)
    except (TypeError, ValueError):
        return None
    return (x, y, w) if 0 <= x <= 1 and 0 <= y <= 1 and 0.05 <= w <= 1 else None


def _decoder():
    c = av.CodecContext.create("h264", "r")
    c.thread_type = "SLICE"  # decoding several frames at once would add delay
    c.thread_count = 2
    c.options = {"flags": "low_delay"}
    return c


class CamSession:
    """One phone's pictures: collects the pieces, decodes on its own thread, shows the newest one."""

    def __init__(self, who, send, log=print, camera=None):
        self.who, self.send, self.log = who, send, log   # send(dict) may be called from any thread
        self.camera = camera or VirtualCamera()
        self.look = {"rot": 0, "mirror": False, "fill": False, "view": None}
        self.goal = None          # where the view is going
        self.parts, self.size, self.key = [], 0, False
        self.q = queue.Queue(60)
        self.waiting = True       # for a full picture
        self.asked_at = 0.0
        self.frames = self.shown = self.bytes = 0
        self.open = True
        self.route = "direct"
        self.on_close = None
        self.thread = threading.Thread(target=self._run, name="phone-camera", daemon=True)
        self.thread.start()

    def feed(self, msg):
        if isinstance(msg, str):
            m = json.loads(msg)
            if m.get("t") == "cam":
                look = {"rot": int(m.get("rot", 0)) // 90 % 4 * 90, "mirror": bool(m.get("mirror")), "fill": bool(m.get("fill")), "view": _view(m.get("view"))}
                self._put(("look", look))
            return
        if len(msg) < 2:
            return
        self.bytes += len(msg)
        if not self.parts:
            self.key = bool(msg[0] & KEY)
        self.parts.append(msg[1:])
        self.size += len(msg)
        if self.size > MAX_FRAME:
            self.parts, self.size = [], 0
            self._put(("lost", None))
        elif not msg[0] & MORE:
            data, self.parts, self.size = b"".join(self.parts), [], 0
            self._put(("key" if self.key else "frame", data))

    def _put(self, item):
        try:
            self.q.put_nowait(item)
        except queue.Full:  # this PC can't keep up: start again from a full picture
            look = None
            while True:
                try:
                    old = self.q.get_nowait()
                    look = old if old and old[0] == "look" else look
                except queue.Empty:
                    break
            for x in (look, ("lost", None), item if item[0] != "frame" else None):
                if x:
                    self.q.put_nowait(x)

    def _need_key(self):
        self.waiting = True
        if time.monotonic() - self.asked_at > 0.5:
            self.asked_at = time.monotonic()
            self.send({"t": "cam_key"})

    def _run(self):
        decoder = _decoder()
        stat_at, stat_frames = time.monotonic(), 0
        while self.open:
            try:
                kind, data = self.q.get(timeout=0.5)
            except queue.Empty:
                kind = data = None
            try:
                if kind == "look":
                    old, new = self.look["view"], data["view"]
                    if old and new and self.look["rot"] == data["rot"]:  # the picture glides there
                        self.goal, data["view"] = new, old
                    else:
                        self.goal = new
                    self.look = data
                elif kind == "lost":
                    self._need_key()
                elif kind == "frame" and self.waiting:
                    self._need_key()
                elif kind:
                    if kind == "key" and self.waiting:
                        decoder, self.waiting = _decoder(), False
                    for f in decoder.decode(av.Packet(data)):
                        self.frames += 1
                        if self.goal:
                            self.look["view"] = tuple(a + (b - a) * 0.4 for a, b in zip(self.look["view"], self.goal))
                        # behind: decode everything, show only the newest
                        if self.q.qsize() <= 2 and self.camera.used():
                            self.camera.show(compose(f, **self.look))
                            self.shown += 1
            except av.FFmpegError:
                self._need_key()
            except Exception as e:
                self.log(f"camera: {e!r}")
                self._need_key()
            now = time.monotonic()
            if now - stat_at >= 1:
                self.send({"t": "cam_stat", "used": self.camera.used(), "route": self.route,
                           "fps": round((self.frames - stat_frames) / (now - stat_at))})
                stat_at, stat_frames = now, self.frames
        self.camera.close()

    def close(self):
        if not self.open:
            return
        self.open = False
        self.thread.join(2)
        self.log(f"camera stop {self.who} ({self.frames} frames, {self.shown} shown, {self.bytes / 1e6:.0f} MB)")
        if self.on_close:
            self.on_close()


# ---------------------------------------------------------------- while no phone is sending

def off_card():
    """What programs see until the phone's camera is on."""
    from PIL import Image, ImageDraw, ImageFont
    img = Image.new("RGBA", (1280, 720), (18, 17, 24, 255))
    d = ImageDraw.Draw(img)
    for text, y, size, color in (("Phone Camera", 310, 56, (240, 238, 248)),
                                 ("Turn on the camera in the app on your phone", 390, 30, (160, 155, 178))):
        try:
            font = ImageFont.truetype("segoeui.ttf", size)
        except OSError:
            font = ImageFont.load_default(size)
        d.text((640, y), text, font=font, fill=color, anchor="mm")
    return np.array(img)


def idle(busy, log=print):
    """Runs all the time on its own thread: shows the card to a program that has the camera open."""
    camera = card = None
    while True:
        time.sleep(1)
        try:
            if busy() or not installed():
                if camera:
                    camera.close()
                    camera = None
                continue
            camera = camera or VirtualCamera()
            if camera.used():
                card = off_card() if card is None else card
                camera.show(card)
        except Exception as e:
            log(f"camera: {e!r}")
            time.sleep(60)
