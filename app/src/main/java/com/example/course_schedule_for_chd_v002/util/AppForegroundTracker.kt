package com.example.course_schedule_for_chd_v002.util

import android.app.Activity
import android.app.Application
import android.os.Bundle

/**
 * [v135] 应用前后台状态追踪（ActivityLifecycleCallbacks 计数器）
 *
 * 用途：签到触发管线在后台命中签到时不直接启动 location 型前台服务。
 * Android 14+ 要求 location 型 FGS 启动时 app 处于前台可使用定位的 eligible state；
 * 进程被通知监听（NLS）或 START_STICKY 服务从后台拉起时没有任何 Activity 处于
 * started 状态，此处返回 false，调用方据此降级（发引导通知而非 startForeground
 * → SecurityException 崩进程）。
 *
 * 为什么需要它：checkSelfPermission(ACCESS_FINE_LOCATION) 是静态检查，权限为
 * 「使用期间允许」时永远返回 GRANTED，反映不了 while-in-use 的动态前台限制；
 * 本追踪器补的正是这层盲区。
 */
object AppForegroundTracker : Application.ActivityLifecycleCallbacks {

    @Volatile
    private var startedActivityCount = 0

    /** 是否有 Activity 处于 started（用户可见/可交互） */
    val isAppInForeground: Boolean
        get() = startedActivityCount > 0

    override fun onActivityStarted(activity: Activity) {
        startedActivityCount++
    }

    override fun onActivityStopped(activity: Activity) {
        // 防御性下限：onStop 与计数错位时不得变负，否则永远判前台
        if (startedActivityCount > 0) startedActivityCount--
    }

    // 以下回调与本追踪器无关，空实现
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
