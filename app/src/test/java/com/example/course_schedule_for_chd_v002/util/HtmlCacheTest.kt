package com.example.course_schedule_for_chd_v002.util

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * [v170] 解析失败缓存的单测（构建层 S2 收尾第 3 条「缓存改存读到的数据对象原文」）
 *
 * - 存的是课表数据原文，读出来一字不差；文件在 table_cache 目录里，后缀是 .json；
 * - 每学期一份，覆盖写入；
 * - 超过 500KB 截断，元数据如实记下原始长度与是否截断；
 * - 初始化时删掉旧版本留下的整页源码缓存目录 html_cache（由人在开工面板选定），别的目录不碰。
 * 测试数据全是假的。
 */
class HtmlCacheTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var filesDir: File

    @Before
    fun setUp() {
        HtmlCache.reset()
        filesDir = tmp.newFolder("files")
    }

    @After
    fun tearDown() {
        HtmlCache.reset()
    }

    private fun cacheDir(): File = File(filesDir, "table_cache")

    @Test
    fun `save then read gives back exactly the original text`() {
        HtmlCache.init(filesDir)
        val raw = """{"unitCount":11,"total":77,"cells":[{"index":0,"courseName":"课程甲","teacherName":"教师乙","roomName":"A1","vaildWeeks":"010"}]}"""

        HtmlCache.save("2026-2027-1", raw)

        assertEquals(raw, HtmlCache.getTableData("2026-2027-1"))
    }

    @Test
    fun `the cache file sits in table_cache with a json extension and keeps the original unmasked`() {
        HtmlCache.init(filesDir)
        HtmlCache.save("2026-2027-1", """{"courseName":"课程甲"}""")

        val saved = File(cacheDir(), "2026-2027-1.json")
        assertTrue(saved.exists())
        assertTrue(File(cacheDir(), "2026-2027-1.meta").exists())
        // 缓存里是原文：打码只在带出应用的时候做
        assertTrue(saved.readText().contains("课程甲"))
        assertFalse(File(cacheDir(), "2026-2027-1.html").exists())
    }

    @Test
    fun `a later save for the same semester replaces the earlier one and other semesters are untouched`() {
        HtmlCache.init(filesDir)
        HtmlCache.save("2026-2027-1", "第一份")
        HtmlCache.save("2025-2026-2", "另一学期")
        HtmlCache.save("2026-2027-1", "第二份")

        assertEquals("第二份", HtmlCache.getTableData("2026-2027-1"))
        assertEquals("另一学期", HtmlCache.getTableData("2025-2026-2"))
    }

    @Test
    fun `text over 500KB is cut and the meta says so`() {
        HtmlCache.init(filesDir)
        val raw = "x".repeat(500 * 1024 + 123)

        HtmlCache.save("2026-2027-1", raw)

        val saved = HtmlCache.getTableData("2026-2027-1")!!
        assertEquals(500 * 1024, saved.length)
        val meta = HtmlCache.getMeta("2026-2027-1")!!
        assertEquals((500 * 1024 + 123).toString(), meta["originalLength"])
        assertEquals((500 * 1024).toString(), meta["savedLength"])
        assertEquals("true", meta["truncated"])
        assertNotNull(meta["timestamp"])
    }

    @Test
    fun `the meta of short text records the length and says not truncated`() {
        HtmlCache.init(filesDir)

        HtmlCache.save("2026-2027-1", "短文本")

        val meta = HtmlCache.getMeta("2026-2027-1")!!
        assertEquals("3", meta["originalLength"])
        assertEquals("3", meta["savedLength"])
        assertEquals("false", meta["truncated"])
    }

    @Test
    fun `before anything is saved there is no cache for the semester`() {
        HtmlCache.init(filesDir)

        assertNull(HtmlCache.getTableData("2026-2027-1"))
        assertNull(HtmlCache.getMeta("2026-2027-1"))
        assertFalse(HtmlCache.hasTableData("2026-2027-1"))
        assertEquals(0L, HtmlCache.getTableDataSize("2026-2027-1"))
    }

    @Test
    fun `size and existence follow the saved file`() {
        HtmlCache.init(filesDir)
        HtmlCache.save("2026-2027-1", "abcdef")

        assertTrue(HtmlCache.hasTableData("2026-2027-1"))
        assertEquals(6L, HtmlCache.getTableDataSize("2026-2027-1"))
    }

    @Test
    fun `nothing is saved before init and nothing blows up`() {
        HtmlCache.save("2026-2027-1", "原文")

        assertNull(HtmlCache.getTableData("2026-2027-1"))
        assertFalse(HtmlCache.hasTableData("2026-2027-1"))
        HtmlCache.delete("2026-2027-1")
        HtmlCache.deleteAll()
    }

    @Test
    fun `the legacy html_cache directory is deleted at init`() {
        val legacy = File(filesDir, HtmlCache.LEGACY_CACHE_DIR)
        legacy.mkdirs()
        File(legacy, "2025-2026-1.html").writeText("<html>整页源码</html>")
        File(legacy, "2025-2026-1.meta").writeText("truncated=false")
        File(legacy, "2025-2026-2.html").writeText("<html>另一学期</html>")

        HtmlCache.init(filesDir)

        assertFalse(legacy.exists())
        // 旧缓存里的东西不会出现在新缓存里
        assertNull(HtmlCache.getTableData("2025-2026-1"))
    }

    @Test
    fun `init leaves every other file and directory alone`() {
        File(filesDir, "别的文件.txt").writeText("留着")
        val other = File(filesDir, "别的目录")
        other.mkdirs()
        File(other, "里面的文件").writeText("留着")
        File(filesDir, "html_cache_old").writeText("名字相近，不是旧缓存目录")

        HtmlCache.init(filesDir)

        assertEquals("留着", File(filesDir, "别的文件.txt").readText())
        assertEquals("留着", File(other, "里面的文件").readText())
        assertTrue(File(filesDir, "html_cache_old").exists())
    }

    @Test
    fun `init is harmless when there is no legacy directory and the cache works right away`() {
        HtmlCache.init(filesDir)

        HtmlCache.save("2026-2027-1", "原文")

        assertEquals("原文", HtmlCache.getTableData("2026-2027-1"))
    }

    @Test
    fun `a second init keeps the first directory`() {
        HtmlCache.init(filesDir)
        HtmlCache.save("2026-2027-1", "原文")
        val elsewhere = tmp.newFolder("elsewhere")

        HtmlCache.init(elsewhere)

        assertEquals("原文", HtmlCache.getTableData("2026-2027-1"))
        assertFalse(File(elsewhere, "table_cache").exists())
    }

    @Test
    fun `delete removes one semester and deleteAll removes the rest`() {
        HtmlCache.init(filesDir)
        HtmlCache.save("2026-2027-1", "甲")
        HtmlCache.save("2025-2026-2", "乙")

        HtmlCache.delete("2026-2027-1")

        assertFalse(HtmlCache.hasTableData("2026-2027-1"))
        assertNull(HtmlCache.getMeta("2026-2027-1"))
        assertTrue(HtmlCache.hasTableData("2025-2026-2"))

        HtmlCache.deleteAll()

        assertFalse(HtmlCache.hasTableData("2025-2026-2"))
    }
}
