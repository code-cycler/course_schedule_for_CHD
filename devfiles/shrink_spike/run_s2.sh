#!/bin/bash
# 第二轮 S2：调试开关后面的类，正式包里是否被裁掉。复用已准备好的隔离副本 S2。
# 只在 /tmp/chd_spike 下的隔离副本里操作，不碰主工作树，不装真机，不动 git。
set -u
WORK=/tmp/chd_spike
export JAVA_HOME=/Users/miao/.gradle/jdks/eclipse_adoptium-17-aarch64-os_x.2/jdk-17.0.19+10/Contents/Home

cd "$WORK/S2" || exit 21
echo "===== S2: 调试开关后面的类，正式包里是否被裁掉 ====="
./gradlew :app:assembleRelease --console=plain -x lintVitalRelease > "$WORK/S2-build.log" 2>&1
echo "S2 gradle exit=$?"
grep -nE 'What went wrong' -A 6 "$WORK/S2-build.log" | head -20
tail -4 "$WORK/S2-build.log"
APK=$(ls app/build/outputs/apk/release/*.apk 2>/dev/null | head -1)
MAPDIR=app/build/outputs/mapping/release
echo "APK: $APK"
[ -n "$APK" ] && ls -la "$APK"
echo "--- 生效的混淆配置文件 ---"
grep -nE 'proguardFiles|isMinifyEnabled|isShrinkResources' app/build.gradle.kts
echo "--- 项目自带 keep 规则 ---"
grep -vE '^\s*(#|$)' app/proguard-rules.pro | head -60
if [ -d "$MAPDIR" ]; then
  echo "--- mapping 里的探针类（期望：Debug 为 0、Always 为 1 以上）---"
  echo "Debug:  $(grep -cE 'SpikeProbeDebug' "$MAPDIR/mapping.txt")"
  echo "Always: $(grep -cE 'SpikeProbeAlways' "$MAPDIR/mapping.txt")"
  echo "--- usage.txt（被裁类清单）里的探针 ---"
  grep -E 'SpikeProbe' "$MAPDIR/usage.txt" 2>/dev/null | head -5
  echo "--- mapping 里的相机与扫码类行数 ---"
  grep -cE '^(com\.google\.mlkit|com\.google\.android\.gms\.[a-z.]*mlkit|com\.google\.android\.gms\.vision|androidx\.camera)' "$MAPDIR/mapping.txt"
  echo "--- mapping 里二维码与数字码相关的类 ---"
  grep -E '^[a-zA-Z0-9_.]*(QrSubmit|QrScan|QrAnalyzer|QrPayload|QrCode|NumberCode|NumberConfirm)[a-zA-Z0-9_.]* ' "$MAPDIR/mapping.txt" | cut -d' ' -f1 | head -60
fi
if [ -n "$APK" ]; then
  rm -rf "$WORK/S2-dex"; mkdir -p "$WORK/S2-dex"
  unzip -q -o "$WORK/S2/$APK" "classes*.dex" -d "$WORK/S2-dex"
  echo "--- dex 里的标记字符串（期望：DEBUG_GATED 为 0、ALWAYS 为 1 以上）---"
  echo "DEBUG_GATED: $(cat "$WORK"/S2-dex/classes*.dex | strings | grep -c 'DEBUG_GATED_MARKER_7f3a')"
  echo "ALWAYS:      $(cat "$WORK"/S2-dex/classes*.dex | strings | grep -c 'ALWAYS_MARKER_91c')"
  echo "--- 基线正式包 dex 里二维码与数字码相关字符串数 ---"
  cat "$WORK"/S2-dex/classes*.dex | strings | grep -cE 'QrSubmit|NumberCode|QrPayload|QrScan|QrAnalyzer'
fi
echo "===== S2 DONE ====="
