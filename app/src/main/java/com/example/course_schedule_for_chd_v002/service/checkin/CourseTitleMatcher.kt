package com.example.course_schedule_for_chd_v002.service.checkin

/**
 * [v148] v4 D1 courseHint 匹配桥（L1 §2.3 契约，R1 事件 P0 修复；匹配规则 L1 W01 裁决冻结）。
 *
 * 优先级反转（R1 修正版结论）：签到事件自带的 course_title 是**权威课程信息**（畅课明确
 * 告知本次点名属于哪门课），优先于按时间猜课的节次推断——轮询链组装顺序 =
 * course_title 匹配（本匹配器，主）→ 节次推断（Coordinator，兜底）。
 *
 * 匹配规则（W01 裁决「规范化 + 剥尾缀」，否决打分制与两层瀑布——教务课名与位置 tag
 * 同源同串，无模糊匹配实证需要）：
 * 1. 双方规范化：去全部空白（含全角空格）+ 全角括号 （）→ 半角 ()；
 * 2. 本地侧（教务课名/位置课程 tag）剥课程号尾缀（如 (24ZY1820.01)）；
 * 3. 先精确比较（规范化+剥尾缀后 ==），不中再前缀匹配（本地名以 title 规范化结果为
 *    前缀）；多命中取最长（最具体）；
 * 4. 纯函数实现，R1 三对实证名（模式识别/数电/英文课）作单测锚。
 *
 * [grill W01 Q1] 单源匹配器：通知链 [CourseHintExtractor] 收编为本核心的壳层（只做通知
 * 文本预处理，走 [matchInText]），轮询链与通知链共用一个匹配核心——「课程号尾缀」这类
 * 坑只修一次。
 *
 * 输出契约：返回**本地课程名原文**（含尾缀，教务原文体系）——供 resolveLocationFor 作
 * effectiveHint、LocationSelection 第二级 linkedCourseIds 精确命中；匹配失败返回 null，
 * 调用方落节次推断兜底（不劣化现状）。
 */
object CourseTitleMatcher {

    /** 课程号尾缀（教务名专用，如 (24ZY1820.01)：两位年份 + 两位大写字母 + 序号.小节） */
    private val COURSE_NUMBER_SUFFIX = Regex("""\(\d{2}[A-Z]{2}\d+\.\d+\)$""")

    /** 过短的规范化串不参与匹配（1 字符前缀会大面积误命中，保守侧） */
    private const val MIN_MATCH_LEN = 2

    /** 规范化：全角括号统一半角 + 去全部空白（半角/全角空格与制表） */
    fun normalize(s: String): String =
        s.replace("（", "(").replace("）", ")")
            .replace(Regex("[\\s\u3000]"), "")

    /** 本地侧剥课程号尾缀（输入应先过 [normalize]；无尾缀原样返回） */
    fun stripCourseNumberSuffix(normalized: String): String =
        COURSE_NUMBER_SUFFIX.replace(normalized, "")

    /**
     * 匹配核心：畅课 course_title → 本地课程名。
     * @param courseTitle 签到响应自带的课程名（无课程号尾缀）
     * @param courseNames 本地课程名集合（教务原文，可带尾缀）
     * @return 命中的本地课程名**原文**；无命中 / title 过短返回 null
     */
    fun match(courseTitle: String, courseNames: Collection<String>): String? {
        val target = normalize(courseTitle)
        if (target.length < MIN_MATCH_LEN) return null
        val candidates = courseNames
            .filter { it.isNotBlank() }
            .map { it to stripCourseNumberSuffix(normalize(it)) }
            .filter { it.second.length >= MIN_MATCH_LEN }
        // 先精确（剥尾缀后 ==，R1 主锚：title 无尾缀、教务名带尾缀）；多精确命中取原文最长（最具体）
        candidates.filter { it.second == target }
            .maxByOrNull { it.first.length }
            ?.let { return it.first }
        // 再前缀（教务名以 title 为前缀）：多命中取规范化后最长
        return candidates.filter { it.second.startsWith(target) }
            .maxByOrNull { it.second.length }
            ?.first
    }

    /**
     * 通知文本壳（CourseHintExtractor 收编后的语义）：规范化后的通知文本**包含**
     * 规范化+剥尾缀的课程名即命中，多命中取最长（课名越长越具体）。
     * 通知原文不含课程号，剥尾缀侧匹配对「通知带全名」场景同样成立（剥后是其子串）。
     */
    fun matchInText(content: String, courseNames: Collection<String>): String? {
        val nc = normalize(content)
        if (nc.isEmpty()) return null
        return courseNames
            .filter { it.isNotBlank() }
            .map { it to stripCourseNumberSuffix(normalize(it)) }
            .filter { it.second.length >= MIN_MATCH_LEN && nc.contains(it.second) }
            .maxByOrNull { it.second.length }
            ?.first
    }
}
