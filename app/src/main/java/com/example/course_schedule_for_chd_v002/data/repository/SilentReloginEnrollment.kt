package com.example.course_schedule_for_chd_v002.data.repository

import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.local.security.CredentialStore
import com.example.course_schedule_for_chd_v002.data.local.security.CredentialStoreException
import com.example.course_schedule_for_chd_v002.data.remote.api.CasLoginFlow
import com.example.course_schedule_for_chd_v002.data.remote.api.CasLoginOutcome
import com.example.course_schedule_for_chd_v002.util.AppLogger

/**
 * [v162] 静默重登的采集：保存前校验，成功才保存并开启
 * （构建层 S1 乙；契约层 §2.1「采集与同意」第 4 至 7 条）。
 *
 * - 校验：用这组学号与密码真实登录一次，并确认教务登录态有效（[CasLoginFlow]）。
 * - 成功才保存密码、打开开关、记「已问」。
 * - 校验失败不保存、不开启、不记「已问」，下次登录成功会再问。
 * - 用户明确拒绝：记「已问」，以后不再自动弹。
 *
 * 日志只写结果分类，不写学号与密码。
 */
class SilentReloginEnrollment(
    private val loginFlow: CasLoginFlow,
    private val credentialStore: CredentialStore,
    private val preferences: UserPreferences,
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

    private suspend fun save(username: String, password: String): SaveResult {
        try {
            credentialStore.savePassword(password)
        } catch (e: CredentialStoreException) {
            return SaveResult.SaveFailed
        }
        preferences.saveSilentReloginUsername(username)
        preferences.saveSilentReloginEnabled(true)
        preferences.saveSilentReloginAsked(true)
        return SaveResult.Saved
    }
}
