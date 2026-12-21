package com.example.course_schedule_for_chd_v002.service.checkin.reconnect

import com.example.course_schedule_for_chd_v002.data.repository.ReloginOutcome
import com.example.course_schedule_for_chd_v002.data.repository.SilentReloginCoordinator

/**
 * [v180] 自动重连对静默重登的两个用法：握着重登那把锁跑一段，发起一次重登。
 * 包一层是为了单测能换成假的，不用去模仿协调器的泛型方法。
 *
 * 生产用 [CoordinatorReloginGate]，直接转给协调器。
 */
interface ReloginGate {
    /** 持锁执行。重登进行中来的会等它结束。不要在里面调 [ensureLoggedIn]：这把锁不可重入，会死等 */
    suspend fun <T> exclusive(block: suspend () -> T): T

    /** 确保已登录。登录已过期时才调 */
    suspend fun ensureLoggedIn(): ReloginOutcome
}

/** 转给协调器的实现 */
class CoordinatorReloginGate(
    private val coordinator: SilentReloginCoordinator,
) : ReloginGate {
    override suspend fun <T> exclusive(block: suspend () -> T): T = coordinator.exclusive(block)

    override suspend fun ensureLoggedIn(): ReloginOutcome = coordinator.ensureLoggedIn()
}

/** [v180] 有没有网。换票客户端发起前先判（契约层 §2.7「执行位置」）。包一层是为了单测能换 */
class NetworkGate(private val isOnlineCheck: () -> Boolean) {
    fun isOnline(): Boolean = isOnlineCheck()
}
