#!/usr/bin/env python3
"""S4 实测补丁：在 S1 副本上把二维码入口按构建类型隔开。

前提：S1 副本里相机与扫码依赖已改为调试包专用，三个相机文件已挪到调试源集。
做法：每个构建类型各放一份同名注册函数和一个编译期常量，主代码只引用这两样。
只在 /tmp 的副本里用，不碰主工作树。每处定位都断言恰好命中一次。
"""
import pathlib
import re
import sys

ROOT = pathlib.Path(sys.argv[1])
PKG = ROOT / "app/src/main/java/com/example/course_schedule_for_chd_v002"
NAV = PKG / "ui/navigation/AppNavigation.kt"
ASSIST = PKG / "ui/screens/checkinassist/CheckInAssistScreen.kt"
MANIFEST = ROOT / "app/src/main/AndroidManifest.xml"
FLAG = "com.example.course_schedule_for_chd_v002.util.BuildFlags.QR_UI"


def find_line(lines, stripped, start=0):
    hits = [i for i in range(start, len(lines)) if lines[i].strip() == stripped]
    assert len(hits) == 1, (stripped, hits)
    return hits[0]


def indent_of(line):
    return re.match(r" *", line).group(0)


def rep_line(text, old, new_fn):
    lines = text.split("\n")
    i = find_line(lines, old)
    lines[i] = new_fn(indent_of(lines[i]))
    return "\n".join(lines)


# ---------- 1) 导航文件 ----------
s = NAV.read_text(encoding="utf-8")
lines = s.split("\n")
for imp in (
    "import com.example.course_schedule_for_chd_v002.ui.screens.checkinassist.qr.QrScanTestScreen",
    "import com.example.course_schedule_for_chd_v002.ui.screens.checkinassist.qr.QrSubmitScreen",
):
    del lines[find_line(lines, imp)]

# 摘出两个二维码页面的注册块，原样搬到调试源集
a = find_line(lines, "// [v152] E1 识别栈实测闸门：QR 拍码/相册识别回填原文")
b = find_line(lines, "// 登录界面", a)
block = lines[a:b]
assert any("QrSubmitScreen(" in ln for ln in block), "块里应有 QrSubmitScreen"
assert any("QrScanTestScreen(" in ln for ln in block), "块里应有 QrScanTestScreen"
while block and not block[-1].strip():
    block.pop()
trailing_blank = len(lines[a:b]) - len(block)
base_ind = indent_of(lines[a])
lines[a:b] = [
    base_ind + "// 【实测补丁】二维码两页按构建类型注册：调试包注册，正式包不注册（见各源集的 QrRoutes.kt）",
    base_ind + "qrRoutes(onBack = { navController.popBackStack() })",
] + [""] * trailing_blank
s = "\n".join(lines)

# 首帧深链与两个回调加开关
s = rep_line(s, "LaunchedEffect(qrSubmitRollcallId) {",
             lambda i: f"{i}if ({FLAG}) LaunchedEffect(qrSubmitRollcallId) {{")
s = rep_line(s, "onNavigateToQrScanTest = { navController.navigate(Screen.QrScanTest.route) },",
             lambda i: f"{i}onNavigateToQrScanTest = {{ if ({FLAG}) navController.navigate(Screen.QrScanTest.route) }},")
s = rep_line(s, "navController.navigate(Screen.QrSubmit.createRoute(rollcallId, courseHint))",
             lambda i: f"{i}if ({FLAG}) navController.navigate(Screen.QrSubmit.createRoute(rollcallId, courseHint))")
NAV.write_text(s, encoding="utf-8")

# ---------- 2) 每个构建类型各放一份注册函数与常量 ----------
moved_block = "\n".join(("    " + ln) if ln.strip() else ln for ln in block)
moved_block = moved_block.replace("onBack = { navController.popBackStack() }", "onBack = onBack")
assert "navController" not in moved_block, "搬走的块里不应再引用 navController"

qr_routes_debug = f"""package com.example.course_schedule_for_chd_v002.ui.navigation

// 【实测补丁】调试包：注册两个二维码页面（从 AppNavigation.kt 原样搬来，只进调试源集）

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.example.course_schedule_for_chd_v002.ui.screens.checkinassist.qr.QrScanTestScreen
import com.example.course_schedule_for_chd_v002.ui.screens.checkinassist.qr.QrSubmitScreen
import com.example.course_schedule_for_chd_v002.util.AppLogger

private const val TAG = "QrRoutes"

fun NavGraphBuilder.qrRoutes(onBack: () -> Unit) {{
{moved_block}
}}
"""

qr_routes_release = """package com.example.course_schedule_for_chd_v002.ui.navigation

import androidx.navigation.NavGraphBuilder

// 【实测补丁】正式包：不注册二维码页面，按路由名跳过来也不会到达任何页面
fun NavGraphBuilder.qrRoutes(onBack: () -> Unit) {}
"""


def flags(value: bool, where: str) -> str:
    return f"""package com.example.course_schedule_for_chd_v002.util

// 【实测补丁】按构建类型各放一份的编译期常量（{where}）。正式包为 false 时，相关分支由混淆直接裁掉
object BuildFlags {{
    const val QR_UI = {str(value).lower()}
}}
"""


def write(rel, text):
    p = ROOT / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(text, encoding="utf-8")


write("app/src/debug/kotlin/com/example/course_schedule_for_chd_v002/ui/navigation/QrRoutes.kt", qr_routes_debug)
write("app/src/release/kotlin/com/example/course_schedule_for_chd_v002/ui/navigation/QrRoutes.kt", qr_routes_release)
write("app/src/debug/kotlin/com/example/course_schedule_for_chd_v002/util/BuildFlags.kt", flags(True, "调试包"))
write("app/src/release/kotlin/com/example/course_schedule_for_chd_v002/util/BuildFlags.kt", flags(False, "正式包"))

# ---------- 3) 签到辅助页：正式包隐藏手动提交分区与识别测试按钮 ----------
s = ASSIST.read_text(encoding="utf-8")
lines = s.split("\n")
a = find_line(lines, "// ===== [v152] E3 手动提交（二维码代提交入口组；E5 重组为独立分区，置于历史之前）=====")
t = next(i for i in range(a, len(lines)) if '"点条目进入拍码/相册/粘贴提交页' in lines[i])
assert lines[t - 1].strip() == "Text(", lines[t - 1]
e = next(i for i in range(t, len(lines))
         if lines[i].strip() == ")" and indent_of(lines[i]) == indent_of(lines[t - 1]))
ind = indent_of(lines[a])
lines[e + 1:e + 1] = [ind + "}"]
lines[a:a] = [ind + f"if ({FLAG}) {{"]

c = find_line(lines, "// [v152] E1 识别栈实测闸门入口")
d = next(i for i in range(c, len(lines)) if lines[i].strip() == ') { Text("QR 识别测试") }')
ind = indent_of(lines[c])
lines[d + 1:d + 1] = [ind + "}"]
lines[c:c] = [ind + f"if ({FLAG}) {{"]
ASSIST.write_text("\n".join(lines), encoding="utf-8")

# ---------- 4) 清单：相机权限与相机特性挪到调试清单 ----------
m = MANIFEST.read_text(encoding="utf-8")
for ln in (
    "    <!-- [v152] E1 识别栈实测闸门：QR 拍码识别（CameraX 预览/分析帧采集） -->\n",
    '    <uses-permission android:name="android.permission.CAMERA" />\n',
    "    <!-- 相机为可选能力（无相机设备仍可用相册/粘贴入口），不作为安装过滤条件 -->\n",
    '    <uses-feature android:name="android.hardware.camera" android:required="false" />\n',
):
    assert m.count(ln) == 1, ln
    m = m.replace(ln, "")
MANIFEST.write_text(m, encoding="utf-8")
write("app/src/debug/AndroidManifest.xml", """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <!-- 【实测补丁】相机权限只在调试包声明（二维码拍码） -->
    <uses-permission android:name="android.permission.CAMERA" />
    <uses-feature android:name="android.hardware.camera" android:required="false" />
</manifest>
""")

print("S4 补丁已打上")
for rel in (
    "app/src/main/java/com/example/course_schedule_for_chd_v002/ui/navigation/AppNavigation.kt",
    "app/src/main/java/com/example/course_schedule_for_chd_v002/ui/screens/checkinassist/CheckInAssistScreen.kt",
    "app/src/main/AndroidManifest.xml",
    "app/src/debug/kotlin/com/example/course_schedule_for_chd_v002/ui/navigation/QrRoutes.kt",
    "app/src/release/kotlin/com/example/course_schedule_for_chd_v002/ui/navigation/QrRoutes.kt",
    "app/src/debug/kotlin/com/example/course_schedule_for_chd_v002/util/BuildFlags.kt",
    "app/src/release/kotlin/com/example/course_schedule_for_chd_v002/util/BuildFlags.kt",
    "app/src/debug/AndroidManifest.xml",
):
    print("  ", rel)
