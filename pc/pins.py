"""Wrong PINs: who may still try. Only PIN attempts are counted; paired phones use their token and never get here."""
import time

TRIES = 5              # wrong PINs from one address
LOCK_S = 15 * 60       # then none from it for this long
TRIES_ALL = 20         # wrong PINs from everybody together within LOCK_S


class PinGuard:
    def __init__(self, clock=time.monotonic):
        self.clock = clock
        self.wrong = {}     # address -> times of its wrong PINs
        self.locked = {}    # address -> until when
        self.all = []       # times of every wrong PIN

    def _tidy(self):
        old = self.clock() - LOCK_S
        self.all = [t for t in self.all if t > old]
        self.wrong = {a: l for a, l in ((a, [t for t in l if t > old]) for a, l in self.wrong.items()) if l}
        self.locked = {a: t for a, t in self.locked.items() if t > self.clock()}

    def allowed(self, address):
        self._tidy()
        return address not in self.locked and len(self.all) < TRIES_ALL

    def failed(self, address):
        now = self.clock()
        self.all.append(now)
        mine = self.wrong.setdefault(address, [])
        mine.append(now)
        if len(mine) >= TRIES:
            self.locked[address] = now + LOCK_S
            self.wrong.pop(address)

    def passed(self, address):
        self.wrong.pop(address, None)
