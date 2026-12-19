#!/usr/bin/env bash
# Experimento rápido: login do Google com várias identificações de navegador (só informativo).
set -u
PKG=com.krul.idlebox
ACT=$PKG/.MainActivity
APK=android/app/build/outputs/apk/debug/app-debug.apk
OUT=prints
mkdir -p "$OUT"
adb install -r -g "$APK" || exit 1
adb logcat -c
adb shell am start -S -W -n $ACT --ez demo true > /dev/null
sleep 30
for ua in auto chromeplus chromepc safari firefox; do
  adb shell am start -W -n $ACT --es abrir google --es ua "$ua" --el espera 300 > /dev/null
  sleep 24
  adb exec-out screencap -p > "$OUT/g-$ua.png"
  adb shell input keyevent KEYCODE_BACK; sleep 1
done
echo "---- google"
adb logcat -d -s IdleBoxTest:I | grep " google " || true
exit 0
