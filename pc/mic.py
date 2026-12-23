"""The phone as the PC's microphone. The phone sends 20 ms chunks of 16-bit mono PCM at 48 kHz and they
are played into a virtual audio cable (VB-CABLE). While that happens the cable is Windows' default microphone,
so programs hear the phone without changing any setting; afterwards the previous microphone comes back."""
import ctypes
import json
import os
import queue
import sys
import threading

import paths

RATE = 48000
FRAME = 960  # 20 ms

try:
    import numpy as np
    import soundcard as sc
except Exception:  # pragma: no cover - reported to the phone
    np = sc = None

if sys.platform == "win32":
    try:
        import comtypes  # noqa: F401 - must first be loaded on the main thread, not on an audio one
    except Exception:
        pass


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


# ---------------------------------------------------------------- Windows' default microphone

SAVED = os.path.join(paths.DATA, "mic_previous.json")  # survives a restart while the phone mic is on
ROLES = (0, 1, 2)  # console, multimedia, communications
_lock = threading.Lock()
_users = 0


def _default_mics():
    """Endpoint ids of the default microphone, one per role (None where there isn't one)."""
    from pycaw.pycaw import AudioUtilities
    enum = AudioUtilities.GetDeviceEnumerator()
    ids = []
    for role in ROLES:
        try:
            ids.append(enum.GetDefaultAudioEndpoint(1, role).GetId())  # 1 = capture
        except Exception:
            ids.append(None)
    return ids


def _set_default_device(device_id, role):
    """Windows has no public call for this; IPolicyConfig is what its own sound settings use."""
    import comtypes
    from comtypes import COMMETHOD, GUID, HRESULT
    unused = [COMMETHOD([], HRESULT, f"unused{i}") for i in range(10)]

    class IPolicyConfig(comtypes.IUnknown):
        _iid_ = GUID("{f8679f50-850a-41cf-9c72-430f290290c8}")
        _methods_ = unused + [COMMETHOD([], HRESULT, "SetDefaultEndpoint",
                                        (["in"], ctypes.c_wchar_p, "id"), (["in"], ctypes.c_int, "role"))]

    comtypes.CoCreateInstance(GUID("{870af99c-171d-4f9e-af0d-e63df40c2bc9}"), IPolicyConfig,
                              comtypes.CLSCTX_ALL).SetDefaultEndpoint(device_id, role)


def _cable_mic():
    for m in sc.all_microphones():
        if "cable output" in m.name.lower():
            return m.id
    return None


def _hardware(name):
    """'Headphones (HyperX Cloud Alpha Wireless)' -> 'hyperx cloud alpha wireless'"""
    return name[name.find("(") + 1:].rstrip(") ").lower()


def is_cable(name):
    return "cable" in name.lower() and "vb-audio" in name.lower()


def real_speaker():
    """The default speaker, or a real one when the virtual cable has become the default."""
    default = sc.default_speaker()
    if not is_cable(default.name):
        return default
    others = [s for s in sc.all_speakers() if "vb-audio" not in s.name.lower()]
    if not others:
        return default
    # the headset or device whose microphone is in use is the likeliest one to be listened to
    mics = [m for m in sc.all_microphones() if not is_cable(m.name)]
    try:
        with open(SAVED, encoding="utf-8") as f:
            ids = json.load(f)
        mics.sort(key=lambda m: m.id not in ids)
    except (OSError, ValueError):
        pass
    for m in mics[:1]:
        for s in others:
            if _hardware(s.name) == _hardware(m.name):
                return s
    return others[0]


def _keep_speakers(log):
    """Installing the cable can make it the default speaker too. Then PC sound is silent, gets mixed into
    the phone's voice, and howls when the phone plays PC sound: move it back to a real speaker."""
    speaker = real_speaker()
    if is_cable(sc.default_speaker().name) and not is_cable(speaker.name):
        for role in ROLES:
            _set_default_device(speaker.id, role)
        log(f"mic: PC sound moved back to {speaker.name}")


def _restore(log):
    """Puts back the saved microphones, except where the person has picked another one meanwhile."""
    try:
        with open(SAVED, encoding="utf-8") as f:
            previous = json.load(f)
    except (OSError, ValueError):
        return
    cable = _cable_mic()
    for role, old, now in zip(ROLES, previous, _default_mics()):
        if old and old != cable and now == cable:
            try:
                _set_default_device(old, role)
            except Exception as e:
                log(f"mic: couldn't restore the microphone ({e!r})")
    os.remove(SAVED)
    log("mic: previous microphone is the default again")


def acquire_default(log=print):
    global _users
    with _lock:
        _users += 1
        if _users > 1:
            return
        try:
            cable = _cable_mic()
            if not cable:
                return
            if not os.path.exists(SAVED):
                with open(SAVED, "w", encoding="utf-8") as f:
                    json.dump(_default_mics(), f)
            _keep_speakers(log)
            for role in ROLES:
                _set_default_device(cable, role)
            log("mic: the phone is the default microphone")
        except Exception as e:
            log(f"mic: couldn't change the default microphone ({e!r})")


def release_default(log=print):
    global _users
    with _lock:
        _users -= 1
        if _users > 0:
            return
        try:
            _restore(log)
        except Exception as e:
            log(f"mic: couldn't restore the microphone ({e!r})")


def recover(log=print):
    """At startup: undo the switch if the server was stopped while the phone mic was on."""
    if sc is None or sys.platform != "win32" or not os.path.exists(SAVED):
        return
    try:
        ctypes.windll.ole32.CoInitializeEx(None, 0)
        with _lock:
            if _users == 0:
                _restore(log)
    except Exception as e:
        log(f"mic: couldn't restore the microphone ({e!r})")


class MicSink:
    """Plays the phone's voice into the cable on its own thread. Old audio is dropped to keep delay low."""

    def __init__(self, device, log=print):
        self.device = device
        self.log = log
        self.q = queue.Queue(8)
        self.open = True
        self.received = 0
        self.thread = threading.Thread(target=self._run, name="phone-mic", daemon=True)
        self.thread.start()

    def write(self, data):
        if not data or len(data) % 2 or len(data) > RATE * 2:
            return
        self.received += 1
        while True:
            try:
                self.q.put_nowait(data)
                return
            except queue.Full:
                try:
                    self.q.get_nowait()
                except queue.Empty:
                    pass

    def _run(self):
        try:
            if sys.platform == "win32":
                ctypes.windll.ole32.CoInitializeEx(None, 0)  # soundcard uses COM on this thread
            with self.device.player(samplerate=RATE, channels=1, blocksize=FRAME) as out:
                acquire_default(self.log)
                try:
                    while self.open:
                        try:
                            data = self.q.get(timeout=0.2)
                        except queue.Empty:
                            continue
                        out.play(np.frombuffer(data, "<i2").astype("float32") / 32768.0)
                finally:
                    release_default(self.log)
        except Exception as e:
            self.log(f"mic: playback stopped ({e!r})")
