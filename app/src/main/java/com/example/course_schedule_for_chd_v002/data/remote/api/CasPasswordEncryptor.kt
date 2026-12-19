package com.example.course_schedule_for_chd_v002.data.remote.api

import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.floor
import kotlin.random.Random

/**
 * [v162] 统一认证登录页的密码加密（构建层 S1 乙；契约层 §2.1「触发、守卫与失败处置」第 10 条）。
 *
 * 复刻登录页公开脚本 encrypt.js：
 * - 明文 = 64 个随机字符 + 密码
 * - 密钥 = 盐去掉首尾空白后的 UTF-8 字节
 * - 向量 = 16 个随机字符
 * - AES-CBC，Pkcs7 填充，输出 Base64
 *
 * 纯函数：随机源由调用方注入，单测用固定种子。
 */
object CasPasswordEncryptor {

    /** 登录页公开脚本里的随机字母表（48 个字符） */
    const val AES_CHARS = "ABCDEFGHJKMNPQRSTWXYZabcdefhijkmnprstwxyz2345678"

    /** 拼在密码前面的随机字符数 */
    const val RANDOM_PREFIX_LENGTH = 64

    /** 向量的字符数 */
    const val IV_LENGTH = 16

    private const val TRANSFORMATION = "AES/CBC/PKCS5Padding"

    /**
     * 按登录页脚本的方式加密密码
     * @param plain 明文密码
     * @param salt 登录页给的加密盐（pwdEncryptSalt）
     * @param random 随机源
     * @return Base64 字符串，提交时放进表单的 password 字段
     * @throws java.security.GeneralSecurityException 盐的长度不是合法的密钥长度等情形
     */
    fun encrypt(plain: String, salt: String, random: Random = Random.Default): String {
        val prefix = randomString(RANDOM_PREFIX_LENGTH, random)
        val iv = randomString(IV_LENGTH, random)
        return encryptAes(prefix + plain, salt, iv)
    }

    /**
     * 加密本体。随机前缀与向量由调用方显式给出，便于用固定向量对照别的实现
     * @throws java.security.GeneralSecurityException 盐的长度不是合法的密钥长度等情形
     */
    fun encryptAes(plain: String, salt: String, iv: String): String {
        val key = SecretKeySpec(salt.trim().toByteArray(Charsets.UTF_8), "AES")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, IvParameterSpec(iv.toByteArray(Charsets.UTF_8)))
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(encrypted)
    }

    /** 复刻脚本的 randomString：每个字符取「随机数 × 字母表长度」向下取整 */
    internal fun randomString(count: Int, random: Random): String = buildString(count) {
        repeat(count) {
            append(AES_CHARS[floor(random.nextDouble() * AES_CHARS.length).toInt()])
        }
    }
}
