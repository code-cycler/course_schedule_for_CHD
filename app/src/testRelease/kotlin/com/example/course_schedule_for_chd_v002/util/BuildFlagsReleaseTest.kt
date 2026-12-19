package com.example.course_schedule_for_chd_v002.util

import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * [v160] 正式包的构建类型常量。本文件只在 testRelease 源集里，只对正式包跑。
 * 调试包那份断言在 testDebug 源集的 BuildFlagsDebugTest 里。
 * 两个都是假，是契约层 §2.5「正式包无入口」在代码里的落点。
 */
class BuildFlagsReleaseTest {

    @Test
    fun `release build turns both switches off`() {
        assertFalse(BuildFlags.NUMBER_UI)
        assertFalse(BuildFlags.QR_UI)
    }

    @Test
    fun `release build does not dump the course table`() {
        // [v164] 正式包不写课表诊断输出（构建层 S1 甲：诊断输出仅调试包）
        assertFalse(BuildFlags.DUMP_COURSE_TABLE)
    }

    @Test
    fun `release build does not carry the maintenance tools`() {
        // [v168] 换票链探测与三个维护动作不进正式包（构建层 S1 丙、丁）
        assertFalse(BuildFlags.MAINTENANCE_TOOLS)
    }
}
