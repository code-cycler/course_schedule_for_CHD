package com.example.course_schedule_for_chd_v002.ui.screens.login

import com.example.course_schedule_for_chd_v002.data.remote.api.CasLoginOutcome
import com.example.course_schedule_for_chd_v002.data.repository.SilentReloginEnrollment
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [v177] 告知与输入框的进度控制的单测（构建层 S3a「开关与清除」第 1 条；契约层 §2.1「采集与同意」）。
 *
 * 登录页经界面模型走一遍的用例在 LoginViewModelTest 末尾一节。这里补的是控制器自己的规矩：
 * 「已问」只在明确拒绝或保存成功时置位；没给宿主回调时什么都不发生；
 * 校验没通过时留在输入框里，不算结束。测试数据全是假的
 *
 * 用不排队的主调度器：控制器在调用方的范围里起协程，这里让它当场跑到第一个挂起点
 */
class CredentialPromptControllerTest {

    private companion object {
        const val USERNAME = "FAKE_STUDENT_0001"
        const val PASSWORD = "FAKE_PLAIN_PASSWORD_XYZ"
    }

    private val enrollment = mockk<SilentReloginEnrollment>()
    private val events = mutableListOf<String>()

    private fun runTest(body: suspend kotlinx.coroutines.test.TestScope.() -> Unit) =
        kotlinx.coroutines.test.runTest(UnconfinedTestDispatcher(), testBody = body)

    /** 带宿主回调的控制器：记录每次回调，用来断言调没调、先后的顺序 */
    private fun CoroutineScope.controller(prefill: String = "") = CredentialPromptController(
        enrollment = enrollment,
        scope = this,
        prefill = { prefill },
        onSaved = { events += "saved" },
        onLeft = { events += "left" },
    )

    private fun agreeToInput(controller: CredentialPromptController) {
        controller.showNotice()
        controller.onNoticeAgreed()
    }

    @Test
    fun `show notice opens only when nothing is showing`() = runTest {
        val controller = controller()
        controller.showNotice()
        assertEquals(CredentialPrompt.Notice, controller.prompt.value)

        // 已经在输入框里时再调一次，不退回告知
        controller.onNoticeAgreed()
        controller.showNotice()
        assertEquals(CredentialPrompt.Input(username = ""), controller.prompt.value)
    }

    @Test
    fun `agreeing moves to the input with the prefill`() = runTest {
        val controller = controller(prefill = USERNAME)

        controller.showNotice()
        controller.onNoticeAgreed()

        assertEquals(CredentialPrompt.Input(username = USERNAME), controller.prompt.value)
        assertTrue(events.isEmpty())
    }

    @Test
    fun `declining marks asked and leaves exactly once`() = runTest {
        coEvery { enrollment.decline() } just Runs
        val controller = controller()
        controller.showNotice()

        controller.onNoticeDeclined()
        // 拒绝之后再点一遍，不该再记一次
        controller.onNoticeDeclined()

        assertEquals(CredentialPrompt.None, controller.prompt.value)
        coVerify(exactly = 1) { enrollment.decline() }
        assertEquals(listOf("left"), events)
        coVerify(exactly = 0) { enrollment.saveWithValidation(any(), any()) }
    }

    @Test
    fun `closing the input leaves without marking asked`() = runTest {
        val controller = controller()
        agreeToInput(controller)

        controller.onInputClosed()

        assertEquals(CredentialPrompt.None, controller.prompt.value)
        coVerify(exactly = 0) { enrollment.decline() }
        assertEquals(listOf("left"), events)
    }

    @Test
    fun `a failed validation keeps the input open with the message and does not leave`() = runTest {
        coEvery { enrollment.saveWithValidation(USERNAME, PASSWORD) } returns
            SilentReloginEnrollment.SaveResult.NotVerified(CasLoginOutcome.Network)
        val controller = controller()
        agreeToInput(controller)

        controller.onSubmitted(USERNAME, PASSWORD)

        assertEquals(
            CredentialPrompt.Input(
                username = USERNAME,
                message = CredentialPromptController.MESSAGE_NOT_VERIFIED,
                showWebViewFallback = true
            ),
            controller.prompt.value
        )
        assertTrue(events.isEmpty())
        coVerify(exactly = 0) { enrollment.decline() }
    }

    @Test
    fun `a successful save calls the host in order saved then left`() = runTest {
        coEvery { enrollment.saveWithValidation(USERNAME, PASSWORD) } returns SilentReloginEnrollment.SaveResult.Saved
        val controller = controller()
        agreeToInput(controller)

        controller.onSubmitted(USERNAME, PASSWORD)

        assertEquals(CredentialPrompt.None, controller.prompt.value)
        assertEquals(listOf("saved", "left"), events)
    }

    @Test
    fun `a blank username or an empty password is never submitted`() = runTest {
        val controller = controller()
        agreeToInput(controller)

        controller.onSubmitted("   ", PASSWORD)
        controller.onSubmitted(USERNAME, "")

        assertEquals(CredentialPrompt.Input(username = ""), controller.prompt.value)
        coVerify(exactly = 0) { enrollment.saveWithValidation(any(), any()) }
    }

    @Test
    fun `while validating the input can be neither closed nor submitted again`() = runTest {
        coEvery { enrollment.saveWithValidation(USERNAME, PASSWORD) } returns SilentReloginEnrollment.SaveResult.Saved
        val controller = controller()
        agreeToInput(controller)
        controller.onSubmitted(USERNAME, PASSWORD)
        // 上一步已经走完（替身立即返回）。换成会挂起的替身再验一次
        val gate = CompletableDeferred<Unit>()
        coEvery { enrollment.saveWithValidation(USERNAME, PASSWORD) } coAnswers {
            gate.await()
            SilentReloginEnrollment.SaveResult.WrongPassword
        }
        agreeToInput(controller)
        controller.onSubmitted(USERNAME, PASSWORD)
        assertEquals(CredentialPrompt.Input(username = USERNAME, validating = true), controller.prompt.value)

        controller.onInputClosed()
        controller.onSubmitted(USERNAME, PASSWORD)
        assertEquals(CredentialPrompt.Input(username = USERNAME, validating = true), controller.prompt.value)

        gate.complete(Unit)
        assertEquals(
            CredentialPrompt.Input(username = USERNAME, message = CredentialPromptController.MESSAGE_WRONG_PASSWORD),
            controller.prompt.value
        )
        coVerify(exactly = 2) { enrollment.saveWithValidation(USERNAME, PASSWORD) }
        assertEquals(listOf("saved", "left"), events)
    }

    @Test
    fun `dismissTemporarily closes notice without marking asked`() = runTest {
        val controller = controller()
        controller.showNotice()

        controller.dismissTemporarily()

        assertEquals(CredentialPrompt.None, controller.prompt.value)
        coVerify(exactly = 0) { enrollment.decline() }
        assertEquals(listOf("left"), events)
    }

    @Test
    fun `handlers do nothing when nothing is showing`() = runTest {
        val controller = controller()

        controller.onNoticeAgreed()
        controller.onNoticeDeclined()
        controller.onInputClosed()
        controller.onSubmitted(USERNAME, PASSWORD)

        assertEquals(CredentialPrompt.None, controller.prompt.value)
        coVerify(exactly = 0) { enrollment.decline() }
        coVerify(exactly = 0) { enrollment.saveWithValidation(any(), any()) }
        assertTrue(events.isEmpty())
    }
}
