package com.example.course_schedule_for_chd_v002.data.local.security

import com.example.course_schedule_for_chd_v002.util.AppLogger
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException

/**
 * [v202] 通用字符串加解密接口。默认由系统密钥库里的 AES/GCM 密钥实现，单测可换成普通密钥。
 */
interface SecretCipher {
    @Throws(Exception::class)
    fun encrypt(plain: String): String

    @Throws(Exception::class)
    fun decrypt(cipherText: String): String
}

/**
 * [v202] 复用 [AesGcm] 与 [AndroidKeystoreKeyProvider] 的加密器。
 * 畅课登录态使用独立密钥别名，与教务密码密钥互不影响。
 */
class KeystoreSecretCipher(
    private val keyProvider: CredentialStore.KeyProvider = AndroidKeystoreKeyProvider(TRONCLASS_KEY_ALIAS)
) : SecretCipher {

    override fun encrypt(plain: String): String = AesGcm.encrypt(plain, keyProvider.getOrCreateKey())

    override fun decrypt(cipherText: String): String = AesGcm.decrypt(cipherText, keyProvider.getOrCreateKey())

    companion object {
        const val TRONCLASS_KEY_ALIAS = "chd_tronclass_session"
    }
}

/**
 * [v202] 畅课登录态在偏好文件里的底层读写，供 [TronClassTokenVault] 完成读取、迁移与异常清理。
 */
interface TronClassTokenStorage {
    /** 返回 (密文, 旧版明文) */
    suspend fun readCipherAndLegacy(): Pair<String?, String?>

    /** 写入密文并清除旧版明文 */
    suspend fun writeCipherAndClearLegacy(cipher: String)

    /** 同时清除密文与旧版明文 */
    suspend fun clearBoth()

    /** 只清除旧版明文 */
    suspend fun clearLegacyOnly()
}

/**
 * [v202] 畅课登录态加密存储与旧明文一次性迁移。
 *
 * - 新写入一律加密后才落盘；加密失败抛 [CredentialStoreException]，绝不降级成明文。
 * - 读取时若只存在旧版明文，加锁迁移为密文并立即删除明文；迁移失败则清除明文并返回空。
 * - 读取时若密文损坏或密钥不匹配，删除密文并返回空。
 * - 日志只写结果与异常类名，绝不写入登录态、密文或向量。
 */
class TronClassTokenVault(
    private val cipher: SecretCipher = KeystoreSecretCipher(),
    private val logger: (String) -> Unit = { AppLogger.w(TAG, it) }
) {

    private val migrationMutex = Mutex()

    /**
     * 加密畅课登录态以备保存。
     * @throws IllegalArgumentException 登录态为空
     * @throws CredentialStoreException 密钥库或加密失败
     */
    fun encryptForSave(token: String): String {
        require(token.isNotBlank()) { "畅课登录态不能为空" }
        return try {
            cipher.encrypt(token)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger("畅课登录态加密失败（${e.javaClass.simpleName}）")
            throw CredentialStoreException()
        }
    }

    /**
     * 解析畅课登录态：优先解密密文；仅有旧版明文时执行一次加密迁移。
     */
    suspend fun resolveToken(
        cipherText: String?,
        legacyPlain: String?,
        storage: TronClassTokenStorage
    ): String? {
        if (!cipherText.isNullOrBlank()) {
            return decryptExisting(cipherText, legacyPlain, storage)
        }
        if (legacyPlain.isNullOrBlank()) return null

        return migrationMutex.withLock {
            // 加锁后再读一次，避免多个监听方并发重复迁移
            val (latestCipher, latestLegacy) = storage.readCipherAndLegacy()
            if (!latestCipher.isNullOrBlank()) {
                return@withLock decryptExisting(latestCipher, latestLegacy, storage)
            }
            if (latestLegacy.isNullOrBlank()) return@withLock null
            migrateLegacy(latestLegacy, storage)
        }
    }

    private suspend fun decryptExisting(
        cipherText: String,
        legacyPlain: String?,
        storage: TronClassTokenStorage
    ): String? {
        return try {
            val plain = cipher.decrypt(cipherText)
            if (!legacyPlain.isNullOrBlank()) {
                runCatching { storage.clearLegacyOnly() }
                    .onFailure { logger("清理残留旧版登录态未完成（${it.javaClass.simpleName}）") }
            }
            plain
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger("畅课登录态读取失败，已清除密文（${e.javaClass.simpleName}）")
            runCatching { storage.clearBoth() }
                .onFailure { cleanup ->
                    logger("清除畅课密文未完成（${cleanup.javaClass.simpleName}）")
                }
            null
        }
    }

    private suspend fun migrateLegacy(
        legacyPlain: String,
        storage: TronClassTokenStorage
    ): String? {
        return try {
            val encrypted = cipher.encrypt(legacyPlain)
            storage.writeCipherAndClearLegacy(encrypted)
            logger("已将旧版畅课登录态迁移为加密存储")
            legacyPlain
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger("旧版畅课登录态加密迁移失败，已清除明文（${e.javaClass.simpleName}）")
            runCatching { storage.clearLegacyOnly() }
                .onFailure { cleanup ->
                    logger("清除旧版明文未完成（${cleanup.javaClass.simpleName}）")
                }
            null
        }
    }

    companion object {
        private const val TAG = "TronClassTokenVault"
    }
}
