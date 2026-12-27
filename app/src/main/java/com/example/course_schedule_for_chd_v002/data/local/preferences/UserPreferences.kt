package com.example.course_schedule_for_chd_v002.data.local.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.course_schedule_for_chd_v002.domain.model.CheckInAssistSettings
import com.example.course_schedule_for_chd_v002.domain.model.ExamReminderSettings
import com.example.course_schedule_for_chd_v002.domain.model.OnboardingTrigger
import com.example.course_schedule_for_chd_v002.domain.model.ReminderSettings
import com.example.course_schedule_for_chd_v002.data.local.security.CredentialPreferences
import com.example.course_schedule_for_chd_v002.data.local.security.TronClassTokenStorage
import com.example.course_schedule_for_chd_v002.data.local.security.TronClassTokenVault
import com.example.course_schedule_for_chd_v002.util.AppLogger
import com.example.course_schedule_for_chd_v002.util.LocationMemoryMigrator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

// 扩展属性：创建 DataStore 实例
private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "user_preferences")

/**
 * 用户偏好设置管理
 * 使用 DataStore 存储用户登录状态和基本信息
 */
class UserPreferences(
    private val context: Context,
    private val tronClassTokenVault: TronClassTokenVault = TronClassTokenVault()
) : CredentialPreferences {

    companion object {
        private val KEY_IS_LOGGED_IN = booleanPreferencesKey("is_logged_in")
        private val KEY_USERNAME = stringPreferencesKey("username")
        private val KEY_STUDENT_ID = stringPreferencesKey("student_id")
        private val KEY_STUDENT_NAME = stringPreferencesKey("student_name")
        private val KEY_CURRENT_SEMESTER = stringPreferencesKey("current_semester")
        private val KEY_CAMPUS = stringPreferencesKey("campus")  // [v61] 校区选择
        private val KEY_CURRENT_WEEK = intPreferencesKey("current_week")  // 当前教学周
        // [v138] C2：周次写入时刻（窗口只认本地后，周次靠 advanceWeek 自推进）+ 轮询心跳
        private val KEY_CURRENT_WEEK_SAVED_AT = longPreferencesKey("current_week_saved_at")
        private val KEY_POLLING_HEARTBEAT_AT = longPreferencesKey("checkin_polling_heartbeat_at")
        private const val KEY_CONFLICT_CACHE_PREFIX = "conflict_cache_"  // [v74] 冲突缓存前缀
        private val KEY_SEMESTER_START_DATE = stringPreferencesKey("semester_start_date")  // [新功能] 学期开始日期
        private val KEY_LAST_PARSED_WEEK = intPreferencesKey("last_parsed_week")  // [新功能] 上次从首页解析的周次
        private val KEY_SEMESTER_BANNER_DISMISSED = stringPreferencesKey("semester_banner_dismissed_date")  // [跨学期] 新学期横幅当日关闭标记

        // [课程提醒] 提醒设置
        private val KEY_REMINDER_SETTINGS = stringPreferencesKey("reminder_settings")
        // [v210] 考前提醒设置
        private val KEY_EXAM_REMINDER_SETTINGS = stringPreferencesKey("exam_reminder_settings")
        // [v205] 手机自带时钟闹钟添加记录（指纹用于打开应用检查未添加或课表变化）
        private val KEY_SYSTEM_CLOCK_ALARM_SIGNATURE = stringPreferencesKey("morning_alarm_clock_signature")
        private val KEY_SYSTEM_CLOCK_ALARM_ADDED_AT = longPreferencesKey("morning_alarm_clock_added_at")

        // [权限管理] 首次启动标记
        private val KEY_FIRST_LAUNCH = booleanPreferencesKey("first_launch")
        // [v201] 已看过的上手引导版本号（动画版引导升级至 2，让老用户更新后自动看一次）
        private val KEY_ONBOARDING_VERSION = intPreferencesKey("onboarding_version")

        // ================ [v114] 签到辅助相关 ================
        private val KEY_CHECKIN_AUTO_OPEN = booleanPreferencesKey("checkin_auto_open")
        private val KEY_CHECKIN_MOCK_DURATION = intPreferencesKey("checkin_mock_duration_min")
        private val KEY_CHECKIN_AUTOSTART_CONFIRMED = booleanPreferencesKey("checkin_autostart_confirmed") // [v128]
        private val KEY_CHECKIN_LOCATION_MEMORY = stringPreferencesKey("checkin_location_memory")
        // [v126] 位置记忆 v2：Map<"courseName", locationId>（教室名退出记忆键，tag 化后课程名是唯一选择依据）
        private val KEY_CHECKIN_LOCATION_MEMORY_V2 = stringPreferencesKey("checkin_location_memory_v2")
        private val KEY_CHECKIN_KEYWORDS = stringPreferencesKey("checkin_keywords")
        // [v126] NLS 健康监控：最后心跳时间戳 / 疑似未绑上次提醒时间
        private val KEY_NLS_HEARTBEAT = longPreferencesKey("checkin_nls_heartbeat_at")
        private val KEY_NLS_SUSPECT_NOTIFIED_AT = longPreferencesKey("checkin_nls_suspect_notified_at")
        // [v126] 畅课通知原文记录（环形缓冲，全量含未命中关键字）
        private val KEY_TRONCLASS_NOTIFICATION_LOG = stringPreferencesKey("checkin_tronclass_notification_log")
        // [v129] B5 轮询通道：畅课连接（token/域名/连接时间）与轮询开关
        // [v202] 畅课登录态改存系统密钥库 AES/GCM 密文；旧键仅用于一次性自动迁移与清理
        private val KEY_TRONCLASS_TOKEN = stringPreferencesKey("checkin_tronclass_token")
        private val KEY_TRONCLASS_TOKEN_CIPHER = stringPreferencesKey("checkin_tronclass_token_cipher")
        private val KEY_TRONCLASS_BASE_URL = stringPreferencesKey("checkin_tronclass_base_url")
        private val KEY_TRONCLASS_CONNECTED_AT = longPreferencesKey("checkin_tronclass_connected_at")
        private val KEY_POLLING_ENABLED = booleanPreferencesKey("checkin_polling_enabled")
        // [v139] C4 自动签到：提交开关 + 设备标识（L1 §2.3：UUID v4 首次生成永不变更，不采集真实设备标识）
        private val KEY_AUTO_SUBMIT_ENABLED = booleanPreferencesKey("checkin_auto_submit_enabled")

        private val KEY_CHECKIN_DEVICE_ID = stringPreferencesKey("checkin_device_id")
        // 默认签到关键字（与 CheckInNotificationMatcher.DEFAULT_KEYWORDS_TEXT 保持一致）
        private const val DEFAULT_CHECKIN_KEYWORDS = "签到,考勤,点名"

        /**
         * [v138] 周次自推进纯函数：storedWeek 存于 savedAt 时刻，now 时刻的生效周 =
         * storedWeek + 两时刻所在 ISO 周（周一起始）相差的周数。savedAt 晚于 now 不回退。
         * 防线上：周日同步第 N 周后，周一早晨窗口按 N+1 周判（裸 currentWeek 会停在 N 漏早课窗）。
         */
        fun advanceWeek(storedWeek: Int, savedAt: Long, now: Long): Int {
            if (now <= savedAt) return storedWeek
            val monday = java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)
            val from = java.time.Instant.ofEpochMilli(savedAt)
                .atZone(java.time.ZoneId.systemDefault()).toLocalDate().`with`(monday)
            val to = java.time.Instant.ofEpochMilli(now)
                .atZone(java.time.ZoneId.systemDefault()).toLocalDate().`with`(monday)
            val weeks = java.time.temporal.ChronoUnit.WEEKS.between(from, to)
            return storedWeek + weeks.toInt()
        }
    }

    /**
     * 获取登录状态
     */
    val isLoggedIn: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[KEY_IS_LOGGED_IN] ?: false
    }

    /**
     * 获取用户名
     */
    val username: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[KEY_USERNAME] ?: ""
    }

    /**
     * 获取学生 ID
     */
    val studentId: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[KEY_STUDENT_ID] ?: ""
    }

    /**
     * 获取学生姓名
     */
    val studentName: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[KEY_STUDENT_NAME] ?: ""
    }

    /**
     * 获取当前学期
     */
    val currentSemester: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[KEY_CURRENT_SEMESTER] ?: ""
    }

    /**
     * [v61] 获取校区选择
     */
    val campus: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[KEY_CAMPUS] ?: "WEISHUI"
    }

    /**
     * 获取当前教学周
     */
    val currentWeek: Flow<Int> = context.dataStore.data.map { preferences ->
        preferences[KEY_CURRENT_WEEK] ?: 1
    }

    /**
     * 保存登录状态
     */
    suspend fun saveLoginState(
        isLoggedIn: Boolean,
        username: String = "",
        studentId: String = "",
        studentName: String = ""
    ) {
        context.dataStore.edit { preferences ->
            preferences[KEY_IS_LOGGED_IN] = isLoggedIn
            preferences[KEY_USERNAME] = username
            preferences[KEY_STUDENT_ID] = studentId
            preferences[KEY_STUDENT_NAME] = studentName
        }
    }

    /**
     * 保存当前学期
     */
    suspend fun saveCurrentSemester(semester: String) {
        context.dataStore.edit { preferences ->
            preferences[KEY_CURRENT_SEMESTER] = semester
        }
    }

    /**
     * 获取登录状态（一次性读取）
     */
    suspend fun isLoggedInOnce(): Boolean {
        return isLoggedIn.first()
    }

    /**
     * 获取用户名（一次性读取）
     */
    suspend fun getUsernameOnce(): String {
        return username.first()
    }

    /**
     * 获取学生信息（一次性读取）
     */
    suspend fun getStudentInfoOnce(): Pair<String, String> {
        return Pair(studentId.first(), studentName.first())
    }

    /**
     * 清除所有偏好设置（登出时调用）
     */
    suspend fun clear() {
        context.dataStore.edit { preferences ->
            preferences.clear()
        }
    }

    /**
     * 更新登录状态
     */
    suspend fun updateLoginState(isLoggedIn: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[KEY_IS_LOGGED_IN] = isLoggedIn
        }
    }

    /**
     * 更新学生姓名
     */
    suspend fun updateStudentName(name: String) {
        context.dataStore.edit { preferences ->
            preferences[KEY_STUDENT_NAME] = name
        }
    }

    /**
     * [v61] 保存校区选择
     */
    suspend fun saveCampus(campus: String) {
        context.dataStore.edit { preferences ->
            preferences[KEY_CAMPUS] = campus
        }
    }

    /**
     * [v61] 获取校区选择（一次性读取）
     */
    suspend fun getCampusOnce(): String {
        return campus.first()
    }

    /**
     * 保存当前教学周
     * [v138] C2：同时记录写入时刻（advanceWeek 自推进的锚点）
     */
    suspend fun saveCurrentWeek(week: Int) {
        context.dataStore.edit { preferences ->
            preferences[KEY_CURRENT_WEEK] = week
            preferences[KEY_CURRENT_WEEK_SAVED_AT] = System.currentTimeMillis()
        }
    }

    /**
     * 获取当前教学周（一次性读取）
     */
    suspend fun getCurrentWeekOnce(): Int {
        return currentWeek.first()
    }

    /**
     * [v138] C2 生效周次——主源与主界面同源：学期开始日期现算（永远新鲜，不依赖同步频率）。
     * 开始日期缺失时兜底 advanceWeek（存储值自推进）。轮询窗口计算统一走这里。
     * （实测教训：裸 currentWeek 停在上次同步值，同步间隔两周即判错隔周课窗口。）
     */
    suspend fun getEffectiveCurrentWeekOnce(now: Long = System.currentTimeMillis()): Int {
        val startDate = context.dataStore.data.map { it[KEY_SEMESTER_START_DATE] }.first()
        val calculated = startDate?.let {
            runCatching { com.example.course_schedule_for_chd_v002.util.TimeUtils.calculateCurrentWeek(it) }.getOrNull()
        }
        if (calculated != null && calculated > 0) return calculated
        val stored = currentWeek.first()
        val savedAt = context.dataStore.data.map { it[KEY_CURRENT_WEEK_SAVED_AT] }.first() ?: return stored
        return advanceWeek(stored, savedAt, now)
    }

    // ================ [v138] C2 轮询自检心跳 ================

    /** 窗内每拍写入（PollingService）；App 内警示条按「距上次心跳是否超两拍」判停滞 */
    suspend fun savePollingHeartbeat(now: Long = System.currentTimeMillis()) {
        context.dataStore.edit { it[KEY_POLLING_HEARTBEAT_AT] = now }
    }

    suspend fun getPollingHeartbeatOnce(): Long? =
        context.dataStore.data.map { it[KEY_POLLING_HEARTBEAT_AT] }.first()

    // ================ [新功能] 学期开始日期相关 ================

    /**
     * [新功能] 保存学期开始日期
     * @param date 格式: "yyyy-MM-dd" 如 "2026-02-24"
     */
    suspend fun saveSemesterStartDate(date: String) {
        context.dataStore.edit { preferences ->
            preferences[KEY_SEMESTER_START_DATE] = date
        }
        AppLogger.d("UserPreferences", "[新功能] 保存学期开始日期: $date")
    }

    /**
     * [新功能] 获取学期开始日期
     */
    val semesterStartDate: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[KEY_SEMESTER_START_DATE]
    }

    /**
     * [新功能] 获取学期开始日期（一次性读取）
     */
    suspend fun getSemesterStartDateOnce(): String? {
        return semesterStartDate.first()
    }

    /**
     * [新功能] 保存上次从首页解析的周次
     */
    suspend fun saveLastParsedWeek(week: Int) {
        context.dataStore.edit { preferences ->
            preferences[KEY_LAST_PARSED_WEEK] = week
        }
        AppLogger.d("UserPreferences", "[新功能] 保存解析周次: $week")
    }

    /**
     * [新功能] 获取上次从首页解析的周次
     */
    val lastParsedWeek: Flow<Int?> = context.dataStore.data.map { preferences ->
        preferences[KEY_LAST_PARSED_WEEK]
    }

    /**
     * [新功能] 获取上次从首页解析的周次（一次性读取）
     */
    suspend fun getLastParsedWeekOnce(): Int? {
        return lastParsedWeek.first()
    }

    // ================ [跨学期] 学期过期横幅 + 时间线清空 ================

    /**
     * [跨学期] 记录新学期横幅关闭日期（LocalDate.toString()，"yyyy-MM-dd"）
     */
    suspend fun saveSemesterBannerDismissedDate(date: String) {
        context.dataStore.edit { preferences ->
            preferences[KEY_SEMESTER_BANNER_DISMISSED] = date
        }
    }

    /**
     * [跨学期] 获取横幅关闭日期，未关闭返回 null
     */
    suspend fun getSemesterBannerDismissedDateOnce(): String? {
        return context.dataStore.data.map { preferences ->
            preferences[KEY_SEMESTER_BANNER_DISMISSED]
        }.first()
    }

    /**
     * [跨学期] 清空旧学期时间线（开学日期/解析周次移除、教学周重置为 1）。
     * 升级 currentSemester 到新学期时调用：startDate/lastParsedWeek 是全局单值且只属于旧学期，
     * 保留会导致新学期表头日期错（v113 同类坑）与周次错位。
     * lastParsedWeek 置 0（loadSchedule 只认 1..maxWeek，0 自然被忽略）。
     */
    suspend fun clearSemesterTimeline() {
        context.dataStore.edit { preferences ->
            preferences.remove(KEY_SEMESTER_START_DATE)
            preferences[KEY_LAST_PARSED_WEEK] = 0
            preferences[KEY_CURRENT_WEEK] = 1
        }
        AppLogger.d("UserPreferences", "[跨学期] 清空学期时间线（startDate 移除, lastParsedWeek=0, currentWeek=1）")
    }

    // ================ [v74] 冲突缓存相关 ================

    /**
     * [v74] 保存冲突缓存
     * @param semester 学期
     * @param conflicts Map<周次, Set<冲突课程ID>>
     */
    suspend fun saveConflictCache(semester: String, conflicts: Map<Int, Set<Long>>) {
        val key = stringPreferencesKey(KEY_CONFLICT_CACHE_PREFIX + semester)
        val json = serializeConflictCache(conflicts)
        context.dataStore.edit { preferences ->
            preferences[key] = json
        }
        AppLogger.d("UserPreferences", "[v74] 保存冲突缓存: semester=$semester, ${conflicts.size}周有冲突")
    }

    /**
     * [v74] 获取冲突缓存
     * @param semester 学期
     * @return Map<周次, Set<冲突课程ID>>，无缓存返回空 Map
     */
    suspend fun getConflictCache(semester: String): Map<Int, Set<Long>> {
        val key = stringPreferencesKey(KEY_CONFLICT_CACHE_PREFIX + semester)
        val json = context.dataStore.data.map { preferences -> preferences[key] ?: "" }.first()
        return if (json.isNotEmpty()) {
            deserializeConflictCache(json)
        } else {
            emptyMap()
        }
    }

    /**
     * [v74] 清除冲突缓存
     * @param semester 学期
     */
    suspend fun clearConflictCache(semester: String) {
        val key = stringPreferencesKey(KEY_CONFLICT_CACHE_PREFIX + semester)
        context.dataStore.edit { preferences ->
            preferences.remove(key)
        }
        AppLogger.d("UserPreferences", "[v74] 清除冲突缓存: semester=$semester")
    }

    /**
     * [v74] 序列化冲突缓存为 JSON
     * 格式: {"1":[123,456],"5":[789]}
     */
    private fun serializeConflictCache(conflicts: Map<Int, Set<Long>>): String {
        if (conflicts.isEmpty()) return "{}"
        val entries = conflicts.entries.map { (week, ids) ->
            "\"$week\":[${ids.joinToString(",")}]"
        }
        return "{${entries.joinToString(",")}}"
    }

    /**
     * [v74] 反序列化冲突缓存
     */
    private fun deserializeConflictCache(json: String): Map<Int, Set<Long>> {
        if (json.isEmpty() || json == "{}") return emptyMap()

        val result = mutableMapOf<Int, Set<Long>>()
        try {
            // 移除外层 {}
            val content = json.trim().removeSurrounding("{", "}")
            if (content.isEmpty()) return result

            // 分割各个周次条目
            var i = 0
            while (i < content.length) {
                // 查找周次
                val weekStart = content.indexOf('"', i)
                if (weekStart == -1) break
                val weekEnd = content.indexOf('"', weekStart + 1)
                if (weekEnd == -1) break
                val week = content.substring(weekStart + 1, weekEnd).toIntOrNull()
                if (week == null) {
                    i = weekEnd + 1
                    continue
                }

                // 查找冒号后的数组
                val colonPos = content.indexOf(':', weekEnd)
                if (colonPos == -1) break
                val arrayStart = content.indexOf('[', colonPos)
                if (arrayStart == -1) break
                val arrayEnd = content.indexOf(']', arrayStart)
                if (arrayEnd == -1) break

                // 解析课程ID
                val arrayContent = content.substring(arrayStart + 1, arrayEnd)
                if (arrayContent.isNotEmpty()) {
                    val ids = arrayContent.split(",")
                        .mapNotNull { it.trim().toLongOrNull() }
                        .toSet()
                    if (ids.isNotEmpty()) {
                        result[week] = ids
                    }
                }

                i = arrayEnd + 1
                // 跳过逗号
                while (i < content.length && content[i] == ',') i++
            }
        } catch (e: Exception) {
            AppLogger.e("UserPreferences", "[v74] 反序列化冲突缓存失败: ${e.message}")
        }

        return result
    }

    // ================ [新功能] 水课标注相关 ================

    private val KEY_WATER_COURSES = stringPreferencesKey("water_courses")  // JSON 格式

    // ================ [v186] 双课表：培养层次编号、班级课表编号与「不上」记录（契约层 §2.1、§2.3） ================

    // 最近一次从课表入口页名为 project.id 的下拉框读到的值。读不到时用这里的旧值，再没有按本科
    private val KEY_PROJECT_ID = stringPreferencesKey("project_id")

    // [v187] 班级课表的编号：入口页内联脚本 searchTable 里，选班级课表那个分支塞进表单的值。
    // 取班级课表时 ids 用它，不能用学号（2026-12-26 实测，见调研记录 R2）。读到才存，读不到不动旧值
    private val KEY_CLASS_TABLE_ID = stringPreferencesKey("class_table_id")

    // 「不上」记录每个学期一个键，键名带前缀与学期，值是该学期的安排指纹集合。按学期分键，
    // 清某个学期只动一个键，做法同冲突缓存。指纹含任意字符，交给偏好存储自己持久化，不手拼 JSON
    private val KEY_SKIPPED_ARRANGEMENTS_PREFIX = "skipped_arrangements_"

    // ================ [v125] 静默同步相关（L1 契约第 8 条） ================

    // [R6] 时间戳用 String 存 epoch millis：项目无 longPreferencesKey 先例（String/Int 是既有范式）
    private val KEY_SILENT_SYNC_ENABLED = booleanPreferencesKey("silent_sync_enabled")
    private val KEY_LAST_SILENT_SYNC_AT = stringPreferencesKey("last_silent_sync_at")

    /** [v125] 静默同步开关（独立开关，默认开） */
    suspend fun getSilentSyncEnabledOnce(): Boolean {
        return context.dataStore.data.map { it[KEY_SILENT_SYNC_ENABLED] ?: true }.first()
    }

    suspend fun saveSilentSyncEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_SILENT_SYNC_ENABLED] = enabled }
    }

    /** [v125] 上次静默同步尝试时刻（无论成败都更新，节流 15 分钟） */
    suspend fun getLastSilentSyncAtOnce(): Long {
        return context.dataStore.data.map { it[KEY_LAST_SILENT_SYNC_AT]?.toLongOrNull() ?: 0L }.first()
    }

    suspend fun saveLastSilentSyncAt(timestamp: Long) {
        context.dataStore.edit { it[KEY_LAST_SILENT_SYNC_AT] = timestamp.toString() }
    }

    // ================ [v162] 静默重登采集（构建层 S1 乙）：开关、学号、密码密文、已问 ================

    private val KEY_SILENT_RELOGIN_ENABLED = booleanPreferencesKey("silent_relogin_enabled")
    private val KEY_SILENT_RELOGIN_USERNAME = stringPreferencesKey("silent_relogin_username")
    private val KEY_SILENT_RELOGIN_PASSWORD_CIPHER = stringPreferencesKey("silent_relogin_password_cipher")
    private val KEY_SILENT_RELOGIN_ASKED = booleanPreferencesKey("silent_relogin_asked")

    /** [v162] 静默重登开关：保存成功即开，默认关 */
    override suspend fun getSilentReloginEnabledOnce(): Boolean {
        return context.dataStore.data.map { it[KEY_SILENT_RELOGIN_ENABLED] ?: false }.first()
    }

    override suspend fun saveSilentReloginEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_SILENT_RELOGIN_ENABLED] = enabled }
    }

    /** [v162] 统一认证的学号。学号明文存一个键，密码密文存另一个键（契约层 §2.1「存储」第 3 条） */
    suspend fun getSilentReloginUsernameOnce(): String {
        return context.dataStore.data.map { it[KEY_SILENT_RELOGIN_USERNAME] ?: "" }.first()
    }

    suspend fun saveSilentReloginUsername(username: String) {
        context.dataStore.edit { it[KEY_SILENT_RELOGIN_USERNAME] = username }
    }

    // ================ [v177] 静默重登的开关与挂起标记的变化（构建层 S3a「轻提示」「开关与清除」） ================

    /** [v177] 静默重登开关的变化。设置抽屉的开关跟着它走：保存成功才开，关闭或清除后就是关 */
    val silentReloginEnabled: Flow<Boolean> = context.dataStore.data.map { it[KEY_SILENT_RELOGIN_ENABLED] ?: false }

    /** [v209] 已保存的统一认证学号流（供账号管理卡片展示） */
    val silentReloginUsername: Flow<String> = context.dataStore.data.map { it[KEY_SILENT_RELOGIN_USERNAME] ?: "" }

    /** [v209] 是否已保存加密密码（只看键非空，不解密、不暴露密文） */
    val hasPasswordCipher: Flow<Boolean> = context.dataStore.data.map {
        !it[KEY_SILENT_RELOGIN_PASSWORD_CIPHER].isNullOrBlank()
    }

    /** [v209] 畅课是否存有登录态（只看键非空，不触发密钥库解密） */
    val hasTronClassCredential: Flow<Boolean> = context.dataStore.data.map {
        !it[KEY_TRONCLASS_TOKEN_CIPHER].isNullOrBlank() || !it[KEY_TRONCLASS_TOKEN].isNullOrBlank()
    }

    /** [v177] 挂起原因的变化。没挂起是空。课表页的轻提示跟着它走 */
    val silentReloginSuspended: Flow<String?> = context.dataStore.data.map { it[KEY_SILENT_RELOGIN_SUSPENDED] }

    // ================ [v177] 采集时记下的教务内部学生编号（构建层 S3a「开关与清除」第 2 条） ================

    private val KEY_SILENT_RELOGIN_STUDENT_ID = stringPreferencesKey("silent_relogin_student_id")

    /** [v177] 采集保存成功时记下的教务内部学生编号（教务给每个学生的编号，不是学号）。没记是空 */
    suspend fun getSilentReloginStudentIdOnce(): String {
        return context.dataStore.data.map { it[KEY_SILENT_RELOGIN_STUDENT_ID] ?: "" }.first()
    }

    /** [v177] 记教务内部学生编号；传空表示清除 */
    suspend fun saveSilentReloginStudentId(studentId: String?) {
        context.dataStore.edit { preferences ->
            if (studentId.isNullOrBlank()) preferences.remove(KEY_SILENT_RELOGIN_STUDENT_ID)
            else preferences[KEY_SILENT_RELOGIN_STUDENT_ID] = studentId
        }
    }

    /** [v162] 是否问过用户。只有明确拒绝或保存成功才记（契约层 §2.1「采集与同意」第 6 条） */
    suspend fun getSilentReloginAskedOnce(): Boolean {
        return context.dataStore.data.map { it[KEY_SILENT_RELOGIN_ASKED] ?: false }.first()
    }

    suspend fun saveSilentReloginAsked(asked: Boolean) {
        context.dataStore.edit { it[KEY_SILENT_RELOGIN_ASKED] = asked }
    }

    // ================ [v173] 静默重登的运行状态（构建层 S3a）：挂起原因、冷却截止时刻 ================

    /** 挂起原因存原因档的线上写法（captcha_required 等）。没挂起时这个键不存在 */
    private val KEY_SILENT_RELOGIN_SUSPENDED = stringPreferencesKey("silent_relogin_suspended")
    private val KEY_SILENT_RELOGIN_COOL_UNTIL = longPreferencesKey("silent_relogin_cool_until")

    /** [v173] 挂起原因；没挂起返回空 */
    suspend fun getSilentReloginSuspendedOnce(): String? {
        return context.dataStore.data.map { it[KEY_SILENT_RELOGIN_SUSPENDED] }.first()
    }

    /** [v173] 写挂起原因；传空表示清除 */
    suspend fun saveSilentReloginSuspended(reason: String?) {
        context.dataStore.edit { preferences ->
            if (reason == null) preferences.remove(KEY_SILENT_RELOGIN_SUSPENDED)
            else preferences[KEY_SILENT_RELOGIN_SUSPENDED] = reason
        }
    }

    /** [v173] 冷却截止时刻（epoch 毫秒）；没在冷却返回 0 */
    suspend fun getSilentReloginCoolUntilOnce(): Long {
        return context.dataStore.data.map { it[KEY_SILENT_RELOGIN_COOL_UNTIL] ?: 0L }.first()
    }

    /** [v173] 写冷却截止时刻；传 0 或负数表示清除 */
    suspend fun saveSilentReloginCoolUntil(until: Long) {
        context.dataStore.edit { preferences ->
            if (until <= 0L) preferences.remove(KEY_SILENT_RELOGIN_COOL_UNTIL)
            else preferences[KEY_SILENT_RELOGIN_COOL_UNTIL] = until
        }
    }

    // CredentialPreferences 的实现：凭据存储只经这四个读写碰偏好文件
    override suspend fun getPasswordCipher(): String? {
        return context.dataStore.data.map { it[KEY_SILENT_RELOGIN_PASSWORD_CIPHER] }.first()
    }

    override suspend fun savePasswordCipher(value: String?) {
        context.dataStore.edit { preferences ->
            if (value == null) preferences.remove(KEY_SILENT_RELOGIN_PASSWORD_CIPHER)
            else preferences[KEY_SILENT_RELOGIN_PASSWORD_CIPHER] = value
        }
    }

    /**
     * [新功能] 获取水课名称列表（按学期）
     */
    val waterCourseNames: Flow<Map<String, Set<String>>> = context.dataStore.data.map { preferences ->
        val json = preferences[KEY_WATER_COURSES] ?: "{}"
        parseWaterCoursesJson(json)
    }

    /**
     * [新功能] 获取指定学期的水课列表
     */
    suspend fun getWaterCoursesForSemester(semester: String): Set<String> {
        return waterCourseNames.first()[semester] ?: emptySet()
    }

    /**
     * [新功能] 添加水课标注
     */
    suspend fun addWaterCourse(courseName: String, semester: String) {
        context.dataStore.edit { preferences ->
            val currentMap = parseWaterCoursesJson(preferences[KEY_WATER_COURSES] ?: "{}").toMutableMap()
            val currentSet = currentMap[semester]?.toMutableSet() ?: mutableSetOf()
            currentSet.add(courseName)
            currentMap[semester] = currentSet
            preferences[KEY_WATER_COURSES] = serializeWaterCoursesJson(currentMap)
        }
        AppLogger.d("UserPreferences", "[新功能] 添加水课标注: $courseName @ $semester")
    }

    /**
     * [新功能] 移除水课标注
     */
    suspend fun removeWaterCourse(courseName: String, semester: String) {
        context.dataStore.edit { preferences ->
            val currentMap = parseWaterCoursesJson(preferences[KEY_WATER_COURSES] ?: "{}").toMutableMap()
            val currentSet = currentMap[semester]?.toMutableSet() ?: mutableSetOf()
            currentSet.remove(courseName)
            if (currentSet.isEmpty()) {
                currentMap.remove(semester)
            } else {
                currentMap[semester] = currentSet
            }
            preferences[KEY_WATER_COURSES] = serializeWaterCoursesJson(currentMap)
        }
        AppLogger.d("UserPreferences", "[新功能] 移除水课标注: $courseName @ $semester")
    }

    /**
     * [新功能] 序列化水课列表为 JSON
     * 格式: {"2024-2025-1":["课程A","课程B"],"2024-2025-2":["课程C"]}
     */
    private fun serializeWaterCoursesJson(map: Map<String, Set<String>>): String {
        if (map.isEmpty()) return "{}"
        val entries = map.entries.map { (semester, names) ->
            val namesJson = names.joinToString(",") { "\"${it.escapeJson()}\"" }
            "\"${semester.escapeJson()}\":[$namesJson]"
        }
        return "{${entries.joinToString(",")}}"
    }

    /**
     * [新功能] 反序列化水课列表
     */
    private fun parseWaterCoursesJson(json: String): Map<String, Set<String>> {
        if (json.isEmpty() || json == "{}") return emptyMap()

        val result = mutableMapOf<String, Set<String>>()
        try {
            val content = json.trim().removeSurrounding("{", "}")
            if (content.isEmpty()) return result

            var i = 0
            while (i < content.length) {
                // 查找学期名
                val semesterStart = content.indexOf('"', i)
                if (semesterStart == -1) break
                val semesterEnd = content.indexOf('"', semesterStart + 1)
                if (semesterEnd == -1) break
                val semester = content.substring(semesterStart + 1, semesterEnd).unescapeJson()

                // 查找冒号后的数组
                val colonPos = content.indexOf(':', semesterEnd)
                if (colonPos == -1) break
                val arrayStart = content.indexOf('[', colonPos)
                if (arrayStart == -1) break
                val arrayEnd = content.indexOf(']', arrayStart)
                if (arrayEnd == -1) break

                // 解析课程名
                val arrayContent = content.substring(arrayStart + 1, arrayEnd)
                if (arrayContent.isNotEmpty()) {
                    val names = parseJsonStringArray(arrayContent)
                    if (names.isNotEmpty()) {
                        result[semester] = names.toSet()
                    }
                }

                i = arrayEnd + 1
                while (i < content.length && content[i] == ',') i++
            }
        } catch (e: Exception) {
            AppLogger.e("UserPreferences", "[新功能] 反序列化水课列表失败: ${e.message}")
        }

        return result
    }

    /**
     * [新功能] 解析 JSON 字符串数组
     */
    private fun parseJsonStringArray(content: String): List<String> {
        val result = mutableListOf<String>()
        var i = 0
        while (i < content.length) {
            val start = content.indexOf('"', i)
            if (start == -1) break
            val end = content.indexOf('"', start + 1)
            if (end == -1) break
            result.add(content.substring(start + 1, end).unescapeJson())
            i = end + 1
            while (i < content.length && (content[i] == ',' || content[i].isWhitespace())) i++
        }
        return result
    }

    /**
     * [新功能] JSON 字符串转义
     */
    private fun String.escapeJson(): String {
        return this.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
    }

    /**
     * [新功能] JSON 字符串反转义
     */
    private fun String.unescapeJson(): String {
        return this.replace("\\r", "\r")
            .replace("\\n", "\n")
            .replace("\\\"", "\"")
            .replace("\\\\", "\\")
    }

    // ================ [v186] 「不上」记录与培养层次编号 ================

    /**
     * [v186] 某学期的「不上」记录
     * @param semester 学期
     * @return 该学期被标了「不上」的安排指纹；没有为空集
     */
    suspend fun getSkippedArrangements(semester: String): Set<String> {
        val key = skippedArrangementsKey(semester)
        return context.dataStore.data.map { it[key] ?: emptySet() }.first()
    }

    /** [v186] 一条安排在某学期有没有被标「不上」 */
    suspend fun isSkippedArrangement(fingerprint: String, semester: String): Boolean =
        fingerprint in getSkippedArrangements(semester)

    /**
     * [v186] 标「不上」：把一条安排的指纹记进该学期
     * 日志只记学期，不记指纹——指纹里有课程名、教师与教室
     */
    suspend fun addSkippedArrangement(fingerprint: String, semester: String) {
        val key = skippedArrangementsKey(semester)
        context.dataStore.edit { preferences ->
            preferences[key] = (preferences[key] ?: emptySet()) + fingerprint
        }
        AppLogger.d("UserPreferences", "[v186] 标「不上」: semester=$semester")
    }

    /** [v186] 取消「不上」；该学期一条不剩时把键整个移除 */
    suspend fun removeSkippedArrangement(fingerprint: String, semester: String) {
        val key = skippedArrangementsKey(semester)
        context.dataStore.edit { preferences ->
            val remaining = (preferences[key] ?: emptySet()) - fingerprint
            if (remaining.isEmpty()) preferences.remove(key) else preferences[key] = remaining
        }
        AppLogger.d("UserPreferences", "[v186] 取消「不上」: semester=$semester")
    }

    /** [v186] 删除某个学期的课表数据时调用：清掉该学期的「不上」记录 */
    suspend fun clearSkippedArrangements(semester: String) {
        val key = skippedArrangementsKey(semester)
        context.dataStore.edit { it.remove(key) }
        AppLogger.d("UserPreferences", "[v186] 清掉学期的「不上」记录: semester=$semester")
    }

    /** [v186] 清除所有课表数据时调用：清掉全部「不上」记录 */
    suspend fun clearAllSkippedArrangements() {
        context.dataStore.edit { preferences ->
            preferences.asMap().keys
                .filter { it.name.startsWith(KEY_SKIPPED_ARRANGEMENTS_PREFIX) }
                .forEach { preferences.remove(it) }
        }
        AppLogger.d("UserPreferences", "[v186] 清掉全部「不上」记录")
    }

    /** [v186] 最近一次读到的培养层次编号；没读过为空 */
    suspend fun getProjectIdOnce(): String? =
        context.dataStore.data.map { it[KEY_PROJECT_ID] }.first()

    /** [v186] 存培养层次编号。每次登录同步时刷新 */
    suspend fun saveProjectId(projectId: String) {
        context.dataStore.edit { it[KEY_PROJECT_ID] = projectId }
    }

    /** [v187] 最近一次读到的班级课表编号；没读到过为空。为空就不发取班级课表的请求，按取不到处理 */
    suspend fun getClassTableIdOnce(): String? =
        context.dataStore.data.map { it[KEY_CLASS_TABLE_ID] }.first()

    /**
     * [v187] 存班级课表的编号。每次登录同步、从入口页读到时刷新。
     * 入口页读不到时不要调用：编号是教务库里的主键，不随页面改版变，旧值多半还能用
     */
    suspend fun saveClassTableId(classTableId: String) {
        context.dataStore.edit { it[KEY_CLASS_TABLE_ID] = classTableId }
    }

    private fun skippedArrangementsKey(semester: String) =
        stringSetPreferencesKey(KEY_SKIPPED_ARRANGEMENTS_PREFIX + semester)

    // ================ [课程提醒] 提醒设置相关 ================

    /**
     * [课程提醒] 获取提醒设置
     */
    val reminderSettings: Flow<ReminderSettings> = context.dataStore.data.map { preferences ->
        val json = preferences[KEY_REMINDER_SETTINGS] ?: ""
        if (json.isNotEmpty()) {
            ReminderSettings.fromJson(json)
        } else {
            ReminderSettings.DEFAULT
        }
    }

    /**
     * [课程提醒] 获取提醒设置（一次性读取）
     */
    suspend fun getReminderSettingsOnce(): ReminderSettings {
        val result = reminderSettings.first()
        AppLogger.d("UserPreferences", "[Debug] getReminderSettingsOnce: $result")
        return result
    }

    /**
     * [课程提醒] 保存提醒设置
     */
    suspend fun saveReminderSettings(settings: ReminderSettings) {
        AppLogger.d("UserPreferences", "[Debug] saveReminderSettings 开始: $settings")
        context.dataStore.edit { preferences ->
            preferences[KEY_REMINDER_SETTINGS] = settings.toJson()
        }
        AppLogger.d("UserPreferences", "[Debug] saveReminderSettings 完成")
    }

    /** [v205] 读取上次已添加到手机自带时钟的早课指纹 */
    suspend fun getSystemClockAlarmSignatureOnce(): String? =
        context.dataStore.data.map { it[KEY_SYSTEM_CLOCK_ALARM_SIGNATURE] }.first()

    /** [v205] 读取上次添加到手机自带时钟的时间戳 */
    suspend fun getSystemClockAlarmAddedAtOnce(): Long =
        context.dataStore.data.map { it[KEY_SYSTEM_CLOCK_ALARM_ADDED_AT] ?: 0L }.first()

    /** [v205] 记录已向手机自带时钟发起添加的早课指纹与时间 */
    suspend fun saveSystemClockAlarmRecord(signature: String, addedAt: Long = System.currentTimeMillis()) {
        context.dataStore.edit { preferences ->
            preferences[KEY_SYSTEM_CLOCK_ALARM_SIGNATURE] = signature
            preferences[KEY_SYSTEM_CLOCK_ALARM_ADDED_AT] = addedAt
        }
    }

    /** [v210] 考前提醒设置 Flow */
    val examReminderSettings: Flow<ExamReminderSettings> = context.dataStore.data.map { preferences ->
        ExamReminderSettings.fromJson(preferences[KEY_EXAM_REMINDER_SETTINGS])
    }

    /** [v210] 一次性读取考前提醒设置 */
    suspend fun getExamReminderSettingsOnce(): ExamReminderSettings = examReminderSettings.first()

    /** [v210] 保存考前提醒设置 */
    suspend fun saveExamReminderSettings(settings: ExamReminderSettings) {
        context.dataStore.edit { preferences ->
            preferences[KEY_EXAM_REMINDER_SETTINGS] = settings.toJson()
        }
    }

    /**
     * [日历同步] 更新日历同步设置（部分更新）
     */
    suspend fun updateCalendarSyncSettings(
        calendarSyncEnabled: Boolean? = null,
        calendarId: Long? = null,
        calendarBeforeClassReminderEnabled: Boolean? = null,
        calendarEarlyMorningReminderEnabled: Boolean? = null
    ) {
        val current = getReminderSettingsOnce()
        val updated = current.copy(
            calendarSyncEnabled = calendarSyncEnabled ?: current.calendarSyncEnabled,
            calendarId = calendarId ?: current.calendarId,
            calendarBeforeClassReminderEnabled = calendarBeforeClassReminderEnabled ?: current.calendarBeforeClassReminderEnabled,
            calendarEarlyMorningReminderEnabled = calendarEarlyMorningReminderEnabled ?: current.calendarEarlyMorningReminderEnabled
        )
        saveReminderSettings(updated)
    }

    // ================ [权限管理] 首次启动标记 ================

    /**
     * [权限管理] 检查是否首次启动
     * 用于决定是否显示权限请求引导页
     */
    val isFirstLaunch: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[KEY_FIRST_LAUNCH] ?: true
    }

    /**
     * [权限管理] 获取首次启动状态（一次性读取）
     */
    suspend fun isFirstLaunchOnce(): Boolean {
        return isFirstLaunch.first()
    }

    /**
     * [v201] 获取已看过的上手引导版本号（未记录为 0）
     */
    suspend fun seenOnboardingVersionOnce(): Int {
        return context.dataStore.data.map { preferences ->
            preferences[KEY_ONBOARDING_VERSION] ?: 0
        }.first()
    }

    /**
     * [权限管理] 标记为非首次启动
     * [v201] 同时记录当前上手引导版本号，避免下次启动重复弹出
     */
    suspend fun markAsNotFirstLaunch() {
        context.dataStore.edit { preferences ->
            preferences[KEY_FIRST_LAUNCH] = false
            preferences[KEY_ONBOARDING_VERSION] = OnboardingTrigger.CURRENT_ONBOARDING_VERSION
        }
        AppLogger.d("UserPreferences", "[v201] 标记引导已看过（version=${OnboardingTrigger.CURRENT_ONBOARDING_VERSION}）")
    }

    /**
     * [v197] 清除所有课表数据时调用：重置首次引导标记，下次启动会再进一次引导页
     * [v201] 同步把引导版本号清零
     */
    suspend fun resetFirstLaunch() {
        context.dataStore.edit { preferences ->
            preferences[KEY_FIRST_LAUNCH] = true
            preferences[KEY_ONBOARDING_VERSION] = 0
        }
        AppLogger.d("UserPreferences", "[v201] 重置首次引导标记与版本号")
    }

    // ================ [v114] 签到辅助设置相关 ================

    /** [v114] 签到辅助设置（Flow） */
    val checkInAssistSettings: Flow<CheckInAssistSettings> = context.dataStore.data.map { preferences ->
        CheckInAssistSettings(
            autoOpenChaoqing = preferences[KEY_CHECKIN_AUTO_OPEN] ?: false,
            autoStartConfirmed = preferences[KEY_CHECKIN_AUTOSTART_CONFIRMED] ?: false, // [v128]
            mockDurationMinutes = (preferences[KEY_CHECKIN_MOCK_DURATION]
                ?: CheckInAssistSettings.DEFAULT_MOCK_DURATION_MINUTES)
                .coerceIn(
                    CheckInAssistSettings.MIN_MOCK_DURATION_MINUTES,
                    CheckInAssistSettings.MAX_MOCK_DURATION_MINUTES
                )
        )
    }

    /** [v114] 一次性读取签到辅助设置 */
    suspend fun getCheckInAssistSettingsOnce(): CheckInAssistSettings = checkInAssistSettings.first()

    /** [v114] 保存签到辅助设置 */
    suspend fun saveCheckInAssistSettings(settings: CheckInAssistSettings) {
        context.dataStore.edit { preferences ->
            preferences[KEY_CHECKIN_AUTO_OPEN] = settings.autoOpenChaoqing
            preferences[KEY_CHECKIN_AUTOSTART_CONFIRMED] = settings.autoStartConfirmed // [v128]
            preferences[KEY_CHECKIN_MOCK_DURATION] = settings.mockDurationMinutes.coerceIn(
                CheckInAssistSettings.MIN_MOCK_DURATION_MINUTES,
                CheckInAssistSettings.MAX_MOCK_DURATION_MINUTES
            )
        }
        AppLogger.d("UserPreferences", "[v114] 保存签到辅助设置: $settings")
    }

    // ---- [v114] 签到通知识别关键字（可配置）----

    /** 签到关键字原始串（逗号分隔），用于设置页展示/编辑 */
    val checkInKeywordsRaw: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[KEY_CHECKIN_KEYWORDS] ?: DEFAULT_CHECKIN_KEYWORDS
    }

    /** 解析后的签到关键字列表（供监听服务匹配用） */
    suspend fun getCheckInKeywordsOnce(): List<String> =
        checkInKeywordsRaw.first().split(",").map { it.trim() }.filter { it.isNotBlank() }

    /** 保存签到关键字（原始逗号分隔串） */
    suspend fun saveCheckInKeywords(raw: String) {
        context.dataStore.edit { preferences ->
            preferences[KEY_CHECKIN_KEYWORDS] = raw
        }
        AppLogger.d("UserPreferences", "[v114] 保存签到关键字: $raw")
    }

    // ---- [v126] 位置记忆 v2：Map<"courseName", locationId> ----

    /**
     * [v126] 旧格式记忆 → 新格式一次性迁移（ADR-0007，幂等：旧键不存在即跳过）。
     * 规则：旧键 "course|room" / "course|" / "|room" 按课程名分组；同课程多条取 locationId
     * 最大者（自增 id 近似「最新标定的位置」）；纯教室键（"|room"，无课程名）丢弃——
     * 教室退出记忆键。旧 JSON 原文迁移前写入备份文件（应用私有目录，与 Room 迁移备份同处）。
     * 由新格式读写入口懒触发（DataStore 异步，不适合放同步 Room migrate）。
     */
    private suspend fun ensureLocationMemoryMigratedOnce() {
        val oldRaw = context.dataStore.data.map { it[KEY_CHECKIN_LOCATION_MEMORY] ?: "" }.first()
        if (oldRaw.isEmpty()) return
        context.dataStore.edit { preferences ->
            // 双检：并发/重复调用时以 DataStore 内状态为准
            val old = preferences[KEY_CHECKIN_LOCATION_MEMORY] ?: ""
            if (old.isEmpty()) return@edit
            val oldMap = parseLocationMemory(old)
            val migrated = LocationMemoryMigrator.migrate(oldMap)
            // 旧格式原文备份（幂等：同批只写一次）
            runCatching {
                val dir = java.io.File(context.filesDir, "backup").apply { mkdirs() }
                java.io.File(dir, "checkin_location_memory_v1_${System.currentTimeMillis()}.json")
                    .writeText(old)
            }.onFailure {
                AppLogger.e("UserPreferences", "[v126] 位置记忆迁移备份失败（继续迁移）: ${it.message}")
            }
            val currentV2 = parseLocationMemory(preferences[KEY_CHECKIN_LOCATION_MEMORY_V2] ?: "")
            preferences[KEY_CHECKIN_LOCATION_MEMORY_V2] =
                serializeLocationMemory(currentV2 + migrated)
            preferences.remove(KEY_CHECKIN_LOCATION_MEMORY)
            AppLogger.i("UserPreferences", "[v126] 位置记忆迁移完成: ${oldMap.size} 条 → ${migrated.size} 条（课程名键）")
        }
    }

    /**
     * [v126] 读取某课程上次手动选择的位置 ID（记忆；键 = 课程名）
     * @param courseName 课程名（可空）
     * @return 记忆的位置 ID，无则 null
     */
    suspend fun getRememberedLocationId(courseName: String?): Long? {
        ensureLocationMemoryMigratedOnce()
        val key = courseName?.takeIf { it.isNotBlank() } ?: return null
        val map = parseLocationMemory(
            context.dataStore.data.map { it[KEY_CHECKIN_LOCATION_MEMORY_V2] ?: "" }.first()
        )
        return map[key]
    }

    /**
     * [v126] 记录某课程选择的位置 ID（键 = 课程名）
     */
    suspend fun rememberLocation(courseName: String?, locationId: Long) {
        val key = courseName?.takeIf { it.isNotBlank() } ?: return
        context.dataStore.edit { preferences ->
            val current = parseLocationMemory(preferences[KEY_CHECKIN_LOCATION_MEMORY_V2] ?: "").toMutableMap()
            current[key] = locationId
            preferences[KEY_CHECKIN_LOCATION_MEMORY_V2] = serializeLocationMemory(current)
        }
        AppLogger.d("UserPreferences", "[v126] 记忆位置: $key -> $locationId")
    }

    // ---- [v126] NLS 健康监控 ----

    /** [v126] 写 NLS 最后心跳时间戳 */
    suspend fun updateNlsHeartbeat(at: Long) {
        context.dataStore.edit { it[KEY_NLS_HEARTBEAT] = at }
    }

    /** [v126] 读 NLS 最后心跳（null = 从未） */
    suspend fun getNlsHeartbeatOnce(): Long? =
        context.dataStore.data.map { it[KEY_NLS_HEARTBEAT] }.first()

    /** [v126] 写/读「疑似未绑上次提醒时间」（低优通知 24h 去重） */
    suspend fun updateNlsSuspectNotifiedAt(at: Long) {
        context.dataStore.edit { it[KEY_NLS_SUSPECT_NOTIFIED_AT] = at }
    }

    suspend fun getNlsSuspectNotifiedAtOnce(): Long? =
        context.dataStore.data.map { it[KEY_NLS_SUSPECT_NOTIFIED_AT] }.first()

    // ---- [v126] 畅课通知原文记录（全量，环形缓冲） ----

    /** [v126] 追加一条畅课通知记录（环形淘汰最旧；须在目标包预检通过后调用） */
    suspend fun appendTronClassNotification(record: com.example.course_schedule_for_chd_v002.util.TronClassNotificationRecord) {
        context.dataStore.edit { preferences ->
            val current = com.example.course_schedule_for_chd_v002.util.NotificationLogJson.decode(
                preferences[KEY_TRONCLASS_NOTIFICATION_LOG]
            )
            preferences[KEY_TRONCLASS_NOTIFICATION_LOG] = com.example.course_schedule_for_chd_v002.util.NotificationLogJson.serialize(
                com.example.course_schedule_for_chd_v002.util.NotificationLogJson.append(current, record)
            )
        }
    }

    /** [v126] 通知记录流（页面查看用） */
    val tronClassNotificationLog: Flow<List<com.example.course_schedule_for_chd_v002.util.TronClassNotificationRecord>> =
        context.dataStore.data.map { preferences ->
            com.example.course_schedule_for_chd_v002.util.NotificationLogJson.decode(
                preferences[KEY_TRONCLASS_NOTIFICATION_LOG]
            )
        }

    private val tronClassTokenStorage = object : TronClassTokenStorage {
        override suspend fun readCipherAndLegacy(): Pair<String?, String?> =
            context.dataStore.data.map { it[KEY_TRONCLASS_TOKEN_CIPHER] to it[KEY_TRONCLASS_TOKEN] }.first()

        override suspend fun writeCipherAndClearLegacy(cipher: String) {
            context.dataStore.edit { preferences ->
                preferences[KEY_TRONCLASS_TOKEN_CIPHER] = cipher
                preferences.remove(KEY_TRONCLASS_TOKEN)
            }
        }

        override suspend fun clearBoth() {
            context.dataStore.edit { preferences ->
                preferences.remove(KEY_TRONCLASS_TOKEN_CIPHER)
                preferences.remove(KEY_TRONCLASS_TOKEN)
            }
        }

        override suspend fun clearLegacyOnly() {
            context.dataStore.edit { preferences ->
                preferences.remove(KEY_TRONCLASS_TOKEN)
            }
        }
    }

    /**
     * [v129] 畅课连接状态（仅本机存储，不上传）
     * [v202] 改由系统密钥库 AES/GCM 加密保存；若仍留有旧版明文，首次读取时自动迁移为密文并删明文。
     * 先对密文键做去重，避免无关偏好变动触发重复解密。
     */
    val tronClassToken: Flow<String?> = context.dataStore.data
        .map { it[KEY_TRONCLASS_TOKEN_CIPHER] to it[KEY_TRONCLASS_TOKEN] }
        .distinctUntilChanged()
        .map { (cipher, legacyPlain) ->
            tronClassTokenVault.resolveToken(cipher, legacyPlain, tronClassTokenStorage)
        }
    val tronClassBaseUrl: Flow<String?> = context.dataStore.data.map { it[KEY_TRONCLASS_BASE_URL] }
    val tronClassConnectedAt: Flow<Long> = context.dataStore.data.map { it[KEY_TRONCLASS_CONNECTED_AT] ?: 0L }

    /** [v129] 轮询通道开关（服务存活由 UI 与服务共同遵守：关即 stopSelf） */
    val pollingEnabled: Flow<Boolean> = context.dataStore.data.map { it[KEY_POLLING_ENABLED] ?: false }

    /**
     * [v129] 连接页捕获登录态后写入（baseUrl 为实际访问地址）
     * [v202] 先加密再落盘；加密失败会抛 [com.example.course_schedule_for_chd_v002.data.local.security.CredentialStoreException]，不写明文、不动旧值。
     */
    suspend fun saveTronClassConnection(token: String, baseUrl: String) {
        val cipher = tronClassTokenVault.encryptForSave(token)
        context.dataStore.edit { preferences ->
            preferences[KEY_TRONCLASS_TOKEN_CIPHER] = cipher
            preferences.remove(KEY_TRONCLASS_TOKEN)
            preferences[KEY_TRONCLASS_BASE_URL] = baseUrl.trimEnd('/')
            preferences[KEY_TRONCLASS_CONNECTED_AT] = System.currentTimeMillis()
        }
    }

    /** [v129] 断开畅课连接（同时清除密文与可能残留的旧明文，轮询随之失效） */
    suspend fun clearTronClassConnection() {
        context.dataStore.edit { preferences ->
            preferences.remove(KEY_TRONCLASS_TOKEN_CIPHER)
            preferences.remove(KEY_TRONCLASS_TOKEN)
            preferences.remove(KEY_TRONCLASS_BASE_URL)
            preferences.remove(KEY_TRONCLASS_CONNECTED_AT)
        }
    }

    /**
     * [v168] 只清畅课凭据与连接时间，域名保留（构建层 S1 丁的调试维护动作用）。
     * [v202] 同时清除密文与可能残留的旧明文。
     * 目的是造出「凭据已失效、域名还在」的现场，与隔一段时间后的真实情况一样。
     * 平时断开连接请用上面的 [clearTronClassConnection]。
     */
    suspend fun clearTronClassCredential() {
        context.dataStore.edit { preferences ->
            preferences.remove(KEY_TRONCLASS_TOKEN_CIPHER)
            preferences.remove(KEY_TRONCLASS_TOKEN)
            preferences.remove(KEY_TRONCLASS_CONNECTED_AT)
        }
    }

    /** [v178] 只写畅课域名（课前自检查到学校域名后存下；连接页之外的入口） */
    suspend fun saveTronClassBaseUrl(baseUrl: String) {
        context.dataStore.edit { it[KEY_TRONCLASS_BASE_URL] = baseUrl.trim().trimEnd('/') }
    }

    // ================ [v178] 畅课登录态「失效已提醒」（构建层 S3b；契约层 §2.3「统一的失效提醒」第 4 条） ================

    private val KEY_TRONCLASS_EXPIRY_NOTIFIED = booleanPreferencesKey("tronclass_expiry_notified")

    /** [v178] 这次失效有没有提醒过。默认没有；发提醒时置位，连接成功或自动重连成功时重置 */
    suspend fun getTronClassExpiryNotifiedOnce(): Boolean {
        return context.dataStore.data.map { it[KEY_TRONCLASS_EXPIRY_NOTIFIED] ?: false }.first()
    }

    suspend fun saveTronClassExpiryNotified(notified: Boolean) {
        context.dataStore.edit { it[KEY_TRONCLASS_EXPIRY_NOTIFIED] = notified }
    }

    suspend fun savePollingEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_POLLING_ENABLED] = enabled }
    }

    // ================ [v139] C4 自动签到（提交开关 + deviceId）================

    /** [v139] 自动提交开关（引擎总开关闸；关 = 发现签到只走旧管线强通知+Mock） */
    val autoSubmitEnabled: Flow<Boolean> = context.dataStore.data.map { it[KEY_AUTO_SUBMIT_ENABLED] ?: false }

    suspend fun saveAutoSubmitEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_AUTO_SUBMIT_ENABLED] = enabled }
    }

    /**
     * [v139] 签到 deviceId（L1 §2.3）：首次生成 UUID v4 落库，此后**永不变更**——
     * 服务端一设备一账号约束（rollcall_device_already_in_use）下稳定性优先；
     * java.util.UUID.randomUUID 即 v4；不采集真实设备标识。
     */
    suspend fun getOrCreateCheckInDeviceId(): String {
        context.dataStore.edit { preferences ->
            if (preferences[KEY_CHECKIN_DEVICE_ID].isNullOrBlank()) {
                preferences[KEY_CHECKIN_DEVICE_ID] = java.util.UUID.randomUUID().toString()
                AppLogger.d("UserPreferences", "[v139] 生成签到 deviceId（UUID v4，永不变更）")
            }
        }
        return requireNotNull(context.dataStore.data.map { it[KEY_CHECKIN_DEVICE_ID] }.first())
    }

    /** [v114] 序列化位置记忆为 JSON：{"course|room":123,"course2|":456} */
    private fun serializeLocationMemory(map: Map<String, Long>): String {
        if (map.isEmpty()) return "{}"
        return "{" + map.entries.joinToString(",") { (k, v) ->
            "\"${k.escapeJson()}\":$v"
        } + "}"
    }

    /** [v114] 反序列化位置记忆 */
    private fun parseLocationMemory(json: String): Map<String, Long> {
        if (json.isEmpty() || json == "{}") return emptyMap()
        val result = mutableMapOf<String, Long>()
        try {
            val content = json.trim().removeSurrounding("{", "}")
            if (content.isEmpty()) return result
            var i = 0
            while (i < content.length) {
                val keyStart = content.indexOf('"', i)
                if (keyStart == -1) break
                val keyEnd = content.indexOf('"', keyStart + 1)
                if (keyEnd == -1) break
                val key = content.substring(keyStart + 1, keyEnd).unescapeJson()

                val colon = content.indexOf(':', keyEnd)
                if (colon == -1) break
                // 解析数字（直到逗号或串尾）
                var numEnd = colon + 1
                while (numEnd < content.length && content[numEnd] != ',' && content[numEnd] != '}') numEnd++
                val num = content.substring(colon + 1, numEnd).trim().toLongOrNull()
                if (num != null) result[key] = num
                i = numEnd
                while (i < content.length && content[i] == ',') i++
            }
        } catch (e: Exception) {
            AppLogger.e("UserPreferences", "[v114] 反序列化位置记忆失败: ${e.message}")
        }
        return result
    }
}
