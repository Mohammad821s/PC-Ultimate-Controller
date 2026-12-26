"""On Windows the server runs above normal, so a busy game can't starve it."""
import ctypes, sys, tempfile
from ctypes import wintypes

import paths
paths.DATA = tempfile.mkdtemp()
import server

server.raise_priority()
if sys.platform == "win32":
    k = ctypes.WinDLL("kernel32")
    k.GetCurrentProcess.restype = wintypes.HANDLE
    k.GetPriorityClass.argtypes = [wintypes.HANDLE]
    assert k.GetPriorityClass(k.GetCurrentProcess()) == 0x8000
print("ok")
