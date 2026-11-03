package com.example.course_schedule_for_chd_v002.data.local.database

import com.example.course_schedule_for_chd_v002.data.local.database.entity.CheckInHistoryEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [v152] E2 迁移 4→5 SQL 形态锚单测。
 *
 * **取舍说明**（L2 DoD 契约：「若项目有 MigrationTestHelper 先例则加 4→5 锚测试；没有则
 * 单测验证 SQL 可执行」）——项目测试栈无 room-testing/MigrationTestHelper、无 Robolectric
 * （AGP/依赖零新增约束），纯 JVM 起不了内存 SQLite 执行迁移；既有 MIGRATION_2_3/3_4 也
 * 零迁移测试先例。本测试退而做 **SQL 形态锚定**：建表列与实体字段一一对应（含 NOT NULL
 * 约束与索引列）、索引名与 Room 默认命名 `index_<table>_<column>` 对齐（Room 运行时
 * 打开库时按此校验迁移结果——形态错 = 装机首启崩溃，此处锚死）。真机执行验证随 E3 装机批。
 */
class Migration45SqlTest {

    @Test
    fun `create table sql contains all entity columns with contract types`() {
        val sql = AppDatabase.MIGRATION_4_5_CREATE_TABLE_SQL
        // 目标表
        assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS checkin_history"))
        // L1 §5.1 列契约：九列全部在表（列名 + 类型）
        val expectedColumns = listOf(
            "id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT",
            "rollcallId TEXT NOT NULL",
            "kind TEXT NOT NULL",
            "sourceRaw TEXT",          // null 容忍
            "outcome TEXT NOT NULL",
            "courseHint TEXT",         // null 容忍
            "channel TEXT NOT NULL",
            "errorCode TEXT",          // null 容忍
            "occurredAt INTEGER NOT NULL"
        )
        expectedColumns.forEach { col ->
            assertTrue("建表 SQL 缺列定义：$col\n$sql", sql.contains(col))
        }
    }

    @Test
    fun `nullable columns carry no NOT NULL`() {
        val sql = AppDatabase.MIGRATION_4_5_CREATE_TABLE_SQL
        listOf("sourceRaw", "courseHint", "errorCode").forEach { col ->
            val line = sql.lineSequence().first { it.contains(col) }
            assertFalse("可空列 $col 不得带 NOT NULL：$line", line.contains("NOT NULL"))
        }
    }

    @Test
    fun `index sqls match room default naming on contracted columns`() {
        val sqls = AppDatabase.MIGRATION_4_5_CREATE_INDEX_SQLS
        assertEquals(2, sqls.size)
        assertTrue(
            sqls.any {
                it.contains("`index_checkin_history_rollcallId`") &&
                    it.contains("ON `checkin_history` (`rollcallId`)")
            }
        )
        assertTrue(
            sqls.any {
                it.contains("`index_checkin_history_occurredAt`") &&
                    it.contains("ON `checkin_history` (`occurredAt`)")
            }
        )
        sqls.forEach { assertTrue("索引须 IF NOT EXISTS 幂等：$it", it.contains("IF NOT EXISTS")) }
    }

    @Test
    fun `create table sql is structurally executable`() {
        // 结构可执行性：括号配平、九个列定义以逗号分隔无残缺
        val sql = AppDatabase.MIGRATION_4_5_CREATE_TABLE_SQL
        assertEquals(sql.count { it == '(' }, sql.count { it == ')' })
        assertFalse(sql.contains(",\n,"))
        // 列定义行数 = 九列（排除 CREATE TABLE 行、开括号行、闭括号行）
        val columnLines = sql.lines()
            .filter { it.isNotBlank() && !it.contains("CREATE TABLE") && it.trim() != "(" && it.trim() != ")" }
            .map { it.trim().trimEnd(',') }
            .filter { it.isNotEmpty() }
        assertEquals(9, columnLines.size)
    }

    @Test
    fun `entity defaults align with migration sql expectations`() {
        // 实体形态侧锚（@Entity 注解为 BINARY retention，JVM 运行时反射不可见——
        // 表名/索引对齐由 Room KSP 编译期生成 schema 保证，装机迁移校验随 E3 装机批）：
        // 这里锚实体构造契约：id 自增主键默认 0、可空字段默认 null、闭集列由调用方传。
        val entity = CheckInHistoryEntity(
            rollcallId = "664449", kind = "QR", outcome = "SUBMITTED", channel = "Manual"
        )
        assertEquals(0L, entity.id)          // autoGenerate 契约：新行 id=0 由 Room 分配
        assertEquals(null, entity.sourceRaw)
        assertEquals(null, entity.courseHint)
        assertEquals(null, entity.errorCode)
        assertTrue(entity.occurredAt > 0)    // 默认 System.currentTimeMillis()
    }
}
