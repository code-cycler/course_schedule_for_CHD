package com.example.course_schedule_for_chd_v002.service.checkin

import android.content.Context
import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

/**
 * [v178] 畅课登录失效提醒的单测（构建层 S3b；契约层 §2.3「统一的失效提醒」第 4 条）。
 *
 * 守的是「同一次失效只提醒一次」：发过就不再发；重置之后下一次失效才能再提醒；
 * 提醒没发出去时不置位。发提醒的那一步换成替身，不碰系统通知。测试数据全是假的
 */
class TronClassExpiryAlerterTest {

    private val notified = AtomicBoolean(false)
    private val prefs = mockk<UserPreferences>()
    private val posts = mutableListOf<String>()
    private val logs = mutableListOf<String>()
    private val context = mockk<Context>(relaxed = true)

    @Before
    fun setUp() {
        coEvery { prefs.getTronClassExpiryNotifiedOnce() } answers { notified.get() }
        coEvery { prefs.saveTronClassExpiryNotified(any()) } coAnswers { notified.set(firstArg()) }
    }

    private fun alerter(post: (Context) -> Unit = { posts += "posted" }) =
        TronClassExpiryAlerter(prefs = prefs, post = post, logger = { logs += it })

    @Test
    fun `the first failure notifies once and the same failure does not notify again`() = runTest {
        val alerter = alerter()

        assertTrue(alerter.notify(context))
        assertFalse("同一次失效不重复提醒", alerter.notify(context))
        assertFalse(alerter.notify(context))

        assertEquals(1, posts.size)
        coVerify(exactly = 1) { prefs.saveTronClassExpiryNotified(true) }
    }

    @Test
    fun `reset lets the next failure notify again`() = runTest {
        val alerter = alerter()
        alerter.notify(context)

        alerter.reset()

        coVerify(exactly = 1) { prefs.saveTronClassExpiryNotified(false) }
        assertTrue(alerter.notify(context))
        assertEquals(2, posts.size)
    }

    @Test
    fun `a post that throws neither marks notified nor fails loudly`() = runTest {
        val alerter = alerter(post = { throw IllegalStateException("通知服务不可用 FAKE") })

        assertFalse(alerter.notify(context))

        coVerify(exactly = 0) { prefs.saveTronClassExpiryNotified(any()) }
        // 日志里只有分类与异常的类名
        assertTrue(logs.single().contains("IllegalStateException"))
        assertFalse(logs.single().contains("FAKE"))
    }

    @Test
    fun `a preexisting flag suppresses the notification without writing anything`() = runTest {
        notified.set(true)
        val alerter = alerter()

        assertFalse(alerter.notify(context))

        assertTrue(posts.isEmpty())
        coVerify(exactly = 0) { prefs.saveTronClassExpiryNotified(any()) }
    }
}
