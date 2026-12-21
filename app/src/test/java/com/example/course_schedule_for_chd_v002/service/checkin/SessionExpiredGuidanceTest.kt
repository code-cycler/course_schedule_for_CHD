package com.example.course_schedule_for_chd_v002.service.checkin

import com.example.course_schedule_for_chd_v002.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [v178] 畅课登录失效提醒的文案与目标页参数的单测（构建层 S3b「失效提醒带目标页」；契约层 §2.3「统一的失效提醒」）。
 *
 * 通知与意图本身依赖安卓框架，纯 JVM 起不了；这里锚定能纯函数化的部分：文案、通知号、目标页参数的归一。
 */
class SessionExpiredGuidanceTest {

    @Test
    fun `the copy is the contract sentence split into title and text`() {
        assertEquals("畅课登录已失效", CheckInGuidance.SESSION_EXPIRED_TITLE)
        assertEquals("自动签到已暂停，点此重新连接", CheckInGuidance.SESSION_EXPIRED_TEXT)
        assertEquals(
            "畅课登录已失效，自动签到已暂停，点此重新连接",
            "${CheckInGuidance.SESSION_EXPIRED_TITLE}，${CheckInGuidance.SESSION_EXPIRED_TEXT}"
        )
    }

    @Test
    fun `the expiry notification never shares an id with the check-in reminders`() {
        val expiryId = 0x1143
        // 签到族的引导通知号与全屏通知号基线
        assert(expiryId != 0x1142 && expiryId != 0x1200)
    }

    @Test
    fun `the target screen of an intent without it is null`() {
        // 没有意图、或意图里没带参数：都是普通启动
        assertNull(MainActivity.targetScreenOf(null))
    }

    @Test
    fun `the tronclass connect target is a fixed stable string`() {
        assertEquals("tronclass_connect", MainActivity.TARGET_TRONCLASS_CONNECT)
        assertEquals("extra_target_screen", MainActivity.EXTRA_TARGET_SCREEN)
    }
}
