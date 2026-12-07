#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
temp="$(mktemp -d)"
trap 'rm -rf "$temp"' EXIT
javac -d "$temp" app/src/main/java/app/soundcircle/android/Room.java tests/RoomSmokeTest.java
java -cp "$temp" app.soundcircle.android.RoomSmokeTest
