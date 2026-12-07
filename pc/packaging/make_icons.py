"""Builds the app icons (.ico for Windows, .icns for Mac) from the web app's 512 px icon."""
import os
import sys

from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
src = Image.open(os.path.join(HERE, "..", "..", "relay", "src", "icon-512.bin")).convert("RGBA")
src.save(os.path.join(HERE, "app.ico"), sizes=[(16, 16), (24, 24), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)])
if sys.platform == "darwin":
    src.resize((1024, 1024), Image.LANCZOS).save(os.path.join(HERE, "app.icns"))
print("icons ready")
