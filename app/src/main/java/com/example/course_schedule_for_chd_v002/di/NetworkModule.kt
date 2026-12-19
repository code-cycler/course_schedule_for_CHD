package com.example.course_schedule_for_chd_v002.di

import com.example.course_schedule_for_chd_v002.data.remote.api.CasApi
import com.example.course_schedule_for_chd_v002.data.remote.api.CasLoginFlow
import com.example.course_schedule_for_chd_v002.data.remote.api.EamsApi
import com.example.course_schedule_for_chd_v002.data.remote.client.CookieManager
import com.example.course_schedule_for_chd_v002.data.remote.client.EamsClient
import org.koin.dsl.module

/**
 * 网络 Koin 模块
 * 提供网络相关的依赖注入配置
 */
val networkModule = module {
    // Cookie 管理器（单例）
    single { CookieManager() }

    // HTTP 客户端封装
    single { EamsClient(get()) }

    // OkHttp 客户端
    single { get<EamsClient>().okHttpClient }

    // CAS 认证 API
    // [v162] 用静默重登专用的客户端：学号与密码只经它发出（不带记请求体的日志拦截器）
    single { CasApi(client = get<EamsClient>().credentialClient) }

    // [v162] 登录并确认登录态有效的流程：预判 → 取登录页 → 加密 → 提交 → 教务确认
    single { CasLoginFlow(casApi = get(), eamsApi = get()) }

    // 教务系统 API
    single { EamsApi(get()) }
}
