#!/usr/bin/env bash
# 不依赖 Gradle / AGP 的最小构建脚本，只需要 Android SDK (build-tools + platform)
# 用法: ANDROID_HOME=/path/to/sdk XP_API_JAR=/path/to/api-82.jar ./build.sh
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK" ]; then echo "请设置 ANDROID_HOME"; exit 1; fi
BT="$SDK/build-tools/34.0.0"
[ -d "$BT" ] || BT="$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)"
AJ="$SDK/platforms/android-34/android.jar"
[ -f "$AJ" ] || AJ="$(ls -d "$SDK"/platforms/android-*/android.jar | sort -V | tail -1)"
XP="${XP_API_JAR:-$ROOT/app/libs/api-82.jar}"

BUILD="$ROOT/build"
OUT="$ROOT/dist"
mkdir -p "$BUILD/gen" "$BUILD/classes" "$BUILD/dex" "$OUT"

echo "[1/6] aapt2 compile"
"$BT/aapt2" compile --dir "$ROOT/app/src/main/res" -o "$BUILD/res.zip"

echo "[2/6] aapt2 link"
"$BT/aapt2" link \
  -o "$BUILD/base.apk" \
  -I "$AJ" \
  --manifest "$ROOT/app/src/main/AndroidManifest.xml" \
  -A "$ROOT/app/src/main/assets" \
  --java "$BUILD/gen" \
  --min-sdk-version 26 --target-sdk-version 34 \
  --version-code 2 --version-name 1.0.1 \
  "$BUILD/res.zip"

echo "[3/6] javac"
find "$ROOT/app/src/main/java" "$BUILD/gen" -name '*.java' > "$BUILD/sources.txt"
javac --release 8 -encoding UTF-8 -nowarn \
  -classpath "$AJ:$XP" \
  -d "$BUILD/classes" \
  @"$BUILD/sources.txt"

echo "[4/6] d8"
find "$BUILD/classes" -name '*.class' > "$BUILD/classes.txt"
"$BT/d8" --lib "$AJ" --min-api 26 --output "$BUILD/dex" @"$BUILD/classes.txt"

echo "[5/6] package"
cp "$BUILD/base.apk" "$BUILD/unsigned.apk"
(cd "$BUILD/dex" && zip -q -j "$BUILD/unsigned.apk" classes.dex)
"$BT/zipalign" -f 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"

echo "[6/6] sign"
KS="$ROOT/debug.keystore"
if [ ! -f "$KS" ]; then
  keytool -genkeypair -keystore "$KS" -alias toybypass -keyalg RSA -keysize 2048 \
    -validity 10000 -storepass android -keypass android \
    -dname "CN=ToyBypass, O=ToyBypass, C=CN" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
  --v2-signing-enabled true --v3-signing-enabled true \
  --out "$OUT/BiliToyBypass-1.0.apk" "$BUILD/aligned.apk"

echo "OK -> $OUT/BiliToyBypass-1.0.apk"
