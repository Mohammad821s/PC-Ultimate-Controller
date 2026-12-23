"""Files sent from the phone, saved in Downloads and put on the clipboard.

They arrive on their own connection (a WebSocket at home, a data channel from outside) so the pointer
and keyboard are never held up. Messages from the phone:
  file_start {id, name, size, mime}   -> file_ok {id, have}: send from byte `have`
  (binary chunks)                     -> file_ack {id, got} now and then; the phone keeps a limited amount on the way
  file_end   {id, size}               -> file_done {id, name}
  batch_end  {ids, paste}             -> batch_done {names, clipboard, pasted}
A dropped connection leaves the .part file, and the phone carries on from there with the same id.
"""
import asyncio
import concurrent.futures
import os
import re
import shutil
import sys
import time

ACK_EVERY = 256 * 1024
KEEP_PART_S = 2 * 86400
PART = ".pcu-part"
RESERVED = {"con", "prn", "aux", "nul"} | {f"{n}{i}" for n in ("com", "lpt") for i in range(1, 10)}

_disk = concurrent.futures.ThreadPoolExecutor(max_workers=1, thread_name_prefix="transfer")
_active = {}  # file id -> the Receiver writing it
_done = {}    # file id -> finished path (so a lost "file_done" doesn't send the file twice)


def downloads():
    if sys.platform == "win32":
        try:  # the real one, also when it was moved to another drive
            import winreg
            with winreg.OpenKey(winreg.HKEY_CURRENT_USER,
                                r"Software\Microsoft\Windows\CurrentVersion\Explorer\User Shell Folders") as k:
                d = os.path.expandvars(winreg.QueryValueEx(k, "{374DE290-123F-4565-9164-39C4925E467B}")[0])
            if os.path.isdir(d):
                return d
        except OSError:
            pass
    d = os.path.join(os.path.expanduser("~"), "Downloads")
    os.makedirs(d, exist_ok=True)
    return d


def safe_name(name):
    """A name that is only a name: no folders, nothing Windows refuses."""
    name = re.split(r"[\\/]", str(name or ""))[-1]
    # control and direction-changing characters can disguise what kind of file it is
    name = re.sub(r'[\x00-\x1f\x7f<>:"|?*\u200e\u200f\u202a-\u202e\u2066-\u2069]', "_", name).strip().rstrip(". ")
    if not name.strip("._ "):
        name = "File"
    stem, ext = os.path.splitext(name)
    if stem.split(".")[0].strip().lower() in RESERVED:
        stem = "_" + stem
    ext = ext[:20]
    while len((stem + ext).encode("utf-8")) > 180:
        stem = stem[:-1]
    return stem + ext


def free_path(folder, name):
    path = os.path.join(folder, name)
    stem, ext = os.path.splitext(name)
    n = 1
    while os.path.exists(path):
        path = os.path.join(folder, f"{stem} ({n}){ext}")
        n += 1
    return path


def clean_old_parts(folder=None):
    try:
        folder = folder or downloads()
        for f in os.listdir(folder):
            p = os.path.join(folder, f)
            if f.endswith(PART) and time.time() - os.path.getmtime(p) > KEEP_PART_S:
                os.remove(p)
    except OSError:
        pass


class Refused(Exception):
    """reason sent to the phone as it is"""


class Receiver:
    """One phone sending files over one connection. send: async (dict)."""

    def __init__(self, send, finish, log=print, folder=None):
        self.send = send
        self.finish = finish  # async (paths, paste) -> (clipboard ok, pasted)
        self.log = log
        self.folder = folder or downloads()
        self.id = None
        self.f = None

    async def _run(self, fn, *a):
        return await asyncio.get_running_loop().run_in_executor(_disk, fn, *a)

    async def text(self, m):
        t = m.get("t")
        try:
            if t == "file_start":
                await self._start(m)
            elif t == "file_end":
                await self._end(m)
            elif t == "file_cancel":
                await self._cancel(m)
            elif t == "batch_end":
                paths = [_done[i] for i in (m.get("ids") or []) if i in _done and os.path.exists(_done[i])]
                ok, pasted = await self.finish(paths, bool(m.get("paste"))) if paths else (False, False)
                await self.send({"t": "batch_done", "names": [os.path.basename(p) for p in paths],
                                 "clipboard": ok, "pasted": pasted})
        except Refused as e:
            await self._fail(str(e))
        except OSError as e:
            await self._fail("disk_full" if e.errno == 28 or getattr(e, "winerror", 0) == 112 else "cant_save", e)

    async def _fail(self, reason, e=None):
        self.log(f"file: {reason} {e or ''}")
        fid = self.id
        await self.close()
        await self.send({"t": "file_error", "id": fid, "reason": reason})

    def _part(self, fid):
        return os.path.join(self.folder, fid + PART)

    async def _start(self, m):
        await self.close()
        fid = str(m.get("id") or "")
        if not re.fullmatch(r"[0-9a-f]{16,40}", fid):
            raise Refused("bad_request")
        self.id = fid
        self.name = safe_name(m.get("name"))
        self.size = int(m.get("size", -1))
        if fid in _done:
            await self.send({"t": "file_done", "id": fid, "name": os.path.basename(_done[fid])})
            return
        other = _active.get(fid)
        if other is not None and other is not self:
            await other.close()  # the connection it was on is gone, only not noticed here yet
        _active[fid] = self

        def opened():
            f = open(self._part(fid), "ab")
            have = f.tell()
            if self.size >= 0:
                if have > self.size:
                    f.truncate(0)
                    have = 0
                if shutil.disk_usage(self.folder).free < self.size - have + 200_000_000:
                    f.close()
                    if not have:
                        os.remove(self._part(fid))
                    raise Refused("disk_full")
            return f, have

        self.f, self.got = await self._run(opened)
        self.acked = self.got
        self.t0, self.from_ = time.time(), self.got
        await self.send({"t": "file_ok", "id": fid, "have": self.got})

    async def data(self, chunk):
        if self.f is None:
            return
        try:
            await self._run(self.f.write, chunk)
        except (OSError, ValueError) as e:
            await self._fail("disk_full" if getattr(e, "errno", 0) == 28 else "cant_save", e)
            return
        self.got += len(chunk)
        if self.got - self.acked >= ACK_EVERY:
            self.acked = self.got
            await self.send({"t": "file_ack", "id": self.id, "got": self.got})

    async def _end(self, m):
        if self.f is None:
            return
        fid, f = self.id, self.f
        whole = self.got == int(m.get("size", -1))

        def closed():
            f.close()
            if not whole:
                os.remove(self._part(fid))
                raise Refused("incomplete")
            path = free_path(self.folder, self.name)
            os.rename(self._part(fid), path)
            return path

        self.f = None
        _active.pop(fid, None)
        path = await self._run(closed)
        while len(_done) > 2000:
            _done.pop(next(iter(_done)))
        _done[fid] = path
        s = max(time.time() - self.t0, 0.001)
        self.log(f"file: saved {self.got} bytes, {(self.got - self.from_) / s / 1e6:.1f} MB/s")
        await self.send({"t": "file_done", "id": fid, "name": os.path.basename(path)})

    async def _cancel(self, m):
        fid = self.id
        await self.close()
        if fid and fid not in _done:
            try:
                await self._run(os.remove, self._part(fid))
            except OSError:
                pass

    async def close(self):
        """Keeps what arrived, for the phone to continue from."""
        f, self.f = self.f, None
        if self.id is not None and _active.get(self.id) is self:
            _active.pop(self.id, None)
        if f is not None:
            await self._run(f.close)
