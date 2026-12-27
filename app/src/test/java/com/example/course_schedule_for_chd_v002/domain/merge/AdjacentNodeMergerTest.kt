package com.example.course_schedule_for_chd_v002.domain.merge

import com.example.course_schedule_for_chd_v002.domain.model.DayOfWeek
import com.example.course_schedule_for_chd_v002.util.TestDataFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [v199] AdjacentNodeMerger 单元测试：验证相邻单节合并与所有不该合并的边界
 */
class AdjacentNodeMergerTest {

    @Test
    fun `empty and single course lists return unchanged`() {
        val single = TestDataFactory.createCourse(id = 1, startNode = 5, endNode = 5)
        assertTrue(AdjacentNodeMerger.merge(emptyList()).isEmpty())
        assertEquals(listOf(single), AdjacentNodeMerger.merge(listOf(single)))
    }

    @Test
    fun `adjacent single nodes with identical business fields merge into one card`() {
        val node5 = TestDataFactory.createCourse(
            id = 1, name = "专业导论", teacher = "李老师", location = "B202",
            dayOfWeek = DayOfWeek.TUESDAY, startNode = 5, endNode = 5,
            remark = "单;weeksBitmap:00000000000000000100000000000000000000000000000000000",
        )
        val node6 = node5.copy(id = 2, startNode = 6, endNode = 6)

        val merged = AdjacentNodeMerger.merge(listOf(node6, node5)) // 故意乱序

        assertEquals(1, merged.size)
        assertEquals(5, merged.single().startNode)
        assertEquals(6, merged.single().endNode)
        assertEquals(node5.remark, merged.single().remark)
    }

    @Test
    fun `three consecutive nodes merge into one range`() {
        val n5 = TestDataFactory.createCourse(id = 1, startNode = 5, endNode = 5)
        val n6 = n5.copy(id = 2, startNode = 6, endNode = 6)
        val n7 = n5.copy(id = 3, startNode = 7, endNode = 7)

        val merged = AdjacentNodeMerger.merge(listOf(n5, n6, n7))

        assertEquals(1, merged.size)
        assertEquals(5, merged.single().startNode)
        assertEquals(7, merged.single().endNode)
    }

    @Test
    fun `non-adjacent nodes on the same day do not merge`() {
        val morning = TestDataFactory.createCourse(id = 1, startNode = 1, endNode = 2)
        val afternoon = morning.copy(id = 2, startNode = 5, endNode = 6)

        val merged = AdjacentNodeMerger.merge(listOf(morning, afternoon))

        assertEquals(2, merged.size)
        assertEquals(listOf(1 to 2, 5 to 6), merged.map { it.startNode to it.endNode })
    }

    @Test
    fun `adjacent nodes differing in location, teacher, remark, or day do not merge`() {
        val base = TestDataFactory.createCourse(id = 1, startNode = 5, endNode = 5, remark = "weeksBitmap:010")
        val diffRoom = base.copy(id = 2, startNode = 6, endNode = 6, location = "B203")
        val diffTeacher = base.copy(id = 3, startNode = 6, endNode = 6, teacher = "王老师")
        val diffRemark = base.copy(id = 4, startNode = 6, endNode = 6, remark = "weeksBitmap:001")
        val diffDay = base.copy(id = 5, startNode = 6, endNode = 6, dayOfWeek = DayOfWeek.WEDNESDAY)

        assertEquals(2, AdjacentNodeMerger.merge(listOf(base, diffRoom)).size)
        assertEquals(2, AdjacentNodeMerger.merge(listOf(base, diffTeacher)).size)
        assertEquals(2, AdjacentNodeMerger.merge(listOf(base, diffRemark)).size)
        assertEquals(2, AdjacentNodeMerger.merge(listOf(base, diffDay)).size)
    }

    @Test
    fun `duplicate or overlapping nodes are preserved without swallowing`() {
        val a = TestDataFactory.createCourse(id = 1, startNode = 5, endNode = 5)
        val b = a.copy(id = 2, startNode = 5, endNode = 5)

        val merged = AdjacentNodeMerger.merge(listOf(a, b))

        assertEquals(2, merged.size)
    }
}
