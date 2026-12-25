"""Turning the PC off (and restart, sleep, lock, screen off) from the phone.

Shutdown and restart wait a few seconds first, so the phone can still cancel. The wait is
Windows' own (shutdown /t), which also puts a notice on the PC's screen. A wait longer than 0
makes Windows close programs without asking: from bed nobody can answer "this app is preventing
shutdown", and the PC would stay on.
"""
import ctypes
import subprocess
import sys

import monitor

IS_MAC = sys.platform == "darwin"
DELAY_S = 5
NO_WINDOW = 0x08000000
ACTIONS = ("shutdown", "restart", "sleep", "lock", "screen_off", "monitor_off", "monitor_on", "cancel")


def fast_startup():
    """Whether the Start menu's Shut down uses fast startup. Ours does the same, because
    turning the PC on over the network can depend on which of the two it was."""
    try:
        import winreg
        with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE,
                            r"SYSTEM\CurrentControlSet\Control\Session Manager\Power") as k:
            return bool(winreg.QueryValueEx(k, "HiberbootEnabled")[0])
    except OSError:
        return False


def windows_command(action):
    """The shutdown.exe arguments for an action, or None when it isn't done with shutdown.exe."""
    if action == "shutdown":
        return ["shutdown", "/s"] + (["/hybrid"] if fast_startup() else []) + ["/t", str(DELAY_S)]
    if action == "restart":
        return ["shutdown", "/r", "/t", str(DELAY_S)]
    if action == "cancel":
        return ["shutdown", "/a"]
    return None


def run(action):
    """Does it. Returns (ok, error, seconds until it happens)."""
    if action not in ACTIONS:
        return False, "Unknown action", 0
    if IS_MAC:
        if action == "monitor_on":
            action = "wake"
        return _mac("screen_off" if action == "monitor_off" else action)
    if action in ("monitor_off", "monitor_on"):
        ok, error = monitor.off() if action == "monitor_off" else monitor.on()
        return ok, error, 0
    cmd = windows_command(action)
    if cmd:
        r = subprocess.run(cmd, capture_output=True, text=True, timeout=10, creationflags=NO_WINDOW)
        if r.returncode:
            return False, (r.stderr or r.stdout or "Windows refused").strip()[:200], 0
        return True, "", DELAY_S if action in ("shutdown", "restart") else 0
    if action == "lock":
        ok = ctypes.windll.user32.LockWorkStation()
    elif action == "screen_off":
        # WM_SYSCOMMAND, SC_MONITORPOWER, 2 = off; notify doesn't wait on windows that hang
        ok = ctypes.windll.user32.SendNotifyMessageW(0xFFFF, 0x0112, 0xF170, 2)
    else:
        ok = ctypes.windll.powrprof.SetSuspendState(0, 0, 0)
    return bool(ok), "" if ok else "Windows refused", 0


def _mac(action):
    if action == "cancel":
        return False, "Can't be cancelled on a Mac", 0
    cmd = {
        "shutdown": ["osascript", "-e", 'tell application "System Events" to shut down'],
        "restart": ["osascript", "-e", 'tell application "System Events" to restart'],
        "sleep": ["pmset", "sleepnow"],
        "lock": ["osascript", "-e", 'tell application "System Events" to keystroke "q" using {control down, command down}'],
        "screen_off": ["pmset", "displaysleepnow"],
        "wake": ["caffeinate", "-u", "-t", "2"],
    }[action]
    r = subprocess.run(cmd, capture_output=True, text=True, timeout=15)
    return r.returncode == 0, r.stderr.strip()[:200], 0
