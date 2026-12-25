package com.example.course_schedule_for_chd_v002.domain.repository

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [v186] 取不到的判定单测（构建层 S0.5，四类各一个样本）。样本是合成的片段，不含课程原文。
 */
class CourseTableResponseClassifierTest {

    @Test
    fun `response with the table definition is ok`() {
        val body = "<script>var table0 = new CourseTable(2099,1); var unitCount = 11;</script>"

        assertEquals(CourseTableResponseKind.OK, CourseTableResponseClassifier.classify(body))
    }

    @Test
    fun `no permission page is detected even though status is 200`() {
        val body = "<html><body><div class=\"container\">没有权限</div></body></html>"

        assertEquals(CourseTableResponseKind.NO_PERMISSION, CourseTableResponseClassifier.classify(body))
    }

    @Test
    fun `error page markers are detected`() {
        listOf(
            "<html><body><h1>Error happened</h1></body></html>",
            "<pre>java.lang.IllegalArgumentException: id to load is required for loading</pre>"
        ).forEach { body ->
            assertEquals(body, CourseTableResponseKind.ERROR_PAGE, CourseTableResponseClassifier.classify(body))
        }
    }

    @Test
    fun `response without the table definition is no table`() {
        val body = "<html><body><form action=\"/login\" method=\"post\"><input name=\"username\"></form></body></html>"

        assertEquals(CourseTableResponseKind.NO_TABLE, CourseTableResponseClassifier.classify(body))
    }

    @Test
    fun `blank response is other`() {
        listOf<String?>(null, "", "   ", "\n\t").forEach { body ->
            assertEquals("[$body]", CourseTableResponseKind.OTHER, CourseTableResponseClassifier.classify(body))
        }
    }

    @Test
    fun `no permission is checked before error page`() {
        val body = "<html><h1>Error happened</h1><div>没有权限</div></html>"

        assertEquals(CourseTableResponseKind.NO_PERMISSION, CourseTableResponseClassifier.classify(body))
    }

    @Test
    fun `error page is checked before the table definition`() {
        val body = "<html><h1>Error happened</h1><script>var x = new CourseTable(1,1);</script></html>"

        assertEquals(CourseTableResponseKind.ERROR_PAGE, CourseTableResponseClassifier.classify(body))
    }

    @Test
    fun `kinds are the five contracted ones`() {
        assertEquals(
            listOf("OK", "NO_PERMISSION", "ERROR_PAGE", "NO_TABLE", "OTHER"),
            CourseTableResponseKind.entries.map { it.name }
        )
    }
}
