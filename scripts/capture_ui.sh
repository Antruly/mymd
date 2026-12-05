#!/usr/bin/env bash
# Captures the eight UI evidence screenshots for issues #55/#56.
# Usage: scripts/capture_ui.sh light|dark [emulator-serial]
# Requires the debug APK installed and an emulator with the issue49 project.
set -u
export JAVA_HOME=${JAVA_HOME:-$HOME/.local/jdk}
export ANDROID_HOME=${ANDROID_HOME:-$HOME/.local/android-sdk}
export PATH=$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH
ADB="adb -s ${2:-emulator-5556}"
MODE="$1"

set_theme() {
  $ADB shell am force-stop com.mymd.app
  $ADB shell run-as com.mymd.app mkdir -p shared_prefs
  $ADB shell run-as com.mymd.app sh -c "'echo -e \"<?xml version=\\\"1.0\\\" encoding=\\\"utf-8\\\" standalone=\\\"yes\\\" ?>\\n<map>\\n    <string name=\\\"theme_mode\\\">$MODE</string>\\n</map>\" > shared_prefs/ui.xml'"
  $ADB shell settings put system user_rotation 0
  $ADB shell am start -n com.mymd.app/.MainActivity >/dev/null
  sleep 3
}

set_theme
$ADB exec-out screencap -p > "/tmp/ui-$MODE-workbench.png"

# Open 多轨编辑 and the existing project.
$ADB shell input tap 270 720
sleep 1.5
$ADB shell input tap 400 1975
sleep 3
$ADB exec-out screencap -p > "/tmp/ui-$MODE-editor-portrait.png"

$ADB shell settings put system user_rotation 1
sleep 2
$ADB exec-out screencap -p > "/tmp/ui-$MODE-editor-landscape.png"

# 导出 in the landscape header.
$ADB shell input tap 2180 147
sleep 2
$ADB exec-out screencap -p > "/tmp/ui-$MODE-export-sheet.png"

$ADB shell input keyevent KEYCODE_BACK
sleep 1
$ADB shell settings put system user_rotation 0
sleep 1
ls -l /tmp/ui-"$MODE"-*.png