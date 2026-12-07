#!/bin/bash
# Stops the server and removes it from login items. Run setup_mac.sh to bring it back.
LABEL="com.mohammad.pcultimate"
launchctl bootout "gui/$(id -u)/$LABEL" 2>/dev/null || true
rm -f "$HOME/Library/LaunchAgents/$LABEL.plist"
echo "Stopped."
