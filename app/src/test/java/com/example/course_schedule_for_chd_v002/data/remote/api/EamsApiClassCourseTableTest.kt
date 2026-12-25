package com.example.course_schedule_for_chd_v002.data.remote.api

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * [v188] 取班级课表与读课表入口页的网络层单元测试（MockWebServer 假服务器）。
 *
 * 取班级课表的重点是表单：六个字段与页面表单逐字相同，顺序也相同，ids 必须是班级课表的编号。
 * 请求头不另设——2026-12-26 实测三样请求头都不是必需的（调研记录 R2），这里锚住「不另设」。
 *
 * 教务地址是常量，测试不改生产代码：给 OkHttpClient 加一个拦截器，把请求改道到假服务器。
 * 假服务器只能证明应用发了什么；教务认不认，要到真机上取一次才算数。
 */
class EamsApiClassCourseTableTest {

    private lateinit var mockServer: MockWebServer
    private lateinit var eamsApi: EamsApi

    private companion object {
        const val COURSE_TABLE_PATH = "/eams/courseTableForStd!courseTable.action"
        const val ENTRY_PAGE_PATH = "/eams/courseTableForStd.action"

        const val CLASS_TABLE_ID = "4321"
        const val PROJECT_ID = "1"
        const val SEMESTER_ID = "77"

        /** 一段最简的带课表脚本的回应，代表取到了课表 */
        const val TABLE_HTML = "<html><script>var table0 = new CourseTable(2099,77);</script></html>"

        /** 照入口页写法拼的打码片段 */
        const val ENTRY_HTML = "<html><body>" +
            "<select id=\"semesterBar1\" name=\"project.id\" style=\"display: none;\">\t<option value=\"1\" selected=\"selected\">本科</option>\n</select>" +
            "<script language=\"JavaScript\">\nfunction searchTable(){\n\t\tif(jQuery(\"#courseTableType\").val()==\"std\"){\n\t\t\tbg.form.addInput(form,\"ids\",\"2023999\");\n\t\t}else{\n\t\t\tbg.form.addInput(form,\"ids\",\"4321\");\n\t\t}\n\t\tbg.form.submit(form,\"courseTableForStd!courseTable.action\",\"contentDiv\");\n\t}\n</script>" +
            "</body></html>"
    }

    @Before
    fun setup() {
        mockServer = MockWebServer()
        mockServer.start()
        val base = mockServer.url("")
        val reroutedClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val original = chain.request()
                val redirected = original.newBuilder()
                    .url(
                        original.url.newBuilder()
                            .scheme(base.scheme)
                            .host(base.host)
                            .port(base.port)
                            .build()
                    )
                    .build()
                chain.proceed(redirected)
            }
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
        eamsApi = EamsApi(reroutedClient)
    }

    @After
    fun teardown() {
        mockServer.shutdown()
    }

    // ================ 取班级课表：表单 ================

    @Test
    fun `posts the six form fields in page order`() = runTest {
        mockServer.enqueue(MockResponse().setResponseCode(200).setBody(TABLE_HTML))

        val result = eamsApi.getClassCourseTableHtml(CLASS_TABLE_ID, PROJECT_ID, SEMESTER_ID)

        assertTrue(result.isSuccess)
        val recorded = mockServer.takeRequest()
        assertEquals("POST", recorded.method)
        assertEquals(COURSE_TABLE_PATH, recorded.path)
        assertEquals(
            "ignoreHead=1&setting.kind=class&startWeek=&project.id=1&semester.id=77&ids=4321",
            recorded.body.readUtf8()
        )
    }

    @Test
    fun `ids is the class table id even when a student id would also fit`() = runTest {
        mockServer.enqueue(MockResponse().setResponseCode(200).setBody(TABLE_HTML))

        eamsApi.getClassCourseTableHtml(classTableId = CLASS_TABLE_ID, projectId = PROJECT_ID, semester = SEMESTER_ID)

        val body = mockServer.takeRequest().body.readUtf8()
        assertTrue(body, body.endsWith("&ids=4321"))
        assertEquals(1, body.split("&ids=").size - 1)
    }

    @Test
    fun `omits the semester when it is null`() = runTest {
        mockServer.enqueue(MockResponse().setResponseCode(200).setBody(TABLE_HTML))

        eamsApi.getClassCourseTableHtml(CLASS_TABLE_ID, PROJECT_ID, semester = null)

        assertEquals(
            "ignoreHead=1&setting.kind=class&startWeek=&project.id=1&ids=4321",
            mockServer.takeRequest().body.readUtf8()
        )
    }

    // ================ 取班级课表：请求头不另设 ================

    @Test
    fun `sends only the default form content type and no special headers`() = runTest {
        mockServer.enqueue(MockResponse().setResponseCode(200).setBody(TABLE_HTML))

        eamsApi.getClassCourseTableHtml(CLASS_TABLE_ID, PROJECT_ID, SEMESTER_ID)

        val recorded = mockServer.takeRequest()
        val contentType = recorded.getHeader("Content-Type")
        assertTrue("内容类型应是表单的默认写法：$contentType", contentType == "application/x-www-form-urlencoded")
        // 页面自己带的另外两样，应用不带
        assertNull(recorded.getHeader("X-Requested-With"))
        assertNull(recorded.getHeader("Accept"))
    }

    // ================ 取班级课表：返回与失败 ================

    @Test
    fun `returns the raw body even when it is a permission page`() = runTest {
        // 「没有权限」页的状态码是 200。接口层原样返回，归类交给调用方
        mockServer.enqueue(MockResponse().setResponseCode(200).setBody("<html><body>没有权限</body></html>"))

        val result = eamsApi.getClassCourseTableHtml(CLASS_TABLE_ID, PROJECT_ID, SEMESTER_ID)

        assertTrue(result.isSuccess)
        assertEquals("<html><body>没有权限</body></html>", result.getOrThrow())
    }

    @Test
    fun `fails on http error`() = runTest {
        mockServer.enqueue(MockResponse().setResponseCode(500).setBody("Error happened"))

        val result = eamsApi.getClassCourseTableHtml(CLASS_TABLE_ID, PROJECT_ID, SEMESTER_ID)

        assertTrue(result.isFailure)
    }

    // ================ 读课表入口页的两个值 ================

    @Test
    fun `entry values are read from the entry page`() = runTest {
        mockServer.enqueue(MockResponse().setResponseCode(200).setBody(ENTRY_HTML))

        val result = eamsApi.getCourseTableEntryValues()

        val recorded = mockServer.takeRequest()
        assertEquals("GET", recorded.method)
        assertEquals(ENTRY_PAGE_PATH, recorded.path)
        assertEquals(EamsApi.CourseTableEntryValues("1", CLASS_TABLE_ID), result.getOrThrow())
    }

    @Test
    fun `entry values are null when the page changed`() = runTest {
        mockServer.enqueue(MockResponse().setResponseCode(200).setBody("<html><body>页面改版了</body></html>"))

        assertEquals(EamsApi.CourseTableEntryValues(null, null), eamsApi.getCourseTableEntryValues().getOrThrow())
    }

    @Test
    fun `entry values fail on http error`() = runTest {
        mockServer.enqueue(MockResponse().setResponseCode(500).setBody(""))

        assertTrue(eamsApi.getCourseTableEntryValues().isFailure)
    }
}
