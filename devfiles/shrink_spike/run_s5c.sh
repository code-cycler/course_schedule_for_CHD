#!/bin/bash
# S5c：数字码入口也隔开后的正式包里还剩什么。补丁已打过，这里只跑构建与对比。
# 只在 /tmp/chd_spike/S1 下操作。运行后用 pwd 自检，目录不对就立即退出。
set -u
WORK=/tmp/chd_spike
S1="$WORK/S1"
export JAVA_HOME=/Users/miao/.gradle/jdks/eclipse_adoptium-17-aarch64-os_x.2/jdk-17.0.19+10/Contents/Home

cd "$S1" || exit 52
if [ "$(pwd -P)" != "/private/tmp/chd_spike/S1" ]; then echo "目录不对，退出: $(pwd -P)"; exit 53; fi
echo "运行目录: $(pwd -P)"
grep -c 'debugImplementation' app/build.gradle.kts | sed 's/^/调试包专用依赖行数（应为 5）: /'

echo "===== S5a: 二维码与数字码入口都隔开后的正式包 ====="
./gradlew :app:assembleRelease --console=plain -x lintVitalRelease > "$WORK/S5-release.log" 2>&1
echo "S5a gradle exit=$?"
grep -E '^e: ' "$WORK/S5-release.log" | sed -E 's|^e: file://[^ ]*/(app/src/)|\1|' | head -30
grep -nE 'What went wrong' -A 8 "$WORK/S5-release.log" | head -24
tail -3 "$WORK/S5-release.log"
APK=$(ls app/build/outputs/apk/release/*.apk 2>/dev/null | tail -1)
MAP=app/build/outputs/mapping/release/mapping.txt
echo "APK: $APK"
[ -n "$APK" ] && ls -la "$APK"
AAPT=$(ls ~/Library/Android/sdk/build-tools/*/aapt2 | tail -1)
if [ -n "$APK" ]; then
  echo "--- 正式包权限里的相机（应为空）---"
  "$AAPT" dump badging "$APK" 2>/dev/null | grep -E 'CAMERA|hardware.camera'
  echo "--- 正式包清单里本项目与相机、扫码库的组件 ---"
  "$AAPT" dump xmltree --file AndroidManifest.xml "$APK" 2>/dev/null | grep -E 'E: (activity|receiver|service)' -A 3 \
    | grep -E 'name\(' | sed -E 's/.*name\(0x[0-9a-f]+\)="([^"]+)".*/\1/' \
    | grep -E 'com\.example|camera|mlkit|datatransport' | sort -u
fi
if [ -f "$MAP" ]; then
  cp "$MAP" "$WORK/S5-mapping.txt"
  echo "--- 映射里相机与扫码库的行数（基线 2150）---"
  grep -cE '^(com\.google\.mlkit|com\.google\.android\.gms\.[a-z.]*mlkit|com\.google\.android\.gms\.vision|androidx\.camera)' "$MAP"
  echo "--- 和只隔开二维码那一版（S4）逐类对比 ---"
  python3 -I "$WORK/compare_mapping.py" "$WORK/S4-mapping.txt" "$MAP" | sed -n '1,70p'
fi
echo
echo "===== S5b: 调试包侧能否编译 ====="
./gradlew :app:compileDebugKotlin --console=plain > "$WORK/S5-debug.log" 2>&1
echo "S5b gradle exit=$?"
grep -E '^e: ' "$WORK/S5-debug.log" | sed -E 's|^e: file://[^ ]*/(app/src/)|\1|' | head -20
tail -3 "$WORK/S5-debug.log"
echo "===== S5 DONE ====="
