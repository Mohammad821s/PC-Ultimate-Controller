"""Checks the keyboard layer without touching the real keyboard: run with python test_keys.py."""
import keys


class Rec:
    def __init__(self):
        self.ev = []

    def down(self, n):
        self.ev.append(("down", n))

    def up(self, n):
        self.ev.append(("up", n))


def make(clock=None):
    r = Rec()
    kb = keys.Keyboard(r, hold_limit=20, clock=clock or (lambda: 0.0), gap=0)
    return kb, r


def test_combo_order():
    kb, r = make()
    kb.combo(["t", "shift", "CTRL"])
    assert r.ev == [("down", "shift"), ("down", "ctrl"), ("down", "t"), ("up", "t"), ("up", "ctrl"), ("up", "shift")], r.ev


def test_aliases_and_unknown():
    kb, r = make()
    assert kb.combo(["cmd", "c"])
    assert r.ev[0] == ("down", "meta")
    assert not kb.down("nope")
    assert not kb.combo(["nope"])


def test_combo_keeps_held_modifier():
    kb, r = make()
    kb.down("alt")
    r.ev.clear()
    kb.combo(["alt", "tab"])
    assert r.ev == [("down", "tab"), ("up", "tab")], r.ev
    assert "alt" in kb.held


def test_release_all():
    kb, r = make()
    kb.down("ctrl")
    kb.down("shift")
    r.ev.clear()
    assert kb.release_all() == ["ctrl", "shift"]
    assert r.ev == [("up", "shift"), ("up", "ctrl")]
    assert kb.release_all() == []


def test_expire():
    now = [0.0]
    kb, r = make(lambda: now[0])
    kb.down("ctrl")
    now[0] = 10
    kb.down("a")
    now[0] = 25
    assert kb.expire() == ["ctrl"]
    assert "a" in kb.held


def test_tables():
    for name, (vk, ext, mac) in keys.KEYS.items():
        assert 0 < vk < 256, name
        assert mac is None or 0 <= mac < 128, name
    macs = [v[2] for v in keys.KEYS.values() if v[2] is not None]
    assert len(macs) == len(set(macs)), "duplicate mac key code"


if __name__ == "__main__":
    for name, fn in list(globals().items()):
        if name.startswith("test_"):
            fn()
            print("ok", name)
