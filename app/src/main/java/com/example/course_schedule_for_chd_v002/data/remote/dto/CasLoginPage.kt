package com.example.course_schedule_for_chd_v002.data.remote.dto

/**
 * 统一认证登录页里提交表单要用的隐藏字段与加密盐（[v162] 登录客户端改造，构建层接口规格）。
 *
 * 不做成数据类：数据类默认的 toString 会把隐藏字段与盐整串带出来，容易被日志顺手打印。
 * 这几项属于登录页的原文，日志红线不许写。
 */
class CasLoginPage(
    val lt: String?,           // 登录令牌，可为空
    val execution: String,     // 执行标识，缺了判「登录页改版」
    val eventId: String,       // 事件标识，通常是 "submit"
    val cllt: String,
    val dllt: String,
    val rmShown: String,
    val salt: String,          // 加密盐（登录页的 pwdEncryptSalt），缺了判「登录页改版」
    val needCaptcha: Boolean   // 登录页的验证码标记：内嵌脚本里 needCaptcha 为真
)
