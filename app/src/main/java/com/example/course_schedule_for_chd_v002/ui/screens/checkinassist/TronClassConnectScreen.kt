package com.example.course_schedule_for_chd_v002.ui.screens.checkinassist

import android.annotation.SuppressLint
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.local.security.CredentialStoreException
import com.example.course_schedule_for_chd_v002.service.checkin.polling.TronClassOrgResolver
import com.example.course_schedule_for_chd_v002.service.checkin.polling.TronClassPoller
import com.example.course_schedule_for_chd_v002.service.checkin.polling.PollingRelauncher
import com.example.course_schedule_for_chd_v002.service.checkin.polling.TronClassPollResult
import com.example.course_schedule_for_chd_v002.service.checkin.polling.selfTestText
import com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TronClassReconnector
import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore.ReconnectResult
import com.example.course_schedule_for_chd_v002.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/**
 * [v129] B5 畅课连接 ViewModel：org 域名解析 + token 捕获落盘。
 * token 读取方式依据 B5-trpc-api-research.md：畅课 Web 登录态存 `localStorage["token"]`。
 * [v136] C1（L2 §C1 要点②）：捕获即自动「测试连接」自检（L1 §2.5）——2026-10-27 实证
 * token 从未成功落库（假设 C 故障），自检把「连没连上」从沉默变为即时可见。
 *
 * [v178] 重连闭环（构建层 S3b；契约层 §2.3「重连闭环」）：连接后的自检通过且轮询开关开着，
 * 就立即拉起轮询、确认保活任务在排、重置「失效已提醒」。由人在开工面板选定「自检通过才拉起」。
 */
class TronClassConnectViewModel(
    private val prefs: UserPreferences,
    private val relauncher: PollingRelauncher,
    /** [v178] 连接后的检查请求。平时用一次性的轮询器；单测换成不联网的替身 */
    private val selfTestPoll: suspend (baseUrl: String, credential: String) -> TronClassPollResult =
        { baseUrl, credential ->
            withContext(Dispatchers.IO) { TronClassPoller(baseUrl = { baseUrl }, token = { credential }).pollOnce() }
        },
    /** [v202] 是否已保存学校统一认证账号，有则进入本页优先自动连接畅课 */
    private val hasSavedUnifiedAuth: (suspend () -> Boolean)? = null,
    /** [v202] 复用自动重连链路，用已保存的学校账号直连畅课 */
    private val autoReconnect: (suspend () -> TronClassReconnector.Outcome)? = null,
    /** [v202] 学校畅课地址查询（默认联网，单测可换成替身避免泄露后台协程） */
    private val orgLookup: suspend (String) -> TronClassOrgResolver.OrgInfo? = { keywords ->
        withContext(Dispatchers.IO) {
            runCatching { TronClassOrgResolver.resolve(OkHttpClient(), keywords) }.getOrNull()
        }
    },
) : ViewModel() {

    private val _uiState = MutableStateFlow(TronClassConnectUiState())
    val uiState: StateFlow<TronClassConnectUiState> = _uiState.asStateFlow()

    /** 已保存的连接（回显用）；未连接且已保存学校账号时先尝试自动连接 */
    init {
        viewModelScope.launch {
            val token = prefs.tronClassToken.first()
            if (!token.isNullOrBlank()) {
                _uiState.value = TronClassConnectUiState(
                    baseUrl = prefs.tronClassBaseUrl.first().orEmpty(),
                    stage = ConnectStage.Connected,
                    connectedAt = prefs.tronClassConnectedAt.first()
                )
            } else if (hasSavedUnifiedAuth?.invoke() == true && autoReconnect != null) {
                autoConnectWithSavedAccount()
            } else {
                resolveOrg()
            }
        }
    }

    /** [v202] 用已保存的学校统一认证账号自动连接畅课；失败则平滑回退网页登录 */
    fun autoConnectWithSavedAccount() {
        val reconnect = autoReconnect ?: run {
            resolveOrg()
            return
        }
        _uiState.value = _uiState.value.copy(
            stage = ConnectStage.ResolvingOrg,
            isAutoConnecting = true,
            canAutoConnect = true,
            autoConnectMessage = null
        )
        viewModelScope.launch {
            when (val outcome = reconnect()) {
                TronClassReconnector.Outcome.Success -> {
                    _uiState.value = TronClassConnectUiState(
                        baseUrl = prefs.tronClassBaseUrl.first().orEmpty(),
                        stage = ConnectStage.Connected,
                        connectedAt = prefs.tronClassConnectedAt.first(),
                        selfTest = "✅ 已用保存的学校账号自动连接畅课",
                        canAutoConnect = true,
                        isAutoConnecting = false
                    )
                    relauncher.onReconnected(selfTestPassed = true)
                }
                is TronClassReconnector.Outcome.Failed -> {
                    val hint = when (outcome.reason) {
                        ReconnectResult.OFFLINE -> "当前没有网络，联网后可再试，或在下方网页登录"
                        ReconnectResult.CAS_UNRECOVERABLE -> "可能需要输入验证码或重新确认密码，请在下方网页登录"
                        else -> "自动连接没成功，可在下方网页登录畅课"
                    }
                    _uiState.value = _uiState.value.copy(
                        isAutoConnecting = false,
                        canAutoConnect = true,
                        autoConnectMessage = hint
                    )
                    resolveOrg(keepAutoConnectState = true)
                }
            }
        }
    }

    /** org 接口查 CHD 租户 apiUrl（失败可手输） */
    fun resolveOrg(keywords: String = "长安大学", keepAutoConnectState: Boolean = false) {
        val prev = _uiState.value
        _uiState.value = prev.copy(
            stage = ConnectStage.ResolvingOrg,
            canAutoConnect = if (keepAutoConnectState) prev.canAutoConnect else false,
            autoConnectMessage = if (keepAutoConnectState) prev.autoConnectMessage else null,
            isAutoConnecting = false
        )
        viewModelScope.launch {
            val org = orgLookup(keywords)
            val current = _uiState.value
            if (org?.apiUrl != null) {
                _uiState.value = TronClassConnectUiState(
                    baseUrl = org.apiUrl!!,
                    stage = ConnectStage.WaitingLogin,
                    orgName = org.orgName,
                    canAutoConnect = current.canAutoConnect,
                    autoConnectMessage = current.autoConnectMessage
                )
            } else {
                _uiState.value = TronClassConnectUiState(
                    stage = ConnectStage.ManualInput,
                    canAutoConnect = current.canAutoConnect,
                    autoConnectMessage = current.autoConnectMessage
                )
            }
        }
    }

    /** 手输域名加载 */
    fun loadManual(url: String) {
        val normalized = url.trim().let { if (it.startsWith("http")) it else "https://$it" }
        _uiState.value = TronClassConnectUiState(baseUrl = normalized, stage = ConnectStage.WaitingLogin)
    }

    /**
     * WebView 注入回调：捕获到登录信号 → 抓 CookieManager 全串（含 httpOnly session）→ 落库 → 自检。
     * [v137] 实测改写：本部署 /api 鉴权 = httpOnly `session` cookie（curl 实证），JS 读不到它，
     * 只能由 App 侧 CookieManager.getCookie 抓取；信号（localStorage.token / cookie.role_token）
     * 仅用于判断「已登录」，凭据一律取 CookieManager 全串，退化时用信号值兜底。
     */
    fun onTokenCaptured(signalToken: String, originUrl: String) {
        AppLogger.i(TAG, "[v137] onTokenCaptured 进入 thread=${Thread.currentThread().name} len=${signalToken.length}")
        viewModelScope.launch {
            AppLogger.i(TAG, "[v137] launch 体开始")
            val origin = originOf(originUrl)
            // Main 线程抓 CookieManager（httpOnly cookie 只有 App API 拿得到；JS/document.cookie 不可见）
            val cookieCredential = runCatching {
                android.webkit.CookieManager.getInstance().getCookie(origin)
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: signalToken
            AppLogger.i(TAG, "[v137] 凭据就绪（来源=${if (cookieCredential !== signalToken) "CookieManager全串" else "信号值兜底"}，长度 ${cookieCredential.length}）")
            try {
                prefs.saveTronClassConnection(cookieCredential, origin)
            } catch (e: CredentialStoreException) {
                AppLogger.w(TAG, "[v202] 保存畅课登录态加密失败")
                _uiState.value = _uiState.value.copy(
                    autoConnectMessage = "无法安全保存畅课登录状态，请重试"
                )
                return@launch
            }
            AppLogger.i(TAG, "[v137] 落库完成")
            val base = _uiState.value.baseUrl.ifBlank { origin }
            _uiState.value = _uiState.value.copy(
                stage = ConnectStage.Connected,
                connectedAt = System.currentTimeMillis(),
                selfTest = "正在检查连接…"
            )
            // [v136] 捕获即自检：真实请求一次 rollcalls 端点，凭据是否可用即时可见
            val credential = cookieCredential
            val result = selfTestPoll(base, credential)
            AppLogger.i(TAG, "[v136] 连接自检: $result")
            _uiState.value = _uiState.value.copy(selfTest = result.selfTestText())
            // [v178] 重连闭环：自检通过才算连接成功
            relauncher.onReconnected(
                selfTestPassed = result is TronClassPollResult.NoActiveCheckIn || result is TronClassPollResult.FoundCheckIn
            )
        }
    }

    /** href → scheme://host（CookieManager.getCookie 的合法入参） */
    private fun originOf(href: String): String = runCatching {
        val u = java.net.URI(href)
        "${u.scheme}://${u.host}"
    }.getOrDefault(href)

    /** [v136] 手动「重新自检」（Connected 阶段）与自动自检共用文案 */
    fun rerunSelfTest() {
        viewModelScope.launch {
            val token = prefs.tronClassToken.first()
            val base = _uiState.value.baseUrl.ifBlank { prefs.tronClassBaseUrl.first().orEmpty() }
            if (token.isNullOrBlank()) {
                _uiState.value = _uiState.value.copy(selfTest = "⚠ 还没有保存畅课登录状态，请重新连接")
                return@launch
            }
            _uiState.value = _uiState.value.copy(selfTest = "正在检查连接…")
            val result = selfTestPoll(base, token)
            AppLogger.i(TAG, "[v136] 手动自检: $result")
            _uiState.value = _uiState.value.copy(selfTest = result.selfTestText())
        }
    }

    fun disconnect() {
        viewModelScope.launch {
            prefs.clearTronClassConnection()
            _uiState.value = TronClassConnectUiState(stage = ConnectStage.ManualInput)
        }
    }

    companion object {
        private const val TAG = "TronClassConnect"
    }
}

data class TronClassConnectUiState(
    val baseUrl: String = "",
    val stage: ConnectStage = ConnectStage.ResolvingOrg,
    val orgName: String? = null,
    val connectedAt: Long = 0L,
    /** [v136] 连接检查结果（null = 尚未检查）；文案由 selfTestText 生成 */
    val selfTest: String? = null,
    /** [v202] 是否存在已保存的学校统一认证账号，可一键自动连接 */
    val canAutoConnect: Boolean = false,
    /** [v202] 是否正在用已保存账号自动连接 */
    val isAutoConnecting: Boolean = false,
    /** [v202] 自动连接未完成时的白话提示 */
    val autoConnectMessage: String? = null
)

enum class ConnectStage { ResolvingOrg, ManualInput, WaitingLogin, Connected }

/**
 * [v129] B5 畅课连接页：WebView 打开学校租户畅课 Web（学校 CAS 登录，与教务同源），
 * 登录完成后注入 JS 读 `localStorage.getItem("token")` 捕获登录态存 DataStore。
 * [v136] C1：① 手动「我已登录，尝试读取」兜底按钮（L1 §2.5 信号③）② 捕获即自检。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TronClassConnectScreen(
    onBack: () -> Unit,
    viewModel: TronClassConnectViewModel = org.koin.androidx.compose.koinViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // [v136] 手动读取触发器：按钮每点一次 +1，WebView 侧 LaunchedEffect 响应
    var manualReadTrigger by remember { mutableIntStateOf(0) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("连接畅课账号") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
        ) {
            when (state.stage) {
                ConnectStage.ResolvingOrg -> {
                    Text(
                        if (state.isAutoConnecting) "正在用已保存的学校账号自动连接畅课…"
                        else "正在查找长安大学畅课地址…"
                    )
                }
                ConnectStage.ManualInput -> {
                    state.autoConnectMessage?.let { hint ->
                        Text(
                            hint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                    if (state.canAutoConnect) {
                        Button(
                            onClick = viewModel::autoConnectWithSavedAccount,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("用已保存的学校账号再试一次")
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    Text(
                        "暂时没找到学校畅课地址，请手动填写网址（通常以 .tronclass.com.cn 结尾）",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(8.dp))
                    var url by remember { mutableStateOf("") }
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { Text("畅课网址") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = { viewModel.loadManual(url) }, modifier = Modifier.fillMaxWidth()) {
                        Text("打开并登录")
                    }
                }
                ConnectStage.WaitingLogin -> {
                    state.autoConnectMessage?.let { hint ->
                        Text(
                            hint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                    if (state.canAutoConnect) {
                        Button(
                            onClick = viewModel::autoConnectWithSavedAccount,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("用已保存的学校账号一键连接")
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    Text(
                        "在下方用学校统一认证登录畅课，登录后会自动连接并检查是否可用。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(8.dp))
                    // [v136] 手动兜底按钮
                    OutlinedButton(
                        onClick = { manualReadTrigger++ },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("我已登录，立即连接")
                    }
                    Spacer(Modifier.height(8.dp))
                    TokenCaptureWebView(
                        baseUrl = state.baseUrl,
                        manualReadTrigger = manualReadTrigger,
                        onTokenCaptured = viewModel::onTokenCaptured
                    )
                }
                ConnectStage.Connected -> {
                    val timeText = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
                        .format(java.util.Date(state.connectedAt))
                    // [v136] 自动返回等检查出结果（或 10s 超时）后再延迟 2.5s——结果必须给用户看到
                    LaunchedEffect(state.selfTest) {
                        val pending = state.selfTest == null || state.selfTest == "正在检查连接…"
                        kotlinx.coroutines.delay(if (pending) 10_000 else 2_500)
                        onBack()
                    }
                    Text(
                        "✅ 畅课已连接（$timeText）。",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        state.selfTest ?: "（还没检查连接）",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onBack, modifier = Modifier.weight(1f)) { Text("返回签到辅助") }
                        TextButton(onClick = viewModel::rerunSelfTest, modifier = Modifier.weight(1f)) { Text("再检查一次") }
                    }
                    TextButton(onClick = viewModel::disconnect, modifier = Modifier.fillMaxWidth()) { Text("断开连接") }
                }
            }
        }
    }
}

/**
 * [v136] C1 根因诊断探针（grill Q2 裁决 A，临时调试用）：dump localStorage 全部键名（含值长度）、
 * cookie 名列表、当前 URL 到会话日志——若 token 落点并非 localStorage["token"]（identity OAuth
 * 实际行为未实测），探针日志直接揭示真实落点，三信号契约按根因改写。
 * [v137] 实测裁决：本部署 localStorage 无 token 键，登录态头号候选 = cookie `role_token`——
 * 探针追加 role_token 形态诊断（长度 + 前 8 字符判 JWT，不落全值）。
 */
private const val DIAG_JS = """
(function(){
  try {
    var keys = [];
    for (var i = 0; i < localStorage.length; i++) {
      var k = localStorage.key(i);
      keys.push(k + '(' + (localStorage.getItem(k) || '').length + ')');
    }
    var cookies = document.cookie.split(';').map(function(c){
      return c.split('=')[0].trim();
    }).filter(function(c){ return c.length > 0; }).join(',');
    var rt = (document.cookie.match(/(?:^|;\s*)role_token=([^;]*)/) || [])[1] || '';
    var rtDiag = rt ? ('role_token.len=' + rt.length + ' head=' + rt.substring(0, 8)) : 'role_token=无';
    androidBridge.reportDiag(location.href, keys.join('|'), cookies + ' | ' + rtDiag);
  } catch (e) {
    androidBridge.reportDiag(location.href, 'ERR:' + e.message, '');
  }
})();
"""

/**
 * [v137] 桌面 Chrome UA（用户裁决强制电脑模式：畅课手机版页面挤压不可用；
 * 桌面版也与 B5 静态分析的 Web 端行为一致，降低再探成本）。
 */
private const val DESKTOP_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"

/**
 * WebView + 注入：每次页面加载完成后读登录态；SPA 登录不触发新加载，
 * 故再以 3 秒间隔补注（最多 10 分钟）。捕获标志用 AtomicBoolean——JSInterface 回调在
 * WebView JS 线程，不能直写 Compose 状态。
 * [v136] 每次读取附带诊断探针（轮询兜底里降频为每 10 拍一次，防日志刷屏）。
 * [v137] 登录态双信号：localStorage["token"] 优先，缺则取 cookie["role_token"]
 * （实测本部署 localStorage 无 token 键）；桌面 UA。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun TokenCaptureWebView(
    baseUrl: String,
    manualReadTrigger: Int,
    onTokenCaptured: (token: String, originUrl: String) -> Unit
) {
    val captured = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val webViewRef = remember { mutableStateOf<WebView?>(null) }

    fun readJs(wv: WebView?, withDiag: Boolean) {
        // [v137] 双信号读取：localStorage["token"]（B5 原假设）+ cookie["role_token"]（实测新候选），
        // 优先级 localStorage > cookie——两落点谁有效由捕获即自检实证。
        // ⚠ JS 侧空值必须转 ''：JS bridge 对 null 参数静默失败（方法不被调用不报错）——
        // localStorage 无 token 键时 getItem 返回 null，v129 起捕获回调从未被调用即此因
        wv?.evaluateJavascript(
            """
            (function(){
              var t = localStorage.getItem('token') || '';
              var rt = (document.cookie.match(/(?:^|;\s*)role_token=([^;]*)/) || [])[1] || '';
              androidBridge.readToken(t, rt, location.href);
            })();
            """.trimIndent(),
            null
        )
        if (withDiag) wv?.evaluateJavascript(DIAG_JS, null)
    }
    AndroidView(
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true // localStorage 必需
                // [v137] 强制桌面模式（用户裁决：手机版页面挤压不可用）——桌面 UA + 宽视口缩放
                settings.userAgentString = DESKTOP_UA
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                addJavascriptInterface(
                    object {
                        @JavascriptInterface
                        fun readToken(token: String?, roleToken: String?, href: String?) {
                            // [v137] URL 由 JS 传 location.href——JavaBridge 线程直读 WebView.url
                            // 属跨线程访问（嫌疑：v129 起捕获回调静默死因之一）
                            if (captured.get()) return
                            val effective = token?.takeIf { it.isNotBlank() }
                                ?: roleToken?.takeIf { it.isNotBlank() }
                                ?: return
                            captured.set(true)
                            val source = if (token?.isNotBlank() == true) "localStorage.token"
                            else "cookie.role_token"
                            AppLogger.i(
                                "TronClassConnect",
                                "登录态已捕获（来源 $source，长度 ${effective.length}）"
                            )
                            onTokenCaptured(effective, href.orEmpty())
                        }

                        /** [v136] 探针回调：仅键名/长度/URL + role_token 形态，不落全值（隐私） */
                        @JavascriptInterface
                        fun reportDiag(href: String?, lsKeys: String?, cookieNames: String?) {
                            AppLogger.i(
                                "TronClassConnect",
                                "[v136探针] url=$href | localStorage=[$lsKeys] | cookie=[$cookieNames]"
                            )
                        }
                    },
                    "androidBridge"
                )
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        readJs(view, withDiag = true)
                    }
                }
                webViewRef.value = this
                loadUrl(baseUrl)
            }
        },
        modifier = Modifier.fillMaxSize()
    )
    // SPA 兜底：登录成功不触发 onPageFinished 时轮询补读（主线程 evaluateJavascript 安全）
    LaunchedEffect(baseUrl) {
        var tick = 0
        val start = System.currentTimeMillis()
        while (!captured.get() && System.currentTimeMillis() - start < 10 * 60_000) {
            kotlinx.coroutines.delay(3000)
            // [v136] 探针降频：每 10 拍（约 30s）随读取发一次，onPageFinished 时必发
            readJs(webViewRef.value, withDiag = tick % 10 == 0)
            tick++
        }
    }
    // [v136] 手动兜底：按钮触发立即读取（必带探针）
    LaunchedEffect(manualReadTrigger) {
        if (manualReadTrigger > 0) {
            readJs(webViewRef.value, withDiag = true)
        }
    }
}
