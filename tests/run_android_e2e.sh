#!/usr/bin/env bash
# CI emülatöründe çalışır: 390x844dp ekran, UI testi, çıktıları toplar.
set -u
adb shell wm size 1080x2337
adb shell wm density 443
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS || true
# emülatörün kendi (launcher/system) ANR pencereleri testi bloklamasın
adb shell settings put global anr_show_background 0 || true
adb shell settings put global hide_error_dialogs 1 || true
mkdir -p e2e-out
(cd android && ./gradlew connectedDebugAndroidTest --no-daemon \
  -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true \
  -Pandroid.testInstrumentationRunnerArguments.server=http://10.0.2.2:8799 \
  -Pandroid.testInstrumentationRunnerArguments.pin=0000)
rc=$?
adb pull /sdcard/Android/data/com.defterdar.app/files/e2e e2e-out/ || true
adb logcat -d > e2e-out/logcat.txt || true
grep -E "DefterdarE2E|AndroidRuntime|FATAL" e2e-out/logcat.txt > e2e-out/logcat-onemli.txt || true
cp -r android/app/build/reports/androidTests e2e-out/reports 2>/dev/null || true
exit $rc
