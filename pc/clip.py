"""Puts text or files on the computer's clipboard, ready for Ctrl+V (Cmd+V on a Mac) in any program."""
import ctypes
import io
import os
import struct
import sys
import time

IMAGES = (".jpg", ".jpeg", ".png", ".bmp", ".gif", ".webp", ".tif", ".tiff")
MAX_PIXELS = 60_000_000  # bigger pictures are pasted as files only

CF_DIB, CF_UNICODETEXT, CF_HDROP = 8, 13, 15


def drop_files(files):
    """The CF_HDROP block Explorer makes when files are copied: a header, then the paths."""
    names = "".join(f + "\0" for f in files) + "\0"
    return struct.pack("<IiiII", 20, 0, 0, 0, 1) + names.encode("utf-16-le")


def picture(path):
    """(DIB, PNG) bytes of a picture, for programs that paste pictures and not files. None if it isn't one."""
    if not path.lower().endswith(IMAGES):
        return None
    try:
        from PIL import Image, ImageOps
        with Image.open(path) as im:
            if im.width * im.height > MAX_PIXELS:
                return None
            im = ImageOps.exif_transpose(im)
            alpha = im.mode in ("RGBA", "LA", "PA") or "transparency" in im.info
            im = im.convert("RGBA" if alpha else "RGB")
            png = io.BytesIO()
            im.save(png, "PNG", compress_level=1)
            if alpha:  # a DIB has no transparency: white behind it, not black
                flat = Image.new("RGB", im.size, "white")
                flat.paste(im, mask=im.getchannel("A"))
                im = flat
            bmp = io.BytesIO()
            im.save(bmp, "BMP")
            return bmp.getvalue()[14:], png.getvalue()
    except Exception:
        return None


def _windows(blocks):
    """blocks: [(format number or name, bytes)]"""
    from ctypes import wintypes as w
    u, k = ctypes.WinDLL("user32", use_last_error=True), ctypes.WinDLL("kernel32", use_last_error=True)
    k.GlobalAlloc.argtypes, k.GlobalAlloc.restype = (w.UINT, ctypes.c_size_t), ctypes.c_void_p
    k.GlobalLock.argtypes, k.GlobalLock.restype = (ctypes.c_void_p,), ctypes.c_void_p
    k.GlobalUnlock.argtypes = k.GlobalFree.argtypes = (ctypes.c_void_p,)
    k.GlobalFree.restype = ctypes.c_void_p
    u.CreateWindowExW.argtypes = (w.DWORD, w.LPCWSTR, w.LPCWSTR, w.DWORD, ctypes.c_int, ctypes.c_int, ctypes.c_int,
                                  ctypes.c_int, w.HWND, w.HMENU, w.HINSTANCE, w.LPVOID)
    u.CreateWindowExW.restype = w.HWND
    u.DestroyWindow.argtypes = u.OpenClipboard.argtypes = (w.HWND,)
    u.SetClipboardData.argtypes, u.SetClipboardData.restype = (w.UINT, ctypes.c_void_p), ctypes.c_void_p
    u.RegisterClipboardFormatW.argtypes, u.RegisterClipboardFormatW.restype = (w.LPCWSTR,), w.UINT
    # the clipboard needs a window as its owner; this one is never shown
    hwnd = u.CreateWindowExW(0, "STATIC", None, 0, 0, 0, 0, 0, w.HWND(-3), None, None, None)
    try:
        for _ in range(20):  # another program may be holding it for a moment
            if u.OpenClipboard(hwnd):
                break
            time.sleep(0.05)
        else:
            raise OSError("another program is using the clipboard")
        try:
            u.EmptyClipboard()
            for fmt, data in blocks:
                num = u.RegisterClipboardFormatW(fmt) if isinstance(fmt, str) else fmt
                mem = k.GlobalAlloc(0x0002, len(data))
                if not mem:
                    raise MemoryError("clipboard")
                ptr = k.GlobalLock(mem)
                ctypes.memmove(ptr, data, len(data))
                k.GlobalUnlock(mem)
                if not u.SetClipboardData(num, mem):  # otherwise Windows owns the memory now
                    k.GlobalFree(mem)
                    raise OSError(f"clipboard refused format {fmt}")
        finally:
            u.CloseClipboard()
    finally:
        if hwnd:
            u.DestroyWindow(hwnd)


def set_text(text):
    if sys.platform == "darwin":
        from AppKit import NSPasteboard, NSPasteboardTypeString
        pb = NSPasteboard.generalPasteboard()
        pb.clearContents()
        pb.setString_forType_(text, NSPasteboardTypeString)
        return
    text = text.replace("\r\n", "\n").replace("\n", "\r\n")
    _windows([(CF_UNICODETEXT, (text + "\0").encode("utf-16-le"))])


def set_files(files):
    """The files as Explorer would copy them; a single picture also as a picture (Paint, Photoshop, Word)."""
    files = [os.path.abspath(f) for f in files]
    if sys.platform == "darwin":
        from AppKit import NSPasteboard
        from Foundation import NSURL
        pb = NSPasteboard.generalPasteboard()
        pb.clearContents()
        pb.writeObjects_([NSURL.fileURLWithPath_(f) for f in files])
        return
    blocks = [(CF_HDROP, drop_files(files)), ("Preferred DropEffect", struct.pack("<I", 1))]
    pic = picture(files[0]) if len(files) == 1 else None
    if pic:
        blocks += [("PNG", pic[1]), (CF_DIB, pic[0])]
    _windows(blocks)
