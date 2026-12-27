package com.example.course_schedule_for_chd_v002.ui.navigation

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.example.course_schedule_for_chd_v002.CourseApplication
import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.domain.model.OnboardingTrigger
import com.example.course_schedule_for_chd_v002.domain.repository.ICourseRepository
import com.example.course_schedule_for_chd_v002.ui.components.CrashReportDialog
import com.example.course_schedule_for_chd_v002.ui.screens.checkinassist.CheckInAssistScreen
import com.example.course_schedule_for_chd_v002.ui.screens.checkinassist.ManualScreen
import com.example.course_schedule_for_chd_v002.ui.screens.checkinassist.TronClassConnectScreen
import com.example.course_schedule_for_chd_v002.ui.screens.exam.ExamScreen
import com.example.course_schedule_for_chd_v002.util.LogExporter
import com.example.course_schedule_for_chd_v002.util.LogExporter.CrashLogSummary
import com.example.course_schedule_for_chd_v002.ui.screens.login.CredentialPromptDialog
import com.example.course_schedule_for_chd_v002.ui.screens.login.LoginViewModel
import com.example.course_schedule_for_chd_v002.ui.screens.login.WebViewScreen
import com.example.course_schedule_for_chd_v002.ui.screens.onboarding.OnboardingScreen
import com.example.course_schedule_for_chd_v002.ui.screens.schedule.ScheduleScreen
import com.example.course_schedule_for_chd_v002.ui.screens.schedule.ScheduleViewModel
import com.example.course_schedule_for_chd_v002.ui.screens.settings.DataSettingsScreen
import com.example.course_schedule_for_chd_v002.ui.screens.settings.RemindersCalendarScreen
import com.example.course_schedule_for_chd_v002.ui.screens.settings.ScheduleSettingsScreen
import com.example.course_schedule_for_chd_v002.ui.screens.schedule.inferCurrentSemester
import com.example.course_schedule_for_chd_v002.ui.screens.schedule.semesterCode
import com.example.course_schedule_for_chd_v002.MainActivity
import com.example.course_schedule_for_chd_v002.util.AppLogger
import com.example.course_schedule_for_chd_v002.util.Constants
import com.example.course_schedule_for_chd_v002.util.CrashHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf
import java.io.File

/**
 * 应用主导航配置
 */
private const val TAG = "AppNavigation"

@Composable
fun AppNavigation(
    navController: NavHostController,
    // [v178] 引导通知的目标页（构建层 S3b）：畅课登录失效提醒点开后第一帧跳到畅课连接页；null = 普通启动
    targetScreen: String? = null,
    // [v183] 跳过之后告诉主界面把目标页清掉：应用已在运行时再点一次通知，才会再触发一次跳转
    onTargetConsumed: () -> Unit = {}
) {
    val repository: ICourseRepository = koinInject()
    val userPreferences: UserPreferences = koinInject()
    // [v197] 在首帧锁住本次启动是否带着通知目标页，避免和 ScheduleRoot 的异步检查竞态
    val hadTargetAtStart = remember { targetScreen != null }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // 崩溃报告弹窗状态
    var showCrashDialog by remember { mutableStateOf(false) }
    var crashSummary by remember { mutableStateOf<CrashLogSummary?>(null) }
    var crashExporting by remember { mutableStateOf(false) }
    var crashExportResult by remember { mutableStateOf<LogExporter.ExportResult?>(null) }

    // [Bug2 修复 2026-07-13] startDestination 固定无参 schedule_root（不再异步算带参路径）。
    // 原 startDestination=schedule/{semester} 首次组合时路径参数 {semester} 绑不上，fallback 到硬编码
    // 2024-2025-1，启动进错学期、本地课程查空（看似"数据丢失"）。读真实学期移到 schedule_root composable。
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            // 崩溃检测
            if (CourseApplication.wasLastSessionCrash()) {
                AppLogger.w(TAG, "[NAV] 检测到上次非正常退出，准备显示崩溃报告")
                crashSummary = LogExporter.getCrashLogSummary(context)
                showCrashDialog = true
            }
        }
    }

    AppLogger.i(TAG, "[NAV] NavHost 初始化，startDestination=${Screen.ScheduleRoot.route}")

    // [v178] 目标页首帧跳转：做法照搬二维码通知。launchSingleTop，已在连接页时不重复压栈
    if (targetScreen == MainActivity.TARGET_TRONCLASS_CONNECT) LaunchedEffect(targetScreen) {
        AppLogger.i(TAG, "[NAV] 目标页导航：畅课连接页")
        navController.navigate(Screen.TronClassConnect.route) { launchSingleTop = true }
        onTargetConsumed()
    }
    // [v210] 目标页首帧跳转：考前提醒通知直达考试安排页
    if (targetScreen == MainActivity.TARGET_EXAMS) LaunchedEffect(targetScreen) {
        AppLogger.i(TAG, "[NAV] 目标页导航：考试安排页")
        navController.navigate(Screen.Exams.route) { launchSingleTop = true }
        onTargetConsumed()
    }

    // 崩溃报告弹窗
    if (showCrashDialog) {
        CrashReportDialog(
            crashSummary = crashSummary,
            isExporting = crashExporting,
            result = crashExportResult,
            onExport = {
                scope.launch(Dispatchers.IO) {
                    crashExporting = true
                    crashExportResult = LogExporter.exportCrashLogs(context)
                    crashExporting = false
                }
            },
            onShare = { file ->
                val shareIntent = LogExporter.shareLogFile(context, file)
                context.startActivity(Intent.createChooser(shareIntent, "分享崩溃日志"))
            },
            onDismiss = {
                showCrashDialog = false
                CrashHandler.deleteCrashStackTrace(context)
                AppLogger.i(TAG, "[NAV] 崩溃报告已关闭")
            }
        )
    }

    NavHost(
        navController = navController,
        startDestination = Screen.ScheduleRoot.route
    ) {
        // [Bug2 修复] 启动跳板：读 DataStore 真实学期后 navigate，规避 startDestination 带路径参数绑不上
        composable(Screen.ScheduleRoot.route) {
            LaunchedEffect(Unit) {
                val (semester, showOnboarding) = withContext(Dispatchers.IO) {
                    // [v113] 冷启动把 WebView cookie 灌进 OkHttp（cookieStore 纯内存重启即丢，
                    // 需在 OkHttp 请求前从持久化的 WebView cookie 同步）
                    runCatching { repository.syncCookiesFromWebView(Constants.EamsUrls.HOME_PAGE, "") }
                    // [v117] 不再回退硬编码 "2024-2025-1"：当前学期 → 最近本地学期 → 日期推断
                    val resolvedSemester = repository.resolveViewSemester()
                    // [v201] 首次引导或老用户版本升级均触发一次动画版引导；通知目标页始终优先
                    val hasSavedSemesters = repository.getAllSemesters().isNotEmpty()
                    val isFirstLaunch = userPreferences.isFirstLaunchOnce()
                    val seenOnboardingVersion = userPreferences.seenOnboardingVersionOnce()
                    val shouldShow = OnboardingTrigger.shouldShow(
                        hasSavedSemesters = hasSavedSemesters,
                        isFirstLaunch = isFirstLaunch,
                        hasTargetScreen = hadTargetAtStart,
                        seenVersion = seenOnboardingVersion,
                    )
                    resolvedSemester to shouldShow
                }
                if (showOnboarding) {
                    AppLogger.i(TAG, "[NAV] ScheduleRoot 判定需要首次引导，跳转 onboarding")
                    navController.navigate(Screen.Onboarding.createRoute(isReview = false)) {
                        popUpTo(Screen.ScheduleRoot.route) { inclusive = true }
                    }
                } else {
                    AppLogger.i(TAG, "[NAV] ScheduleRoot 读到真实学期=$semester，跳转 schedule/$semester")
                    navController.navigate(Screen.Schedule.createRoute(semester)) {
                        popUpTo(Screen.ScheduleRoot.route) { inclusive = true }
                    }
                }
            }
            Box(modifier = Modifier.fillMaxSize()) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
            }
        }

        // [v114] 签到辅助界面
        composable(Screen.CheckInAssist.route) {
            CheckInAssistScreen(
                onBack = { navController.safePopBack(Screen.CheckInAssist.route) },
                onNavigateToConnect = {
                    navController.navigate(Screen.TronClassConnect.route) { launchSingleTop = true }
                },
                // [v152] E5 分区 3 使用手册入口
                onNavigateToManual = {
                    navController.navigate(Screen.Manual.route) { launchSingleTop = true }
                }
            )
        }

        // [v152] E5 使用手册屏（静态分节列表，不进 UiState）
        composable(Screen.Manual.route) {
            ManualScreen(onBack = { navController.safePopBack(Screen.Manual.route) })
        }

        // [v129] B5 畅课连接页（登录捕获 token 供轮询）
        composable(Screen.TronClassConnect.route) {
            TronClassConnectScreen(onBack = { navController.safePopBack(Screen.TronClassConnect.route) })
        }

        // [v210] 考试安排页
        composable(Screen.Exams.route) {
            ExamScreen(
                onBack = { navController.safePopBack(Screen.Exams.route) },
                onNavigateToLogin = {
                    navController.navigate(Screen.Login.route) { launchSingleTop = true }
                }
            )
        }

        // 登录界面
        composable(Screen.Login.route) {
            AppLogger.d(TAG, "=== 进入 Login 屏幕 ===")
            val viewModel: LoginViewModel = koinViewModel()

            LaunchedEffect(Unit) {
                AppLogger.d(TAG, "[v29] 开始监听导航事件")
                viewModel.navigateBackEvent.collect {
                    // 2026-07-13 修正：原硬编码 "2024-2025-1"，同步成功后导航到错学期，
                    // 用户看不到刚同步的课。同步时 saveCurrentSemester 已写真实学期，读偏好拿。
                    // [v117] 目标学期 = 同步后的当前学期（只升不降语义，ADR-0005）；空则最近本地/日期推断。
                    val target = repository.resolveViewSemester()
                    AppLogger.i(TAG, "[NAV] [v29] >>> 收到导航事件，目标学期=$target")
                    navController.navigate(Screen.Schedule.createRoute(target)) {
                        popUpTo(Screen.Login.route) { inclusive = true }
                    }
                    AppLogger.i(TAG, "[NAV] [v29] >>> 导航到 Schedule 完成")
                }
            }

            // [v117] 同步结果反馈 toast（未能识别教务学期 / 教务仍显示旧学期 / Step3.5 结果）。
            // Toast 是系统级，跨导航到 Schedule 仍可见。
            LaunchedEffect(viewModel) {
                viewModel.uiMessage.collect { msg ->
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            }

            // 直接显示 WebView 登录（v47 起改用系统 WebView）
            // [v61] 使用新的回调：CAS 登录成功后同步 Cookie，然后用 OkHttp 获取课表
            // [v164] 课表数据读不到时走另一个回调：不覆盖本地课表，提示重试
            WebViewScreen(
                onLoginSuccess = viewModel::onCasLoginSuccess,
                onTableReadFailed = viewModel::onCourseTableReadFailed
            )

            // [v162] 静默重登的告知与输入框（构建层 S1 乙）：登录成功且课表入库后，没问过就弹，答完再回课表页
            val loginUiState by viewModel.uiState.collectAsStateWithLifecycle()
            CredentialPromptDialog(
                prompt = loginUiState.credentialPrompt,
                onAgree = viewModel::onCredentialNoticeAgreed,
                onDecline = viewModel::onCredentialNoticeDeclined,
                onClose = viewModel::onCredentialInputClosed,
                onSubmit = viewModel::onCredentialSubmitted
            )
        }

        // 课程表界面
        composable(
            route = Screen.Schedule.route,
            arguments = listOf(
                navArgument(Screen.Schedule.SEMESTER_ARG) {
                    type = NavType.StringType
                    // 不设 defaultValue：startDestination 路径与所有 navigate 都显式带 semester，
                    // 避免 defaultValue 覆盖路径参数导致启动进错学期（2026-07-13 日志定位）。
                }
            )
        ) { backStackEntry ->
            val semester = backStackEntry.arguments?.getString(Screen.Schedule.SEMESTER_ARG)
                ?: ""  // [v117] 防御性空回退（正常导航必带参数）；空串降级为空态，不再硬编码 "2024-2025-1"
            AppLogger.i(TAG, "=== 进入 Schedule 屏幕, semester=$semester ===")
            ScheduleScreen(
                semester = semester,
                onNavigateToSemester = { newSemester ->
                    navController.navigate(Screen.Schedule.createRoute(newSemester)) {
                        // [Bug 修复 2026-07-14] 去掉 launchSingleTop + popUpTo 弹出旧 schedule entry：
                        // launchSingleTop 会复用栈顶 backStackEntry，ViewModel scoped to entry 也复用，
                        // semester 构造参数不更新 → 切换学期界面不刷新（课程仍是旧学期的，要退出重进才生效）。
                        // popUpTo inclusive=true 弹出旧 entry，navigate 创建新 entry + 新 ViewModel 重新 loadSchedule。
                        popUpTo(Screen.Schedule.route) { inclusive = true }
                    }
                },
                onLogout = {
                    AppLogger.i(TAG, "[NAV] 登出，返回 Login")
                    navController.navigate(Screen.Login.route) {
                        popUpTo(0) { inclusive = true }
                    }
                },
                onNavigateToLogin = {
                    val currentRoute = navController.currentDestination?.route
                    if (currentRoute != Screen.Login.route) {
                        AppLogger.i(TAG, "[NAV] Schedule -> Login (同步数据)")
                        navController.navigate(Screen.Login.route) {
                            launchSingleTop = true
                        }
                    } else {
                        AppLogger.w(TAG, "[NAV] 已在 Login 页面，跳过导航")
                    }
                },
                onNavigateToCheckInAssist = {
                    navController.navigate(Screen.CheckInAssist.route) { launchSingleTop = true }
                },
                onNavigateToScheduleSettings = {
                    navController.navigate(Screen.ScheduleSettings.route) { launchSingleTop = true }
                },
                onNavigateToExams = {
                    navController.navigate(Screen.Exams.route) { launchSingleTop = true }
                },
                onNavigateToRemindersCalendar = {
                    navController.navigate(Screen.RemindersAndCalendar.route) { launchSingleTop = true }
                },
                onNavigateToDataSettings = {
                    navController.navigate(Screen.DataSettings.route) { launchSingleTop = true }
                },
                onNavigateToOnboarding = {
                    navController.navigate(Screen.Onboarding.createRoute(isReview = true)) { launchSingleTop = true }
                }
            )
        }

        // [v197] 引导页：首次引导标记「已看过」并进入课表页；侧边栏重看只返回，不动标记
        composable(
            route = Screen.Onboarding.route,
            arguments = listOf(
                navArgument(Screen.Onboarding.REVIEW_ARG) {
                    type = NavType.BoolType
                    defaultValue = false
                }
            )
        ) { backStackEntry ->
            val isReview = backStackEntry.arguments?.getBoolean(Screen.Onboarding.REVIEW_ARG) ?: false
            OnboardingScreen(
                isReview = isReview,
                onFinish = {
                    if (isReview) {
                        navController.safePopBack(Screen.Onboarding.route)
                    } else {
                        scope.launch {
                            userPreferences.markAsNotFirstLaunch()
                            val semester = withContext(Dispatchers.IO) { repository.resolveViewSemester() }
                            navController.navigate(Screen.Schedule.createRoute(semester)) {
                                popUpTo(Screen.Onboarding.route) { inclusive = true }
                            }
                        }
                    }
                }
            )
        }

        // [v195] 课表设置页：复用当前 Schedule 路由里的同一份 ScheduleViewModel
        composable(Screen.ScheduleSettings.route) { backStackEntry ->
            val scheduleEntry = remember(backStackEntry) {
                runCatching { navController.getBackStackEntry(Screen.Schedule.route) }.getOrNull()
            }
            if (scheduleEntry != null) {
                val semester = scheduleEntry.arguments?.getString(Screen.Schedule.SEMESTER_ARG) ?: ""
                val scheduleViewModel: ScheduleViewModel = koinViewModel(
                    viewModelStoreOwner = scheduleEntry,
                    parameters = { parametersOf(semester) }
                )
                ScheduleSettingsScreen(
                    semester = semester,
                    viewModel = scheduleViewModel,
                    onNavigateToSemester = { newSemester ->
                        navController.navigate(Screen.Schedule.createRoute(newSemester)) {
                            popUpTo(Screen.Schedule.route) { inclusive = true }
                        }
                    },
                    onNavigateToWebLogin = {
                        navController.navigate(Screen.Login.route) { launchSingleTop = true }
                    },
                    onBack = { navController.safePopBack(Screen.ScheduleSettings.route) }
                )
            } else {
                LaunchedEffect(Unit) { navController.safePopBackOrGoRoot(Screen.ScheduleSettings.route) }
            }
        }

        // [v196] 提醒与日历页：复用当前 Schedule 路由里的同一份 ScheduleViewModel
        composable(Screen.RemindersAndCalendar.route) { backStackEntry ->
            val scheduleEntry = remember(backStackEntry) {
                runCatching { navController.getBackStackEntry(Screen.Schedule.route) }.getOrNull()
            }
            if (scheduleEntry != null) {
                val semester = scheduleEntry.arguments?.getString(Screen.Schedule.SEMESTER_ARG) ?: ""
                val scheduleViewModel: ScheduleViewModel = koinViewModel(
                    viewModelStoreOwner = scheduleEntry,
                    parameters = { parametersOf(semester) }
                )
                RemindersCalendarScreen(
                    viewModel = scheduleViewModel,
                    onBack = { navController.safePopBack(Screen.RemindersAndCalendar.route) }
                )
            } else {
                LaunchedEffect(Unit) { navController.safePopBackOrGoRoot(Screen.RemindersAndCalendar.route) }
            }
        }

        // [v196] 数据页：复用当前 Schedule 路由里的同一份 ScheduleViewModel
        composable(Screen.DataSettings.route) { backStackEntry ->
            val scheduleEntry = remember(backStackEntry) {
                runCatching { navController.getBackStackEntry(Screen.Schedule.route) }.getOrNull()
            }
            if (scheduleEntry != null) {
                val semester = scheduleEntry.arguments?.getString(Screen.Schedule.SEMESTER_ARG) ?: ""
                val scheduleViewModel: ScheduleViewModel = koinViewModel(
                    viewModelStoreOwner = scheduleEntry,
                    parameters = { parametersOf(semester) }
                )
                DataSettingsScreen(
                    semester = semester,
                    viewModel = scheduleViewModel,
                    onBack = { navController.safePopBack(Screen.DataSettings.route) }
                )
            } else {
                LaunchedEffect(Unit) { navController.safePopBackOrGoRoot(Screen.DataSettings.route) }
            }
        }
    }
}

/**
 * [v212] 安全返回：仅当当前位于预期路由且存在上一页时才弹出，
 * 防止连点返回或在退出动画期间把底部根页面（Schedule）弹空导致黑屏。
 */
internal fun shouldSafePop(
    currentRoute: String?,
    expectedRoute: String,
    hasPreviousEntry: Boolean
): Boolean = currentRoute == expectedRoute && hasPreviousEntry

private fun NavHostController.safePopBack(expectedRoute: String) {
    if (shouldSafePop(currentDestination?.route, expectedRoute, previousBackStackEntry != null)) {
        popBackStack()
    }
}

private fun NavHostController.safePopBackOrGoRoot(expectedRoute: String) {
    if (shouldSafePop(currentDestination?.route, expectedRoute, previousBackStackEntry != null)) {
        popBackStack()
    } else {
        navigate(Screen.ScheduleRoot.route) {
            popUpTo(0) { inclusive = true }
            launchSingleTop = true
        }
    }
}

/**
 * [v117] 解析「当前应展示的学期」：DataStore currentSemester → 本地最近入库学期（按单调编码）→
 * 日期推断学期。替代 AppNavigation 曾 3 处的硬编码 "2024-2025-1" 回退（D6，ADR-0005）。
 */
private suspend fun ICourseRepository.resolveViewSemester(): String {
    getCurrentSemester()?.takeIf { it.isNotBlank() }?.let { return it }
    return getAllSemesters()
        .mapNotNull { s -> semesterCode(s)?.let { it to s } }
        .maxByOrNull { it.first }?.second
        ?: run {
            val now = java.time.LocalDate.now()
            inferCurrentSemester(now.year, now.monthValue, now.dayOfMonth)
        }
}
