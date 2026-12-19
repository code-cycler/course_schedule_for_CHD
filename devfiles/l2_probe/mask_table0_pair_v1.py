#!/usr/bin/env python3
"""把真机取回的课表样本对脱敏成单元测试用的两个文件（构建层 S1「AI 的取证」第 2 步）。

用法:
    python3 mask_table0_pair_v1.py <样本对目录> <输出目录>

样本对目录里要放同一次登录取回的两个文件（文件名前缀相同，取自应用私有目录 files/debug_dump/）:
    <时间戳>.page.html    课表页源码（旧路径 ScheduleHtmlParser.parse 的输入）
    <时间戳>.table.json   只读脚本读出的课表数据对象（新路径 ScheduleHtmlParser.parseTableObject 的输入）
两个文件各恰好一个。

输出目录里写出两个文件:
    page_script.txt   课表页里带安排的那一段脚本源码，值已替换
    table0.json       课表数据对象，值已替换
期望输出（第三个文件）不由本脚本生成：它必须由旧路径在脱敏页面脚本上解析得到，见
ScheduleHtmlParserPairTest 的类注释。

怎么替换（两份输入用同一张对照表）:
    课程名            整个换成 COURSE_1、COURSE_2 ……
    教师姓名          逐个换成 TEACHER_1、TEACHER_2 ……，前面的 * 原样保留
    教室              逐个换成 ROOM_1、ROOM_2 ……，前面的 * 或 # 原样保留（解析器要认它们）
    教师工号          数字逐位换成 0，位数不变
    课程编号、课序号  数字逐位换成 0，字母保留
    周位图、格子下标、每天节数、总格数   不动
写完之前自检：输出里不能有汉字，教师工号必须全是 0，对照表不能一对多。自检不过就不写文件。

不在任何输出里打印原始值：只打印计数与形态。

退出码: 0 成功写出；1 自检没过；2 用法或输入有问题。
"""
import json
import pathlib
import re
import sys

CJK = re.compile(r'[\u4e00-\u9fff]')
TASK_ACTIVITY = re.compile(r'activity\s*=\s*new\s+TaskActivity\(([\s\S]*?)\);')


def prefixed_placeholder(original, base, number):
    """保留前导的 * 或 #：解析器靠它们区分教室写法"""
    m = re.match(r'^([*#]+)(.*)$', original)
    return (m.group(1) if m else '') + f'{base}{number}'


def build_maps(block, table):
    """从两份输入里收集课程名、教师姓名项、教室项，各给一个占位符"""
    courses = sorted({c['courseName'] for c in table['cells']})
    course_map = {c: f'COURSE_{i + 1}' for i, c in enumerate(courses)}

    teacher_items = []
    for array in re.findall(r'var\s+teachers\s*=\s*\[([^\]]*)\]', block):
        for quoted in re.findall(r'name:"([^"]*)"', array):
            if quoted and quoted not in teacher_items:
                teacher_items.append(quoted)
    teacher_map = {t: prefixed_placeholder(t, 'TEACHER_', i + 1) for i, t in enumerate(teacher_items)}

    rooms = sorted({c['roomName'] for c in table['cells']})
    room_map = {r: prefixed_placeholder(r, 'ROOM_', i + 1) for i, r in enumerate(rooms)}
    return course_map, teacher_map, room_map


def replace_values(text, maps):
    for mapping in maps:
        for original in sorted(mapping, key=len, reverse=True):  # 长的先换，免得短的吃掉长的
            text = text.replace(original, mapping[original])
    return text


def clean_literal(inner):
    """TaskActivity 调用里一个字符串字面量的清洗"""
    if re.fullmatch(r'[01]{53}', inner):
        return inner                                  # 周位图
    if inner == '':
        return inner
    if re.fullmatch(r'[*#]?[A-Z]+_\d+', inner):
        return inner                                  # 已经是占位符
    if CJK.search(inner):
        return 'X' * len(inner)                       # 还带汉字的：原长度占位
    if re.fullmatch(r'\d+', inner):
        return '0' * len(inner) if len(inner) >= 5 else inner   # 长编号置零；两三位的编码保留
    return re.sub(r'\d', '0', inner)                  # 课程编号样：数字置零，字母保留


def mask_page_script(block, maps):
    text = replace_values(block, maps)

    def scrub_call(m):
        return 'activity = new TaskActivity(' + re.sub(r'"([^"\\]*)"', lambda mm: '"' + clean_literal(mm.group(1)) + '"', m.group(1)) + ');'

    text = TASK_ACTIVITY.sub(scrub_call, text)
    # 教师对象 {id:1234,name:"…",lab:false} 里的工号
    text, count = re.subn(r'(\{id:)(\d+)(,)', lambda m: m.group(1) + '0' * len(m.group(2)) + m.group(3), text)
    return text, count


def mask_table(table, maps):
    return {
        'unitCount': table.get('unitCount'),
        'total': table.get('total'),
        'cells': [
            {
                'index': c['index'],
                'courseName': replace_values(c['courseName'], maps),
                'teacherName': replace_values(c['teacherName'], maps),
                'roomName': replace_values(c['roomName'], maps),
                'vaildWeeks': c['vaildWeeks'],
            }
            for c in table['cells']
        ],
    }


def self_check(script, table_json, maps):
    """返回不过的项；空列表表示通过"""
    problems = []
    if CJK.search(script) or CJK.search(table_json):
        problems.append('输出里还有汉字')
    ids = re.findall(r'\{id:(\d+),name:', script)
    if not ids or any(set(i) != {'0'} for i in ids):
        problems.append('教师工号没有全部置零')
    for mapping in maps:
        if len(set(mapping.values())) != len(mapping):
            problems.append('对照表有重复的占位符')
    return problems


def main():
    if len(sys.argv) != 3:
        print('用法: python3 mask_table0_pair_v1.py <样本对目录> <输出目录>')
        return 2
    src, out = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2])
    try:
        pages, tables = sorted(src.glob('*.page.html')), sorted(src.glob('*.table.json'))
        if len(pages) != 1 or len(tables) != 1:
            print(f'样本对目录里 page.html 有 {len(pages)} 个、table.json 有 {len(tables)} 个，应当各一个')
            return 2
        if pages[0].name.split('.')[0] != tables[0].name.split('.')[0]:
            print('两个文件不是同一次登录取回的（文件名前缀不同）')
            return 2
        page = pages[0].read_text(encoding='utf-8')
        table = json.loads(tables[0].read_text(encoding='utf-8'))
    except (OSError, ValueError) as e:
        print(f'读不出样本对：{type(e).__name__}')
        return 2

    scripts = re.findall(r'<script(?![^>]*\bsrc=)[^>]*>([\s\S]*?)</script>', page)
    blocks = [s for s in scripts if re.search(r'var\s+teachers\s*=', s)]
    if len(blocks) != 1:
        print(f'课表页里带课程安排的脚本块有 {len(blocks)} 个，应当恰好一个')
        return 2

    maps = build_maps(blocks[0], table)
    script, id_count = mask_page_script(blocks[0], maps)
    masked = mask_table(table, maps)
    table_json = json.dumps(masked, ensure_ascii=False, indent=1)

    problems = self_check(script, table_json, maps)
    print(f'对照表：课程 {len(maps[0])} 项，教师 {len(maps[1])} 项，教室 {len(maps[2])} 项；教师工号置零 {id_count} 处')
    print(f'页面脚本 {len(script)} 字符，数据对象 {len(masked["cells"])} 条安排，TaskActivity 调用 {len(TASK_ACTIVITY.findall(script))} 处')
    if problems:
        print('自检没过，没有写文件：' + '；'.join(problems))
        return 1

    out.mkdir(parents=True, exist_ok=True)
    (out / 'page_script.txt').write_text(script, encoding='utf-8')
    (out / 'table0.json').write_text(table_json, encoding='utf-8')
    print(f'自检通过，已写出 page_script.txt 与 table0.json 到 {out}')
    return 0


if __name__ == '__main__':
    sys.exit(main())
