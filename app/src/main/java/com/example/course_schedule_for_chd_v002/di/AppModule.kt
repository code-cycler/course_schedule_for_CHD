package com.example.course_schedule_for_chd_v002.di

import com.example.course_schedule_for_chd_v002.data.local.exam.ExamStore
import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.local.security.CredentialStore
import com.example.course_schedule_for_chd_v002.data.local.security.LoginStateWriteBack
import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore
import com.example.course_schedule_for_chd_v002.data.remote.api.ExamPageProbe
import com.example.course_schedule_for_chd_v002.data.remote.parser.ScheduleHtmlParser
import com.example.course_schedule_for_chd_v002.data.repository.CheckInLocationRepositoryImpl
import com.example.course_schedule_for_chd_v002.data.repository.CourseRepositoryImpl
import com.example.course_schedule_for_chd_v002.data.repository.HeadlessFullSyncCoordinator
import com.example.course_schedule_for_chd_v002.data.repository.SilentReloginEnrollment
import com.example.course_schedule_for_chd_v002.data.repository.SilentReloginCoordinator
import com.example.course_schedule_for_chd_v002.service.checkin.TronClassExpiryAlerter
import com.example.course_schedule_for_chd_v002.service.checkin.polling.PreClassSelfCheck
import com.example.course_schedule_for_chd_v002.service.checkin.polling.PollingRelauncher
import com.example.course_schedule_for_chd_v002.service.checkin.polling.TronClassOrgResolver
import com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TronClassReconnector
import com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TicketExchange
import com.example.course_schedule_for_chd_v002.service.checkin.reconnect.CoordinatorReloginGate
import com.example.course_schedule_for_chd_v002.service.checkin.reconnect.NetworkGate
import com.example.course_schedule_for_chd_v002.service.checkin.reconnect.ReloginGate
import com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TronClassTicketClient
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import com.example.course_schedule_for_chd_v002.data.remote.api.EamsApi
import com.example.course_schedule_for_chd_v002.domain.repository.ICheckInLocationRepository
import com.example.course_schedule_for_chd_v002.domain.repository.ICourseRepository
import com.example.course_schedule_for_chd_v002.service.calendar.CalendarSyncService
import com.example.course_schedule_for_chd_v002.service.checkin.CheckInTriggerCoordinator
import com.example.course_schedule_for_chd_v002.service.checkin.NlsHealthMonitor
import com.example.course_schedule_for_chd_v002.service.checkin.polling.TronClassPoller
import com.example.course_schedule_for_chd_v002.ui.screens.checkinassist.CheckInAssistViewModel
import com.example.course_schedule_for_chd_v002.ui.screens.checkinassist.TronClassConnectViewModel
import com.example.course_schedule_for_chd_v002.ui.screens.exam.ExamViewModel
import com.example.course_schedule_for_chd_v002.ui.screens.login.LoginViewModel
import com.example.course_schedule_for_chd_v002.ui.screens.schedule.ScheduleViewModel
import org.koin.android.ext.koin.androidContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.runBlocking
import org.koin.androidx.viewmodel.dsl.viewModel
import org.koin.core.qualifier.named
import org.koin.dsl.module
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * 应用级 Koin 模块
 * 提供 Repository、UseCase、ViewModel 等业务逻辑相关的依赖注入配置
 */
val appModule = module {
    // 用户偏好设置
    single { UserPreferences(androidContext()) }

    // HTML 解析器
    single { ScheduleHtmlParser() }

    // 日历同步服务
    single { CalendarSyncService(androidContext()) }

    // [v123] 协程调度器（named）：ViewModel/Repository 注入，单测可换 TestDispatcher（L2-build B 批契约）
    single<CoroutineDispatcher>(named("default")) { Dispatchers.Default }
    single<CoroutineDispatcher>(named("io")) { Dispatchers.IO }

    // Repository
    single<ICourseRepository> {
        CourseRepositoryImpl(
            eamsApi = get(),
            cookieManager = get(),
            htmlParser = get(),
            userPreferences = get(),
            courseDao = get(),
            reloginCoordinator = get(),
            ioDispatcher = get(named("io"))
        )
    }

    // [v114] 签到位置 Repository
    single<ICheckInLocationRepository> { CheckInLocationRepositoryImpl(get()) }

    // [v114] 签到触发协调器（UI 模拟触发 + 后台通知监听共用）
    single { CheckInTriggerCoordinator(get(), get(), get(), get()) }

    // [v126] NLS 健康监控（心跳 / 疑似未绑判定 / requestRebind / 冷启动检查）
    single {
        NlsHealthMonitor(
            appContext = androidContext(),
            userPreferences = get()
        )
    }

    // [v129] B5 轮询器（baseUrl/token 从 DataStore 惰性读取，连接页更新后即生效）
    single {
        val prefs = get<com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences>()
        TronClassPoller(
            baseUrl = { runBlocking { prefs.tronClassBaseUrl.firstOrNull() } },
            token = { runBlocking { prefs.tronClassToken.firstOrNull() } }
        )
    }

    // [v148] v4 D1 监听探针（L1 §2.1：发现 rollcall 三连只读探针，fire-and-forget 纯观察；
    // 单例 = 去重表随进程存活，服务重启不清零——「生命周期一轮」以进程为界）
    // [v152] E3 接线：ProbeSampleStore 采集点注入（各请求完成处 append，L1 §5.5）
    single {
        val prefs = get<com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences>()
        com.example.course_schedule_for_chd_v002.service.checkin.polling.RollcallProbe(
            baseUrl = { runBlocking { prefs.tronClassBaseUrl.firstOrNull() } },
            token = { runBlocking { prefs.tronClassToken.firstOrNull() } },
            sampleStore = get()
        )
    }

    // [v139] C4 自动签到引擎（依赖函数注入组装 Android 侧；位置闸复用 Coordinator 单源逻辑）
    single {
        val prefs = get<com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences>()
        val coordinator = get<CheckInTriggerCoordinator>()
        com.example.course_schedule_for_chd_v002.service.checkin.auto.AutoCheckInEngine(
            baseUrl = { runBlocking { prefs.tronClassBaseUrl.firstOrNull() } },
            token = { runBlocking { prefs.tronClassToken.firstOrNull() } },
            autoSubmitEnabled = { prefs.autoSubmitEnabled.first() },
            deviceIdProvider = { prefs.getOrCreateCheckInDeviceId() },
            locationResolver = { hint ->
                val outcome = coordinator.resolveLocationFor(hint)
                com.example.course_schedule_for_chd_v002.service.checkin.auto.AutoCheckInEngine.LocationResolution(
                    outcome.courseHint, outcome.selection, outcome.matchBasis
                )
            }
        )
    }

    // [v152] E2 探针结构化样本存储（JSONL 环形 cap 100；采集点接线留 E3）
    single {
        com.example.course_schedule_for_chd_v002.service.checkin.polling.ProbeSampleStore(
            file = java.io.File(androidContext().filesDir, "probe_samples.jsonl")
        )
    }

    // [v152] E2 签到历史仓库（单一写入口 record()；四处写入点接线留 E3/E4）
    single { com.example.course_schedule_for_chd_v002.data.repository.CheckInHistoryRepository(get()) }

    // [v159] 静默同步命中率留痕（契约层 §2.2）：应用私有目录 silent_sync_trace/，每行五个固定字段
    single { SyncTraceStore(dir = java.io.File(androidContext().filesDir, SyncTraceStore.DIR_NAME)) }

    // [v162] 静默重登采集（构建层 S1 乙）：凭据存储（系统密钥库加解密）与「校验通过才保存」的采集流程
    single { CredentialStore(preferences = get<UserPreferences>()) }
    single {
        // [v177] 采集保存成功后取一次教务的内部学生编号记下来，网页登录成功后拿它比对是不是换了账号（构建层 S3a）
        val eamsApi = get<EamsApi>()
        SilentReloginEnrollment(
            loginFlow = get(),
            credentialStore = get(),
            preferences = get(),
            studentIdProvider = { eamsApi.getStudentId().getOrNull()?.toString() },
        )
    }

    // [v173] 静默重登协调器（构建层 S3a）：登录态回写（主线程写网页控件那份并立即落盘）与协调器本体
    single {
        LoginStateWriteBack(
            cookieManager = get(),
            setCookie = { url, value -> android.webkit.CookieManager.getInstance().setCookie(url, value) },
            flush = { android.webkit.CookieManager.getInstance().flush() },
        )
    }
    single {
        SilentReloginCoordinator(
            loginFlow = get(), eamsApi = get(), credentialStore = get(), preferences = get(), writeBack = get()
        )
    }

    // [v210] 考试私有 JSON 存储与真机只读探测器（零 Room 迁移）
    single {
        ExamStore(file = java.io.File(java.io.File(androidContext().filesDir, ExamStore.DIR_NAME), ExamStore.FILE_NAME))
    }
    single {
        ExamPageProbe(
            client = get(),
            cookieManager = get(),
            reloginCoordinator = get(),
            outputDir = java.io.File(androidContext().filesDir, ExamPageProbe.DIR_NAME)
        )
    }

    // [v202] 保存统一认证账密后自动连接畅课（应用级协程，页面返回不中断）
    single {
        val reconnector = get<TronClassReconnector>()
        com.example.course_schedule_for_chd_v002.data.repository.UnifiedAuthAutoLinker(
            reconnectTronClass = { reconnector.reconnect() }
        )
    }

    // [v204] 早课起床闹钟重排入口（应用级协程）
    val alarmRescheduleScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
    )

    // [v210] 纯接口全链路同步协调器（课表 + 时间线 + 回写 Cookie + 重排闹钟 + 同步考试 + 畅课自动连接）
    single {
        val appContext = androidContext()
        val repo = get<ICourseRepository>()
        val prefs = get<UserPreferences>()
        val reconnector = get<TronClassReconnector>()
        val examStore = get<ExamStore>()
        HeadlessFullSyncCoordinator(
            repository = repo,
            userPreferences = prefs,
            writeBack = get(),
            reconnectTronClass = { reconnector.reconnect() },
            examStore = examStore,
            onExamsUpdated = {
                alarmRescheduleScope.launch {
                    com.example.course_schedule_for_chd_v002.service.exam.ExamReminderScheduler
                        .rescheduleAll(appContext, examStore.getAll(), prefs.getExamReminderSettingsOnce())
                }
            },
            onScheduleUpdated = {
                alarmRescheduleScope.launch {
                    com.example.course_schedule_for_chd_v002.service.alarm.MorningAlarmScheduler
                        .rescheduleFromLocal(appContext, repo, prefs)
                }
            }
        )
    }

    // ViewModels
    viewModel {
        val autoLinker = get<com.example.course_schedule_for_chd_v002.data.repository.UnifiedAuthAutoLinker>()
        val appContext = androidContext()
        val repo = get<ICourseRepository>()
        val prefs = get<UserPreferences>()
        LoginViewModel(
            repository = repo,
            userPreferences = prefs,
            enrollment = get(),
            onUnifiedAuthSaved = { autoLinker.onCredentialsSaved() },
            onScheduleUpdated = {
                alarmRescheduleScope.launch {
                    com.example.course_schedule_for_chd_v002.service.alarm.MorningAlarmScheduler
                        .rescheduleFromLocal(appContext, repo, prefs)
                }
            },
        )
    }
    // [v178] 畅课登录失效提醒（同一次失效只发一次）
    single { TronClassExpiryAlerter(prefs = get()) }
    // [v180] 自动重连（构建层 S3c）：换票客户端、执行器、对静默重登的两个用法、有网判定
    // 按接口登记：执行器只认「换一次票」，单测才能换成假的
    single<TicketExchange> {
        TronClassTicketClient(
            tronClassBaseUrl = { get<UserPreferences>().tronClassBaseUrl.firstOrNull() },
            // [v210] 优先从内存 OkHttp CookieManager 读统一认证域登录态（全程可不碰网页控件）；缺失时才回退网页控件
            readCasCookies = {
                get<com.example.course_schedule_for_chd_v002.data.remote.client.CookieManager>()
                    .getCookieHeaderForHost(TronClassTicketClient.CAS_HOST)
                    ?: withContext(Dispatchers.Main) {
                        android.webkit.CookieManager.getInstance()
                            .getCookie(TronClassTicketClient.CAS_LOGIN_URL)
                            ?.takeIf { it.isNotBlank() }
                    }
            },
            // 身份服务域以组织查询为准（构建层 S3c 换票客户端第 3 条）。组织查询是阻塞调用，交给客户端的帮助函数：等满 5 秒就不再等
            lookupIdentityAddress = {
                TronClassTicketClient.identityAddressFromOrg(
                    resolve = { TronClassOrgResolver.resolve(client = OkHttpClient(), keywords = "长安大学")?.authServerUrl },
                )
            },
        )
    }
    single<ReloginGate> { CoordinatorReloginGate(get()) }
    single {
        NetworkGate {
            val manager = androidContext().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val network = manager?.activeNetwork
            network != null && manager.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        }
    }
    single {
        val appContext = androidContext()
        TronClassReconnector(
            client = get(),
            relogin = get(),
            prefs = get(),
            lookupBaseUrl = { TronClassOrgResolver.resolve(client = OkHttpClient(), keywords = "长安大学")?.apiUrl },
            pollOnce = { get<TronClassPoller>().pollOnce() },
            traceStore = get(),
            alerter = get(),
            network = get(),
            // 吐司要在主线程弹
            onReconnected = {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    android.widget.Toast.makeText(appContext, TronClassReconnector.TOAST_TEXT, android.widget.Toast.LENGTH_SHORT).show()
                }
            },
        )
    }
    // [v178] 课前预热先自检：复用单次轮询；域名没配置时查学校域名
    single {
        PreClassSelfCheck(
            prefs = get(),
            pollOnce = { get<TronClassPoller>().pollOnce() },
            lookupBaseUrl = { TronClassOrgResolver.resolve(client = OkHttpClient(), keywords = "长安大学")?.apiUrl },
            reconnector = get(),
            traceStore = get(),
        )
    }
    // [v178] 重连闭环：连接页连接成功后拉起轮询、排保活、重置已提醒
    single { PollingRelauncher(appContext = androidContext(), prefs = get(), alerter = get()) }

    // [v129] B5 畅课连接页；[v202] 接入已保存统一认证账密的自动连接
    viewModel {
        val prefs = get<UserPreferences>()
        val reconnector = get<TronClassReconnector>()
        TronClassConnectViewModel(
            prefs = prefs,
            relauncher = get(),
            hasSavedUnifiedAuth = {
                prefs.getSilentReloginEnabledOnce() && !prefs.getPasswordCipher().isNullOrBlank()
            },
            autoReconnect = { reconnector.reconnect() },
        )
    }
    viewModel { params ->
        val autoLinker = get<com.example.course_schedule_for_chd_v002.data.repository.UnifiedAuthAutoLinker>()
        val appContext = androidContext()
        val repo = get<ICourseRepository>()
        val prefs = get<UserPreferences>()
        val cookieManager = get<com.example.course_schedule_for_chd_v002.data.remote.client.CookieManager>()
        ScheduleViewModel(
            repository = repo,
            userPreferences = prefs,
            semester = params.get(),
            calendarSyncService = get(),
            traceStore = get(),
            enrollment = get(),
            onUnifiedAuthSaved = { autoLinker.onCredentialsSaved() },
            onMorningAlarmChanged = {
                alarmRescheduleScope.launch {
                    com.example.course_schedule_for_chd_v002.service.alarm.MorningAlarmScheduler
                        .rescheduleFromLocal(appContext, repo, prefs)
                }
            },
            onClearSessionSideEffects = {
                runCatching {
                    com.example.course_schedule_for_chd_v002.service.checkin.polling.PollingService.stop(appContext)
                }
                runCatching {
                    com.example.course_schedule_for_chd_v002.service.checkin.polling.PollingKeepAlive.cancel(appContext)
                }
                runCatching { cookieManager.clearAll() }
                runCatching {
                    val webCookie = android.webkit.CookieManager.getInstance()
                    webCookie.removeAllCookies(null)
                    webCookie.flush()
                }
            },
            headlessSyncCoordinator = get(),
            examStore = get(),
            defaultDispatcher = get(named("default")),
            ioDispatcher = get(named("io"))
        )
    }

    // [v210] 考试安排 ViewModel
    viewModel {
        ExamViewModel(
            appContext = androidContext(),
            repository = get(),
            examStore = get(),
            userPreferences = get(),
            examPageProbe = get(),
            calendarSyncService = get()
        )
    }

    // [v114] 签到辅助 ViewModel（[v152] E3 历史仓库 + [v152] E4 探针样本 store：导出链 probeSamples 节）
    viewModel { CheckInAssistViewModel(get(), get(), get(), get(), get(), get(), get(), get(), get()) }
}
