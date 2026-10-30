package com.example.course_schedule_for_chd_v002.service.checkin

/**
 * [v126] courseHint 提取器（checkin-assist-v2 B2）。
 * [v148] v4 D1 收编（grill W01 Q1 裁决）：重构为 [CourseTitleMatcher] 单源匹配核心的壳层，
 * 只做通知文本预处理——原「原文双向 contains」对带课程号尾缀的课名必然失配（R1 实证：
 * 通知正文含课名但 courseHint=null），现与轮询链共用「规范化 + 剥尾缀 + 精确/前缀」
 * 同一核心，同根因双修。
 *
 * 命中取课程名**原文**（教务体系）；提取为空的兜底（课表推断「当前节次正在上的课」）
 * 由 Coordinator 复用 computeCurrentCourse 完成，不在本对象内重复查询。
 *
 * 纯函数，JVM 可测。
 */
object CourseHintExtractor {

    /**
     * @param content 通知标题 + 正文拼接文本
     * @param courseNames 当前学期课程名集合（去重后）
     * @return 命中的课程名原文；无命中返回 null
     */
    fun extract(content: String, courseNames: Collection<String>): String? =
        CourseTitleMatcher.matchInText(content, courseNames)
}
