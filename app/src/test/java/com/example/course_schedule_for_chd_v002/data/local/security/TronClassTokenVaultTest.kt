package com.example.course_schedule_for_chd_v002.data.local.security

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.ProviderException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * [v202] 畅课登录态加密存储与旧明文迁移单测。
 * 使用假密钥与内存存储，测试数据全是假的。
 */
class TronClassTokenVaultTest {

    private companion object {
        const val TOKEN = "FAKE_SESSION_COOKIE=abc123xyz"
    }

    private class FakeKeyProvider : CredentialStore.KeyProvider {
        var key: SecretKey = newKey()
        var failure: Exception? = null

        override fun getOrCreateKey(): SecretKey {
            failure?.let { throw it }
            return key
        }

        fun newKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    }

    private class FakeStorage(
        var cipher: String? = null,
        var legacy: String? = null,
    ) : TronClassTokenStorage {
        override suspend fun readCipherAndLegacy(): Pair<String?, String?> = cipher to legacy

        override suspend fun writeCipherAndClearLegacy(cipher: String) {
            this.cipher = cipher
            this.legacy = null
        }

        override suspend fun clearBoth() {
            cipher = null
            legacy = null
        }

        override suspend fun clearLegacyOnly() {
            legacy = null
        }
    }

    private lateinit var keyProvider: FakeKeyProvider
    private lateinit var logs: MutableList<String>
    private lateinit var vault: TronClassTokenVault

    private fun build() {
        keyProvider = FakeKeyProvider()
        logs = mutableListOf()
        vault = TronClassTokenVault(
            cipher = KeystoreSecretCipher(keyProvider),
            logger = { logs += it },
        )
    }

    @Test
    fun `encryptForSave produces non-plaintext cipher and decrypts back`() = runTest {
        build()
        val cipher = vault.encryptForSave(TOKEN)
        val storage = FakeStorage(cipher = cipher)

        assertNotEquals(TOKEN, cipher)
        assertFalse(cipher.contains(TOKEN))
        assertEquals(TOKEN, vault.resolveToken(cipher, null, storage))
    }

    @Test
    fun `legacy plaintext token is migrated to cipher and plaintext removed`() = runTest {
        build()
        val storage = FakeStorage(cipher = null, legacy = TOKEN)

        val resolved = vault.resolveToken(null, TOKEN, storage)

        assertEquals(TOKEN, resolved)
        assertNull(storage.legacy)
        assertTrue(!storage.cipher.isNullOrBlank())
        assertFalse(storage.cipher!!.contains(TOKEN))
        assertEquals(TOKEN, vault.resolveToken(storage.cipher, null, storage))
    }

    @Test
    fun `migration failure clears legacy plaintext and returns null without leaking`() = runTest {
        build()
        keyProvider.failure = ProviderException(TOKEN)
        val storage = FakeStorage(cipher = null, legacy = TOKEN)

        assertNull(vault.resolveToken(null, TOKEN, storage))

        assertNull(storage.legacy)
        assertNull(storage.cipher)
        assertTrue(logs.single().contains("ProviderException"))
        assertFalse(logs.single().contains(TOKEN))
    }

    @Test
    fun `tampered cipher clears both keys and returns null`() = runTest {
        build()
        val cipher = vault.encryptForSave(TOKEN)
        val tampered = cipher.dropLast(2) + "AA"
        val storage = FakeStorage(cipher = tampered, legacy = "STALE_LEGACY")

        assertNull(vault.resolveToken(tampered, "STALE_LEGACY", storage))

        assertNull(storage.cipher)
        assertNull(storage.legacy)
    }

    @Test
    fun `key mismatch clears cipher and returns null`() = runTest {
        build()
        val cipher = vault.encryptForSave(TOKEN)
        val storage = FakeStorage(cipher = cipher)
        keyProvider.key = keyProvider.newKey()

        assertNull(vault.resolveToken(cipher, null, storage))
        assertNull(storage.cipher)
    }

    @Test
    fun `encryptForSave throws CredentialStoreException on keystore failure`() {
        build()
        keyProvider.failure = ProviderException(TOKEN)

        var thrown: CredentialStoreException? = null
        try {
            vault.encryptForSave(TOKEN)
        } catch (e: CredentialStoreException) {
            thrown = e
        }

        assertTrue(thrown != null)
        assertFalse(logs.single().contains(TOKEN))
    }

    @Test
    fun `when cipher already exists residual legacy plaintext is cleaned up`() = runTest {
        build()
        val cipher = vault.encryptForSave(TOKEN)
        val storage = FakeStorage(cipher = cipher, legacy = "OLD_PLAIN")

        assertEquals(TOKEN, vault.resolveToken(cipher, "OLD_PLAIN", storage))
        assertNull(storage.legacy)
        assertEquals(cipher, storage.cipher)
    }
}
