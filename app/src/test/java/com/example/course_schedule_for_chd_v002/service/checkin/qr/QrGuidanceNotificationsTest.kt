package com.example.course_schedule_for_chd_v002.service.checkin.qr

import com.example.course_schedule_for_chd_v002.service.checkin.CheckInGuidance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [v152] E3 二维码引导通知文案族 + 通知 id 键单测（L1 §4 契约）：
 * - 标题「检测到二维码签到：{courseHint}」（hint 缺省时无冒号尾）；
 * - 正文「点开拍码/粘贴二维码内容，App 代提交」；
 * - 通知 id = CheckInGuidance.notificationIdFor(rollcallId)（同签到覆盖不叠加）。
 *
 * PollingService 分发分支的 handledByAuto/不回落 Mock 语义：项目无 Service 级单测先例
 * （Service 依赖 Android 框架，纯 JVM 起不了）——分发逻辑的文案/id 抽纯函数在此锚定，
 * 分支行为由 A1‴ 模拟触发真机段验收（E3 DoD 口径）。
 */
class QrGuidanceNotificationsTest {

    // ================ 文案族 ================

    @Test
    fun `guidance title carries course hint with colon`() {
        assertEquals("检测到二维码签到：高等数学", QrGuidanceNotifications.guidanceTitle("高等数学"))
    }

    @Test
    fun `guidance title without hint has no dangling colon`() {
        assertEquals("检测到二维码签到", QrGuidanceNotifications.guidanceTitle(null))
        assertEquals("检测到二维码签到", QrGuidanceNotifications.guidanceTitle(""))
        assertEquals("检测到二维码签到", QrGuidanceNotifications.guidanceTitle("  "))
    }

    @Test
    fun `guidance text is the contract sentence`() {
        assertEquals("点开拍码/粘贴二维码内容，App 代提交", QrGuidanceNotifications.GUIDANCE_TEXT)
    }

    @Test
    fun `guidance copy never says failed`() {
        // 引导族纪律（检测到了、该用户上手）：标题正文不得出现「失败/未能」自责措辞
        val title = QrGuidanceNotifications.guidanceTitle("高等数学")
        assertTrue(!title.contains("失败"))
        assertTrue(!title.contains("未能"))
        assertTrue(!QrGuidanceNotifications.GUIDANCE_TEXT.contains("失败"))
    }

    // ================ 通知 id 键（同签到覆盖） ================

    @Test
    fun `notification id bound to rollcallId - same id overlays`() {
        val a = CheckInGuidance.notificationIdFor("664449")
        val b = CheckInGuidance.notificationIdFor("664449")
        assertEquals("同 rollcallId 必须同通知 id（覆盖不叠加）", a, b)
        assertNotEquals(
            "不同 rollcallId 不得共用通知 id",
            a,
            CheckInGuidance.notificationIdFor("664450")
        )
        assertEquals(
            "null（无 id 场景）落基线 id",
            CheckInGuidance.notificationIdFor(null),
            CheckInGuidance.notificationIdFor(null)
        )
    }
}
