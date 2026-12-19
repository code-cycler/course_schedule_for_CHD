#!/usr/bin/env python3
"""汇总单元测试结果：总数、失败、错误，以及没通过的用例名。

用法: python3 summarize_tests.py <test-results 目录>
"""
import pathlib
import sys
import xml.etree.ElementTree as ET

d = pathlib.Path(sys.argv[1])
files = sorted(d.glob("*.xml"))
tests = failures = errors = skipped = 0
bad = []
for f in files:
    root = ET.parse(f).getroot()
    tests += int(root.get("tests", 0))
    failures += int(root.get("failures", 0))
    errors += int(root.get("errors", 0))
    skipped += int(root.get("skipped", 0))
    for case in root.iter("testcase"):
        if case.find("failure") is not None or case.find("error") is not None:
            bad.append(f"{case.get('classname')}.{case.get('name')}")
print(f"结果文件 {len(files)} 个；用例 {tests}；失败 {failures}；错误 {errors}；跳过 {skipped}")
for b in sorted(bad):
    print("   未通过:", b)
