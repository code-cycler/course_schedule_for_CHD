package com.example.course_schedule_for_chd_v002.domain.repository

/**
 * [v158] 登录已过期：教务登录态失效。
 *
 * 普通异常的子类，不算网络错误。接口层与仓库层用这个类型表达「登录已过期」，
 * 调用方按类型分支，不再靠报错文字或页面内容特征去猜。
 * 文案固定为 [MESSAGE]；给用户的操作提示（如「请重新同步」）由界面层按类型另行组织。
 *
 * [v173] 带上没救回来的原因 [failure]：仓库层调过静默重登、没成功时填。
 * 刚发现过期、还没调重登时用默认值。原因只进留痕，不进给用户的提示
 */
class SessionExpiredException(
    val failure: ReloginFailure = ReloginFailure.UNKNOWN,
) : Exception(MESSAGE) {
    companion object {
        /** 固定文案。不含账号、登录态、页面或响应的任何内容 */
        const val MESSAGE = "登录已过期"
    }
}
