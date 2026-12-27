"""A frozen or dead server is started again; a healthy, replaced or stopped one is left alone."""
import asyncio, os, socket, tempfile, threading, time

import health
import websockets

health.TIMEOUT = 1
pid_path = os.path.join(tempfile.mkdtemp(), "server.pid")
loop = asyncio.new_event_loop()
threading.Thread(target=loop.run_forever, daemon=True).start()


async def handler(ws, *_):
    pass


async def serve():
    return await websockets.serve(handler, "127.0.0.1", 0)

srv = asyncio.run_coroutine_threadsafe(serve(), loop).result()
port = srv.sockets[0].getsockname()[1]


def run(sleeps, do):
    """watch() with its sleeping replaced, so that `do(n)` changes the world between two checks."""
    open(pid_path, "w").write("111")
    n, restarted = [0], []

    def sleep(_):
        n[0] += 1
        assert n[0] <= sleeps + 1, "did not finish"
        do(n[0])

    did = health.watch(111, pid_path, port, 0, lambda: restarted.append(1), lambda m: None, sleep)
    assert did == bool(restarted)
    return did


# healthy, then replaced by a newer copy, then stopped
assert not run(5, lambda n: n == 4 and open(pid_path, "w").write("222"))
assert not run(5, lambda n: n == 4 and os.remove(pid_path))
# frozen: the port still accepts, nothing answers
assert run(8, lambda n: n == 3 and loop.call_soon_threadsafe(time.sleep, 30))
# dead
dead = socket.socket()
dead.bind(("127.0.0.1", 0))
port = dead.getsockname()[1]
dead.close()
assert run(8, lambda n: None)
print("ok")
os._exit(0)
