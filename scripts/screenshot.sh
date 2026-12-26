#!/bin/bash
# Ставит приложение и Shizuku на эмулятор, выдаёт доступ и проверяет переключатели.
set -x
PKG=com.rockomnadzor.control
mkdir -p shots
exec > >(tee shots/test.log) 2>&1
adb shell settings put global hide_error_dialogs 1
adb logcat -G 16M
adb install app/build/outputs/apk/debug/app-debug.apk || exit 1
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS

dump() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null; adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null; }
# нажать на элемент по тексту
press() {
  dump
  read PX PY < <(WHAT="$1" python3 -c "
import re,os
x=open('/tmp/ui.xml').read()
for n in re.findall(r'<node [^>]*>', x):
    if re.search(r'(text|content-desc)=\"[^\"]*(' + os.environ['WHAT'] + ')', n):
        a,b,c,d=map(int,re.search(r'bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"', n).groups())
        print((a+c)//2,(b+d)//2); break")
  [ -n "$PX" ] && adb shell input tap $PX $PY && sleep 3
}

# Shizuku
adb install shizuku.apk
S=moe.shizuku.privileged.api
adb shell am start -W -n $S/moe.shizuku.manager.MainActivity; sleep 8
LIB=$(adb shell pm path $S | head -1 | sed 's/package://; s/base.apk//' | tr -d '\r')
adb shell ${LIB}lib/x86_64/libshizuku.so
sleep 6

adb shell am start -W -n $PKG/.MainActivity; sleep 6
adb exec-out screencap -p > shots/1-setup.png
press "Дать доступ"
adb exec-out screencap -p > shots/2-ask.png
dump; grep -o "text=\"[^\"]*\"" /tmp/ui.xml
press "Allow all the time|Всегда|Разрешить"
sleep 8
adb exec-out screencap -p > shots/3-granted.png

open_panel() { adb shell am start -n $PKG/.OpenActivity; sleep 4; }
open_panel
adb exec-out screencap -p > shots/4-panel.png
# координаты макета 736×1308 → пиксели (экран 1080×2400)
at() { python3 -c "s=min(1080/736,2400/1100); print(int((1080-736*s)/2+$1*s), int((2400-1308*s)*0.3+$2*s))"; }
tap() { adb shell input tap $(at $1 $2); sleep 4; }
state() {
  echo "STATE $1: wifi=$(adb shell settings get global wifi_on) data=$(adb shell settings get global mobile_data) bt=$(adb shell settings get global bluetooth_on) air=$(adb shell settings get global airplane_mode_on) rot=$(adb shell settings get system accelerometer_rotation) dnd=$(adb shell settings get global zen_mode) night=$(adb shell cmd uimode night) bright=$(adb shell settings get system screen_brightness)"
}
state before
tap 148 308; tap 290 477; tap 135 943; tap 134 632; tap 445 788; tap 248 279
state toggled
adb exec-out screencap -p > shots/5-toggled.png
tap 148 308; tap 290 477; tap 135 943; tap 134 632; tap 445 788; tap 248 279
state restored
tap 148 180; state airplane-on
tap 135 943
adb exec-out screencap -p > shots/6-airplane.png
tap 135 943; tap 148 180; state airplane-off
adb shell input swipe $(at 446 640) $(at 446 420) 600; sleep 3
adb shell input swipe $(at 601 640) $(at 601 500) 600; sleep 3
state sliders
adb exec-out screencap -p > shots/7-sliders.png
tap 290 788; sleep 3; echo "record pid: $(adb shell pidof screenrecord)"
open_panel; adb exec-out screencap -p > shots/8-recording.png
tap 290 788; sleep 2; adb shell ls -la /sdcard/Movies
open_panel
tap 699 655; adb exec-out screencap -p > shots/11-player.png
tap 699 757; adb exec-out screencap -p > shots/12-connect.png
tap 220 766; sleep 4; adb shell ls -la /sdcard/Pictures/Screenshots
# нажатие мимо закрывает, ручка открывает снова
open_panel
adb shell input swipe 540 2300 540 1200 200; sleep 3
adb exec-out screencap -p > shots/9-closed.png
adb shell input swipe 1070 420 800 420 250; sleep 3
adb exec-out screencap -p > shots/10-handle.png
# управление жестами: полоска должна открывать панель, а не срабатывать как «Назад»
adb shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural; sleep 5
echo "NAV mode: $(adb shell settings get secure navigation_mode)"
adb shell am force-stop $PKG; sleep 1
adb logcat -c
adb shell am start -W -n $PKG/.MainActivity; sleep 5
# полоска на главном экране: свайп и отдельно нажатие
adb shell input keyevent HOME; sleep 3
adb exec-out screencap -p > shots/15-home.png
adb shell input swipe 1075 500 750 500 250; sleep 3
adb exec-out screencap -p > shots/13-gesture.png
adb shell input keyevent BACK; sleep 3
adb shell input tap 1060 500; sleep 3
adb exec-out screencap -p > shots/16-tap.png
adb shell input keyevent BACK; sleep 3
echo GESTURE-LOG; adb logcat -d -s iosctl | grep -E "handle|panel"
adb shell am start -W -n $PKG/.MainActivity; sleep 4
press "Добавить кнопку в шторку"
adb exec-out screencap -p > shots/14-tile.png
adb logcat -d | grep -A30 "FATAL EXCEPTION" | head -60
adb logcat -d -s iosctl | grep -v pidof | tail -60
