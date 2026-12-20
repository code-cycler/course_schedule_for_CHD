package com.example.course_schedule_for_chd_v002.domain.repository

/**
 * [v173] 「登录已过期」没救回来的原因。
 *
 * 仓库层的取数入口收到「登录已过期」后调静默重登。没重登成功时，把原因放进 [SessionExpiredException]，
 * 调用方据此提示与留痕（构建层 S3a 触发点第 3 条）。取值与留痕的原因档一一对应，由界面层映射。
 * 类型本身就是全部信息：不带账号、登录态、页面或响应的任何内容
 */
enum class ReloginFailure {
    /** 开关关、没存密码或学号，或密码读不出来 */
    NOT_CONFIGURED,

    /** 要验证码。已挂起 */
    CAPTCHA_REQUIRED,

    /** 密码错误。已挂起，密码已清、开关已关 */
    WRONG_PASSWORD,

    /** 登录页改版。已挂起 */
    PAGE_CHANGED,

    /** 挂起中，但存的原因认不出 */
    SUSPENDED,

    /** 冷却中 */
    COOLING,

    /** 网络不通 */
    NETWORK,

    /** 其它。包括重登成功、重发原请求后又过期 */
    UNKNOWN,
}
