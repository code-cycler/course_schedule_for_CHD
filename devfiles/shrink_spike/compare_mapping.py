#!/usr/bin/env python3
"""对比基线正式包与 S4 正式包的映射文件：哪些类被裁掉、哪些还在。

用法: python3 compare_mapping.py <基线 mapping.txt> <新 mapping.txt>
"""
import re
import sys


def classes(path):
    names = set()
    with open(path, encoding="utf-8", errors="replace") as f:
        for ln in f:
            m = re.match(r"^(\S+) -> \S+:$", ln.rstrip("\n"))
            if m:
                names.add(m.group(1))
    return names


base, new = classes(sys.argv[1]), classes(sys.argv[2])
removed = sorted(base - new)
added = sorted(new - base)
print(f"基线类数 {len(base)}，新类数 {len(new)}，减少 {len(removed)}，新增 {len(added)}")
print("--- 新增（应只有实测补丁引入的）---")
for n in added:
    print("  ", n)
print("--- 被裁掉的类里，属于本项目代码的 ---")
mine = [n for n in removed if n.startswith("com.example.course_schedule_for_chd_v002")]
for n in mine:
    print("  ", n)
print(f"--- 被裁掉的第三方类：{len(removed) - len(mine)} 个，按包前缀汇总 ---")
prefix = {}
for n in removed:
    if n.startswith("com.example.course_schedule_for_chd_v002"):
        continue
    key = ".".join(n.split(".")[:4])
    prefix[key] = prefix.get(key, 0) + 1
for k, v in sorted(prefix.items(), key=lambda kv: -kv[1])[:15]:
    print(f"   {v:5d}  {k}")
print("--- 新包里仍在的二维码与数字码相关类 ---")
pat = re.compile(r"(Qr|NumberCode|NumberConfirm|Camera|Barcode|barcode)")
for n in sorted(new):
    if n.startswith("com.example.course_schedule_for_chd_v002") and pat.search(n):
        print("  ", n)
