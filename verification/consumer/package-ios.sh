#!/usr/bin/env bash
# Build simulator app bundles from the consumer frameworks and their resolved resources.
set -euo pipefail
cd "$(dirname "$0")"
sdk=$(xcrun --sdk iphonesimulator --show-sdk-path)
for module in headless turnkey; do
  build="$module/build"
  test -s "$build/bin/iosSimulatorArm64/debugFramework/ReaderConsumer.framework/ReaderConsumer"
  out="$build/outputs/simulator"
  app="$out/$module.app"
  mkdir -p "$app"
  cp ../../sample/src/commonMain/composeResources/files/alice.epub "$app/"
  rsync -a --delete "$build/processedResources/iosSimulatorArm64/main/" "$app/compose-resources/"
  cat > "$app/Info.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<plist version="1.0"><dict>
<key>CFBundleExecutable</key><string>Reader</string>
<key>CFBundleIdentifier</key><string>io.github.asadullah012.consumer.$module</string>
<key>CFBundleName</key><string>$module</string>
<key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleVersion</key><string>1</string>
<key>CFBundleShortVersionString</key><string>1.0</string>
<key>MinimumOSVersion</key><string>18.5</string>
<key>CADisableMinimumFrameDurationOnPhone</key><true/>
<key>UILaunchScreen</key><dict/>
</dict></plist>
PLIST
  xcrun --sdk iphonesimulator swiftc -sdk "$sdk" -target arm64-apple-ios18.5-simulator \
    -parse-as-library shared/iosMain/App.swift -F "$build/bin/iosSimulatorArm64/debugFramework" \
    -framework ReaderConsumer -o "$app/Reader"
  xcrun lipo "$app/Reader" -verify_arch arm64
  codesign --force --sign - "$app"
  codesign --verify "$app"
done
