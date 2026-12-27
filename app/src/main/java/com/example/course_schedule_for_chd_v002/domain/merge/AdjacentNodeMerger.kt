package com.example.course_schedule_for_chd_v002.domain.merge

import com.example.course_schedule_for_chd_v002.domain.model.Course

/**
 * [v199] 合并班级课表中被拆成相邻单节的课程记录（不动解析器与周次位图红线）。
 *
 * 起因（2026-12-28 真机验收发现）：教务班级课表接口返回的脚本里，部分连续两节课各自单独
 * 写成一个 `var teachers` 块。文本解析路径按块生成记录，因此输出了两条相邻单节（如 5..5 与 6..6），
 * 而不是像网页直读路径那样合成一条 5..6。
 *
 * 本纯函数只在八个业务字段完全相同（含原封不动的 `remark`/周次位图）且节次首尾严格相接时
 * 合并区间。不改周次位图，不合并间隔节次，不吞掉重叠/重复记录。
 */
object AdjacentNodeMerger {

    private data class MergeKey(
        val name: String,
        val teacher: String,
        val location: String,
        val dayOfWeek: Int,
        val remark: String,
        val credit: Double,
        val courseType: String,
        val semester: String,
    )

    fun merge(courses: List<Course>): List<Course> {
        if (courses.size <= 1) return courses

        val groups = linkedMapOf<MergeKey, MutableList<Course>>()
        for (course in courses) {
            val key = MergeKey(
                name = course.name,
                teacher = course.teacher,
                location = course.location,
                dayOfWeek = course.dayOfWeek.value,
                remark = course.remark,
                credit = course.credit,
                courseType = course.courseType.name,
                semester = course.semester,
            )
            groups.getOrPut(key) { mutableListOf() }.add(course)
        }

        val result = ArrayList<Course>(courses.size)
        for (group in groups.values) {
            if (group.size == 1) {
                result.add(group.first())
                continue
            }
            val sorted = group.sortedWith(compareBy<Course> { it.startNode }.thenBy { it.endNode })
            var current = sorted.first()
            for (i in 1 until sorted.size) {
                val next = sorted[i]
                if (next.startNode == current.endNode + 1) {
                    current = current.copy(endNode = next.endNode)
                } else {
                    result.add(current)
                    current = next
                }
            }
            result.add(current)
        }
        return result
    }
}
