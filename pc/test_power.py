"""Checks which command each power action runs, without running it. Works on any system."""
import subprocess
import types

import power

ran = []


def fake_run(cmd, **kw):
    ran.append(cmd)
    return types.SimpleNamespace(returncode=0, stdout="", stderr="")


subprocess.run = fake_run
power.IS_MAC = False
power.fast_startup = lambda: True
assert power.run("shutdown") == (True, "", 5) and ran[-1] == ["shutdown", "/s", "/hybrid", "/t", "5"], ran
power.fast_startup = lambda: False
assert power.run("shutdown") == (True, "", 5) and ran[-1] == ["shutdown", "/s", "/t", "5"], ran
assert power.run("restart") == (True, "", 5) and ran[-1] == ["shutdown", "/r", "/t", "5"], ran
assert power.run("cancel") == (True, "", 0) and ran[-1] == ["shutdown", "/a"], ran
n = len(ran)
assert not power.run("format")[0] and len(ran) == n
print("power: ok")
