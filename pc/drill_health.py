"""Windows: the real server, killed behind the watchdog's back, comes back by itself (takes a few minutes)."""
import os, subprocess, sys, time

import health
import server

p = subprocess.Popen([sys.executable, "server.py"])


def wait(what, seconds, check):
    end = time.time() + seconds
    while not check():
        assert time.time() < end, what
        time.sleep(2)


def log_has(text):
    try:
        with open(os.path.join(server.paths.DATA, "server.log"), encoding="utf-8", errors="ignore") as f:
            return text in f.read()
    except OSError:
        return False


wait("no watchdog", 60, lambda: log_has("watchdog ready"))
subprocess.run(["taskkill", "/PID", str(p.pid), "/F"], check=True, capture_output=True)
p.wait()
wait("not started again", 200, lambda: health.owner(server.PID_PATH) not in (0, p.pid))
wait("new copy does not answer", 60, lambda: health.answers(server.SECURE_PORT, 1) or health.answers(server.PORT, 0))
print("ok")
new = health.owner(server.PID_PATH)
os.remove(server.PID_PATH)  # the new watchdog leaves
subprocess.run(["taskkill", "/PID", str(new), "/F"], capture_output=True)
