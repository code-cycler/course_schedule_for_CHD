#!/usr/bin/env python3
"""给隔离副本打上「免注入对照实验」补丁。只在 /tmp 的副本里用，不碰主工作树。

用法: python3 make_s3_patch.py <副本根目录>
每处替换都断言恰好命中一次，命中数不对就报错退出，不会留下半成品。
"""
import pathlib
import re
import sys

ROOT = pathlib.Path(sys.argv[1])
WEBVIEW = ROOT / "app/src/main/java/com/example/course_schedule_for_chd_v002/ui/screens/login/WebViewScreen.kt"
GRADLE = ROOT / "app/build.gradle.kts"
STRINGS = ROOT / "app/src/debug/res/values/strings.xml"


def rep(text, old, new):
    assert text.count(old) == 1, (old, text.count(old))
    return text.replace(old, new)


def rep_lines(text, old_lines, new_fn):
    """按「连续几行的去缩进内容」定位，命中必须恰好一次；new_fn(缩进) 返回新文本。"""
    lines = text.split("\n")
    n = len(old_lines)
    hits = [i for i in range(len(lines) - n + 1)
            if all(lines[i + k].strip() == old_lines[k] for k in range(n))]
    assert len(hits) == 1, (old_lines, hits)
    i = hits[0]
    indent = re.match(r" *", lines[i]).group(0)
    lines[i:i + n] = new_fn(indent).split("\n")
    return "\n".join(lines)


def L(indent, body):
    """把多行文本块按给定缩进整体缩进；块内原有的缩进保留。"""
    return "\n".join(indent + ln if ln.strip() else ln for ln in body.strip("\n").split("\n"))


s = WEBVIEW.read_text(encoding="utf-8")

# 1) 导入
s = rep(
    s,
    "import androidx.compose.foundation.layout.Spacer\n",
    "import androidx.compose.foundation.layout.PaddingValues\n"
    "import androidx.compose.foundation.layout.Spacer\n"
    "import androidx.compose.foundation.layout.height\n",
)
s = rep(
    s,
    "import androidx.compose.runtime.mutableStateOf\n",
    "import androidx.compose.runtime.mutableStateListOf\n"
    "import androidx.compose.runtime.mutableStateOf\n",
)

# 2) 状态：免注入开关 + 诊断结果
s = rep_lines(s, ["var homePageReloaded by remember { mutableStateOf(false) }"], lambda i: L(i, """
var homePageReloaded by remember { mutableStateOf(false) }

// 【实验包专用】免注入开关与诊断结果（只在实验包里有，不进主工作树）
var noInject by remember { mutableStateOf(false) }
var spikeHome by remember { mutableStateOf("") }
var spikeReport by remember { mutableStateOf("") }
// 加载失败的资源（地址 + 错误码），显示在底部结果区，免得为了看结论还得连电脑
val spikeFailures = remember { mutableStateListOf<String>() }
"""))

# 3) 顶栏开关按钮（放在刷新按钮左边）
s = rep_lines(s, ["// 刷新按钮", "IconButton("], lambda i: L(i, """
// 【实验包专用】免注入开关
Button(
    onClick = { noInject = !noInject },
    enabled = !isLoading,
    colors = ButtonDefaults.buttonColors(
        containerColor = if (noInject) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondaryContainer,
        contentColor = if (noInject) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onSecondaryContainer
    ),
    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
    modifier = Modifier.height(28.dp)
) {
    Text(text = if (noInject) "免注入:开" else "免注入:关", fontSize = 11.sp, maxLines = 1)
}

// 刷新按钮
IconButton(
"""))

# 4) 首页分支：免注入时先记首页结论，再跳课表页
s = rep_lines(
    s,
    ['WebViewLogger.logNavigation("课表", "加载课表页面: $courseTableUrl")', "view.loadUrl(courseTableUrl)"],
    lambda i: L(i, """
WebViewLogger.logNavigation("课表", "加载课表页面: $courseTableUrl")
if (noInject) {
    // 【实验包专用】先记首页结论，再跳课表页
    val homeHasWeek = html.contains("本周为") && html.contains("教学周")
    view.evaluateJavascript(SPIKE_ENV_JS) { env ->
        spikeHome = "首页(免注入): 教学周信息=${if (homeHasWeek) "已渲染" else "未渲染"}，环境=$env"
        AppLogger.i(TAG_SPIKE, "[首页诊断] $spikeHome")
        view.loadUrl(courseTableUrl)
    }
} else {
    view.loadUrl(courseTableUrl)
}
"""))

# 5) 课表页分支：免注入时不注入，等页面自己的脚本渲染后出诊断，不回调入库
s = rep_lines(
    s,
    ['if (it.contains("courseTableForStd") && currentStep == LoginStep.COURSE_TABLE) {',
     'WebViewLogger.logSuccess("课表", "课表页面加载完成，注入脚本...")'],
    lambda i: L(i, """
if (it.contains("courseTableForStd") && currentStep == LoginStep.COURSE_TABLE) {
    WebViewLogger.logSuccess("课表", "课表页面加载完成，注入脚本...")
    if (noInject) {
        // 【实验包专用】免注入：不注入脚本，等页面自己的脚本渲染后出诊断；不回调入库
        WebViewLogger.logSuccess("实验", "课表页面加载完成，免注入，等待渲染后出诊断...")
        currentStep = LoginStep.DONE
        isLoggedIn = true
        val wv = view ?: return
        wv.postDelayed({ runSpikeDiagnostics(wv) { report -> spikeReport = report } }, 300L)
        return
    }
"""))

# 6) 拦截：免注入时原样返回 HTML
s = rep_lines(
    s,
    ["// 注入脚本", "val modifiedHtml = ScriptInjector.injectIntoHtml(html)"],
    lambda i: L(i, """
// 注入脚本
val modifiedHtml = if (noInject) {
    // 【实验包专用】免注入：首页与课表页原样返回，不塞假环境
    WebViewLogger.logDebug("实验", "免注入：首页与课表页原样返回")
    html
} else {
    ScriptInjector.injectIntoHtml(html)
}
"""))

# 7a) 资源加载失败：免注入时记下是哪个地址失败
s = rep_lines(s, ["super.onReceivedError(view, request, error)"], lambda i: L(i, """
super.onReceivedError(view, request, error)
if (noInject) {
    AppLogger.i(TAG_SPIKE, "[资源加载失败] 主框=${request?.isForMainFrame == true} code=${error?.errorCode} ${error?.description} url=${request?.url}")
    spikeFailures.add("code=${error?.errorCode} ${request?.url.toString().take(90)}")
}
"""))

# 7b) 新增 HTTP 错误回调：看页面自带的脚本是不是 404
s = rep_lines(
    s,
    ['loadError = "加载失败: ${error?.description}"',
     'WebViewLogger.logError("WebView", "加载错误: ${error?.description}")',
     "}",
     "}"],
    lambda i: "\n".join([
        i + 'loadError = "加载失败: ${error?.description}"',
        i + 'WebViewLogger.logError("WebView", "加载错误: ${error?.description}")',
        i[:-4] + "}",
        i[:-8] + "}",
        "",
        i[:-8] + "override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, response: WebResourceResponse?) {",
        i[:-8] + "    super.onReceivedHttpError(view, request, response)",
        i[:-8] + "    if (noInject) {",
        i[:-8] + '        AppLogger.i(TAG_SPIKE, "[HTTP错误] ${response?.statusCode} ${request?.url}")',
        i[:-8] + '        spikeFailures.add("HTTP ${response?.statusCode} ${request?.url.toString().take(90)}")',
        i[:-8] + "    }",
        i[:-8] + "}",
    ]))

# 8) 底部提示区：有诊断结果时显示结果
s = rep_lines(
    s,
    ["text = if (isLoggedIn) {", '"登录成功，正在获取课表数据..."'],
    lambda i: "\n".join([
        i + "text = if (spikeReport.isNotEmpty() || spikeFailures.isNotEmpty()) {",
        i + '    (listOf(spikeHome, spikeReport).filter { it.isNotBlank() } + spikeFailures.takeLast(6).map { "加载失败: $it" }).joinToString("\\n")',
        i + "} else if (isLoggedIn) {",
        i + '    "登录成功，正在获取课表数据..."',
    ]))

# 9) 文件尾：诊断工具
s = s.rstrip("\n") + "\n" + '''
// ==================== 【实验包专用】免注入对照实验 ====================
// 以下代码只存在于隔离副本构建的实验包里，不进主工作树。
// 目的：不塞假环境时，教务首页和课表页能否靠页面自己的脚本渲染，课表数据对象能否直接读。

private const val TAG_SPIKE = "SPIKE_NOINJECT"

/** 环境探针：页面上有没有 jQuery / beangle / underscore */
private const val SPIKE_ENV_JS = """
    (function() {
        try {
            return JSON.stringify({ jQuery: typeof jQuery, dollar: typeof $, beangle: typeof beangle, underscore: typeof _ });
        } catch (e) { return 'err:' + e.message; }
    })();
"""

/** 课表页诊断脚本：课表数据对象 table0 是否由页面自己的脚本生成 */
private const val SPIKE_TABLE_JS = """
    (function() {
        var r = {};
        try {
            r.table0 = (typeof table0 === 'undefined') ? 'undefined' : ((table0 === null) ? 'null' : typeof table0);
            r.activities = (typeof table0 !== 'undefined' && table0 && table0.activities) ? table0.activities.length : -1;
            r.activityKeys = (r.activities > 0 && table0.activities[0]) ? Object.keys(table0.activities[0]).join(',') : '';
            try { r.json = JSON.stringify(table0); } catch (e) { r.jsonErr = e.message; }
        } catch (e) { r.err = e.message; }
        try { r.env = { jQuery: typeof jQuery, dollar: typeof $, beangle: typeof beangle, underscore: typeof _ }; } catch (e) {}
        try {
            r.td = document.querySelectorAll('td').length;
            r.scripts = Array.prototype.filter.call(document.scripts, function(s) { return !!s.src; })
                .map(function(s) { return s.src.replace(/^https?:\\/\\/[^/]+/, '').slice(0, 70); });
        } catch (e) {}
        return JSON.stringify(r);
    })();
"""

/** 【实验包专用】课表页诊断：最多等约 16 秒看 table0 何时生成；table0 原样存到缓存目录备查 */
private fun runSpikeDiagnostics(view: WebView, onReport: (String) -> Unit) {
    val startedAt = android.os.SystemClock.elapsedRealtime()
    var attempts = 0
    val maxAttempts = 15
    val runnable = object : Runnable {
        override fun run() {
            view.evaluateJavascript(SPIKE_TABLE_JS) { raw ->
                // evaluateJavascript 回传的是「JSON 字符串再被 JSON 编码一次」，先剥掉外层引号
                val inner = raw?.let {
                    runCatching { org.json.JSONTokener(it).nextValue() as? String }.getOrNull()
                } ?: raw.orEmpty()
                val obj = runCatching { org.json.JSONObject(inner) }.getOrNull()
                val ready = obj?.let { it.optInt("activities", -1) > 0 } == true
                if ((obj != null && ready) || attempts >= maxAttempts) {
                    onReport(formatSpikeReport(view, obj, inner, ready, attempts, android.os.SystemClock.elapsedRealtime() - startedAt))
                } else {
                    attempts++
                    view.postDelayed(this, 1000L)
                }
            }
        }
    }
    view.postDelayed(runnable, 1500L)
}

private fun formatSpikeReport(
    view: WebView,
    obj: org.json.JSONObject?,
    inner: String,
    ready: Boolean,
    attempts: Int,
    elapsedMs: Long
): String {
    if (obj == null) {
        AppLogger.i(TAG_SPIKE, "[课表页诊断] 脚本返回异常: ${inner.take(300)}")
        return "课表页: 诊断脚本返回异常 ${inner.take(120)}"
    }
    val json = obj.optString("json")
    val saved = json.isNotEmpty() && runCatching {
        java.io.File(view.context.cacheDir, "spike_table0.json").writeText(json)
    }.isSuccess
    val scripts = obj.optJSONArray("scripts")?.let { arr ->
        (0 until arr.length()).map { arr.optString(it) }
    }.orEmpty()
    val report = buildString {
        append("课表页(免注入): ")
        append(if (ready) "页面自己生成了课表数据对象" else "等待超时，课表数据对象未生成")
        append("（用时 ${elapsedMs / 1000.0} 秒，第 ${attempts + 1} 次检测）\\n")
        append("table0=${obj.opt("table0")}，活动条数=${obj.opt("activities")}，表格单元格=${obj.opt("td")}\\n")
        append("环境=${obj.optJSONObject("env")}\\n")
        append("外链脚本 ${scripts.size} 个: ${scripts.take(8).joinToString(" | ")}")
        if (json.isNotEmpty()) {
            append("\\ntable0 JSON 长度=${json.length}").append(if (saved) "，已存 cache/spike_table0.json" else "，存文件失败")
        }
        obj.optString("activityKeys").takeIf { it.isNotEmpty() }?.let { append("\\n活动字段: $it") }
        obj.optString("err").takeIf { it.isNotEmpty() }?.let { append("\\n脚本异常: $it") }
        obj.optString("jsonErr").takeIf { it.isNotEmpty() }?.let { append("\\nJSON 序列化异常: $it") }
    }
    AppLogger.i(TAG_SPIKE, "[课表页诊断] $inner")
    WebViewLogger.logSuccess("实验", report)
    return report
}
'''
WEBVIEW.write_text(s, encoding="utf-8")

# 10) 构建配置：调试包换包名与应用名，和日常应用并装
g = GRADLE.read_text(encoding="utf-8")
g = rep(
    g,
    "    buildTypes {\n        release {\n",
    "    buildTypes {\n"
    "        debug {\n"
    "            // 【实验包专用】并装：换包名，不覆盖手机上的日常应用\n"
    "            applicationIdSuffix = \".spike\"\n"
    "            versionNameSuffix = \"-spike\"\n"
    "        }\n"
    "        release {\n",
)
GRADLE.write_text(g, encoding="utf-8")

STRINGS.parent.mkdir(parents=True, exist_ok=True)
STRINGS.write_text(
    '<?xml version="1.0" encoding="utf-8"?>\n<resources>\n'
    '    <!-- 【实验包专用】桌面上显示成另一个名字，和日常应用区分 -->\n'
    '    <string name="app_name">课程表·实验</string>\n</resources>\n',
    encoding="utf-8",
)

print("补丁已打上:", WEBVIEW)
print("构建配置已改:", GRADLE)
print("应用名覆盖已建:", STRINGS)
