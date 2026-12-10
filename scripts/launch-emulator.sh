#!/usr/bin/env bash
set -euo pipefail

export ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Library/Android/sdk}}"
export ANDROID_HOME="${ANDROID_HOME:-$ANDROID_SDK_ROOT}"
export ANDROID_AVD_HOME="${ANDROID_AVD_HOME:-$HOME/.android/avd}"

exec "$ANDROID_SDK_ROOT/emulator/emulator" \
  -avd yosei-pad \
  -gpu host \
  -no-boot-anim \
  -no-metrics \
  -netdelay none \
  -netspeed full \
  "$@"
