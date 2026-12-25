#!/bin/bash
# in the emulator: one tap, pairing, picture, menu, end
set -x
P=com.mohammad.pcultimate; O=$PWD/out; mkdir -p $O
shot() { adb exec-out screencap -p > $O/$1.png; }
adb install -r -g app/build/outputs/apk/debug/app-debug.apk || exit 1
adb shell settings put secure immersive_mode_confirmations confirmed; adb shell wm size 1280x800; adb shell wm density 160; adb root; sleep 3
adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 0
cat > /tmp/pc.xml <<X
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><string name="host">10.0.2.2</string><int name="port" value="8765" /></map>
X
cat > /tmp/play.xml <<X
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><string name="height">720</string><int name="fps" value="30" /><int name="mbps" value="5" /><string name="stats">line</string></map>
X
for f in pc play; do adb push /tmp/$f.xml /data/local/tmp/; adb shell "run-as $P sh -c 'mkdir -p shared_prefs && cat /data/local/tmp/$f.xml > shared_prefs/$f.xml'"; done
adb logcat -c
adb shell am start -W -n $P/.MainActivity -a $P.PLAY
sleep 6; shot 1_starting
for i in $(seq 1 30); do adb shell dumpsys activity activities | grep -m1 "ResumedActivity.*PlayActivity" && break; sleep 2; done
sleep 25; shot 2_stream; sleep 8; shot 3_stream
adb shell input tap 300 300; adb shell input swipe 400 400 700 600 300
adb shell input keyevent KEYCODE_BACK; sleep 2; shot 4_menu
adb shell uiautomator dump /sdcard/ui.xml; adb pull /sdcard/ui.xml $O/ui.xml
tap() { python3 - "$1" <<'PY'
import re,sys,subprocess
s=open('out/ui.xml',encoding='utf-8').read()
m=re.search(r'text="'+re.escape(sys.argv[1])+r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',s)
if m:
    a=list(map(int,m.groups())); subprocess.run(['adb','shell','input','tap',str((a[0]+a[2])//2),str((a[1]+a[3])//2)]); print('tapped',sys.argv[1])
else: print('NOT FOUND',sys.argv[1])
PY
}
tap "Buttons on the screen"; sleep 2; shot 5_buttons
tap "End"; sleep 5; shot 6_ended
# a second start must not pair again
adb shell am start -W -n $P/.MainActivity -a $P.PLAY; sleep 22; shot 7_again
adb logcat -d -v time | grep -v "pending audio" | grep -E "ANR in|limelight|AndroidRuntime|pcultimate|MediaCodec" | tail -c 60000 > $O/logcat.txt
adb shell "cat /data/anr/*" 2>/dev/null | grep -A45 "\"main\" prio" | head -200 > $O/anr.txt; adb shell uptime > $O/load.txt
grep -A25 "FATAL EXCEPTION" $O/logcat.txt > $O/crash.txt
exit 0
