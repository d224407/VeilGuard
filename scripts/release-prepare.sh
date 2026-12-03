#!/usr/bin/env bash
# Bump version in app/build.gradle.kts, then build the signed release APK
set -euo pipefail
VERSION="$1"
GRADLE=app/build.gradle.kts
CODE=$(sed -n 's/.*versionCode = \([0-9]*\).*/\1/p' "$GRADLE" | head -n1)
sed -i "s/versionCode = [0-9]*/versionCode = $((CODE + 1))/; s/versionName = \".*\"/versionName = \"$VERSION\"/" "$GRADLE"
gradle :app:assembleRelease --no-daemon
APK=$(ls app/build/outputs/apk/release/*.apk | head -n1)
cp "$APK" "app/build/outputs/apk/release/VeilGuard-$VERSION.apk"
