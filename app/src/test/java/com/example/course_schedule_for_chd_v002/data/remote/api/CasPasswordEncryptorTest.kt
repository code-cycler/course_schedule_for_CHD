package com.example.course_schedule_for_chd_v002.data.remote.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.InvalidKeyException
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random

/**
 * [v162] 密码加密器单元测试（构建层 S1 乙）
 *
 * 加密本体用固定向量对照别的实现：期望值由 OpenSSL 命令行与 Python cryptography 库各算一次，两者一致（2026-12-19）。
 * 随机前缀与向量用固定种子复现脚本的取值顺序。测试数据全是假的。
 */
class CasPasswordEncryptorTest {

    private companion object {
        /** 假盐：字母表的前 16 个字符 */
        const val SALT = "ABCDEFGHJKMNPQRS"

        /** 假向量：字母表第 17 至 32 个字符 */
        const val IV = "TWXYZabcdefhijkm"

        const val PASSWORD = "FAKE_PASSWORD_abc123"

        /** 明文 = 64 个随机字符 + 密码，按上面两个常量拼出来 */
        fun plain() = CasPasswordEncryptor.AES_CHARS.take(48) + CasPasswordEncryptor.AES_CHARS.take(16) + PASSWORD

        /** OpenSSL 与 Python cryptography 库对同一组输入算出的 Base64 */
        const val EXPECTED_BY_OPENSSL = "IQ315p63NH9XhsbKdDpG4UwmFf9+svYDrN/Cx0CNhjb1E4nanBB8lo37+9tYkErQxYDqGHuL2Vme4tyOSuJTo0tyobezKJR8Ku3XLJm4GVvE4pQ74RjYZ0/znNVHWtH2"

        fun decryptAes(base64: String, salt: String, iv: String): String {
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(salt.toByteArray(Charsets.UTF_8), "AES"), IvParameterSpec(iv.toByteArray(Charsets.UTF_8)))
            return String(cipher.doFinal(java.util.Base64.getDecoder().decode(base64)), Charsets.UTF_8)
        }
    }

    @Test
    fun `encryptAes matches the vector computed by two independent implementations`() {
        assertEquals(EXPECTED_BY_OPENSSL, CasPasswordEncryptor.encryptAes(plain(), SALT, IV))
    }

    @Test
    fun `encryptAes trims surrounding whitespace off the salt like the page script does`() {
        assertEquals(
            CasPasswordEncryptor.encryptAes(plain(), SALT, IV),
            CasPasswordEncryptor.encryptAes(plain(), "  $SALT \n", IV)
        )
    }

    @Test
    fun `encrypt builds the plaintext as 64 random chars plus password and a 16 char iv`() {
        val seed = 20261219L
        val encrypted = CasPasswordEncryptor.encrypt(PASSWORD, SALT, Random(seed))

        // 同一种子的另一份随机源复现脚本的取值顺序：先取 64 个字符，再取 16 个字符
        val mirror = Random(seed)
        val expectedPlain = CasPasswordEncryptor.randomString(64, mirror) + PASSWORD
        val expectedIv = CasPasswordEncryptor.randomString(16, mirror)
        assertEquals(CasPasswordEncryptor.encryptAes(expectedPlain, SALT, expectedIv), encrypted)

        // 解开看结构：以密码结尾，前缀 64 个字符全部来自字母表
        val decrypted = decryptAes(encrypted, SALT, expectedIv)
        assertEquals(64 + PASSWORD.length, decrypted.length)
        assertTrue(decrypted.endsWith(PASSWORD))
        assertTrue(decrypted.take(64).all { CasPasswordEncryptor.AES_CHARS.indexOf(it) >= 0 })
        // 向量也全部来自字母表
        assertTrue(expectedIv.all { CasPasswordEncryptor.AES_CHARS.indexOf(it) >= 0 })
    }

    @Test
    fun `encrypt never repeats the random prefix or iv`() {
        assertNotEquals(
            CasPasswordEncryptor.encrypt(PASSWORD, SALT),
            CasPasswordEncryptor.encrypt(PASSWORD, SALT)
        )
    }

    @Test
    fun `encryptAes rejects a salt that is not a valid key length`() {
        assertThrows(InvalidKeyException::class.java) {
            CasPasswordEncryptor.encryptAes(plain(), "short", IV)
        }
    }

    @Test
    fun `alphabet is the 48 characters from the public page script`() {
        assertEquals("ABCDEFGHJKMNPQRSTWXYZabcdefhijkmnprstwxyz2345678", CasPasswordEncryptor.AES_CHARS)
        assertEquals(48, CasPasswordEncryptor.AES_CHARS.length)
    }

    @Test
    fun `randomString only draws from the alphabet`() {
        val chars = CasPasswordEncryptor.randomString(1000, Random(7))
        assertEquals(1000, chars.length)
        assertTrue(chars.all { CasPasswordEncryptor.AES_CHARS.indexOf(it) >= 0 })
    }
}
