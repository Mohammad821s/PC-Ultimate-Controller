"""Windows: puts text, files and a picture on the clipboard and reads them back with PowerShell."""
import faulthandler
import os
import subprocess
import tempfile

import clip

faulthandler.dump_traceback_later(90, exit=True)

d = tempfile.mkdtemp()


def ps(cmd):
    out = subprocess.run(["powershell", "-NoProfile", "-STA", "-Command",
                          "[Console]::OutputEncoding=[Text.Encoding]::UTF8; Add-Type -AssemblyName System.Windows.Forms; " + cmd],
                         capture_output=True)
    return out.stdout.decode("utf-8").strip().replace("\r\n", "\n")


clip.set_text("سلام hello 😀\nline 2")
got = ps("Get-Clipboard -Raw")
assert got == "سلام hello 😀\nline 2", repr(got)
from PIL import Image  # noqa: E402

pic, txt = os.path.join(d, "صورة 1.png"), os.path.join(d, "b.txt")
Image.new("RGBA", (40, 30), (255, 0, 0, 128)).save(pic)
open(txt, "w").close()
clip.set_files([pic, txt])
got = ps("[Windows.Forms.Clipboard]::GetFileDropList()")
assert [os.path.basename(x) for x in got.split("\n")] == ["صورة 1.png", "b.txt"], repr(got)
clip.set_files([pic])
got = ps("$i=[Windows.Forms.Clipboard]::GetImage(); \"$($i.Width)x$($i.Height)\"; [Windows.Forms.Clipboard]::GetFileDropList().Count")
assert got == "40x30\n1", repr(got)
print("clip: ok")
