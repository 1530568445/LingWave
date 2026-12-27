#!/usr/bin/env bash
# Run only in the ephemeral Linux build VM, on a new emulator.
set -euo pipefail
pkg=app.lingwave.viewer
apk="$1"
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH"
if [[ ! -c /dev/kvm ]]; then
    echo '::warning::KVM unavailable, skipping device launch checks.'
    exit 0
fi
if [[ ! -w /dev/kvm ]]; then sudo chgrp "$(id -gn)" /dev/kvm; sudo chmod g+rw /dev/kvm; fi
image='system-images;android-35;google_apis;x86_64'
sdkmanager --install "emulator" "$image" > "$RUNNER_TEMP/sdk.log"
echo no | avdmanager create avd --force --name lingwave_ci -k "$image" -d pixel_6
emulator -avd lingwave_ci -port 5554 -no-audio -no-window -no-boot-anim -gpu swiftshader_indirect -no-snapshot -memory 2048 -accel on > "$RUNNER_TEMP/emulator.log" 2>&1 &
emu=$!
trap 'kill "$emu" 2>/dev/null || true' EXIT
export ANDROID_SERIAL=emulator-5554
timeout 180 adb wait-for-device
for t in $(seq 1 90); do
    booted="$(adb shell getprop sys.boot_completed | tr -d '\r')"
    if [[ "$booted" == 1 ]]; then break; fi
    sleep 2
done
test "$booted" = 1
adb shell input keyevent 82
adb install -r "$apk"
adb shell am start -W -n "$pkg/.Main"
sleep 3
adb shell pidof "$pkg"
adb shell uiautomator dump /sdcard/lingwave.xml
adb pull /sdcard/lingwave.xml "$RUNNER_TEMP/home.xml"
grep -q '选择手机里的视频' "$RUNNER_TEMP/home.xml"
grep -q '打开 YouTube 视频' "$RUNNER_TEMP/home.xml"
adb exec-out screencap -p > "$RUNNER_TEMP/lingwave-home.png"
echo "Android 15 launch OK; local video and YouTube entry points present."
adb shell am force-stop "$pkg"
