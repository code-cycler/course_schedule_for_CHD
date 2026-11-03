package com.example.course_schedule_for_chd_v002.data.repository

import com.example.course_schedule_for_chd_v002.data.local.database.CheckInHistoryDao
import com.example.course_schedule_for_chd_v002.data.local.database.entity.CheckInHistoryEntity
import com.example.course_schedule_for_chd_v002.service.checkin.polling.RollcallKind
import kotlinx.coroutines.flow.Flow

/**
 * [v152] E2 签到写入通道闭集（L1 §5.1 channel 列）。持久化字符串 = [label]：
 * Auto / Manual / RemoteInput / Guidance。
 */
enum class CheckInChannel(val label: String) {
    AUTO("Auto"),
    MANUAL("Manual"),
    REMOTE_INPUT("RemoteInput"),
    GUIDANCE("Guidance")
}

/**
 * [v152] E2 签到历史写入口事件（L1 §5.2：四处写入统一经
 * [CheckInHistoryRepository.record]——调用方只组装事件，实体转换单源在本仓库）。
 *
 * outcome = 终态短码（AutoCheckInResult.code() 短码族 / 提交器 logCode 短码族）；
 * kind 直接传 [RollcallKind]，落库为其 name（闭集 NUMBER/RADAR/QR/UNKNOWN）。
 */
data class CheckInHistoryEvent(
    val rollcallId: String,
    val kind: RollcallKind,
    val outcome: String,
    val channel: CheckInChannel,
    val sourceRaw: String? = null,
    val courseHint: String? = null,
    val errorCode: String? = null,
    val occurredAt: Long = System.currentTimeMillis()
)

/**
 * [v152] E2 签到历史仓库（L1 §5.1–5.2）：单一写入口 record() + 查询 recent/all + clear。
 *
 * 本批只建能力（record/recent/all/clear + 事件转换单源）；四处写入点的接线留 E3/E4
 * （PollingService 终态分发 / NumberCodeActionReceiver / QrSubmitScreen / 引导检出）。
 */
class CheckInHistoryRepository(private val dao: CheckInHistoryDao) {

    /** 单一写入口（L1 §5.2 硬约束：历史写入必须经此，事件→实体转换单源） */
    suspend fun record(event: CheckInHistoryEvent): Long =
        dao.insert(event.toEntity())

    /** 最近 N 条（occurredAt 倒序 Flow，UI 历史卡片订阅用） */
    fun recent(limit: Int): Flow<List<CheckInHistoryEntity>> = dao.recent(limit)

    /** 全量（导出用，occurredAt 倒序） */
    suspend fun all(): List<CheckInHistoryEntity> = dao.all()

    /** [v152] E3 时间窗查询（occurredAt ≥ since，倒序；手动提交入口双兜底源 2 用） */
    suspend fun since(sinceMillis: Long): List<CheckInHistoryEntity> = dao.since(sinceMillis)

    /** 清空（用户可清空） */
    suspend fun clear() = dao.clear()

    /** 总数（自检/测试锚用） */
    suspend fun count(): Int = dao.count()
}

/** 事件 → 实体（转换单源：kind 落 name、channel 落 label，闭集在此定形） */
private fun CheckInHistoryEvent.toEntity(): CheckInHistoryEntity = CheckInHistoryEntity(
    rollcallId = rollcallId,
    kind = kind.name,
    sourceRaw = sourceRaw,
    outcome = outcome,
    courseHint = courseHint,
    channel = channel.label,
    errorCode = errorCode,
    occurredAt = occurredAt
)
