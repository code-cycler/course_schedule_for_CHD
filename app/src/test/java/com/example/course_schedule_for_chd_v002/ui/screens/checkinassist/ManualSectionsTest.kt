package com.example.course_schedule_for_chd_v002.ui.screens.checkinassist

import com.example.course_schedule_for_chd_v002.util.BuildFlags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * [v160] 手册分节按构建类型生成（契约层 §2.5「手册」）。在两种构建类型下都跑。
 * 开关做成参数，所以两种结果在两种构建下都能验证。
 * [v181] 与二维码有关的 8 条已随手动提交代码删除（F051），原来那组分流断言换成「删干净了」的守卫。
 */
class ManualSectionsTest {

    private fun entries(sections: List<ManualSection>): List<ManualEntry> = sections.flatMap { it.entries }

    // ================ [v181] 手动提交（二维码）那一节与「QR 识别测试」按钮已删（F051） ================

    @Test
    fun `the manual no longer carries the manual qr submission section or the qr test entry`() {
        val sections = buildManualSections(maintenance = true)

        assertFalse(sections.any { it.title.contains("二维码") || it.title.contains("拍码") })
        val all = entries(sections)
        assertFalse(all.any { it.controlName == "「QR 识别测试」按钮" })
        // 没有任何条目还在讲二维码、拍码或数字码的提交
        assertFalse(all.any {
            it.controlName.contains("二维码") || it.controlName.contains("拍码") ||
                it.controlName.contains("QR") || it.controlName.contains("数字码")
        })
    }

    // ================ [v168] 调试维护的条目（构建层 S1 丙、丁）；[v177] 加「制造挂起现场」；[v178] 加「改坏畅课凭据」；[v184] 加「发一条测试失效提醒」 ================

    private val maintenanceEntries = listOf(
        "「换票链探测」按钮",
        "「清除教务登录态」按钮",
        "「清除畅课登录态」按钮",
        "「立即自检一次」按钮",
        "「制造挂起现场」按钮",
        "「改坏畅课凭据」按钮",
        "「发一条测试失效提醒」按钮"
    )
    private val withMaintenance = buildManualSections(maintenance = true)
    private val withoutMaintenance = buildManualSections(maintenance = false)

    @Test
    fun `maintenance build keeps the seven entries at the end of the developer section`() {
        val developer = withMaintenance.single { it.title == "开发者选项" }
        assertEquals(maintenanceEntries, developer.entries.takeLast(7).map { it.controlName })
    }

    @Test
    fun `build without maintenance drops exactly the seven entries and nothing else`() {
        assertEquals(entries(withMaintenance).size - 7, entries(withoutMaintenance).size)
        assertEquals(
            entries(withMaintenance).filterNot { it.controlName in maintenanceEntries },
            entries(withoutMaintenance)
        )
        assertEquals(withMaintenance.map { it.title }, withoutMaintenance.map { it.title })
    }

    @Test
    fun `the maintenance entries exist once each in the full manual`() {
        val fullEntries = entries(buildManualSections(maintenance = true))
        maintenanceEntries.forEach { control ->
            assertEquals(control, 1, fullEntries.count { it.controlName == control })
        }
    }

    @Test
    fun `default follows the build flag of the running build for maintenance`() {
        assertEquals(buildManualSections(BuildFlags.MAINTENANCE_TOOLS), buildManualSections())
    }
}
