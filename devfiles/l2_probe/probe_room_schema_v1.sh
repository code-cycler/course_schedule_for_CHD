#!/bin/bash
# 构建层出题前实测（一次性）：打开 Room 数据库结构导出能不能跑通。
# 做法：把项目复制到隔离副本，改两处配置，只跑 KSP 任务，看有没有生成结构文件。
# 只在 /tmp/chd_l2_probe 下的隔离副本里操作。带目录自检，目录不对立即退出。不碰主工作树，不装真机，不动 git。
set -u
SRC=/Users/miao/AndroidStudioProjects/course_schedule_for_CHD
ROOT=/tmp/chd_l2_probe
WORK="$ROOT/S1"
export JAVA_HOME=/Users/miao/.gradle/jdks/eclipse_adoptium-17-aarch64-os_x.2/jdk-17.0.19+10/Contents/Home

# 目录自检：工作目录必须在隔离根下，且不能是主工作树
case "$WORK" in
  "$ROOT"/*) ;;
  *) echo "[自检失败] 工作目录不在隔离根下: $WORK"; exit 2 ;;
esac
[ "$WORK" != "$SRC" ] || { echo "[自检失败] 工作目录等于主工作树"; exit 2; }

mkdir -p "$WORK"
rsync -a --exclude '.git' --exclude 'build' --exclude '.gradle' --exclude '.kotlin' \
  --exclude '.idea' --exclude '.playwright-mcp' --exclude 'devfiles' --exclude 'user_report' \
  --exclude '.video_agent' --exclude 'out' --exclude 'harness/questionnaires/image' \
  "$SRC/" "$WORK/"
cd "$WORK" || exit 11

# 二次自检：真实路径必须是隔离副本
if [ "$(pwd -P)" != "$(cd "$ROOT" && pwd -P)/S1" ]; then
  echo "[自检失败] 当前真实路径不是隔离副本: $(pwd -P)"; exit 3
fi
if git -C "$WORK" rev-parse --git-dir >/dev/null 2>&1; then
  echo "[自检失败] 隔离副本里有 git 仓库"; exit 3
fi
echo "[自检通过] 在隔离副本里操作: $(pwd -P)"

# 改动 1：打开结构导出
python3 - <<'PY'
from pathlib import Path
p = Path("app/src/main/java/com/example/course_schedule_for_chd_v002/data/local/database/AppDatabase.kt")
t = p.read_text(encoding="utf-8")
old = "    exportSchema = false"
assert t.count(old) == 1, t.count(old)
p.write_text(t.replace(old, "    exportSchema = true"), encoding="utf-8")

# 改动 2：给 KSP 传结构文件输出目录（不加任何插件和依赖）
g = Path("app/build.gradle.kts")
s = g.read_text(encoding="utf-8")
anchor = "dependencies {\n"
assert s.count(anchor) == 1
block = '// [probe] Room 结构导出目录\nksp {\n    arg("room.schemaLocation", "$projectDir/schemas")\n}\n\n'
g.write_text(s.replace(anchor, block + anchor), encoding="utf-8")
print("[改动完成] exportSchema = true；ksp room.schemaLocation 已加")
PY

echo "===== 只跑调试包的 KSP 任务 ====="
./gradlew :app:kspDebugKotlin --console=plain 2>&1 | tail -n 25
echo "gradle 退出码: ${PIPESTATUS[0]}"

echo "===== 生成的结构文件 ====="
find app/schemas -type f 2>/dev/null | sort
if [ -n "$(find app/schemas -name '*.json' 2>/dev/null)" ]; then
  echo "[结果] 结构文件已生成"
  f=$(find app/schemas -name '*.json' | head -1)
  echo "文件行数: $(wc -l < "$f" | tr -d ' ')"
  echo "包含的建表语句数: $(grep -c 'CREATE TABLE' "$f")"
  grep -o '"tableName": *"[A-Za-z_]*"' "$f" | sort -u
  grep -o '"version": *[0-9]*' "$f" | head -1
else
  echo "[结果] 没有生成结构文件"
fi
