#!/usr/bin/env python3
"""S5 实测补丁：在已打过 S4 补丁的 S1 副本上，把数字码入口也按构建类型隔开。

入口只有两类：轮询服务里发「直输通知」的 1 个调用点；清单里的确认页和接收器 2 个组件。
只在 /tmp 的副本里用，不碰主工作树。每处定位都断言恰好命中一次。
"""
import pathlib
import sys

ROOT = pathlib.Path(sys.argv[1])
PKG = ROOT / "app/src/main/java/com/example/course_schedule_for_chd_v002"
POLLING = PKG / "service/checkin/polling/PollingService.kt"
MANIFEST = ROOT / "app/src/main/AndroidManifest.xml"
DEBUG_MANIFEST = ROOT / "app/src/debug/AndroidManifest.xml"
FLAG = "com.example.course_schedule_for_chd_v002.util.BuildFlags.NUMBER_UI"


def indent_of(line):
    return line[: len(line) - len(line.lstrip(" "))]


# ---------- 1) 轮询服务：直输通知的调用点加开关 ----------
s = POLLING.read_text(encoding="utf-8")
lines = s.split("\n")
heads = [i for i, ln in enumerate(lines) if ln.strip() == "NumberCodeNotifications.postGuidanceWithRemoteInput("]
assert len(heads) == 1, heads
a = heads[0]
b = next(i for i in range(a + 1, len(lines)) if lines[i].strip() == ")")
ind = indent_of(lines[a])
lines[b + 1:b + 1] = [ind + "}"]
lines[a:a] = [ind + f"// 【实测补丁】正式包不带数字码直输入口", ind + f"if ({FLAG}) {{"]
POLLING.write_text("\n".join(lines), encoding="utf-8")

# ---------- 2) 常量：两个构建类型各补一项 ----------
for where, value in (("debug", "true"), ("release", "false")):
    p = ROOT / f"app/src/{where}/kotlin/com/example/course_schedule_for_chd_v002/util/BuildFlags.kt"
    t = p.read_text(encoding="utf-8")
    assert t.count("    const val QR_UI") == 1, p
    t = t.replace("    const val QR_UI", f"    const val NUMBER_UI = {value}\n    const val QR_UI")
    p.write_text(t, encoding="utf-8")

# ---------- 3) 清单：确认页与接收器挪到调试清单 ----------
block_activity = """        <!-- [v151] F3 数字码代提交：首次使用一次性风险确认页（full-screen intent 拉起，续传已输码） -->
        <activity
            android:name=".service.checkin.auto.NumberConfirmActivity"
            android:exported="false"
            android:excludeFromRecents="true"
            android:showWhenLocked="true"
            android:turnScreenOn="true"
            android:theme="@style/Theme.Course_schedule_for_CHD_v002" />
"""
block_receiver = """        <!-- [v151] F3 数字码代提交：RemoteInput 直输回执接收器（通知 action 触发，exported=false） -->
        <receiver
            android:name=".service.checkin.auto.NumberCodeActionReceiver"
            android:exported="false" />
"""
m = MANIFEST.read_text(encoding="utf-8")
for blk in (block_activity, block_receiver):
    assert m.count(blk) == 1, blk[:40]
    m = m.replace(blk, "")
MANIFEST.write_text(m, encoding="utf-8")

d = DEBUG_MANIFEST.read_text(encoding="utf-8")
assert d.count("</manifest>") == 1
d = d.replace("</manifest>", """    <application>
        <!-- 【实测补丁】数字码确认页与直输接收器只在调试包声明 -->
        <activity
            android:name=".service.checkin.auto.NumberConfirmActivity"
            android:exported="false"
            android:excludeFromRecents="true"
            android:showWhenLocked="true"
            android:turnScreenOn="true"
            android:theme="@style/Theme.Course_schedule_for_CHD_v002" />
        <receiver
            android:name=".service.checkin.auto.NumberCodeActionReceiver"
            android:exported="false" />
    </application>
</manifest>""")
DEBUG_MANIFEST.write_text(d, encoding="utf-8")

print("S5 补丁已打上")
