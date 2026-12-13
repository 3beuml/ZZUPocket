#!/usr/bin/env bash
# README 截图脚本：在模拟器/真机上逐页导航并截图到 docs/screenshots/
#
# 前置：
#   1. 设备已连接（adb devices 可见）
#   2. 已安装 debug 包并灌好演示数据：
#        ./gradlew :app:assembleDebug
#        adb install -r app/build/outputs/apk/debug/app-debug.apk
#        adb shell am broadcast -n com.zzupocket.app/.debug.DemoSeedReceiver
#
# 用法：bash tools/shot-readme.sh [输出目录]
set -euo pipefail

ADB="${ADB:-adb}"
OUT="${1:-docs/screenshots}"
PKG="com.zzupocket.app"
mkdir -p "$OUT"

# 截图前统一：关掉动画，避免截到过渡帧
$ADB shell settings put global window_animation_scale 0 >/dev/null 2>&1 || true
$ADB shell settings put global transition_animation_scale 0 >/dev/null 2>&1 || true
$ADB shell settings put global animator_duration_scale 0 >/dev/null 2>&1 || true

shot() {
  local name="$1"
  $ADB exec-out screencap -p > "$OUT/$name.png"
  echo "  ✓ $name.png"
}

tap()   { $ADB shell input tap "$1" "$2"; $ADB shell sleep "${3:-1.2}"; }
swipe() { $ADB shell input swipe "$1" "$2" "$3" "$4" "${5:-300}"; $ADB shell sleep "${6:-1.2}"; }

# 屏幕 1080×2400 下的坐标（底部导航四项：今天 / 课表 / 学习记录 / 更多）
NAV_TODAY=(135 2290)
NAV_SCHEDULE=(405 2290)
NAV_FOCUS=(675 2290)
NAV_MORE=(945 2290)

echo "启动 App…"
$ADB shell am force-stop $PKG
$ADB shell am start -n $PKG/.MainActivity >/dev/null
$ADB shell sleep 5

echo "截图：今天"
shot today
# 下滑看电量与校园卡
swipe 540 1800 540 900 400 1.5
shot today_scrolled

echo "截图：课表"
tap "${NAV_SCHEDULE[@]}" 2
shot schedule

echo "截图：学习记录"
tap "${NAV_FOCUS[@]}" 2
shot focus

echo "截图：更多"
tap "${NAV_MORE[@]}" 2
shot more

echo "完成，输出在 $OUT/"
echo "注意：截图里的数据全部是虚构演示数据。"
