"""Restarts the server when it stops answering.

A second small process (started by the server, stdlib only) greets the server's own port once a minute,
the way a phone would. A frozen program, a listener that stopped accepting and a crash all look the same
to it, and it starts a fresh copy. It leaves as soon as server.pid no longer names the server it watches:
a newer copy replaced it, or stop.bat removed the file.
"""
import os, socket, ssl, subprocess, sys, time

EVERY, TIMEOUT, TRIES, GRACE = 30, 15, 3, 60


def answers(port, tls):
    """The server itself has to reply: Windows accepts the bare TCP connection even for a frozen program."""
    try:
        with socket.create_connection(("127.0.0.1", port), TIMEOUT) as s:
            if tls:
                ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
                ctx.check_hostname, ctx.verify_mode = False, ssl.CERT_NONE  # our own certificate, on this PC
                with ctx.wrap_socket(s):
                    return True
            s.sendall(b"GET / HTTP/1.1\r\nHost: localhost\r\n\r\n")
            return bool(s.recv(1))
    except OSError:
        return False


def owner(pid_path):
    try:
        with open(pid_path) as f:
            return int(f.read().strip())
    except (OSError, ValueError):
        return 0


def watch(pid, pid_path, port, tls, restart, log, sleep=time.sleep):
    sleep(GRACE)
    missed = 0
    while owner(pid_path) == pid:
        missed = 0 if answers(port, tls) else missed + 1
        if missed >= TRIES and owner(pid_path) == pid:
            log("watchdog: the program stopped answering, starting it again")
            restart()
            return True
        sleep(EVERY if not missed else 5)
    return False


def command(*args):
    """This program again, from source or as the installed app."""
    if getattr(sys, "frozen", False):
        return [sys.executable, *args]
    return [sys.executable, os.path.join(os.path.dirname(os.path.abspath(__file__)), "server.py"), *args]


def start(args):
    """Starts it on its own, so ending the scheduled task or this process doesn't take it along."""
    quiet = dict(stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, close_fds=True)
    if sys.platform != "win32":
        return subprocess.Popen(command(*args), start_new_session=True, **quiet)
    flags = 0x08000000 | 0x00000200  # no window, own process group
    try:
        return subprocess.Popen(command(*args), creationflags=flags | 0x01000000, **quiet)  # out of the task's job
    except OSError:
        return subprocess.Popen(command(*args), creationflags=flags, **quiet)
