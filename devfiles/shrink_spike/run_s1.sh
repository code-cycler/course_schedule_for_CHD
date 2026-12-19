#!/bin/bash
# 第二轮：复用已准备好的隔离副本 S1、S2，修正脚本后重跑。
# 修正点：不再单独跳过 lint 的两个子任务（会让汇总任务缺输入），改为整体跳过 lintVitalRelease。
# 只在 /tmp/chd_spike 下的隔离副本里操作，不碰主工作树，不装真机，不动 git。
set -u
WORK=/tmp/chd_spike
export JAVA_HOME=/Users/miao/.gradle/jdks/eclipse_adoptium-17-aarch64-os_x.2/jdk-17.0.19+10/Contents/Home
COMMON='--console=plain -x lintVitalRelease'

echo "===== S1: 相机层挪到调试源集后，正式包编译在哪断 ====="
cd "$WORK/S1" || exit 11
./gradlew :app:assembleRelease $COMMON > "$WORK/S1-build.log" 2>&1
echo "S1 gradle exit=$?"
grep -E '^e: ' "$WORK/S1-build.log" | sed -E 's|^e: file://[^ ]*/(app/src/)|\1|' | sort -u > "$WORK/S1-seam.txt"
echo "接缝错误行数: $(wc -l < "$WORK/S1-seam.txt" | tr -d ' ')"
cut -d' ' -f1 "$WORK/S1-seam.txt" | sed -E 's/:[0-9]+:[0-9]+$//' | sort | uniq -c | sort -rn > "$WORK/S1-seam-by-file.txt"
echo "--- 按文件汇总（次数 文件）---"; cat "$WORK/S1-seam-by-file.txt"
echo "--- 错误类型汇总 ---"
cut -d' ' -f2- "$WORK/S1-seam.txt" | sed -E "s/'[^']*'/'…'/g" | sort | uniq -c | sort -rn | head -20
if [ ! -s "$WORK/S1-seam.txt" ]; then
  echo "--- S1 没有编译错误，看日志尾 ---"; tail -12 "$WORK/S1-build.log"
fi
echo
echo "--- S1b: 调试包侧能否编译（文件在调试源集、依赖只在调试包）---"
./gradlew :app:compileDebugKotlin $COMMON > "$WORK/S1b-build.log" 2>&1
echo "S1b gradle exit=$?"
grep -E '^e: ' "$WORK/S1b-build.log" | sed -E 's|^e: file://[^ ]*/(app/src/)|\1|' | head -20
tail -3 "$WORK/S1b-build.log"
echo "===== S1 DONE ====="
