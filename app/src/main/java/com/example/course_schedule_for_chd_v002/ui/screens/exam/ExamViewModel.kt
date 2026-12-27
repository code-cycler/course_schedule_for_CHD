package com.example.course_schedule_for_chd_v002.ui.screens.exam

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.course_schedule_for_chd_v002.data.local.exam.ExamStore
import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.remote.api.ExamPageProbe
import com.example.course_schedule_for_chd_v002.domain.model.Exam
import com.example.course_schedule_for_chd_v002.domain.model.ExamReminderSettings
import com.example.course_schedule_for_chd_v002.domain.repository.ICourseRepository
import com.example.course_schedule_for_chd_v002.domain.repository.SessionExpiredException
import com.example.course_schedule_for_chd_v002.service.calendar.CalendarSyncService
import com.example.course_schedule_for_chd_v002.service.exam.ExamReminderScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * [v210] 考试安排页状态。
 */
data class ExamUiState(
    val exams: List<Exam> = emptyList(),
    val reminderSettings: ExamReminderSettings = ExamReminderSettings(),
    val currentSemester: String = "",
    val isProbing: Boolean = false,
    val isSyncingFromEams: Boolean = false,
    val needsLogin: Boolean = false,
    val probeReport: ExamPageProbe.ProbeReport? = null,
    val isSyncingCalendar: Boolean = false,
    val message: String? = null
)

/**
 * [v210] 考试安排页 ViewModel：
 * 负责考试信息 CRUD（JSON 私有文件）、考前本地提醒排程、系统日历同步以及教务考试页只读探测。
 */
class ExamViewModel(
    private val appContext: Context,
    private val repository: ICourseRepository,
    private val examStore: ExamStore,
    private val userPreferences: UserPreferences,
    private val examPageProbe: ExamPageProbe,
    private val calendarSyncService: CalendarSyncService
) : ViewModel() {

    private val _uiState = MutableStateFlow(ExamUiState())
    val uiState: StateFlow<ExamUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val exams = examStore.getAll()
            val settings = userPreferences.getExamReminderSettingsOnce()
            val semester = userPreferences.currentSemester.first()
            _uiState.update {
                it.copy(exams = exams, reminderSettings = settings, currentSemester = semester)
            }
        }
        viewModelScope.launch {
            examStore.examsFlow.collect { list ->
                _uiState.update { it.copy(exams = list) }
            }
        }
        viewModelScope.launch {
            userPreferences.examReminderSettings.collect { settings ->
                _uiState.update { it.copy(reminderSettings = settings) }
            }
        }
    }

    fun consumeMessage() {
        _uiState.update { it.copy(message = null) }
    }

    fun saveExam(exam: Exam) {
        viewModelScope.launch {
            val updated = examStore.upsert(exam)
            val settings = userPreferences.getExamReminderSettingsOnce()
            val count = ExamReminderScheduler.rescheduleAll(appContext, updated, settings)
            _uiState.update {
                it.copy(
                    message = if (settings.localNotifyEnabled && count > 0) {
                        "已保存考试，已安排 $count 条考前提醒"
                    } else {
                        "已保存考试"
                    }
                )
            }
        }
    }

    fun deleteExam(examId: String) {
        viewModelScope.launch {
            val updated = examStore.deleteById(examId)
            val settings = userPreferences.getExamReminderSettingsOnce()
            ExamReminderScheduler.rescheduleAll(appContext, updated, settings)
            _uiState.update { it.copy(message = "已删除该场考试") }
        }
    }

    fun updateReminderSettings(newSettings: ExamReminderSettings) {
        viewModelScope.launch {
            userPreferences.saveExamReminderSettings(newSettings)
            val exams = examStore.getAll()
            val count = ExamReminderScheduler.rescheduleAll(appContext, exams, newSettings)
            _uiState.update {
                it.copy(
                    reminderSettings = newSettings,
                    message = if (newSettings.localNotifyEnabled) {
                        "已更新提醒（共排程 $count 条）"
                    } else {
                        "已关闭应用内考前提醒"
                    }
                )
            }
        }
    }

    fun toggleLeadMinute(lead: Int) {
        val current = _uiState.value.reminderSettings
        val nextLeads = if (lead in current.leadMinutes) {
            current.leadMinutes - lead
        } else {
            current.leadMinutes + lead
        }
        updateReminderSettings(current.copy(leadMinutes = nextLeads))
    }

    fun syncExamsToCalendar() {
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncingCalendar = true) }
            val exams = examStore.getAll()
            val settings = userPreferences.getExamReminderSettingsOnce()
            val reminderSettings = userPreferences.getReminderSettingsOnce()
            val count = calendarSyncService.syncExams(
                exams = exams,
                settings = settings,
                targetCalendarId = reminderSettings.calendarId
            )
            _uiState.update {
                it.copy(
                    isSyncingCalendar = false,
                    message = if (count >= 0) {
                        "已同步 $count 场待考到系统日历"
                    } else {
                        "未能获取系统日历，请先检查日历权限"
                    }
                )
            }
        }
    }

    /** [v211] 从教务系统直接抓取全部批次考试安排（保留用户手动添加的考试）并重排提醒 */
    fun syncExamsFromEams() {
        if (_uiState.value.isSyncingFromEams) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncingFromEams = true, needsLogin = false) }
            val semester = _uiState.value.currentSemester
            repository.fetchRemoteExams(semester)
                .onSuccess { parsed ->
                    val merged = examStore.mergeEamsExams(parsed.exams)
                    val settings = userPreferences.getExamReminderSettingsOnce()
                    val reminderCount = ExamReminderScheduler.rescheduleAll(appContext, merged, settings)
                    val unscheduledTip = if (parsed.unscheduledCount > 0) "，另有 ${parsed.unscheduledCount} 门暂未排考" else ""
                    val remTip = if (settings.localNotifyEnabled && reminderCount > 0) "，已安排 $reminderCount 条提醒" else ""
                    _uiState.update {
                        it.copy(
                            isSyncingFromEams = false,
                            message = "已同步 ${parsed.exams.size} 场考试$unscheduledTip$remTip"
                        )
                    }
                }
                .onFailure { error ->
                    val needLogin = error is SessionExpiredException
                    _uiState.update {
                        it.copy(
                            isSyncingFromEams = false,
                            needsLogin = needLogin,
                            message = if (needLogin) "教务登录已过期，请先同步账号或打开网页登录"
                            else "抓取考试失败：${error.message ?: "请稍后重试"}"
                        )
                    }
                }
        }
    }

    fun runExamPageProbe() {
        if (_uiState.value.isProbing) return
        viewModelScope.launch {
            _uiState.update { it.copy(isProbing = true) }
            val report = examPageProbe.probe()
            _uiState.update {
                it.copy(
                    isProbing = false,
                    probeReport = report,
                    message = report.statusMessage
                )
            }
        }
    }
}
