package com.example.course_schedule_for_chd_v002.data.local.database

import com.example.course_schedule_for_chd_v002.data.local.database.entity.CourseEntity
import com.example.course_schedule_for_chd_v002.domain.model.CourseSource
import io.mockk.mockk
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * [v185] 迁移 5→6 的 JVM 层锚定：SQL 形态 + 结构文件（dual-table-drawer-onboarding 契约层 §2.6）。
 *
 * **取舍**（同 4→5 的 [Migration45SqlTest]）：项目测试栈无 room-testing、无 Robolectric，
 * 纯 JVM 起不了内存 SQLite，真跑一遍在仪器测试 Migration56InstrumentedTest。这里锚两样：
 *
 * 1. 迁移语句的形态——目标表、只加一列、类型、非空、默认值。
 * 2. 迁移语句与 Room 导出的结构文件对得上——默认值、类型、非空三者一致；并且版本 6 相对
 *    版本 5 恰好只多了这一列，另外两张表没被碰。Room 打开升级后的库时按实体校验表结构，
 *    默认值对不上会开机崩溃，所以这一条必须在装机前锚住。
 *
 * 结构文件由 KSP 生成在 app/schemas（已入库）。单测的工作目录若是模块目录或仓库根目录都能
 * 找到；都找不到时跳过相关用例，不算失败。
 */
class Migration56SqlTest {

    private val sql = AppDatabase.MIGRATION_5_6_ALTER_COURSE_SOURCE_SQL

    // ================ 迁移对象与语句形态 ================

    @Test
    fun `migration object spans 5 to 6`() {
        val migration = AppDatabase.createMigration56(mockk(relaxed = true))
        assertEquals(5, migration.startVersion)
        assertEquals(6, migration.endVersion)
    }

    @Test
    fun `alter sql targets courses and adds exactly one column`() {
        assertTrue(sql, sql.startsWith("ALTER TABLE `courses` ADD COLUMN `source` "))
        assertEquals(1, Regex("ADD COLUMN", RegexOption.IGNORE_CASE).findAll(sql).toList().size)
        listOf("DROP", "RENAME", "DELETE", "UPDATE", "INSERT").forEach { keyword ->
            assertFalse("加列语句不该含 $keyword：$sql", sql.contains(keyword, ignoreCase = true))
        }
    }

    @Test
    fun `source column is text not null defaulting to student`() {
        assertTrue(sql, sql.endsWith("`source` TEXT NOT NULL DEFAULT 'student'"))
    }

    // ================ 实体与枚举的默认值 ================

    @Test
    fun `entity and enum default to student`() {
        val entity = CourseEntity(
            name = "示例课程", teacher = "教师", location = "教室", dayOfWeek = 1,
            startWeek = 1, endWeek = 16, startNode = 1, endNode = 2,
            courseType = "必修", credit = 0.0, remark = "", semester = "2099-2100-1"
        )
        assertEquals("student", entity.source)
        assertEquals("student", CourseSource.DEFAULT.storedValue)
        assertEquals(CourseSource.STUDENT, entity.toDomainModel().source)
        assertEquals("student", CourseEntity.fromDomainModel(entity.toDomainModel()).source)
    }

    @Test
    fun `stored values round trip and unknown falls back to student`() {
        CourseSource.entries.forEach { source ->
            assertEquals(source, CourseSource.fromStoredValue(source.storedValue))
        }
        assertEquals("class", CourseSource.CLASS.storedValue)
        assertEquals("both", CourseSource.BOTH.storedValue)
        listOf<String?>(null, "", "STUDENT", "学生课表").forEach {
            assertEquals("认不出的按学生课表：$it", CourseSource.STUDENT, CourseSource.fromStoredValue(it))
        }
    }

    // ================ 结构文件 ================

    @Test
    fun `schema 6 matches the migration for the source column`() {
        val source = schema(6).entities("courses").fields.single { it.getString("fieldPath") == "source" }
        assertEquals("TEXT", source.getString("affinity"))
        assertTrue(source.getBoolean("notNull"))
        assertEquals("'student'", source.getString("defaultValue"))
        // 结构文件里的默认值，就是迁移语句里写的那个
        assertTrue(sql, sql.endsWith("DEFAULT ${source.getString("defaultValue")}"))
    }

    @Test
    fun `schema 6 differs from schema 5 by exactly the source column`() {
        val old = schema(5).entities("courses")
        val new = schema(6).entities("courses")
        val oldColumns = old.fields.map { it.getString("columnName") }
        val newColumns = new.fields.map { it.getString("columnName") }
        // 加在末尾：与 ALTER TABLE ADD COLUMN 的落位一致
        assertEquals(oldColumns + "source", newColumns)
        // 建表语句只多了末尾那一列定义
        assertEquals(
            old.getString("createSql").dropLast(1) + ", `source` TEXT NOT NULL DEFAULT 'student')",
            new.getString("createSql")
        )
        assertEquals(canonical(old.get("primaryKey")), canonical(new.get("primaryKey")))
    }

    @Test
    fun `schema 6 leaves the other two tables untouched`() {
        val old = schema(5)
        val new = schema(6)
        listOf("checkin_locations", "checkin_history").forEach { table ->
            assertEquals(table, canonical(old.entities(table)), canonical(new.entities(table)))
        }
        assertEquals(tableNames(old), tableNames(new))
        assertEquals(5, old.getJSONObject("database").getInt("version"))
        assertEquals(6, new.getJSONObject("database").getInt("version"))
    }

    // ================ 辅助 ================

    private fun schema(version: Int): JSONObject {
        val file = SCHEMA_SEARCH_DIRS.map { File(it, "$version.json") }.firstOrNull { it.isFile }
        assumeTrue("找不到结构文件 $version.json（工作目录里没有 app/schemas），跳过", file != null)
        return JSONObject(file!!.readText())
    }

    private val JSONArray.objects: List<JSONObject>
        get() = (0 until length()).map { getJSONObject(it) }

    private fun JSONObject.entities(table: String): JSONObject =
        getJSONObject("database").getJSONArray("entities").objects.single { it.getString("tableName") == table }

    private val JSONObject.fields: List<JSONObject>
        get() = getJSONArray("fields").objects

    private fun tableNames(schema: JSONObject): List<String> =
        schema.getJSONObject("database").getJSONArray("entities").objects.map { it.getString("tableName") }

    /** 规范化：键排序后的文本，用来做与键顺序无关的比较（JSONObject 的键顺序不保证） */
    private fun canonical(value: Any?): String = when (value) {
        is JSONObject -> value.keys().asSequence().sorted()
            .joinToString(",", "{", "}") { "\"$it\":${canonical(value.get(it))}" }
        is JSONArray -> (0 until value.length()).joinToString(",", "[", "]") { canonical(value.get(it)) }
        is String -> JSONObject.quote(value)
        else -> value.toString()
    }

    private companion object {
        const val SCHEMA_DIR = "schemas/com.example.course_schedule_for_chd_v002.data.local.database.AppDatabase"

        /** 工作目录是模块目录（Gradle 默认）或仓库根目录（部分 IDE）时都能找到 */
        val SCHEMA_SEARCH_DIRS = listOf(SCHEMA_DIR, "app/$SCHEMA_DIR")
    }
}
