package com.example.course_schedule_for_chd_v002.ui.navigation

/**
 * 导航目的地定义
 * 定义应用的各个屏幕路由
 */
sealed class Screen(val route: String) {
    /**
     * 登录界面
     */
    object Login : Screen("login")

    /**
     * 课程表界面
     * @param semester 学期参数，格式如 "2024-2025-1"
     */
    object Schedule : Screen("schedule/{semester}") {
        const val SEMESTER_ARG = "semester"

        /**
         * 创建带参数的路由
         */
        fun createRoute(semester: String): String = "schedule/$semester"
    }

    /**
     * [Bug2 修复 2026-07-13] 启动无参跳板路由。
     *
     * NavHost startDestination 带路径参数（schedule/{semester}）首次组合时 {semester} 绑不上
     * （getString 返回 null → fallback 到硬编码错学期 2024-2025-1），导致启动进错学期、本地课程查空
     * （看似"数据丢失"，实际数据在 Room 里好好的）。改用无参 schedule_root 作 startDestination，
     * 读 DataStore 真实学期后 navigate 到 schedule/{真实}，规避该坑。
     *
     * 正常 navigate（同步成功、切换学期）时 schedule/{semester} 参数绑定正常，不受影响。
     */
    object ScheduleRoot : Screen("schedule_root")

    /**
     * [v114] 签到辅助界面
     */
    object CheckInAssist : Screen("checkin_assist")
    // [v129] B5 畅课连接页（WebView 登录捕获 token）
    object TronClassConnect : Screen("tronclass_connect")

    /**
     * [v152] E5 使用手册屏（L1 §6.3：静态数据结构，独立路由不进 UiState）。
     */
    object Manual : Screen("manual")

    /** [v195] 课表设置页（dual-table-drawer-onboarding 契约层 §2.7，构建层 S3） */
    object ScheduleSettings : Screen("schedule_settings")

    /** [v210] 考试安排页（探测 / 手动维护 / 考前提醒 / 日历与时钟联动） */
    object Exams : Screen("exams")

    /** [v196] 提醒与日历页（契约层 §2.7，构建层 S3） */
    object RemindersAndCalendar : Screen("reminders_calendar")

    /** [v196] 数据页（契约层 §2.7，构建层 S3） */
    object DataSettings : Screen("data_settings")

    /**
     * [v197] 引导页：首次引导 review=false（有「跳过」）；侧边栏重看 review=true（无「跳过」）
     */
    object Onboarding : Screen("onboarding?review={review}") {
        const val REVIEW_ARG = "review"
        fun createRoute(isReview: Boolean): String = "onboarding?review=$isReview"
    }
}
