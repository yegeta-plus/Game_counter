#!/usr/bin/env bash
set -euo pipefail

# Build the PlusZone Game Counter React web app into an Android Debug APK using Capacitor.
# Output Android project lives in ./android-capacitor so the existing native Kotlin/Compose
# project in ./android is never overwritten.

OPEN_STUDIO=false
if [[ "${1:-}" == "--open" ]]; then
  OPEN_STUDIO=true
fi

echo "1/4 Building React web app (dist/)..."
npm run build

if ! node -e "require.resolve('@capacitor/core')" >/dev/null 2>&1; then
  echo "2/4 Installing Capacitor dependencies..."
  npm install @capacitor/core @capacitor/android
  npm install -D @capacitor/cli
else
  echo "2/4 Capacitor dependencies already installed."
fi

if [[ ! -d "android-capacitor" ]]; then
  echo "3/4 Creating Capacitor Android project in ./android-capacitor..."
  npx cap add android
else
  echo "3/4 Syncing web build into ./android-capacitor..."
  npx cap sync android
fi

if [[ "$OPEN_STUDIO" == true ]]; then
  echo "4/4 Opening ./android-capacitor in Android Studio..."
  npx cap open android
  exit 0
fi

echo "4/4 Building Debug APK via Gradle..."
cd android-capacitor
./gradlew assembleDebug
echo ""
echo "Debug APK ready at:"
echo "  android-capacitor/app/build/outputs/apk/debug/app-debug.apk"
