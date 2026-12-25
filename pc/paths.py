"""Where the server keeps its own files (settings, log, icons).

Run from the source folder, everything stays next to the code, as before. The installed app
(Windows installer or Mac app) can't write next to its code, so it keeps them in the user's
app-data folder instead, and on first start brings over the settings of an earlier copy
from the source folder, so paired phones stay paired.
"""
import os
import shutil
import sys

FROZEN = getattr(sys, "frozen", False)
CODE = os.path.dirname(os.path.abspath(__file__))


def _data_dir():
    if not FROZEN:
        return CODE
    if sys.platform == "darwin":
        d = os.path.expanduser("~/Library/Application Support/PC Ultimate Controller")
    else:
        d = os.path.join(os.environ.get("LOCALAPPDATA") or os.path.expanduser("~"), "PC Ultimate Controller")
    os.makedirs(d, exist_ok=True)
    return d


DATA = _data_dir()


def migrate_legacy():
    """Copies config.json (and shortcut icons) from a copy that was run from source before."""
    if not FROZEN or os.path.exists(os.path.join(DATA, "config.json")):
        return None
    for old in (os.path.expanduser("~/Documents/PC-Ultimate-Controller"), os.path.expanduser("~/PC-Ultimate-Controller")):
        cfg = os.path.join(old, "config.json")
        if os.path.isfile(cfg):
            try:
                shutil.copy2(cfg, os.path.join(DATA, "config.json"))
                for name in ("tls_key.pem", "tls_cert.pem"):  # phones know this PC by its certificate
                    if os.path.isfile(os.path.join(old, name)):
                        shutil.copy2(os.path.join(old, name), os.path.join(DATA, name))
                if os.path.isdir(os.path.join(old, "icons")):
                    shutil.copytree(os.path.join(old, "icons"), os.path.join(DATA, "icons"), dirs_exist_ok=True)
                return old
            except OSError:
                return None
    return None
