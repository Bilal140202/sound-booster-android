#!/bin/sh
# Installs the debug APK on a running emulator, opens the app, switches the boost on,
# photographs the result and fails the run if the app crashed.
set -e

PKG=com.ansaribilal.soundbooster.debug
ACT=$PKG/com.ansaribilal.soundbooster.MainActivity

adb install -r apk/volumebooster-debug.apk
adb logcat -c
adb shell am start -W -n "$ACT"
sleep 8

PID=$(adb shell pidof "$PKG" || true)
if [ -z "$PID" ]; then
  echo "::error::the app is not running after launch"
  adb logcat -d -s AndroidRuntime:E | tail -80
  exit 1
fi
adb exec-out screencap -p > screenshot-1-start.png

adb shell uiautomator dump /sdcard/ui.xml > /dev/null
adb pull /sdcard/ui.xml ui.xml > /dev/null
COORDS=$(grep -o 'resource-id="[^"]*powerSwitch"[^>]*' ui.xml \
  | sed 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/' \
  | awk '{print int(($1+$3)/2), int(($2+$4)/2)}')

if [ -n "$COORDS" ]; then
  adb shell input tap $COORDS
  sleep 6
else
  echo "::warning::could not find the boost switch to tap"
fi
adb exec-out screencap -p > screenshot-2-on.png

# What the platform actually wired: the effect chain per session, from the audio flinger.
adb shell dumpsys media.audio_flinger > flinger-after-boost.txt 2>/dev/null || true
echo "--- loudness effects in the flinger dump"
grep -i -n "loudness" flinger-after-boost.txt | head -20 || echo "none listed"

# Play audio from another app so its session exists, then look again.
adb push test-tone.mp3 /sdcard/Download/test-tone.mp3 > /dev/null 2>&1 || true
adb shell am start -a android.intent.action.VIEW -d file:///sdcard/Download/test-tone.mp3 -t audio/mpeg > /dev/null 2>&1 || echo "no media app on this image"
sleep 6
adb shell dumpsys media.audio_flinger > flinger-during-playback.txt 2>/dev/null || true
echo "--- loudness effects while another app plays"
grep -i -n "loudness" flinger-during-playback.txt | head -20 || echo "none listed"

adb shell cmd statusbar expand-notifications || true
sleep 3
adb exec-out screencap -p > screenshot-3-notification.png

if adb logcat -d | grep -q "FATAL EXCEPTION"; then
  echo "::error::the app crashed"
  adb logcat -d | grep -A 40 "FATAL EXCEPTION"
  exit 1
fi
echo "app still running with pid $PID"
