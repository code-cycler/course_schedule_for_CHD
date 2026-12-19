#!/bin/bash
# S3 第二版：「免注入对照实验」实验包，免注入是唯一模式，没有开关。
# 复制主工作树到隔离副本，打补丁，构建调试包。只在 /tmp/chd_spike/S3 下操作。
set -u
SRC=/Users/miao/AndroidStudioProjects/course_schedule_for_CHD
WORK=/tmp/chd_spike
S3="$WORK/S3"
export JAVA_HOME=/Users/miao/.gradle/jdks/eclipse_adoptium-17-aarch64-os_x.2/jdk-17.0.19+10/Contents/Home

rm -rf "$S3"; mkdir -p "$S3"
rsync -a --exclude '.git' --exclude 'build' --exclude '.gradle' --exclude '.kotlin' \
  --exclude '.idea' --exclude '.playwright-mcp' --exclude 'devfiles' --exclude 'user_report' \
  --exclude '.video_agent' --exclude 'out' --exclude 'harness/questionnaires/image' \
  "$SRC/" "$S3/"
python3 -I "$WORK/make_s3b_patch.py" "$S3" || exit 31

# 实验改动清单（供审查）：和主工作树逐文件比
{
  echo "# 实验包相对主工作树的全部改动（第二版，构建于 $(date '+%Y-%m-%d %H:%M')）"
  echo "# 用途：免注入对照实验。免注入是唯一模式，没有开关。"
  echo "# 包名加 .spike 后缀，与日常应用并装。诊断结果写进应用缓存 spike_report.txt。"
  echo
  diff -u "$SRC/app/src/main/java/com/example/course_schedule_for_chd_v002/ui/screens/login/WebViewScreen.kt" \
    "$S3/app/src/main/java/com/example/course_schedule_for_chd_v002/ui/screens/login/WebViewScreen.kt" \
    | sed -E "s|$SRC/||; s|$S3/||"
  diff -u "$SRC/app/build.gradle.kts" "$S3/app/build.gradle.kts" | sed -E "s|$SRC/||; s|$S3/||"
  echo "--- /dev/null"
  echo "+++ app/src/debug/res/values/strings.xml（新增）"
  cat "$S3/app/src/debug/res/values/strings.xml"
} > "$WORK/S3b-experiment.patch"

cd "$S3" || exit 32
if [ "$(pwd -P)" != "/private/tmp/chd_spike/S3" ]; then echo "目录不对，退出"; exit 33; fi
echo "运行目录: $(pwd -P)"
echo "===== S3 第二版：构建「免注入」实验调试包 ====="
./gradlew :app:assembleDebug --console=plain > "$WORK/S3b-build.log" 2>&1
echo "gradle exit=$?"
grep -E '^e: ' "$WORK/S3b-build.log" | sed -E 's|^e: file://[^ ]*/(app/src/)|\1|' | head -40
grep -nE 'What went wrong' -A 8 "$WORK/S3b-build.log" | head -30
tail -3 "$WORK/S3b-build.log"
APK=$(ls app/build/outputs/apk/debug/*.apk 2>/dev/null | tail -1)
echo "APK: $APK"
if [ -n "$APK" ]; then
  cp "$APK" "$WORK/课程表_CHD_实验包_免注入_debug_第二版.apk"
  OUT="$WORK/课程表_CHD_实验包_免注入_debug_第二版.apk"
  ls -la "$OUT" | awk '{print "体积: " $5 " 字节"}'
  echo "--- 包名与应用名核对 ---"
  AAPT=$(ls ~/Library/Android/sdk/build-tools/*/aapt2 | tail -1)
  "$AAPT" dump badging "$OUT" 2>/dev/null | grep -E "^package:|^application-label:"
  echo "--- 装机前三查 ---"
  bash scripts/verify_apk.sh "$OUT"
  echo "三查 exit=$?"
  echo "--- 自检：包里不应再有开关按钮的文字 ---"
  rm -rf "$WORK/S3b-dex"; mkdir -p "$WORK/S3b-dex"
  unzip -q -o "$OUT" 'classes*.dex' -d "$WORK/S3b-dex"
  echo "「免注入:开」出现次数: $(cat "$WORK"/S3b-dex/classes*.dex | strings | grep -c '免注入:开')"
  echo "「课表页诊断」出现次数: $(cat "$WORK"/S3b-dex/classes*.dex | strings | grep -c '课表页诊断')"
  rm -rf "$S3b-dex"
  cd "$WORK" && rm -rf "$S3"
fi
echo "===== S3 第二版 DONE ====="
