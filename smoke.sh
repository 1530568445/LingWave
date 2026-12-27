#!/usr/bin/env bash
# A disposable Android 15 virtual device for the hosted Linux job.
set -euo pipefail
apk="$1"
pkg=app.lingwave.viewer
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH"
export ANDROID_USER_HOME="$HOME/.android"
export ANDROID_AVD_HOME="$ANDROID_USER_HOME/avd"
mkdir -p "$ANDROID_AVD_HOME"
avd=lingwave_ci
image='system-images;android-35;google_apis;x86_64'
test -c /dev/kvm || { echo 'This job requires hardware virtualization.'; exit 1; }
if [[ ! -w /dev/kvm ]]; then
  sudo chgrp "$(id -gn)" /dev/kvm
  sudo chmod g+rw /dev/kvm
fi
# The headless emulator binary still links to PulseAudio on Ubuntu.
if ! dpkg-query -W -f='${Status}' libpulse0 2>/dev/null | grep -q 'install ok installed'; then
  sudo apt-get update -qq
  sudo apt-get install -y -qq libpulse0 libx11-6 libxcomposite1 libxkbcommon0 libxrandr2 libxi6 libxtst6 libnss3 > "$RUNNER_TEMP/host-deps.log"
fi
sdkmanager --install "emulator" "$image" > "$RUNNER_TEMP/sdk.log"
echo no | avdmanager create avd -f -n "$avd" -k "$image" -d pixel_6 -p "$ANDROID_AVD_HOME/$avd.avd"
# Honor the explicit AVD location even if a tools release writes its index under XDG.
if [[ ! -f "$ANDROID_AVD_HOME/$avd.ini" ]]; then
    test -s "$ANDROID_AVD_HOME/$avd.avd/config.ini"
    printf 'avd.ini.encoding=UTF-8\npath=%s\ntarget=android-35\n' "$ANDROID_AVD_HOME/$avd.avd" > "$ANDROID_AVD_HOME/$avd.ini"
fi
export ANDROID_SERIAL=emulator-5554
adb start-server
emulator -version
emulator -list-avds
emulator -accel-check
log="$RUNNER_TEMP/emulator.log"
cleanup_avd() {
  code=$?
  if ((code != 0)); then
    grep -Ei 'error|fatal|warning' "$log" | tail -30 || true
    adb devices || true
    if [[ -f "$RUNNER_TEMP/home.xml" ]]; then head -c 800 "$RUNNER_TEMP/home.xml"; fi
  fi
  if [[ -n "$emu" ]]; then kill "$emu" 2>/dev/null || true; fi
}
emu=""
trap cleanup_avd EXIT
emulator -port 5554 -avd "$avd" -no-window -gpu swiftshader -no-snapshot -noaudio \
  -no-boot-anim -camera-back none -camera-front none -cores 2 \
  -memory 2048 -partition-size 2048 -feature -Vulkan > "$log" 2>&1 &
emu=$!
ready=0
for t in $(seq 1 100); do
  if ! kill -0 "$emu" 2>/dev/null; then echo 'Emulator stopped before Android startup'; exit 1; fi
  if [[ "$(timeout 4 adb get-state 2>/dev/null || true)" == device ]] &&
     [[ "$(timeout 6 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '[:space:]' || true)" == 1 ]]; then
      ready=1; break
  fi
  sleep 2
done
test "$ready" = 1
echo 'Android booted'
adb shell input keyevent 82
adb shell settings put global stay_on_while_plugged_in 3
adb shell settings put system screen_off_timeout 600000
adb shell wm size 1080x2400
adb shell wm density 400
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
adb install -r "$apk"
adb shell am start -W -n "$pkg/.Main"
sleep 3
adb shell pidof "$pkg" || {
  adb logcat -d -b crash | tail -80
  exit 1
}
# A fresh image sometimes opens an unrelated system dialog after first boot.
# Never dismiss an app crash or an ANR of the application under test.
shown=0
app_pid=$(adb shell pidof "$pkg" | tr -d '\r')
for attempt in {1..6}; do
    if adb shell uiautomator dump /sdcard/lingwave.xml && adb pull /sdcard/lingwave.xml "$RUNNER_TEMP/home.xml"; then
        home="$RUNNER_TEMP/home.xml"
        if grep -q '选择手机里的视频' "$home" && grep -q '打开 YouTube 视频' "$home"; then
            shown=1
            break
        fi
        grep -oE 'text="[^"]+"' "$home" | head -20 || true
        if grep -q 'package="android"' "$home" && ! grep -Eq '听译伴|app.lingwave.viewer' "$home"; then
            adb shell input keyevent BACK
        fi
    fi
    test "$(adb shell pidof "$pkg" | tr -d '\r')" = "$app_pid"
    sleep 3
done
test "$shown" = 1
adb exec-out screencap -p > "$RUNNER_TEMP/lingwave-home.png"
echo 'PASS: Android 15 install, launch and source choices'
adb shell am force-stop "$pkg"
