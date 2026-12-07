#!/bin/bash
# PC Ultimate Controller server for macOS: installs what it needs and starts it at every login.
# Run once from Terminal:  bash setup_mac.sh
set -e
HERE="$(cd "$(dirname "$0")" && pwd)"
LABEL="com.mohammad.pcultimate"
PLIST="$HOME/Library/LaunchAgents/$LABEL.plist"

if ! command -v python3 >/dev/null 2>&1; then
  echo "Python 3 is missing. macOS will offer to install the developer tools now; run this script again afterwards."
  xcode-select --install || true
  exit 1
fi

echo "Installing the server's Python packages..."
python3 -m venv "$HERE/.venv"
"$HERE/.venv/bin/pip" install --upgrade pip >/dev/null
"$HERE/.venv/bin/pip" install -r "$HERE/requirements-mac.txt"

mkdir -p "$HOME/Library/LaunchAgents"
cat > "$PLIST" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>Label</key><string>$LABEL</string>
  <key>ProgramArguments</key>
  <array>
    <string>$HERE/.venv/bin/python</string>
    <string>$HERE/server.py</string>
  </array>
  <key>WorkingDirectory</key><string>$HERE</string>
  <key>RunAtLoad</key><true/>
  <key>KeepAlive</key><true/>
  <key>StandardOutPath</key><string>$HERE/server.out</string>
  <key>StandardErrorPath</key><string>$HERE/server.out</string>
</dict>
</plist>
EOF

launchctl bootout "gui/$(id -u)/$LABEL" 2>/dev/null || true
launchctl bootstrap "gui/$(id -u)" "$PLIST"

REAL_PY="$("$HERE/.venv/bin/python" -c 'import sys, os; print(os.path.realpath(sys.executable))')"
echo
echo "The server is running and will start by itself at every login."
echo
echo "One last step: allow it to move the pointer and type."
echo "  System Settings > Privacy & Security > Accessibility > + and add:"
echo "  $REAL_PY"
echo "(Press Cmd+Shift+G in the file window and paste that path.)"
open "x-apple.systempreferences:com.apple.preference.security?Privacy_Accessibility" || true
echo
echo "To connect a phone (iPhone or Android), scan the QR code that opens now."
echo "You can show it again any time with:  bash phone_link.sh"
"$HERE/.venv/bin/python" "$HERE/server.py" --phone-link || true
