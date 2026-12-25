"""Pairing with a pretend Sunshine, addresses, the kept password, and the monitor's power."""
import base64
import json
import threading
from http.server import BaseHTTPRequestHandler, HTTPServer

import monitor
import stream

LOGIN = ("me", "p:w é")


class Fake(BaseHTTPRequestHandler):
    new = True
    waiting = []
    got = []

    def log_message(self, *a): pass

    def _go(self):
        want = "Basic " + base64.b64encode(":".join(LOGIN).encode()).decode()
        if self.headers.get("Authorization") != want:
            return self._say(401, {})
        assert "Origin" not in self.headers
        if self.command == "GET":
            return self._say(200, {"pairings": Fake.waiting}) if Fake.new else self._say(404, {})
        b = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        Fake.got.append(b)
        self._say(200, {"status": b["pin"] == "1234"})

    do_GET = do_POST = _go

    def _say(self, code, j):
        d = json.dumps(j).encode()
        self.send_response(code); self.send_header("Content-Length", str(len(d))); self.end_headers(); self.wfile.write(d)


srv = HTTPServer(("127.0.0.1", 0), Fake)
threading.Thread(target=srv.serve_forever, daemon=True).start()
kw = {"port": srv.server_port, "tls": False}

# only the device that asked under its own name is let in, not another one waiting at the same time
Fake.waiting = [{"id": "a" * 32, "name": "someone", "address": "1.2.3.4"}, {"id": "b" * 32, "name": "PCU-1a2b", "address": "5.6.7.8"}]
assert stream.approve(LOGIN, "PCU-1a2b", "My tablet", "1234", **kw) == ""
assert Fake.got[-1] == {"pairing_id": "b" * 32, "pin": "1234", "name": "My tablet"}, Fake.got
assert stream.approve(LOGIN, "PCU-1a2b", "My tablet", "9999", **kw) == "wrong_pin"
n = len(Fake.got)
assert stream.approve(LOGIN, "PCU-other", "x", "1234", wait=1, **kw) == "not_asking" and len(Fake.got) == n
assert stream.approve(LOGIN, "PCU-1a2b", "x", "12345", **kw) == "bad_request"
try:
    stream.approve(("me", "no"), "PCU-1a2b", "x", "1234", **kw)
    raise SystemExit("wrong password was accepted")
except stream.Refused:
    pass
Fake.new = False
assert stream.approve(LOGIN, "PCU-1a2b", "My tablet", "1234", **kw) == ""

assert stream.pick_addresses(["192.168.1.88", "100.109.146.112", "172.20.0.1"], "192.168.1.88") == ["192.168.1.88", "100.109.146.112"]
assert stream.pick_addresses([], "127.0.0.1") == []

if stream.IS_WIN:
    s = stream.lock(*LOGIN)
    assert "p:w" not in s and stream.unlock(s) == LOGIN and stream.unlock("AAAA") is None


class Pretend:
    pause = 0
    def __init__(self, able=True):
        self.held, self.power, self.able, self.gone = [], {1: 1, 2: 1}, able, False
    def monitors(self): return [] if self.gone else [1, 2]
    def get(self, h): return self.power[h] if self.able and h == 1 else None
    deaf = False
    def set(self, h, v):
        if not (self.deaf and v == 1): self.power[h] = v
        return True
    _awake = None
    def wake(self):
        self.woke = True
        if getattr(self, "slept", 0): self.power[1] = 1; self.deaf = False; self.slept = 0
    def sleep(self): self.slept = 1
    def keep_signal(self, on): self._awake = on or None


p = Pretend()
assert monitor.off(p) == (True, "") and p.power == {1: 4, 2: 1} and p._awake
assert monitor.on(p, wait=True) == (True, "") and p.power[1] == 1 and p.woke and not p._awake
assert monitor.off(p) == (True, "")
p.gone = True     # Windows may stop listing a monitor that is off
monitor.on(p, wait=True)
assert p.power[1] == 1
p = Pretend(); p.deaf = True      # hears "on" but only the returning picture brings it back
assert monitor.off(p)[0] and monitor.on(p, wait=True)[0] and p.power[1] == 1
assert monitor.off(Pretend(able=False))[0] is False
p = Pretend(able=False)      # asleep: it answers only after it is woken
p.wake = lambda: setattr(p, "able", True)
assert monitor.off(p) == (True, "") and p.power[1] == 4
if monitor.IS_WIN:
    monitor.Ddc().monitors()   # the calls exist and don't crash on a PC without a monitor
print("ALL OK")
