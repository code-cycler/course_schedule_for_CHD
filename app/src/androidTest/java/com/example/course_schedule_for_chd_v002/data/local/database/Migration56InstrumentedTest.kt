package com.example.course_schedule_for_chd_v002.data.local.database

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * [v185] 迁移 5→6 真跑一遍（dual-table-drawer-onboarding 契约层 §2.6）。
 *
 * **为什么是仪器测试**：项目测试栈无 room-testing、无 Robolectric（不加依赖），纯 JVM 起不了
 * 内存 SQLite。所以 JVM 层只做 SQL 形态锚定（见 Migration56SqlTest），真跑放到这里：用系统
 * SQLite 建一张版本 5 的课程表、插旧行、执行迁移、逐字段核对。
 *
 * **不覆盖的一环**：这里直接调 Migration.migrate，不经过 Room 打开库的
 * 流程，所以 Room 对迁移后表结构的校验（与实体是否一致）不在本测试里。那一环由装机后第一次
 * 开机兜底，默认值一致性另由 JVM 层对着结构文件锚定。
 *
 * 测试数据全是编造值，不含真实课程、教师与教室。
 */
@RunWith(AndroidJUnit4::class)
class Migration56InstrumentedTest {

    private lateinit var helper: SupportSQLiteOpenHelper
    private lateinit var db: SupportSQLiteDatabase
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(null) // 内存库，测试结束即消失
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(COURSES_DDL_V5)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        db = helper.writableDatabase
    }

    @After
    fun tearDown() {
        helper.close()
    }

    // ================ 数据不变 ================

    @Test
    fun migration_keepsEveryOldRowFieldByField() {
        // Given：三条旧行，覆盖中文、引号、逗号、竖线、换行与不同的小数形态
        val oldRows = listOf(OLD_ROW_A, OLD_ROW_B, OLD_ROW_C)
        oldRows.forEach { insertV5Row(it) }
        val before = snapshotRows()

        // When
        AppDatabase.createMigration56(context).migrate(db)

        // Then：行数不变；原有十四列逐字段相同；来源全是 student
        val after = snapshotRows()
        assertEquals(oldRows.size, after.size)
        assertEquals(before, after.map { row -> V5_COLUMNS.associateWith { row.getValue(it) } })
        after.forEach { assertEquals("student", it["source"]) }
    }

    @Test
    fun migration_withNoOldRow_leavesTableEmpty() {
        AppDatabase.createMigration56(context).migrate(db)

        assertEquals(0, countRows())
    }

    // ================ 表结构 ================

    @Test
    fun tableInfo_gainsExactlyTheSourceColumn() {
        val before = tableInfo()

        AppDatabase.createMigration56(context).migrate(db)

        val after = tableInfo()
        val beforeByName = before.associateBy { it["name"] }
        // 原有十四列的名称、类型、非空、默认值、主键位置逐项不变
        after.filter { it["name"] != "source" }.forEach { column ->
            val old = beforeByName.getValue(column["name"])
            listOf("type", "notnull", "dflt_value", "pk").forEach { key ->
                assertEquals("列 ${column["name"]} 的 $key 被迁移改动了", old[key], column[key])
            }
        }
        // 只多一列：source，文本，非空，默认 student。
        // dflt_value 是 SQLite 原样存下的 SQL 写法（带单引号），与结构文件里的写法相同
        assertEquals(before.size + 1, after.size)
        val source = after.single { it["name"] == "source" }
        assertEquals("TEXT", source["type"])
        assertEquals(1, source["notnull"])
        assertEquals("'student'", source["dflt_value"])
        assertEquals(0, source["pk"])
    }

    @Test
    fun insert_withoutSource_afterMigration_defaultsToStudent() {
        AppDatabase.createMigration56(context).migrate(db)

        // 按版本 5 的列清单插入（不带 source），像旧代码那样
        insertV5Row(OLD_ROW_A)

        db.query("SELECT source FROM courses").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("student", cursor.getString(0))
        }
    }

    @Test
    fun sourceColumn_acceptsEveryStoredValue() {
        AppDatabase.createMigration56(context).migrate(db)

        listOf("student", "class", "both").forEachIndexed { index, value ->
            db.execSQL(
                "INSERT INTO courses (name, teacher, location, dayOfWeek, startWeek, endWeek, startNode, endNode, courseType, credit, remark, semester, createdAt, source) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                arrayOf("示例课程$index", "教师", "教室", 1 + index, 1, 16, 1, 2, "必修", 0.0, "", "2099-2100-1", 0L, value)
            )
        }

        db.query("SELECT source FROM courses ORDER BY id").use { cursor ->
            val stored = mutableListOf<String>()
            while (cursor.moveToNext()) stored += cursor.getString(0)
            assertEquals(listOf("student", "class", "both"), stored)
        }
    }

    // ================ 辅助 ================

    /** 版本 5 的课程表建表语句，取自入库的结构文件 5.json（courses 表没有索引） */
    private companion object {
        const val COURSES_DDL_V5 =
            "CREATE TABLE IF NOT EXISTS `courses` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`name` TEXT NOT NULL, `teacher` TEXT NOT NULL, `location` TEXT NOT NULL, " +
                "`dayOfWeek` INTEGER NOT NULL, `startWeek` INTEGER NOT NULL, `endWeek` INTEGER NOT NULL, " +
                "`startNode` INTEGER NOT NULL, `endNode` INTEGER NOT NULL, `courseType` TEXT NOT NULL, " +
                "`credit` REAL NOT NULL, `remark` TEXT NOT NULL, `semester` TEXT NOT NULL, " +
                "`createdAt` INTEGER NOT NULL)"

        val V5_COLUMNS = listOf(
            "id", "name", "teacher", "location", "dayOfWeek", "startWeek", "endWeek", "startNode",
            "endNode", "courseType", "credit", "remark", "semester", "createdAt"
        )

        /** 一行 = 列名到值的映射；键集恰为 [V5_COLUMNS] */
        val OLD_ROW_A: Map<String, Any> = mapOf(
            "id" to 1L, "name" to "示例课程甲", "teacher" to "教师甲,教师乙", "location" to "教学楼A-101",
            "dayOfWeek" to 1, "startWeek" to 1, "endWeek" to 16, "startNode" to 1, "endNode" to 2,
            "courseType" to "必修", "credit" to 3.0, "remark" to "weeksBitmap:0111111111111111000000000000000000000000000000000000000",
            "semester" to "2099-2100-1", "createdAt" to 1_700_000_000_000L
        )
        val OLD_ROW_B: Map<String, Any> = mapOf(
            "id" to 2L, "name" to "含'引号'与\"双引号\"的课名", "teacher" to "O'Neil", "location" to "西区,东区",
            "dayOfWeek" to 3, "startWeek" to 1, "endWeek" to 8, "startNode" to 3, "endNode" to 4,
            "courseType" to "选修", "credit" to 0.5, "remark" to "weeksBitmap:01010101|备注\n第二行",
            "semester" to "2099-2100-1", "createdAt" to 1_700_000_000_001L
        )
        val OLD_ROW_C: Map<String, Any> = mapOf(
            "id" to 9L, "name" to "Sample Course", "teacher" to "", "location" to "",
            "dayOfWeek" to 7, "startWeek" to 17, "endWeek" to 18, "startNode" to 9, "endNode" to 11,
            "courseType" to "其他", "credit" to 0.0, "remark" to "",
            "semester" to "2099-2100-2", "createdAt" to 1_700_000_000_002L
        )
    }

    private fun insertV5Row(row: Map<String, Any>) {
        val placeholders = V5_COLUMNS.joinToString(",") { "?" }
        db.execSQL(
            "INSERT INTO courses (${V5_COLUMNS.joinToString(",")}) VALUES ($placeholders)",
            V5_COLUMNS.map { row.getValue(it) }.toTypedArray()
        )
    }

    /** 读出全部行，每行 = 列名到值的映射（按 id 升序） */
    private fun snapshotRows(): List<Map<String, Any?>> {
        val rows = mutableListOf<Map<String, Any?>>()
        db.query("SELECT * FROM courses ORDER BY id").use { cursor ->
            while (cursor.moveToNext()) {
                rows += (0 until cursor.columnCount).associate { i ->
                    val name = cursor.getColumnName(i)
                    name to when (cursor.getType(i)) {
                        android.database.Cursor.FIELD_TYPE_NULL -> null
                        android.database.Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(i)
                        android.database.Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(i)
                        else -> cursor.getString(i)
                    }
                }
            }
        }
        return rows
    }

    /** PRAGMA table_info：每列 = 列名到值的映射 */
    private fun tableInfo(): List<Map<String, Any?>> {
        val columns = mutableListOf<Map<String, Any?>>()
        db.query("PRAGMA table_info(courses)").use { cursor ->
            while (cursor.moveToNext()) {
                columns += mapOf(
                    "name" to cursor.getString(cursor.getColumnIndexOrThrow("name")),
                    "type" to cursor.getString(cursor.getColumnIndexOrThrow("type")),
                    "notnull" to cursor.getInt(cursor.getColumnIndexOrThrow("notnull")),
                    "dflt_value" to cursor.getString(cursor.getColumnIndexOrThrow("dflt_value")),
                    "pk" to cursor.getInt(cursor.getColumnIndexOrThrow("pk"))
                )
            }
        }
        return columns
    }

    private fun countRows(): Int {
        db.query("SELECT COUNT(*) FROM courses").use { cursor ->
            cursor.moveToFirst()
            return cursor.getInt(0)
        }
    }
}
