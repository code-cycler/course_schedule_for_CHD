#!/bin/bash
# [v133] APK 装机前三查——防 AGP 9 坏包与依赖版本劈叉（历史实例见 AGENTS.md 坑区第 5 条）
#
# 用法: scripts/verify_apk.sh [apk路径]   # 缺省取 app/build/outputs/apk/debug/ 最新一个
#
# 三查:
#   1. 条目数基线（历史残包只剩 3 个文件/1 个小 dex；正常 460+）
#   2. 跨 dex 重复类定义（dex 合并错乱会同一类打进两个 dex，运行时加载顺序不定）
#   3. foundation-layout FlowRow 签名金丝雀（BOM 2024.09.00 期签名是
#      `(Modifier,Horizontal,Vertical,int,int,FlowRowOverflow,...)`；若出现
#      `Alignment$Vertical` 说明 1.9.x 混进打包——v133 崩溃即此因，升 BOM 时需同步改此断言）
#
# [v161] 契约层 §2.5 与 §2.6 新增三项（构建层 S0.5）。上面三查原文不动，接在后面：
#   5. 正式包裁剪核对（只对正式包）：清单里没有相机权限与两个调试组件；
#      映射文件里没有调试专属类，也没有相机与扫码库
#   6. 数据库结构一致：app/schemas 下的结构文件与入库的那份逐字相同
#   [v181] 第 5 查改为两种包都查（F051，契约层 §2.5 订正）：清单里没有相机权限与手动提交的组件；
#          安装包里没有相机与扫码库的类，也没有手动提交的类。映射文件只有正式包有，调试专属类只对正式包查
#   源集守卫：数据库相关文件只允许在主源集（测试源集不进安装包，不算）
# [v182] 4. 版本标记一致（S4 的 F048）：安装包里的 versionName 与版本号最高的 v 开头标记一致；
#        取不到标记也报错，不静默放行
# 用法补充: scripts/verify_apk.sh [apk路径] [映射文件路径]   # 正式包缺省取 app/build/outputs/mapping/release/mapping.txt
# 退出码：全过 0，任一查失败 1
set -euo pipefail
export LC_ALL=C

APK="${1:-$(ls -t app/build/outputs/apk/debug/*.apk 2>/dev/null | head -1)}"
if [ -z "$APK" ] || [ ! -f "$APK" ]; then echo "[FAIL] 找不到 APK: $APK"; exit 1; fi
echo "目标: $APK"

DEXDUMP=""
for d in ~/Library/Android/sdk/build-tools/*/dexdump; do DEXDUMP="$d"; done
[ -x "$DEXDUMP" ] || { echo "[FAIL] 找不到 dexdump（需 Android SDK build-tools）"; exit 1; }

TMP=$(mktemp -d /tmp/verify_apk.XXXXXX)
trap 'rm -rf "$TMP"' EXIT
unzip -q "$APK" 'classes*.dex' -d "$TMP"

# 查 1: 条目数
ENTRIES=$(unzip -l "$APK" | tail -1 | awk '{print $2}')
if [ "$ENTRIES" -lt 400 ]; then echo "[FAIL] 条目数 $ENTRIES < 400（残包）"; exit 1; fi
echo "[OK] 条目数 $ENTRIES"

# 查 2: 跨 dex 重复类
DUPES=""
for d in "$TMP"/classes*.dex; do "$DEXDUMP" -l plain "$d" 2>/dev/null; done \
  | awk '/^ *Class descriptor *:/{gsub(/\x27/,"",$NF); print $NF}' | sort | uniq -d > "$TMP/dupes.txt"
if [ -s "$TMP/dupes.txt" ]; then
  echo "[FAIL] 跨 dex 重复类定义:"; head -5 "$TMP/dupes.txt"; exit 1
fi
echo "[OK] 无跨 dex 重复类"

# 查 3: FlowRow 签名金丝雀（依赖 BOM 2024.09.00 期签名）
SIGFILE="$TMP/sig.txt"
for d in "$TMP"/classes*.dex; do
  "$DEXDUMP" -l plain "$d" 2>/dev/null | awk -v out="$SIGFILE" '
    /Class descriptor .*FlowLayoutKt/ {flag=1; next}
    /Class descriptor/ {flag=0}
    flag && /name *: .FlowRow./ {getline; print >> out}
  '
done
if [ ! -s "$SIGFILE" ]; then echo "[FAIL] 未找到 FlowLayoutKt（compose 未打包？）"; exit 1; fi
if awk '/Alignment\$Vertical/' "$SIGFILE" | grep -q .; then
  echo "[FAIL] FlowRow 签名含 Alignment\$Vertical → 1.9.x foundation-layout 混入打包（编译/运行劈叉）"
  cat "$SIGFILE"; exit 1
fi
echo "[OK] FlowRow 签名与 BOM 2024.09.00（foundation-layout 1.7.x）一致"

# ===== [v161] 以下为新增各项（构建层 S0.5、S4）。上面三查原文不动 =====
ROOT="$(cd "$(dirname "$0")/.." && pwd)"

# 第 4、5 查都要读安装包里的清单
AAPT2=""
for a in ~/Library/Android/sdk/build-tools/*/aapt2; do AAPT2="$a"; done
[ -x "$AAPT2" ] || { echo "[FAIL] 找不到 aapt2（需 Android SDK build-tools）"; exit 1; }
MANIFEST_DUMP="$TMP/manifest.txt"
"$AAPT2" dump xmltree --file AndroidManifest.xml "$APK" > "$MANIFEST_DUMP" 2>/dev/null \
  || { echo "[FAIL] 读不出安装包里的清单"; exit 1; }

# 第 4 查: 版本标记一致（[v182] F048；契约层 §2.6）。此前各阶段不跑这一查，版本号留到 S4 对齐。
# 安装包里的 versionName 要与版本号最高的 v 开头标记一致。取不到标记也报错，不静默放行：
# 不在 git 仓库里，或者一个 v 开头的标记都没有。
# 只在这份脚本里查，不进构建过程：隔离副本里没有版本标记，放进构建会误伤验证构建
# 属性前缀随构建工具版本而变（android: 或完整命名空间网址），两种都认
APK_VERSION="$(sed -nE 's/^ *A: [^ ]*:versionName\(0x[0-9a-f]+\)="([^"]*)".*/\1/p' "$MANIFEST_DUMP" | head -1)"
LATEST_TAG=""
if git -C "$ROOT" rev-parse --git-dir >/dev/null 2>&1; then
  LATEST_TAG="$(git -C "$ROOT" tag --list 'v[0-9]*' --sort=-v:refname 2>/dev/null | head -1)"
fi
if [ -z "$APK_VERSION" ]; then echo "[FAIL] 第 4 查：读不出安装包里的 versionName"; exit 1; fi
if [ -z "$LATEST_TAG" ]; then
  echo "[FAIL] 第 4 查：取不到版本标记（不在 git 仓库里，或者没有任何 v 开头的标记）"; exit 1
fi
if [ "v$APK_VERSION" != "$LATEST_TAG" ]; then
  echo "[FAIL] 第 4 查：安装包的 versionName 是 $APK_VERSION，最新标记是 $LATEST_TAG，不一致"; exit 1
fi
echo "[OK] 第 4 查：安装包的 versionName $APK_VERSION 与最新标记 $LATEST_TAG 一致"

# 第 5 查: 两种包都不带二维码与数字码的手动提交（[v181] F051，契约层 §2.5 订正）。
# 清单与安装包里的类两种包都查；映射文件只有正式包有，调试专属类只对正式包查。
# 看清单里有没有 debuggable 标记来认出调试包（比看路径稳）
IS_DEBUG=0
if grep -q "android:debuggable" "$MANIFEST_DUMP"; then IS_DEBUG=1; fi

LEAK=0
# 手动提交用到的名字：包路径按 dex 的写法（斜杠）与映射文件的写法（点号）各写一份
MANUAL_DEX='course_schedule_for_chd_v002/(service/checkin/qr/|ui/screens/checkinassist/qr/|service/checkin/auto/Number)'
MANUAL_MAPPING='course_schedule_for_chd_v002\.(service\.checkin\.qr\.|ui\.screens\.checkinassist\.qr\.|service\.checkin\.auto\.Number)'
for needle in "android.permission.CAMERA" "android.hardware.camera" \
              "NumberConfirmActivity" "NumberCodeActionReceiver"; do
  if grep -q -F "$needle" "$MANIFEST_DUMP"; then
    echo "[FAIL] 第 5 查：清单里仍有 $needle"; LEAK=1
  fi
done
if [ "$IS_DEBUG" = "1" ]; then
  # 调试包不混淆，类名原样在安装包里
  CLASSLIST="$TMP/classes.txt"
  for d in "$TMP"/classes*.dex; do "$DEXDUMP" -l plain "$d" 2>/dev/null; done \
    | awk '/^ *Class descriptor *:/{gsub(/\x27/,"",$NF); print $NF}' > "$CLASSLIST"
  if grep -q -E "^L(androidx/camera|com/google/mlkit)/" "$CLASSLIST"; then
    echo "[FAIL] 第 5 查：安装包里仍有相机或扫码库的类（androidx.camera / mlkit）"; LEAK=1
  fi
  if grep -q -E "$MANUAL_DEX" "$CLASSLIST"; then
    echo "[FAIL] 第 5 查：安装包里仍有手动提交的类（checkin/qr、checkinassist/qr、checkin/auto 下的 Number 开头）"; LEAK=1
  fi
else
  MAPPING="${2:-$ROOT/app/build/outputs/mapping/release/mapping.txt}"
  if [ ! -f "$MAPPING" ]; then
    echo "[FAIL] 第 5 查：找不到映射文件 $MAPPING（正式包必须核对映射文件）"; LEAK=1
  else
    # [v168] 调试专属类的名单：调试维护相关的三个（构建层 S1 丙、丁）。它们只在调试源集里
    if grep -q -E "TicketChainProbe|DebugMaintenance|AndroidWebViewCookieStore" "$MAPPING"; then
      echo "[FAIL] 第 5 查：映射文件里仍有调试专属类（TicketChainProbe / DebugMaintenance / AndroidWebViewCookieStore）"; LEAK=1
    fi
    if grep -q -E "androidx\.camera|mlkit" "$MAPPING"; then
      echo "[FAIL] 第 5 查：映射文件里仍有相机或扫码库的类（androidx.camera / mlkit）"; LEAK=1
    fi
    if grep -q -E "$MANUAL_MAPPING" "$MAPPING"; then
      echo "[FAIL] 第 5 查：映射文件里仍有手动提交的类（checkin.qr、checkinassist.qr、checkin.auto 下的 Number 开头）"; LEAK=1
    fi
  fi
fi
if [ "$LEAK" = "0" ]; then
  if [ "$IS_DEBUG" = "1" ]; then
    echo "[OK] 第 5 查：清单无相机权限与手动提交组件；安装包无相机、扫码库与手动提交的类"
  else
    echo "[OK] 第 5 查：清单无相机权限与手动提交组件；映射文件无调试专属类、相机与扫码库、手动提交的类"
  fi
else
  exit 1
fi

# 源集守卫: 数据库相关文件只允许在主源集。放到别的源集会让两种包的数据库结构不一致。
# 测试源集（test、androidTest 开头）不进安装包，不算
STRAY="$({ find "$ROOT/app/src" -path '*/data/local/database/*' -type f 2>/dev/null || true; } \
  | awk -v root="$ROOT/app/src" '
    index($0, root"/main/") == 1 { next }
    $0 ~ "^"root"/(androidTest|test)[^/]*/" { next }
    { print }')"
if [ -n "$STRAY" ]; then
  echo "[FAIL] 源集守卫：数据库相关文件出现在主源集之外:"; echo "$STRAY"; exit 1
fi
echo "[OK] 源集守卫：数据库相关文件只在主源集"

# 第 6 查: 数据库结构一致。工作区里的结构文件与入库的那份逐字相同
# （没有改动未提交，也没有未入库的文件）
SCHEMA_DIR="$ROOT/app/schemas"
if [ -z "$(find "$SCHEMA_DIR" -name '*.json' 2>/dev/null)" ]; then
  echo "[FAIL] 第 6 查：没有结构文件（AppDatabase 的 exportSchema 应为 true，并给 KSP 传 room.schemaLocation）"; exit 1
fi
if ! git -C "$ROOT" rev-parse --git-dir >/dev/null 2>&1; then
  echo "[跳过] 第 6 查：不在 git 仓库里，取不到入库的那份结构文件（隔离副本里的验证构建会走到这里）"
else
  SCHEMA_STATUS="$(git -C "$ROOT" status --porcelain -- app/schemas)"
  if [ -n "$SCHEMA_STATUS" ]; then
    echo "[FAIL] 第 6 查：结构文件与入库的那份不一致（有改动未提交，或有文件未入库）:"; echo "$SCHEMA_STATUS"; exit 1
  fi
  # 目录若被忽略清单挡住，上面一行会一直静默通过。所以还要求它下面确有被 git 跟踪的文件
  if [ -z "$(git -C "$ROOT" ls-files -- app/schemas)" ]; then
    echo "[FAIL] 第 6 查：没有入库的结构文件（app/schemas 下没有被 git 跟踪的文件，检查是否被忽略清单挡住）"; exit 1
  fi
  echo "[OK] 第 6 查：结构文件与入库的那份逐字相同"
fi
echo "全部通过 ✓"
