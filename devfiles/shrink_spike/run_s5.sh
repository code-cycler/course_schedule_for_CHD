#!/bin/bash
# S5：数字码入口也隔开后的正式包里还剩什么。在已打过 S4 补丁的 S1 副本上叠加。
# 只在 /tmp/chd_spike/S1 下操作，不碰主工作树，不装真机，不动 git。
set -u
WORK=/tmp/chd_spike
S1="$WORK/S1"
export JAVA_HOME=/Users/miao/.gradle/jdks/eclipse_adoptium-17-aarch64-os_x.2/jdk-17.0.19+10/Contents/Home

cp "$S1/app/build/outputs/mapping/release/mapping.txt" "$WORK/S4-mapping.txt"
python3 -I "$WORK/make_s5_patch.py" "$S1" || exit 51

cd "$S1" || exit 52
echo "===== S5a: 二维码与数字码入口都隔开后的正式包 ====="
./gradlew :app:assembleRelease --console=plain -x lintVitalRelease > "$WORK/S5-release.log" 2>&1
echo "S5a gradle exit=$?"
grep -E '^e: ' "$WORK/S5-release.log" | sed -E 's|^e: file://[^ ]*/(app/src/)|\1|' | head -30
grep -nE 'What went wrong' -A 8 "$WORK/S5-release.log" | head -24
tail -3 "$WORK/S5-release.log"
APK=$(ls app/build/outputs/apk/release/*.apk 2>/dev/null | head -1)
MAP=app/build/outputs/mapping/release/mapping.txt
echo "APK: $APK"
[ -n "$APK" ] && ls -la "$APK"
if [ -n "$APK" ]; then
  AAPT=$(ls ~/Library/Android/sdk/build-tools/*/aapt2 | tail -1)
  echo "--- 正式包清单里的组件名（看确认页和接收器在不在）---"
  "$AAPT" dump xmltree --file AndroidManifest.xml "$APK" 2>/dev/null | grep -E 'E: (activity|receiver|service)' -A 1 | grep -E 'name=' | sed -E 's/^ *A: .*name="([^"]+)".*/\1/' | sort
fi
if [ -f "$MAP" ]; then
  cp "$MAP" "$WORK/S5-mapping.txt"
  echo "--- 和只隔开二维码那一版（S4）逐类对比 ---"
  python3 -I "$WORK/compare_mapping.py" "$WORK/S4-mapping.txt" "$MAP" | sed -n '1,60p'
fi
echo
echo "===== S5b: 调试包侧能否编译 ====="
./gradlew :app:compileDebugKotlin --console=plain > "$WORK/S5-debug.log" 2>&1
echo "S5b gradle exit=$?"
grep -E '^e: ' "$WORK/S5-debug.log" | sed -E 's|^e: file://[^ ]*/(app/src/)|\1|' | head -20
tail -3 "$WORK/S5-debug.log"
echo "===== S5 DONE ====="
