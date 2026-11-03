package com.example.course_schedule_for_chd_v002.data.local.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.course_schedule_for_chd_v002.data.local.database.entity.CheckInHistoryEntity
import kotlinx.coroutines.flow.Flow

/**
 * [v152] E2 签到历史数据访问对象（L1 §5.2 查询契约：recent Flow / all List / clear）。
 */
@Dao
interface CheckInHistoryDao {

    /** 插入一条历史（返回生成的主键 ID） */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(history: CheckInHistoryEntity): Long

    /** 最近 N 条（occurredAt 倒序，UI 历史卡片订阅用） */
    @Query("SELECT * FROM checkin_history ORDER BY occurredAt DESC LIMIT :limit")
    fun recent(limit: Int): Flow<List<CheckInHistoryEntity>>

    /** 全量（导出用，occurredAt 倒序） */
    @Query("SELECT * FROM checkin_history ORDER BY occurredAt DESC")
    suspend fun all(): List<CheckInHistoryEntity>

    /** [v152] E3 时间窗查询（occurredAt ≥ since，倒序；手动提交入口双兜底源 2 用） */
    @Query("SELECT * FROM checkin_history WHERE occurredAt >= :since ORDER BY occurredAt DESC")
    suspend fun since(since: Long): List<CheckInHistoryEntity>

    /** 清空（用户可清空，L1 §5.1「无容量上限 + 用户可清空」） */
    @Query("DELETE FROM checkin_history")
    suspend fun clear()

    /** 总数（状态/测试锚用） */
    @Query("SELECT COUNT(*) FROM checkin_history")
    suspend fun count(): Int
}
