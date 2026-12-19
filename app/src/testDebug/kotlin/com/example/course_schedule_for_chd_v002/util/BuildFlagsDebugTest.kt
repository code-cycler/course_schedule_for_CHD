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
}
