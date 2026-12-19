#!/bin/bash
# S3：「免注入对照实验」实验包。复制主工作树到隔离副本，打补丁，构建调试包。
# 只在 /tmp/chd_spike/S3 下操作，不碰主工作树，不装真机，不动 git。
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
python3 -I "$WORK/make_s3_patch.py" "$S3" || exit 31

# 实验改动清单（供审查）：和主工作树逐文件比
{
  echo "# 实验包相对主工作树的全部改动（构建于 $(date '+%Y-%m-%d %H:%M')）"
  echo "# 用途：免注入对照实验。包名加 .spike 后缀，与日常应用并装。"
  echo
  diff -u "$SRC/app/src/main/java/com/example/course_schedule_for_chd_v002/ui/screens/login/WebViewScreen.kt" \
    "$S3/app/src/main/java/com/example/course_schedule_for_chd_v002/ui/screens/login/WebViewScreen.kt" \
    | sed -E "s|$SRC/||; s|$S3/||"
  diff -u "$SRC/app/build.gradle.kts" "$S3/app/build.gradle.kts" | sed -E "s|$SRC/||; s|$S3/||"
  echo "--- /dev/null"
  echo "+++ app/src/debug/res/values/strings.xml（新增）"
  cat "$S3/app/src/debug/res/values/strings.xml"
} > "$WORK/S3-experiment.patch"

cd "$S3" || exit 32
echo "===== S3: 构建「免注入」实验调试包 ====="
./gradlew :app:assembleDebug --console=plain > "$WORK/S3-build.log" 2>&1
echo "S3 gradle exit=$?"
grep -E '^e: ' "$WORK/S3-build.log" | sed -E 's|^e: file://[^ ]*/(app/src/)|\1|' | head -40
grep -nE 'What went wrong' -A 8 "$WORK/S3-build.log" | head -30
tail -4 "$WORK/S3-build.log"
APK=$(ls app/build/outputs/apk/debug/*.apk 2>/dev/null | head -1)
echo "APK: $APK"
[ -n "$APK" ] && ls -la "$APK"
if [ -n "$APK" ]; then
  echo "--- 包名与应用名核对 ---"
  AAPT=$(ls ~/Library/Android/sdk/build-tools/*/aapt2 | tail -1)
  "$AAPT" dump badging "$APK" 2>/dev/null | grep -E "^package:|^application-label:" 
  echo "--- 装机前三查 ---"
  bash scripts/verify_apk.sh "$APK"
  echo "三查 exit=$?"
fi
echo "===== S3 DONE ====="
