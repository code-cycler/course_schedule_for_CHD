package com.example.course_schedule_for_chd_v002.ui.screens.checkinassist

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.remote.client.CookieManager
import com.example.course_schedule_for_chd_v002.service.checkin.maintenance.AndroidWebViewCookieStore
import com.example.course_schedule_for_chd_v002.service.checkin.maintenance.DebugMaintenance
import com.example.course_schedule_for_chd_v002.service.checkin.polling.TronClassPoller
import com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TicketChainProbe
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * [v168] 开发者选项末尾的调试维护区（构建层 S1 丙、丁；这一份是调试包）。
 * 正式包那份是同名的空函数，见 release 源集。
 *
 * 七个按钮：换票链探测、清除教务登录态、清除畅课登录态、立即自检一次、制造挂起现场、改坏畅课凭据、发一条测试失效提醒。
 * 探测的屏幕只显示每一跳的序号、域名、状态码，加终态。六个维护动作点了直接执行。
 * [v177] 「制造挂起现场」只写挂起标记，用来看课表页顶部的「登录已过期」轻提示（构建层 S3a）。
 * [v184] 「发一条测试失效提醒」只发通知，用来看提醒点开到不到连接页（构建层 S3b、S4）。
 */
@Composable
fun DeveloperMaintenanceSection() {
    val prefs = koinInject<UserPreferences>()
    val cookieManager = koinInject<CookieManager>()
    val poller = koinInject<TronClassPoller>()
    val context = LocalContext.current
    val maintenance = remember {
        DebugMaintenance(
            prefs = prefs,
            cookieManager = cookieManager,
            webViewCookies = AndroidWebViewCookieStore,
            poller = { poller }
        )
    }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val hops = remember { mutableStateListOf<TicketChainProbe.Hop>() }

    // 一件事做完之前七个按钮都点不动
    fun run(action: suspend () -> String) {
        if (busy) return
        busy = true
        scope.launch {
            message = try {
                action()
            } catch (e: Exception) {
                "出错了：${e.javaClass.simpleName}"
            }
            busy = false
        }
    }

    Column {
        Spacer(Modifier.height(16.dp))
        Text("调试维护", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = {
                hops.clear()
                run {
                    val result = maintenance.probeTicketChain { hop -> hops.add(hop) }
                    result.summary()
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text("换票链探测") }
        hops.forEach { hop ->
            Text(
                text = "${hop.index}  ${hop.host}  ${hop.code ?: "无回应"}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace
            )
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = {
                run { "已清除教务登录态，清掉 ${maintenance.clearEamsLoginState()} 个。下次同步会报登录过期。密码、开关、已登录标记都没动" }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text("清除教务登录态") }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = {
                run { "已清除畅课登录态，清掉 ${maintenance.clearTronClassLoginState()} 个。轮询会自行停止。到连接页重新连接即可恢复" }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text("清除畅课登录态") }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = { run { maintenance.selfCheckNow() } },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text("立即自检一次") }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = {
                run {
                    maintenance.stageReloginSuspension()
                    "已写上挂起标记。回到课表页，顶部会出现「登录已过期」的轻提示。密码、开关、已登录标记都没动；网页登录成功、保存密码或关开关都会清掉它"
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text("制造挂起现场") }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = {
                run {
                    if (maintenance.breakTronClassCredential()) {
                        "已把畅课凭据换成假的，域名保留。课前自检或轮询一拍之后会出现「畅课登录已失效」提醒；到连接页重新连接即恢复"
                    } else {
                        "没配置畅课域名，没改。先到连接页连一次"
                    }
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text("改坏畅课凭据") }
        Spacer(Modifier.height(8.dp))
        // [v184] 看「畅课登录已失效」提醒点开到不到连接页（构建层 S3b、S4）
        OutlinedButton(
            onClick = { run { maintenance.postTestExpiryReminder(context) } },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text("发一条测试失效提醒") }
        message?.let { text ->
            Spacer(Modifier.height(8.dp))
            Text(text = text, style = MaterialTheme.typography.bodySmall)
        }
    }
}
