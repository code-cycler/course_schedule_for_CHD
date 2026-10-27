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
import com.example.course_schedule_for_chd_v002.service.checkin.polling.TronClassOrgResolver
import com.example.course_schedule_for_chd_v002.service.checkin.polling.TronClassPoller
import com.example.course_schedule_for_chd_v002.service.checkin.polling.TronClassPollResult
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
 */
class TronClassConnectViewModel(
    private val prefs: UserPreferences
) : ViewModel() {

    private val _uiState = MutableStateFlow(TronClassConnectUiState())
    val uiState: StateFlow<TronClassConnectUiState> = _uiState.asStateFlow()

    /** 已保存的连接（回显用） */
    init {
        viewModelScope.launch {
            val token = prefs.tronClassToken.first()
            if (!token.isNullOrBlank()) {
                _uiState.value = TronClassConnectUiState(
                    baseUrl = prefs.tronClassBaseUrl.first().orEmpty(),
                    stage = ConnectStage.Connected,
                    connectedAt = prefs.tronClassConnectedAt.first()
                )
            } else {
                resolveOrg()
            }
        }
    }

    /** org 接口查 CHD 租户 apiUrl（失败可手输） */
    fun resolveOrg(keywords: String = "长安大学") {
        _uiState.value = _uiState.value.copy(stage = ConnectStage.ResolvingOrg)
        viewModelScope.launch {
            val org = withContext(Dispatchers.IO) {
                runCatching { TronClassOrgResolver.resolve(OkHttpClient(), keywords) }.getOrNull()
            }
            if (org?.apiUrl != null) {
                _uiState.value = TronClassConnectUiState(
                    baseUrl = org.apiUrl!!,
                    stage = ConnectStage.WaitingLogin,
                    orgName = org.orgName
                )
            } else {
                _uiState.value = TronClassConnectUiState(stage = ConnectStage.ManualInput)
            }
        }
    }

    /** 手输域名加载 */
    fun loadManual(url: String) {
        val normalized = url.trim().let { if (it.startsWith("http")) it else "https://$it" }
        _uiState.value = TronClassConnectUiState(baseUrl = normalized, stage = ConnectStage.WaitingLogin)
    }

    /** WebView 注入回调：捕获到非空 token → 落库 → 立即自检（L1 §2.5 多信号之一） */
    fun onTokenCaptured(token: String, originUrl: String) {
        viewModelScope.launch {
            prefs.saveTronClassConnection(token, originUrl)
            val base = _uiState.value.baseUrl.ifBlank { originUrl }
            _uiState.value = _uiState.value.copy(
                stage = ConnectStage.Connected,
                connectedAt = System.currentTimeMillis(),
                selfTest = "正在测试连接…"
            )
            // [v136] 捕获即自检：真实请求一次 rollcalls 端点，token 是否可用即时可见
            val result = withContext(Dispatchers.IO) {
                TronClassPoller(baseUrl = { base }, token = { token }).pollOnce()
            }
            AppLogger.i(TAG, "[v136] 连接自检: $result")
            _uiState.value = _uiState.value.copy(selfTest = selfTestText(result))
        }
    }

    /** [v136] 手动「重新自检」（Connected 阶段）与自动自检共用文案 */
    fun rerunSelfTest() {
        viewModelScope.launch {
            val token = prefs.tronClassToken.first()
            val base = _uiState.value.baseUrl.ifBlank { prefs.tronClassBaseUrl.first().orEmpty() }
            if (token.isNullOrBlank()) {
                _uiState.value = _uiState.value.copy(selfTest = "⚠ 无已保存 token，请重新登录")
                return@launch
            }
            _uiState.value = _uiState.value.copy(selfTest = "正在测试连接…")
            val result = withContext(Dispatchers.IO) {
                TronClassPoller(baseUrl = { base }, token = { token }).pollOnce()
            }
            AppLogger.i(TAG, "[v136] 手动自检: $result")
            _uiState.value = _uiState.value.copy(selfTest = selfTestText(result))
        }
    }

    private fun selfTestText(result: TronClassPollResult): String = when (result) {
        is TronClassPollResult.NoActiveCheckIn -> "✅ 自检通过：连接正常，当前无进行中签到"
        is TronClassPollResult.FoundCheckIn ->
            "✅ 自检通过：发现 ${result.rollcalls.size} 个进行中签到"
        is TronClassPollResult.SessionExpired -> "⚠ token 无效（401/403）：请断开连接后重新登录"
        is TronClassPollResult.NetworkError -> "⚠ 请求失败：${result.message.take(120)}"
        is TronClassPollResult.ParseError -> "⚠ 响应结构异常（畅课可能改版）：${result.message.take(120)}"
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
    /** [v136] 连接自检结果（null = 尚未自检）；文案由 selfTestText 生成 */
    val selfTest: String? = null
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
                    Text("正在查询学校畅课域名…")
                }
                ConnectStage.ManualInput -> {
                    Text(
                        "自动查询学校域名失败，请手动输入畅课网址（通常形如 https://xxx.tronclass.com.cn）",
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
                        Text("加载并登录")
                    }
                }
                ConnectStage.WaitingLogin -> {
                    Text(
                        "在下方登录畅课（学校统一认证）。登录成功后本页会自动捕获登录态并自检连接。" +
                            "当前域名：${state.baseUrl}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(8.dp))
                    // [v136] L1 §2.5 信号③：SPA 轮询兜底失效时的手动兜底
                    OutlinedButton(
                        onClick = { manualReadTrigger++ },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("我已登录，尝试读取")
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
                    // [v136] 自动返回等自检出结果（或 10s 超时）后再延迟 2.5s——自检结果必须给用户看到
                    LaunchedEffect(state.selfTest) {
                        val pending = state.selfTest == null || state.selfTest == "正在测试连接…"
                        kotlinx.coroutines.delay(if (pending) 10_000 else 2_500)
                        onBack()
                    }
                    Text(
                        "✅ 畅课已连接（$timeText）。",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        state.selfTest ?: "（自检未执行）",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onBack, modifier = Modifier.weight(1f)) { Text("返回签到辅助") }
                        TextButton(onClick = viewModel::rerunSelfTest, modifier = Modifier.weight(1f)) { Text("重新自检") }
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
    androidBridge.reportDiag(location.href, keys.join('|'), cookies);
  } catch (e) {
    androidBridge.reportDiag(location.href, 'ERR:' + e.message, '');
  }
})();
"""

/**
 * WebView + 注入：每次页面加载完成后读 localStorage token；SPA 登录不触发新加载，
 * 故再以 3 秒间隔补注（最多 10 分钟）。捕获标志用 AtomicBoolean——JSInterface 回调在
 * WebView JS 线程，不能直写 Compose 状态。
 * [v136] 每次读取附带诊断探针（轮询兜底里降频为每 10 拍一次，防日志刷屏）。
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
        wv?.evaluateJavascript("androidBridge.readToken(localStorage.getItem('token'));", null)
        if (withDiag) wv?.evaluateJavascript(DIAG_JS, null)
    }
    AndroidView(
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true // localStorage 必需
                addJavascriptInterface(
                    object {
                        @JavascriptInterface
                        fun readToken(token: String?) {
                            if (!token.isNullOrBlank() && !captured.get()) {
                                captured.set(true)
                                AppLogger.i("TronClassConnect", "token 已捕获（长度 ${token.length}）")
                                onTokenCaptured(token, url.orEmpty())
                            }
                        }

                        /** [v136] 探针回调：仅键名/长度/URL，不落 token 值与 cookie 值（隐私） */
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
