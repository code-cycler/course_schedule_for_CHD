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
    // [v152] E1 识别栈实测闸门：QR 拍码/相册识别回填原文（验证屏，非最终 QrSubmitScreen）
    object QrScanTest : Screen("qr_scan_test")

    /**
     * [v152] E5 使用手册屏（L1 §6.3：静态数据结构，独立路由不进 UiState）。
     */
    object Manual : Screen("manual")

    /**
     * [v152] E3 二维码代提交屏（L1 §4 深链契约：`qr_submit/{rollcallId}?courseHint=`，
     * 通知与手动入口共用）。rollcallId 为路径参数必填——无深链 id 场景用 [NONE] 占位，
     * 屏内按 null 处理（一致性警示只对深链 id 生效）；courseHint 为 query 参数可选
     * （navArgument defaultValue ""，Navigation 对 query 值自动 Uri-decode，
     * 调用方用 [createRoute] 统一 Uri.encode）。
     */
    object QrSubmit : Screen("qr_submit/{rollcallId}?courseHint={courseHint}") {
        const val ROLLCALL_ARG = "rollcallId"
        const val COURSE_HINT_ARG = "courseHint"

        /** 无深链 id 的占位字面量（路径参数必填的空值表达） */
        const val NONE = "none"

        fun createRoute(rollcallId: String?, courseHint: String?): String =
            "qr_submit/${rollcallId ?: NONE}?courseHint=${android.net.Uri.encode(courseHint.orEmpty())}"
    }
}
