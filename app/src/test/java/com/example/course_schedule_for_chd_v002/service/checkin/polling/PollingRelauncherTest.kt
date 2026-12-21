package com.example.course_schedule_for_chd_v002.service.checkin.polling

import android.content.Context
import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.service.checkin.TronClassExpiryAlerter
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [v178] 重连闭环的单测（构建层 S3b「重连闭环」；契约层 §2.3「重连闭环」）。
 *
 * 连接成功 = 连接后的自检通过。自检通过且轮询开关开着，才拉起轮询、排保活、重置「失效已提醒」。
 * 拉起服务与排保活的两步换成替身，不碰系统服务与任务管理器。测试数据全是假的
 */
class PollingRelauncherTest {

    private val prefs = mockk<UserPreferences>()
    private val alerter = mockk<TronClassExpiryAlerter>(relaxed = true)
    private val context = mockk<Context>(relaxed = true)
    private val started = mutableListOf<String>()
    private val scheduled = mutableListOf<String>()

    private fun relauncher(pollingEnabled: Boolean) = PollingRelauncher(
        appContext = context,
        prefs = prefs,
        alerter = alerter,
        startService = { started += "started" },
        scheduleKeepAlive = { scheduled += "scheduled" },
        logger = { },
    ).also { coEvery { prefs.pollingEnabled } returns flowOf(pollingEnabled) }

    @Test
    fun `a passed self check with polling on relaunches everything`() = runTest {
        relauncher(pollingEnabled = true).onReconnected(selfTestPassed = true)

        assertEquals(listOf("started"), started)
        assertEquals(listOf("scheduled"), scheduled)
        coVerify(exactly = 1) { alerter.reset() }
    }

    @Test
    fun `a failed self check relaunches nothing`() = runTest {
        relauncher(pollingEnabled = true).onReconnected(selfTestPassed = false)

        assertEquals(emptyList<String>(), started)
        assertEquals(emptyList<String>(), scheduled)
        coVerify(exactly = 0) { alerter.reset() }
    }

    @Test
    fun `polling switched off relaunches nothing even when the self check passed`() = runTest {
        relauncher(pollingEnabled = false).onReconnected(selfTestPassed = true)

        assertEquals(emptyList<String>(), started)
        assertEquals(emptyList<String>(), scheduled)
        coVerify(exactly = 0) { alerter.reset() }
    }
}
