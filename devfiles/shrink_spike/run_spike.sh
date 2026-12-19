#!/bin/bash
# 混淆裁剪最小构建验证（一次性实验）。
# 只在 /tmp/chd_spike 下的隔离副本里操作，不碰主工作树，不装真机，不动 git。
set -u
SRC=/Users/miao/AndroidStudioProjects/course_schedule_for_CHD
WORK=/tmp/chd_spike
export JAVA_HOME=/Users/miao/.gradle/jdks/eclipse_adoptium-17-aarch64-os_x.2/jdk-17.0.19+10/Contents/Home
PKG=app/src/main/java/com/example/course_schedule_for_chd_v002

copy_project() {
  mkdir -p "$1"
  rsync -a --exclude '.git' --exclude 'build' --exclude '.gradle' --exclude '.kotlin' \
    --exclude '.idea' --exclude '.playwright-mcp' --exclude 'devfiles' --exclude 'user_report' \
    --exclude '.video_agent' --exclude 'out' --exclude 'harness/questionnaires/image' \
    "$SRC/" "$1/"
}

echo "===== S1: 相机层挪到调试源集后，正式包编译在哪断 ====="
S1="$WORK/S1"
rm -rf "$S1"; copy_project "$S1"
cd "$S1" || exit 11
# 1) 五个相机与扫码依赖改为只在调试包
sed -i '' -E 's/^(    )implementation\((libs\.(mlkit\.barcode\.scanning|androidx\.camera\.(core|camera2|lifecycle|view)))\)/\1debugImplementation(\2)/' app/build.gradle.kts
grep -nE 'mlkit|androidx\.camera' app/build.gradle.kts
# 2) 三个直接用相机与扫码库的文件挪进调试源集
DBG=app/src/debug/kotlin/com/example/course_schedule_for_chd_v002/ui/screens/checkinassist/qr
mkdir -p "$DBG"
for f in QrAnalyzer QrScanTestScreen QrSubmitScreen; do
  mv "$PKG/ui/screens/checkinassist/qr/$f.kt" "$DBG/" || exit 12
done
ls "$DBG"
./gradlew :app:assembleRelease --console=plain -x lintVitalAnalyzeRelease -x lintVitalReportRelease \
  > "$WORK/S1-build.log" 2>&1
echo "S1 gradle exit=$?"
grep -E '^e: ' "$WORK/S1-build.log" | sed "s|$S1/||" | sort -u > "$WORK/S1-seam.txt"
echo "接缝错误行数: $(wc -l < "$WORK/S1-seam.txt")"
cat "$WORK/S1-seam.txt" | head -90
grep -E '^e: ' "$WORK/S1-build.log" | sed -E 's/^(e: file:\/\/[^ ]+\/)?([^\/:]+\.kt:[0-9]+:[0-9]+).*/\2/' \
  | sed -E 's/:[0-9]+:[0-9]+$//' | sort | uniq -c | sort -rn > "$WORK/S1-seam-by-file.txt"
echo "--- 按文件汇总 ---"; cat "$WORK/S1-seam-by-file.txt"

echo
echo "===== S2: 调试开关后面的类，正式包里是否被裁掉 ====="
S2="$WORK/S2"
rm -rf "$S2"; copy_project "$S2"
cd "$S2" || exit 21
# 1) 打开 BuildConfig 生成
perl -0pi -e 's/compose = true\n/compose = true\n        buildConfig = true\n/' app/build.gradle.kts
grep -nE 'buildConfig|compose = true' app/build.gradle.kts
# 2) 两个探针类：一个只在调试开关后引用，一个无条件引用
cat > "$PKG/util/SpikeProbeDebug.kt" <<'EOF'
package com.example.course_schedule_for_chd_v002.util

/** 实验探针：只在调试构建被引用，正式包应被混淆裁掉 */
object SpikeProbeDebug {
    fun touch() { android.util.Log.d("SpikeProbeDebug", "DEBUG_GATED_MARKER_7f3a") }
}
EOF
cat > "$PKG/util/SpikeProbeAlways.kt" <<'EOF'
package com.example.course_schedule_for_chd_v002.util

/** 实验对照：无条件引用，正式包应保留 */
object SpikeProbeAlways {
    fun touch() { android.util.Log.d("SpikeProbeAlways", "ALWAYS_MARKER_91c") }
}
EOF
APPFILE=$(grep -rlE ': Application\(\)' "$PKG" --include='*.kt' | head -1)
echo "Application 类: ${APPFILE#$S2/}"
perl -0pi -e 's/(override fun onCreate\(\) \{\s*\n\s*super\.onCreate\(\)\n)/$1        if (com.example.course_schedule_for_chd_v002.BuildConfig.DEBUG) {\n            com.example.course_schedule_for_chd_v002.util.SpikeProbeDebug.touch()\n        }\n        com.example.course_schedule_for_chd_v002.util.SpikeProbeAlways.touch()\n/' "$APPFILE"
grep -nE 'SpikeProbe' "$APPFILE" | sed "s|$S2/||"
./gradlew :app:assembleRelease --console=plain -x lintVitalAnalyzeRelease -x lintVitalReportRelease \
  > "$WORK/S2-build.log" 2>&1
echo "S2 gradle exit=$?"
tail -5 "$WORK/S2-build.log"
APK=$(ls app/build/outputs/apk/release/*.apk 2>/dev/null | head -1)
MAP=app/build/outputs/mapping/release/mapping.txt
echo "APK: $APK"
[ -n "$APK" ] && ls -la "$APK"
echo "--- mapping 里的探针类（期望：Debug 无、Always 有）---"
[ -f "$MAP" ] && grep -cE 'SpikeProbeDebug' "$MAP"; [ -f "$MAP" ] && grep -cE 'SpikeProbeAlways' "$MAP"
echo "--- dex 里的标记字符串（期望：DEBUG_GATED 为 0、ALWAYS 为 1 以上）---"
if [ -n "$APK" ]; then
  rm -rf "$WORK/S2-dex"; mkdir -p "$WORK/S2-dex"
  (cd "$WORK/S2-dex" && unzip -q -o "$S2/$APK" 'classes*.dex')
  cat "$WORK"/S2-dex/classes*.dex | strings | grep -c 'DEBUG_GATED_MARKER_7f3a'
  cat "$WORK"/S2-dex/classes*.dex | strings | grep -c 'ALWAYS_MARKER_91c'
  echo "--- 基线正式包里的相机与扫码产物 ---"
  unzip -l "$S2/$APK" | grep -ciE 'barcode|mlkit|camera'
  unzip -l "$S2/$APK" | grep -iE 'barcode|mlkit|camera' | head -12
  echo "--- 基线正式包里已有的二维码与数字码类 ---"
  cat "$WORK"/S2-dex/classes*.dex | strings | grep -cE 'QrSubmit|NumberCode|QrPayload'
fi
echo "===== DONE ====="
