#!/bin/bash
# S7：单元测试对照。A = 主工作树原样；B = 入口隔开后（依赖挪走 + 三个文件挪走 + 二维码与数字码入口补丁）。
# 只在 /tmp/chd_spike/S7A、S7B 下操作。进入目录后用 pwd 自检，目录不对立即退出。
set -u
SRC=/Users/miao/AndroidStudioProjects/course_schedule_for_CHD
WORK=/tmp/chd_spike
export JAVA_HOME=/Users/miao/.gradle/jdks/eclipse_adoptium-17-aarch64-os_x.2/jdk-17.0.19+10/Contents/Home
PKG=app/src/main/java/com/example/course_schedule_for_chd_v002
DBG=app/src/debug/kotlin/com/example/course_schedule_for_chd_v002/ui/screens/checkinassist/qr

copy_project() {
  rm -rf "$1"; mkdir -p "$1"
  rsync -a --exclude '.git' --exclude 'build' --exclude '.gradle' --exclude '.kotlin' \
    --exclude '.idea' --exclude '.playwright-mcp' --exclude 'devfiles' --exclude 'user_report' \
    --exclude '.video_agent' --exclude 'out' --exclude 'harness/questionnaires/image' \
    "$SRC/" "$1/"
}

run_tests() {
  cd "$1" || return 9
  if [ "$(pwd -P)" != "/private$1" ]; then echo "目录不对，退出: $(pwd -P)"; return 8; fi
  echo "运行目录: $(pwd -P)"
  ./gradlew :app:testDebugUnitTest --console=plain --continue > "$2" 2>&1
  echo "gradle exit=$?"
  grep -E '^e: ' "$2" | sed -E 's|^e: file://[^ ]*/(app/src/)|\1|' | head -25
  grep -nE 'What went wrong' -A 6 "$2" | head -30
  tail -3 "$2"
  python3 -I "$WORK/summarize_tests.py" app/build/test-results/testDebugUnitTest
  cp app/build/test-results/testDebugUnitTest/*.xml "$3" 2>/dev/null
}

echo "===== S7A: 主工作树原样 ====="
copy_project "$WORK/S7A"
mkdir -p "$WORK/S7A-results"
run_tests "$WORK/S7A" "$WORK/S7A-test.log" "$WORK/S7A-results"

echo
echo "===== S7B: 入口隔开后 ====="
B="$WORK/S7B"
copy_project "$B"
cd "$B" || exit 71
# 1) 相机与扫码依赖只在调试包
sed -i '' -E 's/^(    )implementation\((libs\.(mlkit\.barcode\.scanning|androidx\.camera\.(core|camera2|lifecycle|view)))\)/\1debugImplementation(\2)/' app/build.gradle.kts
# 2) 三个文件挪到调试源集
mkdir -p "$DBG"
for f in QrAnalyzer QrScanTestScreen QrSubmitScreen; do mv "$PKG/ui/screens/checkinassist/qr/$f.kt" "$DBG/"; done
# 3) 二维码入口补丁，再数字码入口补丁
python3 -I "$WORK/make_s4_patch.py" "$B" || exit 72
python3 -I "$WORK/make_s5_patch.py" "$B" || exit 73
mkdir -p "$WORK/S7B-results"
run_tests "$B" "$WORK/S7B-test.log" "$WORK/S7B-results"
echo "===== S7 DONE ====="
