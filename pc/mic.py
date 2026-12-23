"""The phone as the PC's microphone. The phone sends 20 ms chunks of 16-bit mono PCM at 48 kHz and they
are played into a virtual audio cable (VB-CABLE); programs on the PC then pick "CABLE Output" as their mic."""
import ctypes
import queue
import sys
import threading

RATE = 48000
FRAME = 960  # 20 ms

try:
    import numpy as np
    import soundcard as sc
except Exception:  # pragma: no cover - reported to the phone
    np = sc = None


def find_cable():
    """The playback side of the virtual cable, or None when it isn't installed."""
    if sc is None or sys.platform != "win32":
        return None
    try:
        ctypes.windll.ole32.CoInitializeEx(None, 0)
        for s in sc.all_speakers():
            if "cable input" in s.name.lower():
                return s
    except Exception:
        return None
    return None


class MicSink:
    """Plays the phone's voice into the cable on its own thread. Old audio is dropped to keep delay low."""

    def __init__(self, device, log=print):
        self.device = device
        self.log = log
        self.q = queue.Queue(8)
        self.open = True
        self.thread = threading.Thread(target=self._run, name="phone-mic", daemon=True)
        self.thread.start()

    def write(self, data):
        if not data or len(data) % 2 or len(data) > RATE * 2:
            return
        while True:
            try:
                self.q.put_nowait(data)
                return
            except queue.Full:
                try:
                    self.q.get_nowait()
                except queue.Empty:
                    pass

    def close(self):
        self.open = False
        self.thread.join(timeout=1)

    def _run(self):
        try:
            if sys.platform == "win32":
                ctypes.windll.ole32.CoInitializeEx(None, 0)  # soundcard uses COM on this thread
            with self.device.player(samplerate=RATE, channels=1, blocksize=FRAME) as out:
                while self.open:
                    try:
                        data = self.q.get(timeout=0.2)
                    except queue.Empty:
                        continue
                    out.play(np.frombuffer(data, "<i2").astype("float32") / 32768.0)
        except Exception as e:
            self.log(f"mic: playback stopped ({e!r})")
