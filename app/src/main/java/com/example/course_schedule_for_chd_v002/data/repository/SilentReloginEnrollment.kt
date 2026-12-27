package com.example.course_schedule_for_chd_v002.data.repository

import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.local.security.CredentialStore
import com.example.course_schedule_for_chd_v002.data.local.security.CredentialStoreException
import com.example.course_schedule_for_chd_v002.data.remote.api.CasLoginFlow
import com.example.course_schedule_for_chd_v002.data.remote.api.CasLoginOutcome
import com.example.course_schedule_for_chd_v002.data.remote.api.EamsApi
import com.example.course_schedule_for_chd_v002.util.AppLogger
import kotlinx.coroutines.delay
import kotlin.coroutines.cancellation.CancellationException

/**
 * [v162] 静默重登的采集：保存前校验，成功才保存并开启
 * （构建层 S1 乙；契约层 §2.1「采集与同意」第 4 至 7 条）。
 *
 * - 校验：用这组学号与密码真实登录一次，并确认教务登录态有效（[CasLoginFlow]）。
 * - 成功才保存密码、打开开关、记「已问」。
 * - 校验失败不保存、不开启、不记「已问」，下次登录成功会再问。
 * - 用户明确拒绝：记「已问」，以后不再自动弹。
 *
 * [v177] 另管两条清除路径（构建层 S3a「开关与清除」；契约层 §2.1「开关与清除」）。
 * 第三条「重登判定密码错误」在 [SilentReloginCoordinator] 里：
 * - 关开关：[disable]。立即清密码密文，挂起标记一并清除；
 * - 换账号：[reconcileAccount]。网页登录成功后比对教务的内部学生编号，与采集时记下的不同就清旧密码、重新告知。
 *
 * 日志只写结果分类，不写学号、学生编号与密码。
 */
class SilentReloginEnrollment(
    private val loginFlow: CasLoginFlow,
    private val credentialStore: CredentialStore,
    private val preferences: UserPreferences,
    /** [v177] 取教务的内部学生编号。采集保存成功后调一次，用来记下这组账号密码属于哪个学生 */
    private val studentIdProvider: suspend () -> String? = { null },
    private val logger: (String) -> Unit = { AppLogger.i(TAG, it) }
) {

    companion object {
        private const val TAG = "SilentReloginEnrollment"
    }

    /** 保存校验的结果。类型本身就是全部信息 */
    sealed class SaveResult {
        /** 校验通过，密码已保存，开关已开 */
        object Saved : SaveResult() {
            override fun toString() = "Saved"
        }

        /** 密码错误：提示后重输 */
        object WrongPassword : SaveResult() {
            override fun toString() = "WrongPassword"
        }

        /** 暂时无法验证，密码未保存。[outcome] 是没通过的那一步 */
        data class NotVerified(val outcome: CasLoginOutcome) : SaveResult()

        /** 校验通过，但密码没能存进本机 */
        object SaveFailed : SaveResult() {
            override fun toString() = "SaveFailed"
        }
    }

    /** 用户明确拒绝：记「已问」，以后不再自动弹 */
    suspend fun decline() {
        preferences.saveSilentReloginAsked(true)
    }

    /**
     * 保存前校验：真实登录一次，成功才保存并开启
     * @param username 学号
     * @param password 明文密码。只在这里经过一次，不存成字段
     */
    suspend fun saveWithValidation(username: String, password: String): SaveResult {
        val result = when (val outcome = loginFlow.login(username, password)) {
            CasLoginOutcome.Success -> save(username, password)
            CasLoginOutcome.WrongPassword -> SaveResult.WrongPassword
            else -> SaveResult.NotVerified(outcome)
        }
        logger("采集校验结果：${result::class.simpleName}")
        return result
    }

    /**
     * [v177] 清除路径一：关开关。立即清除密码密文，挂起标记一并清除，开关置关。
     *
     * 「已问」和学号不动：用户拒绝过或保存过的事实还在，学号留着下次预填。
     * 清密文失败只记日志，挂起标记与开关照常处理。密码留在密钥库里但开关已关，不会被用到
     */
    suspend fun disable() {
        clearPassword("关闭开关时")
        persist("挂起标记") { preferences.saveSilentReloginSuspended(null) }
        persist("开关") { preferences.saveSilentReloginEnabled(false) }
        logger("已关闭静默重登：密码已清，挂起标记已清")
    }

    /**
     * [v209] 清除路径四（账号管理「删除/退出」）：彻底清除学校账号、畅课连接与登录状态。
     * 不删除已下载的课表、日历/闹钟设置与签到位置。
     */
    suspend fun clearAccountCompletely() {
        clearPassword("清除学校账号时")
        persist("开关") { preferences.saveSilentReloginEnabled(false) }
        persist("挂起标记") { preferences.saveSilentReloginSuspended(null) }
        persist("冷却截止时刻") { preferences.saveSilentReloginCoolUntil(0L) }
        persist("已问") { preferences.saveSilentReloginAsked(false) }
        persist("学号") { preferences.saveSilentReloginUsername("") }
        persist("学生编号") { preferences.saveSilentReloginStudentId(null) }
        persist("登录状态") { preferences.saveLoginState(false, "", "", "") }
        persist("轮询开关") { preferences.savePollingEnabled(false) }
        persist("畅课连接") { preferences.clearTronClassConnection() }
        logger("已彻底清除学校账号与畅课登录态")
    }

    /**
     * [v177] 只清密码密文，别的不动。设置里打开开关时先调：
     * 开关开着必须是刚保存的，留着的旧密文（清除路径没清干净时才会有）不能被当成刚保存的
     */
    suspend fun forgetPassword() = clearPassword("打开开关时")

    /**
     * [v177] 清除路径三：换账号。每次网页登录成功后调一次。
     *
     * 应用没有记录网页登录用的是哪个学号，能拿到的只有教务的内部学生编号。
     * 它与采集保存时记下的不同，说明这台设备上换了人：清掉旧密码，取消「已问」，重新走告知流程。
     * 两边有一边取不到就不比对，什么都不动。
     *
     * @param currentStudentId 这次网页登录的教务内部学生编号，取不到传空
     * @return 是否判定了换账号
     */
    suspend fun reconcileAccount(currentStudentId: String?): Boolean {
        val recorded = preferences.getSilentReloginStudentIdOnce()
        if (recorded.isBlank() || currentStudentId.isNullOrBlank()) return false
        if (recorded == currentStudentId) return false
        logger("教务的内部学生编号与采集时记下的不同：清掉旧密码，重新告知")
        // 密码清没清掉，开关都必须关：留着的话过期时会用旧账号重登
        clearPassword("换账号时")
        persist("开关") { preferences.saveSilentReloginEnabled(false) }
        persist("挂起标记") { preferences.saveSilentReloginSuspended(null) }
        persist("已问") { preferences.saveSilentReloginAsked(false) }
        persist("学号") { preferences.saveSilentReloginUsername("") }
        persist("学生编号") { preferences.saveSilentReloginStudentId(null) }
        return true
    }

    private suspend fun save(username: String, password: String): SaveResult {
        try {
            credentialStore.savePassword(password)
        } catch (e: CredentialStoreException) {
            return SaveResult.SaveFailed
        }
        preferences.saveSilentReloginUsername(username)
        preferences.saveSilentReloginEnabled(true)
        preferences.saveSilentReloginAsked(true)
        // [v177] 保存成功就是刚用这组账号密码登录成功过：之前挂起的原因已经不成立，课表页的轻提示随之撤下
        persist("挂起标记") { preferences.saveSilentReloginSuspended(null) }
        rememberStudentId()
        return SaveResult.Saved
    }

    /** 清密码密文。失败只记日志，调用方决定要不要继续。[scene] 只进日志，说明是哪条路在清 */
    private suspend fun clearPassword(scene: String) {
        try {
            credentialStore.clearPassword()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger("${scene}清除密码没成功（${e.javaClass.simpleName}）")
        }
    }

    /**
     * [v177] 记下教务的内部学生编号。取不到就不记：之后网页登录成功时无从比对，按没换账号处理。
     * 取之前等一会儿：登录刚确认完，紧接着发请求可能撞上教务的过快防护，间隔与静默重登取同一个数
     */
    private suspend fun rememberStudentId() {
        delay(EamsApi.CONFIRM_RETRY_DELAY_MS)
        // 空白等同于取不到：不记
        val studentId = try {
            studentIdProvider()?.trim()?.takeIf { it.isNotEmpty() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger("取教务的内部学生编号没成功（${e.javaClass.simpleName}）")
            null
        }
        persist("学生编号") { preferences.saveSilentReloginStudentId(studentId) }
    }

    /** 写偏好。写失败只记日志，不影响保存的结果 */
    private suspend fun persist(what: String, write: suspend () -> Unit) {
        try {
            write()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger("${what}没写成功（${e.javaClass.simpleName}）")
        }
    }
}
