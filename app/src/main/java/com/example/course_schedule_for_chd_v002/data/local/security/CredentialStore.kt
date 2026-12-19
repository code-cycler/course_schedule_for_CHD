package com.example.course_schedule_for_chd_v002.data.local.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.example.course_schedule_for_chd_v002.util.AppLogger
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.coroutines.cancellation.CancellationException

/** 凭据存储要用的四个偏好读写。由 UserPreferences 实现，凭据存储只经它们碰偏好文件 */
interface CredentialPreferences {
    /** 密码密文；没存过返回空 */
    suspend fun getPasswordCipher(): String?

    /** 写密码密文；传空表示清除 */
    suspend fun savePasswordCipher(value: String?)

    suspend fun getSilentReloginEnabledOnce(): Boolean

    suspend fun saveSilentReloginEnabled(enabled: Boolean)
}

/** 凭据保存失败。文案固定，不带任何存储内容 */
class CredentialStoreException : Exception(MESSAGE) {
    companion object {
        const val MESSAGE = "凭据保存失败"
    }
}

/**
 * [v162] 静默重登的凭据存储（构建层 S1 乙；契约层 §2.1「存储」）。
 *
 * - 密钥：系统密钥库里的一把不可导出的 AES 密钥，别名 [KEY_ALIAS]。
 * - 加密：AES/GCM。每次加密的向量由密码器随机生成，12 字节。
 *   向量与密文拼接后以 Base64 存进现有偏好文件的一个键。
 * - 出错：任何密钥库异常或解密失败，清密文，把开关置关，返回空。绝不降级成明文。
 * - 明文：只在内存里短暂存在，用完把字节数组清零。
 * - 日志：只记结果与异常类名，不记密码、密文、向量。
 *
 * @param keyProvider 密钥来源。默认是系统密钥库；单测换成普通密钥
 * @param logger 日志器，可注入，金丝雀单测用
 */
class CredentialStore(
    private val preferences: CredentialPreferences,
    private val keyProvider: KeyProvider = AndroidKeystoreKeyProvider(KEY_ALIAS),
    private val logger: (String) -> Unit = { AppLogger.w(TAG, it) }
) {

    /** 密钥来源 */
    interface KeyProvider {
        /** 取密钥；没有就生成一把 */
        @Throws(Exception::class)
        fun getOrCreateKey(): SecretKey
    }

    companion object {
        private const val TAG = "CredentialStore"

        /** 密钥别名（构建层接口规格） */
        const val KEY_ALIAS = "chd_silent_relogin"

        /** 向量的字节数 */
        const val IV_LENGTH_BYTES = 12

        /** 认证标签的位数 */
        const val TAG_BITS = 128
    }

    private val mutex = Mutex()

    /**
     * 保存密码
     * @throws CredentialStoreException 密钥库或偏好文件出错。调用方提示
     * @throws IllegalArgumentException 密码是空的
     */
    suspend fun savePassword(plain: String) = mutex.withLock {
        require(plain.isNotEmpty()) { "密码不能为空" }
        try {
            val cipherText = AesGcm.encrypt(plain, keyProvider.getOrCreateKey())
            preferences.savePasswordCipher(cipherText)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw CredentialStoreException()
        }
    }

    /**
     * 读密码
     * @return 明文；没存过返回空。密钥库异常或解密失败时清密文、开关置关，同样返回空
     */
    suspend fun readPassword(): String? = mutex.withLock {
        val stored = preferences.getPasswordCipher()
        if (stored.isNullOrBlank()) return null
        try {
            AesGcm.decrypt(stored, keyProvider.getOrCreateKey())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger("读取失败，已清除密文并关闭开关（${e.javaClass.simpleName}）")
            runCatching {
                preferences.savePasswordCipher(null)
                preferences.saveSilentReloginEnabled(false)
            }.onFailure { cleanup ->
                logger("清除密文未完成（${cleanup.javaClass.simpleName}）")
            }
            null
        }
    }

    /** 清除密码密文 */
    suspend fun clearPassword() = mutex.withLock {
        preferences.savePasswordCipher(null)
    }
}

/** AES/GCM 加解密本体。向量取密码器随机生成的 12 字节，拼在密文前面，整体以 Base64 存放 */
internal object AesGcm {

    fun encrypt(plain: String, key: SecretKey): String {
        val plainBytes = plain.toByteArray(Charsets.UTF_8)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            // 不自己取向量：密钥库下由密钥库在安全边界内生成，兼容它对随机加密的要求
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            check(iv.size == CredentialStore.IV_LENGTH_BYTES) { "向量长度不对" }
            val encrypted = cipher.doFinal(plainBytes)
            return Base64.getEncoder().encodeToString(iv + encrypted)
        } finally {
            plainBytes.fill(0)
        }
    }

    fun decrypt(cipherText: String, key: SecretKey): String {
        val blob = Base64.getDecoder().decode(cipherText)
        require(blob.size > CredentialStore.IV_LENGTH_BYTES) { "密文长度不对" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE, key,
            GCMParameterSpec(CredentialStore.TAG_BITS, blob, 0, CredentialStore.IV_LENGTH_BYTES)
        )
        val plainBytes = cipher.doFinal(blob, CredentialStore.IV_LENGTH_BYTES, blob.size - CredentialStore.IV_LENGTH_BYTES)
        return try {
            String(plainBytes, Charsets.UTF_8)
        } finally {
            plainBytes.fill(0)
        }
    }
}

/** 系统密钥库里的密钥。密钥材料不出密钥库，不可导出 */
class AndroidKeystoreKeyProvider(private val alias: String) : CredentialStore.KeyProvider {

    override fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = (keyStore.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.secretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                // 不设「解锁后才能用」：静默重登可能在锁屏时由后台触发，
                // 读不到密钥会被当成密钥库异常，把已存的密码清掉
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_BITS = 256
    }
}
