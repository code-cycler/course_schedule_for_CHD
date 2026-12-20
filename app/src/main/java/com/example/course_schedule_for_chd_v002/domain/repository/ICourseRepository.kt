package com.example.course_schedule_for_chd_v002.domain.repository

import com.example.course_schedule_for_chd_v002.domain.model.Course
import com.example.course_schedule_for_chd_v002.domain.model.SemesterOption

/**
 * 课程仓库接口
 * 定义数据访问的抽象接口，由 Data 层实现
 */
interface ICourseRepository {
    // 登录相关
    suspend fun login(username: String, password: String): Result<LoginResult>
    suspend fun isLoggedIn(): Boolean
    suspend fun logout()

    // WebView 登录相关
    /**
     * 验证 WebView 登录状态
     * 在 WebView 登录成功后调用，同步 Cookie 并验证
     * @return 是否登录成功
     */
    suspend fun verifyWebViewLogin(): Boolean

    /**
     * 从 WebView 同步 Cookie 到 OkHttp
     * 用于 GeckoView 登录场景
     * @param url 当前页面 URL
     * @param cookies Cookie 字符串
     * @return 是否同步成功
     */
    fun syncCookiesFromWebView(url: String, cookies: String): Boolean

    /**
     * [v61] 用 OkHttp 获取课表
     * 在 CAS 登录成功后，用已同步的 Cookie 获取课表数据
     * @param semester 学期标识
     * @return 课程列表
     */
    suspend fun fetchCourseTableWithOkHttp(semester: String): Result<List<Course>>

    /**
     * 获取学生姓名
     * @return 学生姓名，失败返回 null
     */
    suspend fun getStudentName(): String?

    /**
     * 获取学生 ID
     * @return 学生 ID 字符串，失败返回 null
     */
    suspend fun getStudentId(): String?

    // 课程表相关
    /**
     * 获取当前学期
     * @return 当前学期字符串，未设置返回 null
     */
    suspend fun getCurrentSemester(): String?

    /**
     * 直接解析 HTML 内容为课程列表
     * 用于 GeckoView 场景，从渲染后的 HTML 解析课程
     * @param html 渲染后的 HTML 内容
     * @param semester 学期标识
     * @return 解析出的课程列表
     */
    suspend fun parseHtmlToCourses(html: String, semester: String): Result<List<Course>>

    /**
     * [v164] 把只读脚本从课表页读出的课表数据转换成课程并入库（登录页同步课表时用）
     * 读不出课程时不覆盖本地课表
     * [v170] 读到的原文在解析之前存进解析失败缓存（HtmlCache），成功和失败都存
     * @param tableJson 只读脚本的输出
     * @param semester 学期标识
     * @return 解析出的课程列表；页面结构变了时失败
     */
    suspend fun parseTableObjectToCourses(tableJson: String, semester: String): Result<List<Course>>

    suspend fun fetchRemoteSchedule(semester: String): Result<List<Course>>
    suspend fun getLocalSchedule(semester: String): List<Course>
    suspend fun saveSchedule(courses: List<Course>)
    suspend fun deleteSchedule(semester: String)
    suspend fun clearAllSchedules()
    suspend fun getAllSemesters(): List<String>

    // [获取新学期] 远程学期抓取
    suspend fun getRemoteSemesterOptions(): Result<List<SemesterOption>>
    suspend fun fetchSpecifiedSemester(remoteId: String, localSemester: String): Result<Int>

    // ================ [v125] 静默同步（L1 契约第 1 条） ================

    /**
     * [v125] 解析本地学期串对应的教务远程 semesterId（只读）。
     * 实现基于在用验证路径 getRemoteSemesterOptions（grill-W01 Q1 裁决）。
     */
    suspend fun resolveRemoteSemesterId(semester: String): Result<String>

    /**
     * [v125] 静默同步检查专用：拉取指定学期课表并解析，**零入库、零学期状态写入**。
     * 失败语义：Result.failure 透传，调用方只看成功/失败两态（静默场景无错误分类需求）。
     */
    suspend fun fetchRemoteCoursesOnly(semester: String): Result<List<Course>>

    /**
     * [跨学期] 把"当前学期"升级为指定学期：清旧学期时间线 → 尝试从教务首页取教学周重算开学日期 → 保存。
     * 仅在新学期已开始（编码 ≥ 日期推断学期）且课表已入库/刚抓取成功时调用；
     * 抓历史学期不调此方法（保持 v113"抓指定学期不改当前学期"语义）。
     * 教务首页拿不到该学期教学周时仍会升级，时间线留空待下次同步补全（表头优雅降级）。
     */
    suspend fun promoteCurrentSemester(newSemester: String)

    // 导入导出相关
    /**
     * 导出课程为 JSON 字符串
     * @param semester 学期标识
     * @return JSON 字符串
     */
    suspend fun exportScheduleToJson(semester: String): String

    /**
     * 从 JSON 字符串导入课程
     * @param jsonString JSON 字符串
     * @param semester 目标学期
     * @return 导入的课程数量
     */
    suspend fun importScheduleFromJson(jsonString: String, semester: String): Int

    /**
     * 从教务系统首页获取当前教学周
     * @return Pair<学期字符串, 当前教学周>，失败返回 null
     */
    suspend fun fetchCurrentWeek(): Pair<String, Int>?

    /**
     * [v73] 从首页 HTML 解析当前教学周（直接解析，不发起网络请求）
     * 用于 WebView 场景，从 JS 渲染后的首页 HTML 解析教学周信息
     * @param html 首页 HTML（WebView 获取的渲染后 HTML）
     * @return Pair<学期字符串, 当前教学周>，失败返回 null
     */
    fun parseCurrentWeekFromHtml(html: String): Pair<String, Int>?

    // ================ [v74] 冲突预计算缓存相关 ================

    /**
     * [v74] 预计算并缓存所有周的冲突信息
     * 在导入课表后调用，一次性计算 1-25 周的所有课程冲突
     * @param courses 课程列表
     * @param semester 学期
     */
    suspend fun precomputeAndCacheConflicts(courses: List<Course>, semester: String)

    /**
     * [v74] 获取指定周的冲突课程ID
     * @param semester 学期
     * @param week 周次
     * @return 冲突课程ID集合，无缓存返回 null
     */
    suspend fun getConflictsForWeek(semester: String, week: Int): Set<Long>?

    /**
     * [v74] 获取所有周的冲突缓存
     * @param semester 学期
     * @return Map<周次, Set<冲突课程ID>>，无缓存返回空 Map
     */
    suspend fun getConflictCache(semester: String): Map<Int, Set<Long>>

    // ================ 课程编辑相关 ================

    /**
     * 更新单条课程
     * @param course 课程领域模型
     */
    suspend fun updateCourse(course: Course)

    /**
     * 按ID删除单条课程
     * @param id 课程ID
     */
    suspend fun deleteCourseById(id: Long)

    /**
     * 插入单条课程，返回生成的主键ID
     * @param course 课程领域模型
     * @return 生成的主键ID
     */
    suspend fun insertCourse(course: Course): Long

    /**
     * 按课程名查询同名课程的所有时段
     * @param semester 学期标识
     * @param name 课程名称
     * @return 同名课程列表
     */
    suspend fun getCoursesByName(semester: String, name: String): List<Course>

    /**
     * 获取所有不重复的教师名（用于编辑建议）
     * @param semester 学期标识
     * @return 教师名列表
     */
    suspend fun getDistinctTeachers(semester: String): List<String>

    /**
     * 获取所有不重复的教室（用于编辑建议）
     * @param semester 学期标识
     * @return 教室列表
     */
    suspend fun getDistinctLocations(semester: String): List<String>

    /**
     * [v126] 课程名 → 教室并集（checkin-assist-v2 B1）。
     * v121 拆卡后同课程名多卡各带各教室，并集即该课全部教室（多教室课挂同一签到位置的预填/匹配基础）。
     * @param semester 学期标识
     * @return Map<课程名, 教室名集合>；学期无课返回空 Map
     */
    suspend fun getCourseRoomUnion(semester: String): Map<String, Set<String>>
}

/**
 * 登录结果
 */
data class LoginResult(
    val success: Boolean,
    val studentName: String? = null,
    val studentId: String? = null,
    val errorMessage: String? = null
)
