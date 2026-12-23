#!/usr/bin/env bash
set -euo pipefail

version=$(sed -n 's/^VERSION_NAME=//p' gradle.properties)
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+(-[A-Za-z0-9.-]+)?$ ]] || exit 1
if [[ "${1:-}" == release ]]; then
  requested=${INPUT_VERSION:-${RELEASE_TAG:-}}
  if [[ "${requested#v}" != "$version" || ( "$GITHUB_REF" == refs/tags/* && "$GITHUB_REF" != "refs/tags/v$version" ) ]]; then
    echo "::error::Release version and tag must match VERSION_NAME"
    exit 1
  fi
fi

uname -m
[[ "$(uname -m)" == arm64 ]]
java -version
xcodebuild -version
xcrun simctl list devices available
sdkmanager "platforms;android-37"

repo=$(mktemp -d)
./gradlew clean
./gradlew check assemble :foliate-kmp-core:iosSimulatorArm64Test :foliate-kmp-compose:iosSimulatorArm64Test
python3 .github/scripts/check-results.py
./gradlew publishToMavenLocal "-Dmaven.repo.local=$repo"
python3 .github/scripts/check-results.py "$repo" "$version"
bash verification/consumer/verify.sh "$repo" "$version"
