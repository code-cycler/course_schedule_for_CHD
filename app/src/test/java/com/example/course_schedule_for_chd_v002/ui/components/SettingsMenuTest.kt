package com.example.course_schedule_for_chd_v002.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [v195] 侧边栏目录项顺序与阶段开关单元测试（dual-table-drawer-onboarding 契约层 §2.7，构建层 S3/S4）
 */
class SettingsMenuTest {

    @Test
    fun `stage S3 directory contains five fixed entries without onboarding`() {
        assertEquals(
            listOf("课表设置", "考试安排", "提醒与日历", "签到辅助", "数据"),
            settingsMenuEntries(includeOnboarding = false).map { it.label }
        )
    }

    @Test
    fun `stage S4 directory inserts onboarding between check-in assist and data`() {
        assertEquals(
            listOf("课表设置", "考试安排", "提醒与日历", "签到辅助", "上手引导", "数据"),
            settingsMenuEntries(includeOnboarding = true).map { it.label }
        )
    }
}
