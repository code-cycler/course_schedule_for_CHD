#!/usr/bin/env python3
"""Compare pre-upgrade and post-upgrade dual-timetable course export ZIPs.

Usage:
    python3 devfiles/l2_probe/compare_dual_table_exports_v1.py <before.zip> <after.zip>

Privacy: prints only counts, source breakdown, node-span distributions, and mismatch counts.
Never prints course names, teacher names, classrooms, or raw remark text.
"""

from collections import Counter
import json
import re
import sys
import zipfile


CORE_KEYS = (
    "name",
    "teacher",
    "location",
    "dayOfWeek",
    "startWeek",
    "endWeek",
    "startNode",
    "endNode",
    "courseType",
    "credit",
    "remark",
    "semester",
)


def load_courses(zip_path: str) -> list[dict]:
    with zipfile.ZipFile(zip_path) as zf:
        names = [n for n in zf.namelist() if n.startswith("courses_") and n.endswith(".json")]
        if len(names) != 1:
            raise ValueError(f"Expected 1 courses_*.json in {zip_path}, got {names}")
        return json.loads(zf.read(names[0]).decode("utf-8"))


def core_sig(course: dict) -> tuple:
    return tuple(course.get(k) for k in CORE_KEYS)


def bitmap_of(course: dict) -> str:
    m = re.search(r"weeksBitmap:([01]+)", course.get("remark", ""))
    return m.group(1) if m else ""


def main() -> int:
    if len(sys.argv) != 3:
        print("Usage: compare_dual_table_exports_v1.py <before.zip> <after.zip>", file=sys.stderr)
        return 2

    before = load_courses(sys.argv[1])
    after = load_courses(sys.argv[2])

    source_counts = Counter(c.get("source", "<missing>") for c in after)
    print(f"OLD_TOTAL={len(before)} NEW_TOTAL={len(after)}")
    print(f"NEW_SOURCE_COUNTS={dict(source_counts)}")

    for src in ("student", "both", "class"):
        spans = Counter((c["endNode"] - c["startNode"] + 1) for c in after if c.get("source") == src)
        if spans:
            print(f"SPAN_DIST[{src}]={dict(sorted(spans.items()))}")

    old_sigs = Counter(core_sig(c) for c in before)
    new_student_side = Counter(core_sig(c) for c in after if c.get("source") in ("student", "both"))
    only_old = sum((old_sigs - new_student_side).values())
    only_new_student = sum((new_student_side - old_sigs).values())
    print(f"STUDENT_SIDE_COMPARE: old={sum(old_sigs.values())} new={sum(new_student_side.values())} only_old={only_old} only_new={only_new_student}")

    class_recs = [c for c in after if c.get("source") == "class"]
    adj_pairs = 0
    for i, a in enumerate(class_recs):
        for b in class_recs[i + 1 :]:
            if (
                a.get("name") == b.get("name")
                and a.get("teacher") == b.get("teacher")
                and a.get("location") == b.get("location")
                and a.get("dayOfWeek") == b.get("dayOfWeek")
                and bitmap_of(a) == bitmap_of(b)
                and a.get("remark") == b.get("remark")
                and (a["endNode"] + 1 == b["startNode"] or b["endNode"] + 1 == a["startNode"])
            ):
                adj_pairs += 1
    print(f"CLASS_ADJACENT_SPLIT_PAIRS={adj_pairs}")

    ok = (only_old == 0 and only_new_student == 0 and adj_pairs == 0)
    print("RESULT=" + ("PASS" if ok else "FAIL"))
    return 0 if ok else 1


if __name__ == "__main__":
    raise SystemExit(main())
