#!/usr/bin/env bash
set -euo pipefail
python3 -m venv "$RUNNER_TEMP/uitest"
venv="$RUNNER_TEMP/uitest/bin"
"$venv/pip" install --quiet uiautomator2==3.10.1
sudo apt-get update -qq
sudo apt-get install -y -qq espeak-ng ffmpeg > "$RUNNER_TEMP/packages.log"
script="The computer is on the table. We are learning about the internet. The server is in the office. We can connect to the network."
# Generate speech entirely on the CI host. The APK does not contain this voice.
(
  cd "$RUNNER_TEMP"
  if "$venv/pip" install --quiet piper-tts==1.3.0 && \
     timeout 70 "$venv/python" -m piper.download_voices en_US-lessac-medium && \
     echo "$script" | timeout 60 "$venv/python" -m piper -m en_US-lessac-medium.onnx -f voice.wav && test -s voice.wav; then
      echo 'Generated local English voice sample'
  else
      espeak-ng -v en-us -s 135 -g 4 -w voice.wav "$script"
  fi
  ffmpeg -loglevel error -f lavfi -i color=c=0x153732:s=480x270:r=12 -stream_loop 2 -i voice.wav \
    -af 'apad=pad_dur=1' -shortest -c:v libx264 -pix_fmt yuv420p -c:a aac -ar 44100 -ac 2 -movflags +faststart LingWave-test.mp4
)
