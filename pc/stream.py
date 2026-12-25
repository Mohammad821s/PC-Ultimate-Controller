"""Game streaming: Sunshine on this PC, set up from the phone.

Sunshine sends the picture, the phone's app shows it. This file only answers "is it here, at
which addresses" and types the pairing PIN into Sunshine for the person. That needs Sunshine's
own user name and password: Windows asks for them once on this PC, they are kept encrypted for
this Windows user (DPAPI), and they are only ever sent to Sunshine on this same computer.
"""
import base64
import ctypes
import http.client
import ipaddress
import json
import re
import socket
import ssl
import sys
import time
from ctypes import wintypes

IS_WIN = sys.platform == "win32"
PORT = 47989          # Sunshine's address for players; its own page is one port up
TAILSCALE = ipaddress.ip_network("100.64.0.0/10")


def running(port=PORT, timeout=0.4):
    try:
        with socket.create_connection(("127.0.0.1", port), timeout):
            return True
    except OSError:
        return False


def addresses(main_ip=""):
    """This PC's addresses a player can use: the home one first, then Tailscale's."""
    found = []
    try:
        found = [i[4][0] for i in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET)]
    except OSError:
        pass
    return pick_addresses(found, main_ip)


def pick_addresses(found, main_ip=""):
    home = [main_ip] if main_ip and not main_ip.startswith("127.") else []
    outside = []
    for ip in found:
        a = ipaddress.ip_address(ip)
        if a in TAILSCALE:
            outside.append(ip)
    return list(dict.fromkeys(home + outside))


def info(main_ip=""):
    return {"on": running(), "port": PORT, "hosts": addresses(main_ip)}


# ---------------------------------------------------------------- Sunshine's own page

class Refused(Exception):
    """Sunshine doesn't accept the user name and password."""


def call(method, path, login, body=None, port=PORT + 1, tls=True):
    """One request to Sunshine on this PC. Its certificate is self-made, and it never leaves the PC."""
    if tls:
        ctx = ssl.create_default_context()
        ctx.check_hostname = False
        ctx.verify_mode = ssl.CERT_NONE
        c = http.client.HTTPSConnection("127.0.0.1", port, timeout=6, context=ctx)
    else:
        c = http.client.HTTPConnection("127.0.0.1", port, timeout=6)
    try:
        head = {"Authorization": "Basic " + base64.b64encode(f"{login[0]}:{login[1]}".encode()).decode()}
        data = None
        if body is not None:
            data = json.dumps(body)
            head["Content-Type"] = "application/json"
        c.request(method, path, data, head)
        r = c.getresponse()
        text = r.read().decode("utf-8", "replace")
        if r.status in (401, 403, 307):
            raise Refused(r.status)
        try:
            return r.status, json.loads(text or "{}")
        except ValueError:
            return r.status, {}
    finally:
        c.close()


def approve(login, name, label, pin, wait=12, **kw):
    """Gives Sunshine the PIN for the device that asks under [name]. Returns "" or what went wrong."""
    if not re.fullmatch(r"\d{4}", pin) or not re.fullmatch(r"[A-Za-z0-9-]{4,40}", name):
        return "bad_request"
    end = time.time() + wait
    while time.time() < end:
        status, j = call("GET", "/api/pin", login, **kw)
        if status == 404 or "pairings" not in j:
            # Sunshine before September 2026: one device at a time, no list
            status, j = call("POST", "/api/pin", login, {"pin": pin, "name": label}, **kw)
            if j.get("status") in (True, "true"):
                return ""
        else:
            mine = [p for p in j["pairings"] if p.get("name") == name]
            if mine:
                status, j = call("POST", "/api/pin", login,
                                 {"pairing_id": mine[-1]["id"], "pin": pin, "name": label}, **kw)
                return "" if j.get("status") in (True, "true") else "wrong_pin"
        time.sleep(0.5)
    return "not_asking"


# ---------------------------------------------------------------- the password, once

class _Blob(ctypes.Structure):
    _fields_ = [("n", wintypes.DWORD), ("p", ctypes.POINTER(ctypes.c_char))]


def _dpapi(fn, data):
    buf = ctypes.create_string_buffer(data, len(data))
    src, out = _Blob(len(data), ctypes.cast(buf, ctypes.POINTER(ctypes.c_char))), _Blob()
    if not getattr(ctypes.windll.crypt32, fn)(ctypes.byref(src), None, None, None, None, 1, ctypes.byref(out)):
        raise OSError("DPAPI")
    try:
        return ctypes.string_at(out.p, out.n)
    finally:
        ctypes.windll.kernel32.LocalFree(out.p)


def lock(user, password):
    return base64.b64encode(_dpapi("CryptProtectData", json.dumps([user, password]).encode())).decode()


def unlock(secret):
    try:
        u, p = json.loads(_dpapi("CryptUnprotectData", base64.b64decode(secret)))
        return u, p
    except Exception:
        return None


class _UiInfo(ctypes.Structure):
    _fields_ = [("cbSize", wintypes.DWORD), ("hwndParent", wintypes.HWND), ("message", wintypes.LPCWSTR),
                ("caption", wintypes.LPCWSTR), ("banner", wintypes.HANDLE)]


def ask_login(again=False):
    """Windows' own user name and password box on this PC. None when it was closed."""
    text = ("That user name or password didn't work. Try again." if again else
            "Enter the user name and password you made for Sunshine (the page at https://localhost:47990). "
            "Needed only once, so your own devices can start playing by themselves.")
    ui = _UiInfo(ctypes.sizeof(_UiInfo), ctypes.windll.user32.GetForegroundWindow(), text,
                 "Sunshine login for PC Ultimate Controller", None)
    package, out, size = wintypes.ULONG(0), ctypes.c_void_p(), wintypes.ULONG(0)
    cred = ctypes.WinDLL("credui")
    r = cred.CredUIPromptForWindowsCredentialsW(ctypes.byref(ui), 0, ctypes.byref(package), None, 0,
                                                ctypes.byref(out), ctypes.byref(size), None, 1)
    if r != 0:
        return None
    try:
        u, d, p = (ctypes.create_unicode_buffer(514) for _ in range(3))
        nu, nd, np = (wintypes.DWORD(514) for _ in range(3))
        if not cred.CredUnPackAuthenticationBufferW(0, out, size, u, ctypes.byref(nu), d, ctypes.byref(nd), p, ctypes.byref(np)):
            return None
        return u.value, p.value
    finally:
        ctypes.memset(out, 0, size.value)
        ctypes.windll.ole32.CoTaskMemFree(out)


def pair(config, save, name, label, pin, log=lambda m: None, on_ask=lambda: None):
    """The whole pairing, blocking. Returns "" or the reason: off, login, wrong_pin, not_asking, bad_request."""
    if not IS_WIN:
        return "off"
    if not running():
        return "off"
    login = unlock(config["sunshine"]) if config.get("sunshine") else None
    again = False
    for _ in range(3):
        if login is None:
            on_ask()
            login = ask_login(again)
            if login is None:
                return "login"
        try:
            why = approve(login, name, label, pin)
        except Refused:
            login, again = None, True
            config.pop("sunshine", None)
            continue
        except OSError as e:
            log(f"sunshine: {e!r}")
            return "off"
        if again or not config.get("sunshine"):
            config["sunshine"] = lock(*login)
            save()
        return why
    return "login"
