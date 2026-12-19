#!/usr/bin/env python3
"""逐字段比对两个课表导出包（构建层 S1 取证用）。

用法:
    python3 compare_course_exports_v1.py <改造前.zip> <改造后.zip> [--json 报告.json]

做什么:
    - 两个包里各有一份课程数据（courses_*.json，记录是列表）。按「除 id 以外的全部字段」逐条配对，
      再逐字段比较，输出每个字段相同的条数、不同的条数。
    - id 是数据库自增主键，重新入库就会变，单独报告，不参与判定。
    - 顺带报告两包里缓存的页面源码（raw_html_*.html）大小是否相同、内容是否相同。

不输出什么:
    课程名、教师、教室、备注这些内容的值一律不输出。有差异时只输出字段名、条数和值的长度。
    结构性的字段（星期、起止周、起止节、学期、课程类型、学分）有差异时输出值，它们不是个人数据。

退出码: 0 全部相同；1 有差异；2 用法或文件有问题。
"""
import argparse
import json
import sys
import zipfile
from collections import Counter

# 不输出值的字段（个人数据）
PRIVATE_FIELDS = {"name", "teacher", "location", "remark"}
# 不参与配对与判定的字段
SKIPPED_FIELDS = {"id"}


def read_courses(path):
    """从导出包里读出课程数据（列表）和包内条目名"""
    with zipfile.ZipFile(path) as z:
        names = z.namelist()
        course_names = [n for n in names if n.startswith("courses_") and n.endswith(".json")]
        if len(course_names) != 1:
            raise ValueError(f"{path} 里课程数据文件应当恰好一个，实际 {len(course_names)} 个")
        data = json.loads(z.read(course_names[0]).decode("utf-8"))
        if not isinstance(data, list):
            raise ValueError(f"{path} 里课程数据的顶层应当是列表")
        extras = {}
        for n in names:
            if n.endswith(".html"):
                extras["html"] = z.read(n)
            elif n.endswith(".meta.txt"):
                extras["meta"] = z.read(n).decode("utf-8", "replace")
        return data, extras


def business_key(record):
    """除 id 以外的全部字段，做成可比较、可排序的元组"""
    items = sorted((k, json.dumps(v, ensure_ascii=False, sort_keys=True)) for k, v in record.items() if k not in SKIPPED_FIELDS)
    return tuple(items)


def field_pairs(a, b):
    """两份记录里同名同序的字段对；顺序不同也按字段名对上"""
    keys = list(dict.fromkeys(list(a.keys()) + list(b.keys())))
    return [(k, a.get(k, "<缺>"), b.get(k, "<缺>")) for k in keys]


def describe(field, value_a, value_b):
    """有差异时怎么显示：个人数据只显示长度，其它显示值"""
    if field in PRIVATE_FIELDS:
        return f"值长度 {len(str(value_a))} 对 {len(str(value_b))}"
    return f"{value_a!r} 对 {value_b!r}"


def main():
    parser = argparse.ArgumentParser(description="逐字段比对两个课表导出包")
    parser.add_argument("before")
    parser.add_argument("after")
    parser.add_argument("--json", help="把结果另存为 JSON")
    args = parser.parse_args()

    try:
        before, extras_before = read_courses(args.before)
        after, extras_after = read_courses(args.after)
    except (OSError, ValueError, zipfile.BadZipFile, json.JSONDecodeError) as e:
        print(f"[X] 读不出导出包：{type(e).__name__}")
        return 2

    report = {
        "before": {"records": len(before)},
        "after": {"records": len(after)},
        "same": True,
    }

    # 1. 条数
    print(f"记录数：改造前 {len(before)}，改造后 {len(after)}，{'相同' if len(before) == len(after) else '不同'}")
    report["same"] &= len(before) == len(after)

    # 2. 按业务键配对（多重集：同一条记录出现几次也算）
    keys_before = Counter(business_key(r) for r in before)
    keys_after = Counter(business_key(r) for r in after)
    only_before = sum((keys_before - keys_after).values())
    only_after = sum((keys_after - keys_before).values())
    if only_before == 0 and only_after == 0:
        print(f"配对：按「除 id 以外的全部字段」配对，{len(before)} 条记录两边完全对上")
    else:
        print(f"配对：只在改造前出现的记录 {only_before} 条，只在改造后出现的记录 {only_after} 条")
    report["same"] &= only_before == 0 and only_after == 0

    # 3. 逐字段比较（按位置配对，用于报告每个字段的情况）
    equal_counts, diff_counts = Counter(), Counter()
    diff_samples = {}
    id_equal = id_diff = 0
    for a, b in zip(before, after):
        for field, va, vb in field_pairs(a, b):
            if field in SKIPPED_FIELDS:
                if va == vb:
                    id_equal += 1
                else:
                    id_diff += 1
                continue
            if va == vb:
                equal_counts[field] += 1
            else:
                diff_counts[field] += 1
                diff_samples.setdefault(field, describe(field, va, vb))

    print("逐字段（按记录顺序配对）：")
    for field in list(dict.fromkeys(list(equal_counts) + list(diff_counts))):
        if diff_counts[field]:
            print(f"  [X] {field}：相同 {equal_counts[field]} 条，不同 {diff_counts[field]} 条；例：{diff_samples[field]}")
            report["same"] = False
        else:
            print(f"  [OK] {field}：{equal_counts[field]} 条全部相同")
    report["fields"] = {f: {"equal": equal_counts[f], "diff": diff_counts[f]} for f in set(equal_counts) | set(diff_counts)}

    # 4. id 单独报告
    print(f"id（数据库主键，不参与判定）：相同 {id_equal} 条，不同 {id_diff} 条")
    report["id"] = {"equal": id_equal, "diff": id_diff}

    # 5. 缓存的页面源码
    html_a, html_b = extras_before.get("html"), extras_after.get("html")
    if html_a is None or html_b is None:
        print("缓存的页面源码：至少一个包里没有，跳过")
        report["html"] = "skipped"
    else:
        same_bytes = html_a == html_b
        print(f"缓存的页面源码：改造前 {len(html_a)} 字节，改造后 {len(html_b)} 字节，{'内容相同' if same_bytes else '内容不同'}")
        report["html"] = {"before_bytes": len(html_a), "after_bytes": len(html_b), "same": same_bytes}

    # 6. 元信息里的截断标记
    for label, extras in (("改造前", extras_before), ("改造后", extras_after)):
        meta = extras.get("meta", "")
        flag = [seg for seg in meta.replace("\n", ";").split(";") if seg.strip().startswith("truncated")]
        print(f"元信息（{label}）：{flag[0].strip() if flag else '没有截断标记'}")

    print("结论：" + ("两份课表除 id 外逐字段相同" if report["same"] else "两份课表有差异，见上面标 [X] 的行"))
    if args.json:
        with open(args.json, "w", encoding="utf-8") as f:
            json.dump(report, f, ensure_ascii=False, indent=2)
    return 0 if report["same"] else 1


if __name__ == "__main__":
    sys.exit(main())
