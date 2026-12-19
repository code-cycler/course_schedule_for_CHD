package com.example.course_schedule_for_chd_v002.data.local.security

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.KeyGenerator
import java.security.ProviderException
import javax.crypto.SecretKey

/**
 * [v162] 凭据存储单元测试（构建层 S1 乙；契约层 §2.1「存储」）
 *
 * 密钥库在单元测试里用不了，所以密钥来源换成普通的 JVM 密钥，由测试随意换成别的密钥或让它抛异常，
 * 模拟密钥库的各种情形。系统密钥库本身要在真机上验（构建层 S1 人的操作顺序第 4 步）。
 * 测试数据全是假的。
 */
class CredentialStoreTest {

    private companion object {
        const val PASSWORD = "FAKE_PASSWORD_abc123"
    }

    /** 内存里的偏好 */
    private class FakePreferences : CredentialPreferences {
        var cipher: String? = null
        var enabled: Boolean = false

        override suspend fun getPasswordCipher(): String? = cipher

        override suspend fun savePasswordCipher(value: String?) {
            cipher = value
        }

        override suspend fun getSilentReloginEnabledOnce(): Boolean = enabled

        override suspend fun saveSilentReloginEnabled(enabled: Boolean) {
            this.enabled = enabled
        }
    }

    /** 普通的 JVM 密钥。可以换成别的密钥，或让它抛异常 */
    private class FakeKeyProvider : CredentialStore.KeyProvider {
        var key: SecretKey = newKey()
        var failure: Exception? = null
        var calls: Int = 0

        override fun getOrCreateKey(): SecretKey {
            calls++
            failure?.let { throw it }
            return key
        }

        fun newKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    }

    private lateinit var preferences: FakePreferences
    private lateinit var keyProvider: FakeKeyProvider
    private lateinit var logs: MutableList<String>
    private lateinit var store: CredentialStore

    private fun build() {
        preferences = FakePreferences()
        keyProvider = FakeKeyProvider()
        logs = mutableListOf()
        store = CredentialStore(preferences = preferences, keyProvider = keyProvider, logger = { logs += it })
    }

    @Test
    fun `save then read returns the same password and stores only cipher text`() = runTest {
        build()

        store.savePassword(PASSWORD)

        val stored = preferences.cipher!!
        assertNotEquals(PASSWORD, stored)
        assertFalse(stored.contains(PASSWORD))
        assertEquals(PASSWORD, store.readPassword())
    }

    @Test
    fun `saving the same password twice stores different cipher text`() = runTest {
        build()

        store.savePassword(PASSWORD)
        val first = preferences.cipher
        store.savePassword(PASSWORD)

        assertNotEquals(first, preferences.cipher)
        assertEquals(PASSWORD, store.readPassword())
    }

    @Test
    fun `tampered cipher text clears the stored cipher and switches the switch off`() = runTest {
        build()
        store.savePassword(PASSWORD)
        preferences.enabled = true
        preferences.cipher = preferences.cipher!!.dropLast(2) + "AA"

        assertNull(store.readPassword())

        assertNull(preferences.cipher)
        assertFalse(preferences.enabled)
    }

    @Test
    fun `cipher text that is not even base64 or too short is treated the same way`() = runTest {
        build()
        for (bad in listOf("not base64 !!", "AAAA")) {
            store.savePassword(PASSWORD)
            preferences.enabled = true
            preferences.cipher = bad

            assertNull(store.readPassword())
            assertNull(preferences.cipher)
            assertFalse(preferences.enabled)
        }
    }

    @Test
    fun `a key that no longer matches is treated as a decrypt failure`() = runTest {
        build()
        store.savePassword(PASSWORD)
        preferences.enabled = true
        // 比如清过数据后密钥重新生成过
        keyProvider.key = keyProvider.newKey()

        assertNull(store.readPassword())

        assertNull(preferences.cipher)
        assertFalse(preferences.enabled)
    }

    @Test
    fun `keystore failure on read clears and switches off and logs only the exception class name`() = runTest {
        build()
        store.savePassword(PASSWORD)
        preferences.enabled = true
        keyProvider.failure = ProviderException("FAKE keystore detail text")

        assertNull(store.readPassword())

        assertNull(preferences.cipher)
        assertFalse(preferences.enabled)
        assertEquals(1, logs.size)
        assertTrue(logs.single().contains("ProviderException"))
        assertFalse(logs.single().contains("FAKE keystore detail text"))
    }

    @Test
    fun `keystore failure on save throws and leaves the previously stored cipher untouched`() = runTest {
        build()
        store.savePassword(PASSWORD)
        val before = preferences.cipher
        keyProvider.failure = ProviderException("FAKE")

        val error = try {
            store.savePassword("FAKE_ANOTHER_PASSWORD")
            null
        } catch (e: CredentialStoreException) {
            e
        }

        assertTrue(error != null)
        assertEquals(CredentialStoreException.MESSAGE, error!!.message)
        assertEquals(before, preferences.cipher)
        keyProvider.failure = null
        assertEquals(PASSWORD, store.readPassword())
    }

    @Test
    fun `clearPassword removes the cipher and the next read never touches the key`() = runTest {
        build()
        store.savePassword(PASSWORD)

        store.clearPassword()
        val callsAfterClear = keyProvider.calls

        assertNull(preferences.cipher)
        assertNull(store.readPassword())
        assertEquals(callsAfterClear, keyProvider.calls)
    }

    @Test
    fun `an empty password is rejected before touching the key or preferences`() = runTest {
        build()

        var rejected = false
        try {
            store.savePassword("")
        } catch (e: IllegalArgumentException) {
            rejected = true
        }

        assertTrue(rejected)
        assertEquals(0, keyProvider.calls)
        assertNull(preferences.cipher)
    }

    @Test
    fun `logs never contain the password or the cipher text`() = runTest {
        build()
        store.savePassword(PASSWORD)
        val stored = preferences.cipher!!
        keyProvider.failure = ProviderException(PASSWORD)
        store.readPassword()
        keyProvider.failure = null
        preferences.cipher = stored
        preferences.enabled = true
        store.readPassword()

        assertTrue(logs.isNotEmpty())
        logs.forEach { line ->
            assertFalse(line.contains(PASSWORD))
            assertFalse(line.contains(stored))
            assertFalse(line.contains(stored.take(12)))
        }
    }
}
