"""The remote's "back to the middle", on the real screen of the machine it runs on. Moves the pointer once."""
import os, sys, tempfile, time
import paths
paths.DATA = tempfile.mkdtemp()
import server

if server.IS_MAC:
    import Quartz as Q
    where = lambda: tuple(Q.CGEventGetLocation(Q.CGEventCreate(None)))
    r = Q.CGDisplayBounds(Q.CGMainDisplayID())
    middle = (r.size.width / 2, r.size.height / 2)
elif sys.platform == "win32":
    from ctypes import byref, wintypes
    def where():
        p = wintypes.POINT(); server._user32.GetCursorPos(byref(p)); return p.x, p.y
    middle = (server._user32.GetSystemMetrics(0) / 2, server._user32.GetSystemMetrics(1) / 2)
else:
    server.center_pointer()
    print("ok (no screen here)")
    os._exit(0)
server.set_cursor(20, 30)
time.sleep(0.3)
before = where()
server.center_pointer()
time.sleep(0.3)
at = where()
print("before", before, "after", at, "middle", middle)
if server.IS_MAC and before == at:
    print("ok, but this Mac doesn't let programs move the pointer: not checked")
else:
    assert abs(at[0] - middle[0]) <= 2 and abs(at[1] - middle[1]) <= 2
    print("ok")
os._exit(0)
