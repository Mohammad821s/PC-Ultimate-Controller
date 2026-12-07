#!/bin/bash
# Shows the link and QR code that connect a phone to this Mac.
HERE="$(cd "$(dirname "$0")" && pwd)"
"$HERE/.venv/bin/python" "$HERE/server.py" --phone-link
