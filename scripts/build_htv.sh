#!/usr/bin/env bash
set -euo pipefail
root=$PWD
version=ba60d211274cd56bb43a9f7c8c5710eff5577804
mkdir -p work
git init -q work/htv
cd work/htv
git fetch --depth=1 https://github.com/HTWMedia/HTV.git "$version"
git checkout --detach FETCH_HEAD
git apply --unidiff-zero "$root/scripts/htv.patch"
mkdir -p assets/licenses
cp LICENSE assets/licenses/HTV.txt
echo "HTWMedia/HTV $version. E900V22F changes: ARM32 packaging, custom IPTV subscription, cache and proxy fallback, firmware updates." > assets/licenses/HTV-NOTICE.txt
echo '    - assets/licenses/' >> pubspec.yaml
cp "$root/scripts/htv_subscription_test.dart" test/
chmod +x android/gradlew
flutter config --no-analytics
flutter pub get
flutter test --no-pub test/htv_subscription_test.dart
flutter build apk --no-pub --release --target-platform android-arm
cp build/app/outputs/flutter-apk/app-release.apk ../HTV-unsigned.apk
"$ANDROID_HOME/build-tools/34.0.0/aapt" dump badging ../HTV-unsigned.apk > ../htv-info.txt
grep -F "package: name='com.htwmedia.htv'" ../htv-info.txt
grep -F "native-code: 'armeabi-v7a'" ../htv-info.txt
grep -F 'launchable-activity:' ../htv-info.txt
