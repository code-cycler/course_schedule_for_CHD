package com.example.course_schedule_for_chd_v002.data.local.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * [v152] E2 签到历史实体（L1 §5.1 表契约，Room v4→v5）。
 *
 * 列语义（L1 §5.1 全链硬约束）：
 * - kind：`RollcallKind.name` 闭集（NUMBER/RADAR/QR/UNKNOWN）；
 * - sourceRaw：服务端 source 原文（判型证据保真，假设 R 裁决后可回溯当时取值；null 容忍）；
 * - outcome：终态短码（SUBMITTED/SKIP_NUMBER_DETECTED/SKIP_QR_DETECTED/QR_EXPIRED/…）；
 * - channel：写入通道闭集（Auto/Manual/RemoteInput/Guidance）；
 * - occurredAt：epoch millis（查询按此倒序）。
 *
 * 脱敏红线（ADR-0014 决策 4 单向门）：**不存** cookie/坐标原文——敏感最小化；
 * 课程名/教室与位置名/rollcallId 按 grill W01 Q5 用户裁决原样保留。
 */
@Entity(
    tableName = "checkin_history",
    indices = [Index("rollcallId"), Index("occurredAt")]
)
data class CheckInHistoryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val rollcallId: String,
    val kind: String,
    val sourceRaw: String? = null,
    val outcome: String,
    val courseHint: String? = null,
    val channel: String,
    val errorCode: String? = null,
    val occurredAt: Long = System.currentTimeMillis()
)
