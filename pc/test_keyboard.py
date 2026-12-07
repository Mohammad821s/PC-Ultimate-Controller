"""End-to-end check of the new keyboard, acting as the phone: opens Notepad, types through the running
server, uses Shift and Ctrl shortcuts, reads the result back from the clipboard, and checks that no key
stays held after the phone disconnects. Results go to test_keyboard.log."""
import asyncio
import ctypes
import json
import os
import subprocess
import time
from ctypes import wintypes

import websockets

HERE = os.path.dirname(os.path.abspath(__file__))
LOG = os.path.join(HERE, "test_keyboard.log")
lines = []
u = ctypes.windll.user32
k32 = ctypes.windll.kernel32
u.GetForegroundWindow.restype = wintypes.HWND
u.FindWindowW.restype = wintypes.HWND
u.GetClipboardData.restype = wintypes.HANDLE
k32.GlobalLock.restype = ctypes.c_void_p
k32.GlobalLock.argtypes = (wintypes.HANDLE,)
k32.GlobalUnlock.argtypes = (wintypes.HANDLE,)
VK_SHIFT, VK_CONTROL, VK_MENU = 0x10, 0x11, 0x12
results = []


def log(m):
    lines.append(time.strftime("%H:%M:%S ") + str(m))
    with open(LOG, "w", encoding="utf-8") as f:
        f.write("\n".join(lines))


def check(name, ok, detail=""):
    results.append(ok)
    log(f"{'PASS' if ok else 'FAIL'} {name} {detail}")


def held(vk):
    return bool(u.GetAsyncKeyState(vk) & 0x8000)


def clipboard():
    for _ in range(10):
        if u.OpenClipboard(None):
            break
        time.sleep(0.1)
    try:
        h = u.GetClipboardData(13)
        if not h:
            return ""
        p = k32.GlobalLock(h)
        try:
            return ctypes.wstring_at(p)
        finally:
            k32.GlobalUnlock(h)
    finally:
        u.CloseClipboard()


def title():
    t = ctypes.create_unicode_buffer(256)
    u.GetWindowTextW(u.GetForegroundWindow(), t, 256)
    return t.value


async def send(ws, **m):
    await ws.send(json.dumps(m, ensure_ascii=False))
    await asyncio.sleep(0.25)


async def ask_lang(ws):
    await ws.send(json.dumps({"t": "lang"}))
    while True:
        m = json.loads(await asyncio.wait_for(ws.recv(), 5))
        if m.get("t") == "lang":
            return m.get("name")


async def connect(pin):
    ws = await websockets.connect("ws://127.0.0.1:8765")
    await ws.send(json.dumps({"t": "auth", "pin": pin}))
    hello = json.loads(await ws.recv())
    return ws, hello


async def main():
    pin = json.load(open(os.path.join(HERE, "config.json"), encoding="utf-8"))["pin"]
    subprocess.Popen(["notepad.exe"])
    for _ in range(40):
        time.sleep(0.25)
        h = u.FindWindowW("Notepad", None)
        if h:
            break
    if h:
        u.ShowWindow(h, 9)
        u.SetForegroundWindow(h)
    await asyncio.sleep(1.5)
    log(f"foreground: {title()!r}")
    if "notepad" not in title().lower() and "untitled" not in title().lower() and "بلا عنوان" not in title():
        log("Notepad is not in front; results may be wrong")

    ws, hello = await connect(pin)
    log(f"hello: version={hello.get('version')} os={hello.get('os')}")
    check("server is the new version", hello.get("os") == "windows", f"(os={hello.get('os')})")

    await send(ws, t="combo", k=["ctrl", "n"])  # new tab in Windows 11 Notepad, harmless in the old one
    await asyncio.sleep(0.8)
    await send(ws, t="text", s="Hello مرحبا ")
    await send(ws, t="kdown", k="shift")
    await send(ws, t="kdown", k="a")
    await send(ws, t="kup", k="a")
    await send(ws, t="kup", k="shift")
    await send(ws, t="kdown", k="b")
    await send(ws, t="kup", k="b")
    await send(ws, t="kdown", k="left")
    await send(ws, t="kup", k="left")
    await send(ws, t="key", k="backspace")
    await send(ws, t="combo", k=["ctrl", "a"])
    await send(ws, t="combo", k=["ctrl", "c"])
    await asyncio.sleep(0.5)
    got = clipboard()
    check("typing, Shift held, arrows, backspace, Ctrl+A, Ctrl+C", got == "Hello مرحبا b", f"(got {got!r})")
    check("no key stuck after shortcuts", not (held(VK_SHIFT) or held(VK_CONTROL)))

    await send(ws, t="kdown", k="ctrl")
    check("Ctrl held from the phone", held(VK_CONTROL))
    await ws.close()
    await asyncio.sleep(1.0)
    check("Ctrl let go when the phone disconnects", not held(VK_CONTROL))

    ws, _ = await connect(pin)
    await send(ws, t="kdown", k="alt")
    await send(ws, t="release_all")
    check("release_all lets go of Alt", not held(VK_MENU))
    u.GetKeyboardLayoutList.restype = ctypes.c_int
    layouts = u.GetKeyboardLayoutList(0, None)
    first = await ask_lang(ws)
    second = await ask_lang(ws)
    log(f"keyboard languages on this PC: {layouts}; switched to {first!r}, then {second!r}")
    if layouts >= 2:
        check("language switch from the phone", bool(first) and first != second, f"({first} -> {second})")
    for _ in range(max(0, layouts - 2)):  # back to where it started
        await ask_lang(ws)
    await send(ws, t="combo", k=["ctrl", "a"])
    await send(ws, t="kdown", k="delete")
    await send(ws, t="kup", k="delete")
    await ws.close()
    log(f"{sum(results)}/{len(results)} passed")


time.sleep(2)
try:
    asyncio.run(main())
except Exception as e:
    log(f"ERROR {e!r}")
