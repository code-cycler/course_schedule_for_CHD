package com.example.course_schedule_for_chd_v002.data.remote.parser

import com.example.course_schedule_for_chd_v002.data.remote.api.EamsApi
import com.example.course_schedule_for_chd_v002.domain.model.Exam
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class EamsExamParserTest {

    @Test
    fun `parses real CHD gridtable structure and skips unscheduled rows`() {
        val html = """
            <html><body>
              <table class="gridtable" id="grid123">
                <thead>
                  <tr>
                    <th>课程序号</th><th>课程名称</th><th>考试类别</th><th>考试日期</th>
                    <th>考试安排</th><th>考试地点</th><th>考场座位号</th><th>考试情况</th><th>其它说明</th>
                  </tr>
                </thead>
                <tbody>
                  <tr>
                    <td>C001.01</td><td>测试课程甲</td><td>期末考试</td><td>时间未安排</td>
                    <td>时间未安排</td><td>地点未安排</td><td>地点未安排</td><td>正常</td><td></td>
                  </tr>
                  <tr>
                    <td>C002.01</td><td>测试课程乙</td><td>期末考试</td><td>2027-01-12</td>
                    <td>14:30~16:30</td><td>*WT1203</td><td>18</td><td>正常</td><td></td>
                  </tr>
                  <tr>
                    <td>C003.01</td><td>测试课程丙</td><td>期中考试</td><td>2026-10-19</td>
                    <td>08:30~10:05</td><td>*WM2104</td><td>5</td><td>缓考</td><td>备注示例</td>
                  </tr>
                </tbody>
              </table>
            </body></html>
        """.trimIndent()

        val result = EamsExamParser.parse(html, semester = "2026-2027-1")
        assertEquals(3, result.totalRows)
        assertEquals(1, result.unscheduledCount)
        assertEquals(2, result.exams.size)

        // Sorted chronologically: 2026-10-19 first, 2027-01-12 second
        val first = result.exams[0]
        assertEquals("测试课程丙", first.courseName)
        assertEquals(LocalDate.of(2026, 10, 19), first.examDate)
        assertEquals(LocalTime.of(8, 30), first.startTime)
        assertEquals(LocalTime.of(10, 5), first.endTime)
        assertEquals("WM2104", first.location)
        assertEquals("5", first.seatNumber)
        assertEquals("情况：缓考；备注示例", first.note)
        assertEquals(Exam.SOURCE_EAMS, first.source)

        val second = result.exams[1]
        assertEquals("测试课程乙", second.courseName)
        assertEquals(LocalDate.of(2027, 1, 12), second.examDate)
        assertEquals(LocalTime.of(14, 30), second.startTime)
        assertEquals(LocalTime.of(16, 30), second.endTime)
        assertEquals("WT1203", second.location)
        assertEquals("18", second.seatNumber)
        assertEquals("", second.note)
    }

    @Test
    fun `cas login page markers always classify home page as not logged in`() {
        val fakeCasPage = "<html><script>var pwdEncryptSalt='abc'; var logout='1';</script></html>"
        assertEquals(EamsApi.HomePageKind.NotLoggedIn, EamsApi.classifyHomePage(fakeCasPage))
        assertTrue(EamsExamParser.looksLikeLoginPage(fakeCasPage))
        assertFalse(EamsExamParser.looksLikeLoginPage("<table class='gridtable'></table>"))
    }

    @Test
    fun `parseCurrentWeek also extracts week text from non-td elements`() {
        val html = "<html><body><div class='welcome'>本周为 2026-2027学年第1学期的 第18教学周</div></body></html>"
        val parsed = ScheduleHtmlParser().parseCurrentWeek(html)
        assertEquals("2026-2027-1" to 18, parsed)
    }
}
