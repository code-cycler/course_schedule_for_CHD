package com.example.course_schedule_for_chd_v002.util

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [v160] 调试包的构建类型常量。本文件只在 testDebug 源集里，只对调试包跑。
 * 正式包那份断言在 testRelease 源集的 BuildFlagsReleaseTest 里。
 */
class BuildFlagsDebugTest {

    @Test
    fun `debug build turns both switches on`() {
        assertTrue(BuildFlags.NUMBER_UI)
        assertTrue(BuildFlags.QR_UI)
    }

    @Test
    fun `debug build dumps the course table for diagnosis`() {
        // [v164] 课表直读的诊断输出仅调试包（构建层 S1 甲）
        assertTrue(BuildFlags.DUMP_COURSE_TABLE)
    }

    @Test
    fun `debug build carries the maintenance tools`() {
        // [v168] 换票链探测与三个维护动作仅调试包（构建层 S1 丙、丁）
        assertTrue(BuildFlags.MAINTENANCE_TOOLS)
    }
}
