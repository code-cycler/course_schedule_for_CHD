package com.example.course_schedule_for_chd_v002.ui.screens.login

import android.webkit.WebView
import com.example.course_schedule_for_chd_v002.util.WebViewLogger
import org.json.JSONTokener

/**
 * [v164] 课表直读的只读脚本（构建层 S1 甲；契约层 §2.4「目标形态」）。
 *
 * 课表页的源码由 [EamsPageFetcher] 代取后原样交给网页控件（[v165]），页面靠自己的脚本渲染。
 * 这里只读页面自己生成的数据对象，不往页面里塞任何东西，
 * 所以不算注入模拟环境。读出来的只有每格每条安排的四个字段和格子下标；
 * 数据对象里其余八个字段（各类编号、备注、助教等）不出页面。
 *
 * 用法：课表页加载完成后调 [read]。先等 500 毫秒，每 500 毫秒查一次「数据对象存在且非空」，
 * 最多查 18 次。超时就重载课表页一次，再来一轮。第二轮仍超时才报读不到。
 * 页面离开时调 [cancel]。
 */
class CourseTableReader(private val view: WebView) {

    companion object {
        private const val TAG = "CourseTableReader"

        /** 先等这么久再查第一次 */
        private const val INITIAL_DELAY_MS = 500L

        /** 每次查的间隔 */
        private const val CHECK_INTERVAL_MS = 500L

        /** 一轮最多查几次。500 毫秒加 18 个 500 毫秒，合计 9.5 秒 */
        private const val MAX_CHECKS = 18

        /** 数据已经就绪后，读结果的回调最多等多久。页面在这时跳走，回调可能不来 */
        private const val READ_TIMEOUT_MS = 3000L

        /** 只读：课表数据对象存在且非空 */
        internal const val READY_SCRIPT = """
            (function() {
                try {
                    var hasTable0 = typeof table0 !== 'undefined' && table0 !== null;
                    var hasActivities = hasTable0 && table0.activities && table0.activities.length > 0;
                    return !!hasActivities;
                } catch (e) {
                    return false;
                }
            })();
        """

        /**
         * 只读：一次读出每天节数、总格数、每格每条安排的四个字段与格子下标。
         * 页面没有 unitCount 这个变量时，每天节数给 null，由转换入口用总格数除以 7 去推
         */
        internal const val READ_SCRIPT = """
            (function() {
                try {
                    var acts = table0.activities;
                    var cells = [];
                    for (var i = 0; i < acts.length; i++) {
                        var cell = acts[i];
                        if (!cell) {
                            continue;
                        }
                        for (var j = 0; j < cell.length; j++) {
                            var a = cell[j];
                            cells.push({
                                index: i,
                                courseName: a.courseName,
                                teacherName: a.teacherName,
                                roomName: a.roomName,
                                vaildWeeks: a.vaildWeeks
                            });
                        }
                    }
                    // 这里的局部变量不能也叫 unitCount：函数内一经声明就会遮住页面上的同名变量，读到的永远是空
                    var perDay = (typeof unitCount !== 'undefined') ? unitCount : null;
                    return JSON.stringify({unitCount: perDay, total: acts.length, cells: cells});
                } catch (e) {
                    return JSON.stringify({error: true});
                }
            })();
        """

        /** 只读：整页源码。只有调试包的诊断输出用 */
        internal const val PAGE_HTML_SCRIPT = "(function() { return document.documentElement.outerHTML; })();"

        /**
         * evaluateJavascript 回传的是「脚本的返回值再被 JSON 编码一次」的文本。
         * 脚本返回字符串时，回传的是带转义的 JSON 字符串字面量，要解一层才是原字符串
         *
         * @return 解出来的原字符串；回传的不是字符串字面量，或解不了，都返回空
         */
        internal fun decodeScriptResult(raw: String?): String? {
            // 只认两头带引号的字符串字面量。布尔、数字、对象都不是我们要的
            if (raw == null || raw.length < 2 || raw.first() != '"' || raw.last() != '"') return null
            return runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull()
        }
    }

    private var onResult: ((String) -> Unit)? = null
    private var onTimeout: (() -> Unit)? = null
    private var checks = 0
    private var reloaded = false
    private var finished = true

    private val tick = object : Runnable {
        override fun run() {
            if (finished) return
            // 这一轮的次数用完了：重载一次；已经重载过就报读不到
            if (checks >= MAX_CHECKS) {
                exhaustRound()
                return
            }
            checks++
            // 每一拍自己发一次查询、自己排下一拍。不靠查询的回调去排下一拍：
            // 页面跳转时回调可能不来，靠它续拍会卡死
            view.evaluateJavascript(READY_SCRIPT) { ready ->
                if (ready == "true" && !finished) {
                    readNow()
                }
            }
            view.postDelayed(this, CHECK_INTERVAL_MS)
        }
    }

    /** 读结果迟迟不回时收尾 */
    private val readWatchdog = Runnable {
        if (!finished) {
            WebViewLogger.logError(TAG, "数据已就绪，但读结果的回调没有回来")
            finish { onTimeout?.invoke() }
        }
    }

    /**
     * 等课表数据就绪并读出。读不到（重载一次后仍超时）时调 [onTimeout]
     *
     * @param onResult 读到的 JSON，交给转换入口
     * @param onTimeout 两轮等待都超时
     */
    fun read(onResult: (String) -> Unit, onTimeout: () -> Unit) {
        cancel()
        this.onResult = onResult
        this.onTimeout = onTimeout
        checks = 0
        reloaded = false
        finished = false
        WebViewLogger.logDebug(TAG, "开始等课表数据就绪：先等 $INITIAL_DELAY_MS 毫秒，每 $CHECK_INTERVAL_MS 毫秒查一次，一轮最多 $MAX_CHECKS 次")
        view.postDelayed(tick, INITIAL_DELAY_MS)
    }

    /** 页面离开时调用：停掉还没执行的查询 */
    fun cancel() {
        finished = true
        view.removeCallbacks(tick)
        view.removeCallbacks(readWatchdog)
    }

    private fun exhaustRound() {
        view.removeCallbacks(tick)
        if (!reloaded) {
            reloaded = true
            checks = 0
            WebViewLogger.logError(TAG, "第一轮等待超时（${MAX_CHECKS} 次），重载课表页后再等一轮")
            view.reload()
            view.postDelayed(tick, INITIAL_DELAY_MS)
        } else {
            WebViewLogger.logError(TAG, "重载后又超时，课表数据读不到")
            finish { onTimeout?.invoke() }
        }
    }

    private fun readNow() {
        view.removeCallbacks(tick)
        WebViewLogger.logSuccess(TAG, "课表数据已就绪（第 $checks 次查到）")
        view.evaluateJavascript(READ_SCRIPT) { raw ->
            if (finished) return@evaluateJavascript
            val json = decodeScriptResult(raw)
            if (json == null) {
                WebViewLogger.logError(TAG, "读脚本的返回值解不出来")
                finish { onTimeout?.invoke() }
            } else {
                WebViewLogger.logDebug(TAG, "课表数据读取成功，长度: ${json.length}")
                finish { onResult?.invoke(json) }
            }
        }
        view.postDelayed(readWatchdog, READ_TIMEOUT_MS)
    }

    private fun finish(action: () -> Unit) {
        finished = true
        view.removeCallbacks(tick)
        view.removeCallbacks(readWatchdog)
        action()
    }
}
