#!/bin/bash
# Ставит лаунчер на эмулятор главным экраном и снимает скриншоты.
set -x
mkdir -p shots
exec > >(tee shots/test.log) 2>&1
PKG=com.rockomnadzor.ioslauncher
mkdir -p shots
adb logcat -G 16M
adb install app/build/outputs/apk/debug/app-debug.apk || exit 1
adb shell cmd overlay enable com.android.internal.systemui.navbar.gestural
adb shell cmd package set-home-activity $PKG/.MainActivity
sleep 8
adb shell input keyevent 3
sleep 8
shot() { sleep 2; adb exec-out screencap -p > shots/$1.png; }
swipe() { adb shell input swipe $1 $2 $3 $4 ${5:-200}; sleep 1; }
# позиции значков первой страницы и дока берём из сохранённой раскладки экрана 1080x2400
shot 01-home
swipe 900 1300 150 1300 300
sleep 3
shot 02-next
adb logcat -d -s ioshome | tail -20
adb shell input keyevent 3; sleep 2
swipe 540 800 540 1600
adb shell input text "set"
shot 04-search
adb shell input keyevent 4; adb shell input keyevent 4; sleep 1
adb shell input keyevent 3; sleep 2
# долгое нажатие на пустое место: режим правки
swipe 540 1880 540 1880 900
shot 05-edit
adb shell input keyevent 3; sleep 2
# папка: перетаскиваем первый значок первой страницы на второй
drag() {
  adb shell input motionevent DOWN $1 $2; sleep 1
  for k in 1 2 3 4 5; do adb shell input motionevent MOVE $(($1 + ($3 - $1) * k / 5)) $(($2 + ($4 - $2) * k / 5)); done
  sleep 1.2
  adb shell input motionevent MOVE $(($3 + 2)) $4; sleep 0.5
  adb shell input motionevent UP $3 $4; sleep 1
}
drag 164 ${ICON_Y:-915} 413 ${ICON_Y:-915}
shot 06-folder-made
adb shell input keyevent 3; sleep 1
adb shell input tap 164 ${ICON_Y:-915}
shot 07-folder-open
adb shell am start -n $PKG/.SettingsActivity; sleep 3
shot 08-settings
adb logcat -d | grep -iE "RuntimeShader|sksl|Shader" | head -10
adb logcat -d -s ioshome | tail -30
adb logcat -d | grep -A30 "FATAL EXCEPTION" | head -60
true
