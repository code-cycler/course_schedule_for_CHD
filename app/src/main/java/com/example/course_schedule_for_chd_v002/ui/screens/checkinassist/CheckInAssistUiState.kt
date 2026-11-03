package com.example.course_schedule_for_chd_v002.ui.screens.checkinassist

import com.example.course_schedule_for_chd_v002.domain.model.CheckInAssistSettings
import com.example.course_schedule_for_chd_v002.domain.model.CheckInLocation
import com.example.course_schedule_for_chd_v002.util.TronClassNotificationRecord

/**
 * [v114] 签到辅助界面状态
 */
data class CheckInAssistUiState(
    val locations: List<CheckInLocation> = emptyList(),
    val settings: CheckInAssistSettings = CheckInAssistSettings.DEFAULT,
    /** 签到通知识别关键字（逗号分隔，设置页可编辑） */
    val keywordsText: String = "签到,考勤,点名",
    val mockAppEnabled: Boolean = false,
    val locationPermissionGranted: Boolean = false,
    val notificationPermissionGranted: Boolean = false,
    /** 是否被授予「通知使用权」（能否监听畅课签到通知） */
    val notificationListenerEnabled: Boolean = false,
    /** [v126] 是否已在电池优化白名单（荣耀省电管控杀后台风险） */
    val batteryWhitelisted: Boolean = false,
    /** [v126] NLS 疑似未绑定（>24h 无心跳，警示条显示） */
    val nlsSuspectUnbound: Boolean = false,
    /** [v126] 课程 → 教室并集（当前学期；课程下拉数据源 + 选课预填教室 tag） */
    val courseRoomMap: Map<String, Set<String>> = emptyMap(),
    /** [v126] 畅课通知原文记录（最近 50 条，全量含未命中关键字） */
    val notificationLog: List<TronClassNotificationRecord> = emptyList(),
    /** [v126] 通知记录查看对话框是否打开 */
    val notificationLogOpen: Boolean = false,
    /** [v114] 当前是否有 Mock 定位会话在跑（控制「停止」按钮） */
    val mockLocationActive: Boolean = false,
    /** 编辑器是否打开；editing 非空表示编辑模式 */
    val editorOpen: Boolean = false,
    val editing: CheckInLocation? = null,
    /** 需要用户手动选择位置时，给出候选；空表示无待选 */
    val pendingManualSelection: List<CheckInLocation> = emptyList(),
    /** 一次性提示消息（显示后由 UI 置空） */
    val message: String? = null,
    /** [v126] 位置选用下拉当前选中项（null = 未选） */
    val selectedLocationId: Long? = null,
    /** [v128] 自启动回前台确认对话框（从系统自启动设置页返回且尚未确认过时弹） */
    val autoStartConfirmPending: Boolean = false,
    /** [v129] 畅课已连接（token 在库）与轮询开关（B5） */
    val tronClassConnected: Boolean = false,
    val pollingEnabled: Boolean = false,
    /** [v136] 最近一次「测试连接」结果（null = 未测过；C1 L1 §2.5 连接活性随时可验） */
    val connectionTestResult: String? = null,
    /** [v138] C2 轮询停滞警示（开关开 + 窗内 + 心跳缺失超两拍；grill Q6） */
    val pollingStalled: Boolean = false,
    /** [v139] C4 自动提交开关（GPS 雷达签到自动提交；蓝牙雷达/超范围/无位置仍回落提醒） */
    val autoSubmitEnabled: Boolean = false,
    /** [v143] C5 全屏渠道被系统降级（A5' step3：警示条 + 设置引导；假设 G 已实证 MagicOS 会降） */
    val fullscreenChannelDegraded: Boolean = false,
    /** [v152] E3 手动提交入口组（L1 §4 双兜底数据源派生；UiState 扩展最小化纪律下的新增摘要字段） */
    val manualSubmitEntries: List<com.example.course_schedule_for_chd_v002.service.checkin.qr.ManualSubmitEntry> = emptyList(),
    /** [v152] E4 签到历史摘要（L1 §6.4 UiState 最小化扩展：默认最近 10 条，「查看全部」切全量） */
    val history: List<com.example.course_schedule_for_chd_v002.data.local.database.entity.CheckInHistoryEntity> = emptyList(),
    /** [v152] E4 导出进行中标志（SAF 另存 / 分享共用，防重复触发） */
    val exportInProgress: Boolean = false
)
