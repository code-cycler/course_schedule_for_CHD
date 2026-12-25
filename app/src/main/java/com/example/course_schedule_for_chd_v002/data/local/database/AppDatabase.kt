package com.example.course_schedule_for_chd_v002.data.local.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.course_schedule_for_chd_v002.data.local.database.entity.CheckInHistoryEntity
import com.example.course_schedule_for_chd_v002.data.local.database.entity.CheckInLocationEntity
import com.example.course_schedule_for_chd_v002.data.local.database.entity.CourseEntity
import com.example.course_schedule_for_chd_v002.domain.model.CheckInLocation
import com.example.course_schedule_for_chd_v002.domain.model.Course
import com.example.course_schedule_for_chd_v002.domain.model.CourseType
import com.example.course_schedule_for_chd_v002.domain.model.DayOfWeek
import com.example.course_schedule_for_chd_v002.util.AppLogger
import com.example.course_schedule_for_chd_v002.util.CheckInLocationBackup
import com.example.course_schedule_for_chd_v002.util.JsonUtils
import com.example.course_schedule_for_chd_v002.util.RoomsJson
import java.io.File

/**
 * 应用数据库
 * 使用 Room 持久化库
 */
@Database(
    entities = [CourseEntity::class, CheckInLocationEntity::class, CheckInHistoryEntity::class],
    // [v185] 5 → 6：courses 表加「来源」列，见 [createMigration56]
    version = 6,
    // [v161] 导出数据库结构到 app/schemas 并入库（契约层 §2.5「数据库结构一致」）。
    // 装机前检查第六查核对它与入库的那份逐字相同；数据库相关文件只允许在主源集
    exportSchema = true
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    /**
     * 获取课程数据访问对象
     */
    abstract fun courseDao(): CourseDao

    /**
     * [v114] 获取签到位置数据访问对象
     */
    abstract fun checkInLocationDao(): CheckInLocationDao

    /**
     * [v152] E2 获取签到历史数据访问对象
     */
    abstract fun checkInHistoryDao(): CheckInHistoryDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        /**
         * [v114] 1 → 2：新增签到位置表（不影响现有 courses 数据）
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS checkin_locations (
                        id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
                        name TEXT NOT NULL,
                        latitude REAL NOT NULL,
                        longitude REAL NOT NULL,
                        accuracyRadiusMeters REAL,
                        note TEXT,
                        linkedCourseId TEXT,
                        linkedRoomName TEXT,
                        createdAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        /**
         * [v126] 2 → 3：linkedRoomName 单值列 → linkedRoomNames 集合列（TEXT 存 JSON 数组）。
         *
         * 步骤（ADR-0007 + grill W01 Q3）：
         * 1. **迁移前备份**：全部旧位置行导出为带时间戳 JSON（应用私有目录；位置记忆原文由
         *    UserPreferences 迁移时自行备份，DataStore 异步读不适合放同步 migrate）。
         * 2. 建新表 → 逐行转换搬数据（旧单值 → 单元素 JSON 数组，null/空 → 空数组；转换用
         *    [RoomsJson.fromSingleRoom] 纯函数，JVM 单测可测）→ 删旧表 → 改名。
         *    minSdk 28 的 SQLite（3.22）无 DROP COLUMN，必须走建新表路径。
         */
        fun createMigration23(appContext: Context): Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // ① 读取全部旧行（备份 + 搬数据共用）
                data class OldRow(
                    val id: Long, val name: String, val lat: Double, val lng: Double,
                    val accuracy: Float?, val note: String?, val courseId: String?,
                    val roomName: String?, val createdAt: Long
                )
                val oldRows = mutableListOf<OldRow>()
                db.query("SELECT id, name, latitude, longitude, accuracyRadiusMeters, note, linkedCourseId, linkedRoomName, createdAt FROM checkin_locations").use { cursor ->
                    while (cursor.moveToNext()) {
                        oldRows.add(
                            OldRow(
                                id = cursor.getLong(0),
                                name = cursor.getString(1),
                                lat = cursor.getDouble(2),
                                lng = cursor.getDouble(3),
                                accuracy = if (cursor.isNull(4)) null else cursor.getFloat(4),
                                note = if (cursor.isNull(5)) null else cursor.getString(5),
                                courseId = if (cursor.isNull(6)) null else cursor.getString(6),
                                roomName = if (cursor.isNull(7)) null else cursor.getString(7),
                                createdAt = cursor.getLong(8)
                            )
                        )
                    }
                }

                // ② 迁移前备份（grill W01 Q3：用户真实标定数据零损失的兜底）
                runCatching {
                    val backup = CheckInLocationBackup.serialize(
                        oldRows.map {
                            CheckInLocation(
                                id = it.id, name = it.name, latitude = it.lat, longitude = it.lng,
                                accuracyRadiusMeters = it.accuracy, note = it.note,
                                // [v134] 域模型已集合化；v2 旧单值在此按单元素集合落备份（新格式）
                                linkedCourseIds = listOfNotNull(it.courseId?.takeIf { c -> c.isNotBlank() }),
                                linkedRoomNames = RoomsJson.decode(RoomsJson.fromSingleRoom(it.roomName)),
                                createdAt = it.createdAt
                            )
                        }
                    )
                    val file = File(
                        File(appContext.filesDir, "backup").apply { mkdirs() },
                        "checkin_locations_v2_${System.currentTimeMillis()}.json"
                    )
                    file.writeText(backup)
                    AppLogger.i(TAG, "[v126] 迁移前备份完成: ${file.name}（${oldRows.size} 条）")
                }.onFailure {
                    AppLogger.e(TAG, "[v126] 迁移前备份失败（继续迁移，数据在 Room 事务内）: ${it.message}")
                }

                // ③ 建新表 → 逐行搬 → 删旧 → 改名
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS checkin_locations_new (
                        id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
                        name TEXT NOT NULL,
                        latitude REAL NOT NULL,
                        longitude REAL NOT NULL,
                        accuracyRadiusMeters REAL,
                        note TEXT,
                        linkedCourseId TEXT,
                        linkedRoomNames TEXT NOT NULL,
                        createdAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("DELETE FROM checkin_locations_new")
                oldRows.forEach { row ->
                    val roomsJson = RoomsJson.fromSingleRoom(row.roomName)
                    db.execSQL(
                        "INSERT INTO checkin_locations_new (id, name, latitude, longitude, accuracyRadiusMeters, note, linkedCourseId, linkedRoomNames, createdAt) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        arrayOf(
                            row.id, row.name, row.lat, row.lng, row.accuracy, row.note,
                            row.courseId, roomsJson, row.createdAt
                        )
                    )
                }
                db.execSQL("DROP TABLE checkin_locations")
                db.execSQL("ALTER TABLE checkin_locations_new RENAME TO checkin_locations")
            }
        }

        /**
         * [v134] 3 → 4：linkedCourseId 单值列 → linkedCourseIds 集合列（TEXT 存 JSON 数组）。
         *
         * 步骤同 MIGRATION_2_3 范式（多课程关联 tag 化）：
         * 1. 迁移前备份全部旧位置行为带时间戳 JSON（私有目录）。
         * 2. 建新表 → 逐行搬（旧单值课程名 → 单元素 JSON 数组，null/空 → 空数组）→ 删旧表 → 改名。
         *    minSdk 28 的 SQLite（3.22）无 DROP COLUMN，必须走建新表路径。
         */
        fun createMigration34(appContext: Context): Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                data class OldRow(
                    val id: Long, val name: String, val lat: Double, val lng: Double,
                    val accuracy: Float?, val note: String?, val courseId: String?,
                    val roomsJson: String, val createdAt: Long
                )
                val oldRows = mutableListOf<OldRow>()
                db.query("SELECT id, name, latitude, longitude, accuracyRadiusMeters, note, linkedCourseId, linkedRoomNames, createdAt FROM checkin_locations").use { cursor ->
                    while (cursor.moveToNext()) {
                        oldRows.add(
                            OldRow(
                                id = cursor.getLong(0),
                                name = cursor.getString(1),
                                lat = cursor.getDouble(2),
                                lng = cursor.getDouble(3),
                                accuracy = if (cursor.isNull(4)) null else cursor.getFloat(4),
                                note = if (cursor.isNull(5)) null else cursor.getString(5),
                                courseId = if (cursor.isNull(6)) null else cursor.getString(6),
                                roomsJson = cursor.getString(7) ?: "[]",
                                createdAt = cursor.getLong(8)
                            )
                        )
                    }
                }

                // 迁移前备份（与 MIGRATION_2_3 同兜底策略：用户标定数据零损失）
                runCatching {
                    val backup = CheckInLocationBackup.serialize(
                        oldRows.map {
                            CheckInLocation(
                                id = it.id, name = it.name, latitude = it.lat, longitude = it.lng,
                                accuracyRadiusMeters = it.accuracy, note = it.note,
                                linkedCourseIds = listOfNotNull(it.courseId?.takeIf { c -> c.isNotBlank() }),
                                linkedRoomNames = RoomsJson.decode(it.roomsJson),
                                createdAt = it.createdAt
                            )
                        }
                    )
                    val file = File(
                        File(appContext.filesDir, "backup").apply { mkdirs() },
                        "checkin_locations_v3_${System.currentTimeMillis()}.json"
                    )
                    file.writeText(backup)
                    AppLogger.i(TAG, "[v134] 迁移前备份完成: ${file.name}（${oldRows.size} 条）")
                }.onFailure {
                    AppLogger.e(TAG, "[v134] 迁移前备份失败（继续迁移，数据在 Room 事务内）: ${it.message}")
                }

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS checkin_locations_new (
                        id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
                        name TEXT NOT NULL,
                        latitude REAL NOT NULL,
                        longitude REAL NOT NULL,
                        accuracyRadiusMeters REAL,
                        note TEXT,
                        linkedCourseIds TEXT NOT NULL,
                        linkedRoomNames TEXT NOT NULL,
                        createdAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("DELETE FROM checkin_locations_new")
                oldRows.forEach { row ->
                    val coursesJson = RoomsJson.encode(
                        listOfNotNull(row.courseId?.takeIf { it.isNotBlank() })
                    )
                    db.execSQL(
                        "INSERT INTO checkin_locations_new (id, name, latitude, longitude, accuracyRadiusMeters, note, linkedCourseIds, linkedRoomNames, createdAt) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        arrayOf(
                            row.id, row.name, row.lat, row.lng, row.accuracy, row.note,
                            coursesJson, row.roomsJson, row.createdAt
                        )
                    )
                }
                db.execSQL("DROP TABLE checkin_locations")
                db.execSQL("ALTER TABLE checkin_locations_new RENAME TO checkin_locations")
            }
        }

        /**
         * [v152] E2 4 → 5：新增签到历史表 checkin_history（L1 §5.1，纯建表不搬数据）。
         *
         * 步骤（对齐既有迁移纪律）：
         * 1. **迁移前备份**：本迁移为纯建表（checkin_history 为新表、无旧行可搬），
         *    用户数据风险面 = checkin_locations——按 MIGRATION_2_3/3_4 同范式先将其
         *    全部行备份为带时间戳 JSON（filesDir/backup/，CheckInLocationBackup 序列化）。
         * 2. 建表 + 两个索引（rollcallId / occurredAt，与 Room 生成 schema 对齐——
         *    默认索引名 `index_<table>_<column>`，运行时 Room 会校验）。
         *
         * SQL 常量内聚 [MIGRATION_4_5_CREATE_TABLE_SQL]/[MIGRATION_4_5_CREATE_INDEX_SQLS]，
         * 供 JVM 单测做 SQL 形态锚定（项目无 room-testing/MigrationTestHelper 先例，
         * 无法起内存库执行迁移——取舍见测试文件注释）。
         */
        fun createMigration45(appContext: Context): Migration = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // ① 迁移前备份（既有纪律：用户标定数据零损失兜底；纯建表迁移的等价保险）
                runCatching {
                    data class BackupRow(
                        val id: Long, val name: String, val lat: Double, val lng: Double,
                        val accuracy: Float?, val note: String?, val courseIdsJson: String,
                        val roomsJson: String, val createdAt: Long
                    )
                    val rows = mutableListOf<BackupRow>()
                    db.query("SELECT id, name, latitude, longitude, accuracyRadiusMeters, note, linkedCourseIds, linkedRoomNames, createdAt FROM checkin_locations").use { cursor ->
                        while (cursor.moveToNext()) {
                            rows.add(
                                BackupRow(
                                    id = cursor.getLong(0),
                                    name = cursor.getString(1),
                                    lat = cursor.getDouble(2),
                                    lng = cursor.getDouble(3),
                                    accuracy = if (cursor.isNull(4)) null else cursor.getFloat(4),
                                    note = if (cursor.isNull(5)) null else cursor.getString(5),
                                    courseIdsJson = cursor.getString(6) ?: "[]",
                                    roomsJson = cursor.getString(7) ?: "[]",
                                    createdAt = cursor.getLong(8)
                                )
                            )
                        }
                    }
                    val backup = CheckInLocationBackup.serialize(
                        rows.map {
                            CheckInLocation(
                                id = it.id, name = it.name, latitude = it.lat, longitude = it.lng,
                                accuracyRadiusMeters = it.accuracy, note = it.note,
                                linkedCourseIds = RoomsJson.decode(it.courseIdsJson),
                                linkedRoomNames = RoomsJson.decode(it.roomsJson),
                                createdAt = it.createdAt
                            )
                        }
                    )
                    val file = File(
                        File(appContext.filesDir, "backup").apply { mkdirs() },
                        "checkin_locations_v4_${System.currentTimeMillis()}.json"
                    )
                    file.writeText(backup)
                    AppLogger.i(TAG, "[v152] 迁移前备份完成: ${file.name}（${rows.size} 条）")
                }.onFailure {
                    AppLogger.e(TAG, "[v152] 迁移前备份失败（继续迁移，纯建表无数据风险）: ${it.message}")
                }

                // ② 建表 + 索引（新表零旧数据，无搬数步骤）
                db.execSQL(MIGRATION_4_5_CREATE_TABLE_SQL)
                MIGRATION_4_5_CREATE_INDEX_SQLS.forEach { db.execSQL(it) }
            }
        }

        /** [v152] checkin_history 建表 SQL（与 CheckInHistoryEntity 生成 schema 对齐） */
        internal val MIGRATION_4_5_CREATE_TABLE_SQL =
            """
            CREATE TABLE IF NOT EXISTS checkin_history (
                id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
                rollcallId TEXT NOT NULL,
                kind TEXT NOT NULL,
                sourceRaw TEXT,
                outcome TEXT NOT NULL,
                courseHint TEXT,
                channel TEXT NOT NULL,
                errorCode TEXT,
                occurredAt INTEGER NOT NULL
            )
            """.trimIndent()

        /** [v152] 索引 SQL（默认命名 index_<table>_<column>，Room 运行时校验依据） */
        internal val MIGRATION_4_5_CREATE_INDEX_SQLS = listOf(
            "CREATE INDEX IF NOT EXISTS `index_checkin_history_rollcallId` ON `checkin_history` (`rollcallId`)",
            "CREATE INDEX IF NOT EXISTS `index_checkin_history_occurredAt` ON `checkin_history` (`occurredAt`)"
        )

        /**
         * [v185] 5 → 6：courses 表加「来源」列（dual-table-drawer-onboarding 契约层 §2.6）。
         *
         * 改动语句只有一条 [MIGRATION_5_6_ALTER_COURSE_SOURCE_SQL]：加一列 source，文本，非空，
         * 默认 student。升级前的全部课程记录都来自学生课表（应用此前只读页面默认的那张表），
         * 迁移后来源如实记为学生课表，一条不丢。
         *
         * 迁移前先备份课程表，沿用 2→3、3→4、4→5 的纪律（用户数据零损失兜底）。课程表里有
         * 用户手动添加、编辑过的记录，不可再生。备份文件是导出格式，可用「导入课程数据」恢复。
         * 备份失败不阻塞迁移：加列在 Room 事务内。
         *
         * 测试分两层：SQL 形态锚定在 JVM 单测；真跑一遍在仪器测试（项目无 room-testing，
         * 纯 JVM 起不了内存 SQLite，取舍同 4→5）。
         */
        fun createMigration56(appContext: Context): Migration = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // ① 迁移前备份
                runCatching {
                    val rows = mutableListOf<Course>()
                    db.query(
                        "SELECT id, name, teacher, location, dayOfWeek, startWeek, endWeek, startNode, endNode, courseType, credit, remark, semester FROM courses"
                    ).use { cursor ->
                        while (cursor.moveToNext()) {
                            rows += Course(
                                id = cursor.getLong(0),
                                name = cursor.getString(1),
                                teacher = cursor.getString(2),
                                location = cursor.getString(3),
                                dayOfWeek = DayOfWeek.fromValue(cursor.getInt(4)),
                                startWeek = cursor.getInt(5),
                                endWeek = cursor.getInt(6),
                                startNode = cursor.getInt(7),
                                endNode = cursor.getInt(8),
                                courseType = CourseType.fromString(cursor.getString(9)),
                                credit = cursor.getDouble(10),
                                remark = cursor.getString(11),
                                semester = cursor.getString(12)
                            )
                        }
                    }
                    val file = File(
                        File(appContext.filesDir, "backup").apply { mkdirs() },
                        "courses_v5_${System.currentTimeMillis()}.json"
                    )
                    file.writeText(JsonUtils.exportCoursesToJson(rows))
                    AppLogger.i(TAG, "[v185] 迁移前备份完成: ${file.name}（${rows.size} 条）")
                }.onFailure {
                    AppLogger.e(TAG, "[v185] 迁移前备份失败（继续迁移，加列在 Room 事务内）: ${it.message}")
                }

                // ② 加列（唯一的改动语句）
                db.execSQL(MIGRATION_5_6_ALTER_COURSE_SOURCE_SQL)
            }
        }

        /** [v185] courses 加列 SQL（与 CourseEntity.source 的列定义对齐：TEXT、NOT NULL、默认 student） */
        internal val MIGRATION_5_6_ALTER_COURSE_SOURCE_SQL =
            "ALTER TABLE `courses` ADD COLUMN `source` TEXT NOT NULL DEFAULT 'student'"

        /**
         * [优化] 数据库 Migration 列表
         * 当 schema 变更时，在此添加正式 Migration 而非销毁数据
         */
        private fun buildMigrations(context: Context): Array<Migration> = arrayOf(
            MIGRATION_1_2,
            createMigration23(context.applicationContext),
            createMigration34(context.applicationContext),
            createMigration45(context.applicationContext),
            createMigration56(context.applicationContext)
        )

        /**
         * 获取数据库实例
         * @param context 应用上下文
         * @return 数据库实例
         */
        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "course_schedule.db"
                )
                    .addMigrations(*buildMigrations(context))
                    // [移除] .fallbackToDestructiveMigration() - 使用正式迁移保护数据
                    .build()
                INSTANCE = instance
                instance
            }
        }

        private const val TAG = "AppDatabase"
    }
}
