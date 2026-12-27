package com.example.course_schedule_for_chd_v002.data.remote.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExamPageProbeTest {

    @Test
    fun `analyzeHtml extracts headers selects forms and exam links`() {
        val html = """
            <html>
              <head><title>学生考试安排</title></head>
              <body>
                <a href="/eams/stdExamTable!examTable.action?examBatch.id=101">我的考试</a>
                <form action="/eams/stdExamTable!examTable.action">
                  <select name="examBatch.id">
                    <option value="101">2026-2027第一学期期末</option>
                    <option value="102">补考批次</option>
                  </select>
                </form>
                <table>
                  <thead>
                    <tr><th>课程名称</th><th>考试日期</th><th>考场</th><th>座位号</th></tr>
                  </thead>
                  <tbody>
                    <tr><td>数学</td><td>2027-01-05</td><td>WM2101</td><td>12</td></tr>
                    <tr><td>英语</td><td>2027-01-06</td><td>WM2102</td><td>05</td></tr>
                  </tbody>
                </table>
              </body>
            </html>
        """.trimIndent()

        val step = ExamPageProbe.analyzeHtml(
            label = "考试表页",
            path = "eams/stdExamTable.action",
            httpCode = 200,
            finalPath = "/eams/stdExamTable.action",
            html = html,
            looksLikeLoginPage = false,
            savedHtmlFile = "sample.html"
        )

        assertEquals("学生考试安排", step.title)
        assertEquals(listOf("/eams/stdExamTable!examTable.action"), step.formActions)
        assertTrue(step.selectSummary.first().startsWith("examBatch.id(2项"))
        assertEquals(listOf("课程名称", "考试日期", "考场", "座位号"), step.tableHeaders.first())
        assertTrue(step.examLinks.any { it.contains("我的考试") })
    }
}
