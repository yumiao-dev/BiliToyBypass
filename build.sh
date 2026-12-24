#!/usr/bin/env bash
# 构建 BiliToyBypass（Kotlin + Compose + Miuix）
set -e
ROOT="$(cd "$(dirname "$0")" && pwd)"
: "${ANDROID_HOME:=/opt/android-sdk}"
export ANDROID_HOME
echo "sdk.dir=$ANDROID_HOME" > "$ROOT/local.properties"
cd "$ROOT"
gradle :app:assembleRelease --no-daemon -q
mkdir -p dist
cp app/build/outputs/apk/release/app-release.apk "dist/BiliToyBypass_$(grep -oP "versionName '\K[^']+" app/build.gradle).apk"
echo "OK: $(ls -lh dist/*.apk | tail -1)"
