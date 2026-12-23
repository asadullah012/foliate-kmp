#!/usr/bin/env bash
# Usage: bash verification/consumer/verify.sh /absolute/path/to/staged-maven 0.1.0-beta02
set -euo pipefail
cd "$(dirname "$0")"
repo=$(cd "$1" && pwd)
version=$2
baseline=$(mktemp -d)
python3 fetch-baseline.py "$baseline"

# Compile the same sources twice. No beta02-only APIs belong in these consumers.
./gradlew -PcandidateRepo="$baseline" -PreaderVersion=0.1.0-beta01 \
  compileReleaseKotlinAndroid compileKotlinIosSimulatorArm64
./gradlew -PcandidateRepo="$repo" -PreaderVersion="$version" \
  assembleRelease iosSimulatorArm64ProcessResources linkDebugFrameworkIosSimulatorArm64

kotlin=$(awk -F'"' '/^kotlin = / {print $2}' ../../gradle/libs.versions.toml)
klib=("${KONAN_DATA_DIR:-$HOME/.konan}"/kotlin-native-prebuilt-macos-*-"$kotlin"/bin/klib)
python3 check-api.py "$baseline" "$repo" "$version" "${klib[0]}"
bash package-ios.sh
python3 check-packages.py
