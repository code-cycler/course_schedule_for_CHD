package com.example.course_schedule_for_chd_v002.domain.repository

/**
 * [v210] 纯接口全链路同步当前学期的结果（无需打开网页控件）。
 */
data class HeadlessSyncResult(
    val semester: String,
    val currentWeek: Int,
    val courseCount: Int,
    val classTableFetched: Boolean,
    val relogined: Boolean,
    val weekDetectedFromRemote: Boolean = true
)
