#!/bin/bash
# S4：入口按构建类型隔开后，正式包里还剩什么。在 S1 副本上叠加补丁后构建。
# 只在 /tmp/chd_spike/S1 下操作，不碰主工作树，不装真机，不动 git。
set -u
SRC=/Users/miao/AndroidStudioProjects/course_schedule_for_CHD
WORK=/tmp/chd_spike
S1="$WORK/S1"
export JAVA_HOME=/Users/miao/.gradle/jdks/eclipse_adoptium-17-aarch64-os_x.2/jdk-17.0.19+10/Contents/Home
PKG=app/src/main/java/com/example/course_schedule_for_chd_v002

python3 -I "$WORK/make_s4_patch.py" "$S1" || exit 41

# 实测改动清单（供审查）
{
  echo "# S4 实测补丁：二维码入口按构建类型隔开（构建于 $(date '+%Y-%m-%d %H:%M')）"
  echo "# 前提（S1 已做）：五个相机与扫码依赖改为 debugImplementation；"
  echo "#   QrAnalyzer.kt / QrScanTestScreen.kt / QrSubmitScreen.kt 挪到 app/src/debug/kotlin/"
  echo
  for f in "$PKG/ui/navigation/AppNavigation.kt" "$PKG/ui/screens/checkinassist/CheckInAssistScreen.kt" \
           app/src/main/AndroidManifest.xml app/build.gradle.kts; do
    diff -u "$SRC/$f" "$S1/$f" | sed -E "s|$SRC/||; s|$S1/||"
  done
  echo
  echo "# 新增文件："
  echo "#   app/src/debug/AndroidManifest.xml"
  echo "#   app/src/debug/kotlin/.../ui/navigation/QrRoutes.kt"
  echo "#   app/src/release/kotlin/.../ui/navigation/QrRoutes.kt"
  echo "#   app/src/debug/kotlin/.../util/BuildFlags.kt"
  echo "#   app/src/release/kotlin/.../util/BuildFlags.kt"
} > "$WORK/S4-experiment.patch"

cd "$S1" || exit 42
echo "===== S4a: 隔开入口后的正式包 ====="
./gradlew :app:assembleRelease --console=plain -x lintVitalRelease > "$WORK/S4-release.log" 2>&1
echo "S4a gradle exit=$?"
grep -E '^e: ' "$WORK/S4-release.log" | sed -E 's|^e: file://[^ ]*/(app/src/)|\1|' | head -30
grep -nE 'What went wrong' -A 8 "$WORK/S4-release.log" | head -24
tail -3 "$WORK/S4-release.log"
APK=$(ls app/build/outputs/apk/release/*.apk 2>/dev/null | head -1)
MAP=app/build/outputs/mapping/release/mapping.txt
echo "APK: $APK"
[ -n "$APK" ] && ls -la "$APK"
if [ -n "$APK" ]; then
  AAPT=$(ls ~/Library/Android/sdk/build-tools/*/aapt2 | tail -1)
  echo "--- 正式包申请的权限 ---"
  "$AAPT" dump badging "$APK" 2>/dev/null | grep -E "^uses-permission|^package:|^application-label:"
  echo "--- 正式包内条目里与相机、扫码有关的名字 ---"
  unzip -l "$APK" | grep -ciE 'camera|barcode|mlkit'
fi
if [ -f "$MAP" ]; then
  echo "--- 映射里相机与扫码库的行数（基线 2150）---"
  grep -cE '^(com\.google\.mlkit|com\.google\.android\.gms\.[a-z.]*mlkit|com\.google\.android\.gms\.vision|androidx\.camera)' "$MAP"
  echo "--- 与基线逐类对比 ---"
  python3 -I "$WORK/compare_mapping.py" "$WORK/S2/$MAP" "$MAP"
fi
echo
echo "===== S4b: 调试包侧能否编译 ====="
./gradlew :app:compileDebugKotlin --console=plain > "$WORK/S4-debug.log" 2>&1
echo "S4b gradle exit=$?"
grep -E '^e: ' "$WORK/S4-debug.log" | sed -E 's|^e: file://[^ ]*/(app/src/)|\1|' | head -20
tail -3 "$WORK/S4-debug.log"
echo "===== S4 DONE ====="
