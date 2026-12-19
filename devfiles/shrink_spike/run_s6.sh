#!/bin/bash
# S6：入口隔开后，调试包是否仍然完整（构建层面）。在 S1 副本上打调试包并核对。
# 只在 /tmp/chd_spike/S1 下操作。运行后用 pwd 自检，目录不对就立即退出。
set -u
WORK=/tmp/chd_spike
S1="$WORK/S1"
export JAVA_HOME=/Users/miao/.gradle/jdks/eclipse_adoptium-17-aarch64-os_x.2/jdk-17.0.19+10/Contents/Home

cd "$S1" || exit 62
if [ "$(pwd -P)" != "/private/tmp/chd_spike/S1" ]; then echo "目录不对，退出: $(pwd -P)"; exit 63; fi
echo "运行目录: $(pwd -P)"

echo "===== S6: 入口隔开后的调试包 ====="
./gradlew :app:assembleDebug --console=plain > "$WORK/S6-debug.log" 2>&1
echo "S6 gradle exit=$?"
grep -E '^e: ' "$WORK/S6-debug.log" | sed -E 's|^e: file://[^ ]*/(app/src/)|\1|' | head -20
grep -nE 'What went wrong' -A 8 "$WORK/S6-debug.log" | head -20
tail -3 "$WORK/S6-debug.log"
APK=$(ls app/build/outputs/apk/debug/*.apk 2>/dev/null | tail -1)
echo "APK: $APK"
[ -n "$APK" ] && ls -la "$APK"
if [ -n "$APK" ]; then
  AAPT=$(ls ~/Library/Android/sdk/build-tools/*/aapt2 | tail -1)
  echo "--- 调试包权限里的相机（应有一行）---"
  "$AAPT" dump badging "$APK" 2>/dev/null | grep -E 'CAMERA'
  echo "--- 调试包清单里本项目的组件（应含确认页与接收器）---"
  "$AAPT" dump xmltree --file AndroidManifest.xml "$APK" 2>/dev/null | grep -E 'E: (activity|receiver|service)' -A 3 \
    | grep -E 'name\(' | sed -E 's/.*name\(0x[0-9a-f]+\)="([^"]+)".*/\1/' \
    | grep -E 'com\.example' | sort -u
  echo "--- 调试包里有没有相机、扫码库的类（应大于 0）---"
  rm -rf "$WORK/S6-dex"; mkdir -p "$WORK/S6-dex"
  unzip -q -o "$S1/$APK" 'classes*.dex' -d "$WORK/S6-dex"
  cat "$WORK"/S6-dex/classes*.dex | strings | grep -cE 'Landroidx/camera/|Lcom/google/mlkit/|Lcom/google/android/gms/internal/mlkit_vision'
  echo "--- 调试包里有没有二维码页面的类（应大于 0）---"
  cat "$WORK"/S6-dex/classes*.dex | strings | grep -cE 'ui/screens/checkinassist/qr/(QrSubmitScreenKt|QrScanTestScreenKt|CameraQrAnalyzer);'
  echo "--- 装机前三查 ---"
  bash scripts/verify_apk.sh "$APK"
  echo "三查 exit=$?"
fi
echo "===== S6 DONE ====="
