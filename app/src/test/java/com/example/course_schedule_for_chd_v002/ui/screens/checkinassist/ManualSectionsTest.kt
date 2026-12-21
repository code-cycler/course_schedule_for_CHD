package com.example.course_schedule_for_chd_v002.ui.screens.checkinassist

import com.example.course_schedule_for_chd_v002.util.BuildFlags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [v160] 手册分节按构建类型生成（契约层 §2.5「手册」）：与二维码有关的 8 条挂在构建类型常量后面。
 * 在两种构建类型下都跑。开关做成参数，所以两种结果在两种构建下都能验证。
 */
class ManualSectionsTest {

    private val qrSectionTitle = "手动提交（二维码）"
    private val qrTestEntry = "「QR 识别测试」按钮"

    private val full = buildManualSections(qrUi = true)
    private val withoutQr = buildManualSections(qrUi = false)

    private fun entries(sections: List<ManualSection>): List<ManualEntry> = sections.flatMap { it.entries }

    private fun mentionsQr(entry: ManualEntry): Boolean {
        val words = listOf("二维码", "拍码", "QR")
        return words.any {
            entry.controlName.contains(it) || entry.what.contains(it) ||
                entry.whenToUse.contains(it) || entry.result.contains(it)
        }
    }

    @Test
    fun `qr build keeps the qr section with seven entries and the qr test entry`() {
        val qrSection = full.single { it.title == qrSectionTitle }
        assertEquals(7, qrSection.entries.size)
        // 与二维码有关的共 8 条：二维码分节整节 7 条（按分节归属算，不看文字），
        // 加上别的分节里唯一一条提到二维码的「QR 识别测试」按钮
        val outsideQrSection = entries(full.filterNot { it.title == qrSectionTitle })
        assertEquals(listOf(qrTestEntry), outsideQrSection.filter { mentionsQr(it) }.map { it.controlName })
        assertTrue(outsideQrSection.any { it.controlName == qrTestEntry })
    }

    @Test
    fun `non qr build drops the qr section and the qr test entry`() {
        assertFalse(withoutQr.any { it.title == qrSectionTitle })
        assertFalse(entries(withoutQr).any { it.controlName == qrTestEntry })
        assertEquals(entries(full).size - 8, entries(withoutQr).size)
    }

    @Test
    fun `non qr build keeps every other entry unchanged and in order`() {
        val keptFromFull = full
            .filterNot { it.title == qrSectionTitle }
            .flatMap { it.entries }
            .filterNot { it.controlName == qrTestEntry }
        assertEquals(keptFromFull, entries(withoutQr))
    }

    @Test
    fun `non qr build keeps the other sections in order`() {
        assertEquals(full.map { it.title }.filterNot { it == qrSectionTitle }, withoutQr.map { it.title })
    }

    @Test
    fun `non qr build never mentions qr in any title or entry`() {
        withoutQr.forEach { section ->
            assertFalse(section.title, section.title.contains("二维码") || section.title.contains("拍码"))
            assertFalse(section.subtitle, section.subtitle.contains("二维码") || section.subtitle.contains("拍码"))
        }
        entries(withoutQr).forEach { entry -> assertFalse(entry.controlName, mentionsQr(entry)) }
    }

    @Test
    fun `default follows the build flag of the running build`() {
        assertEquals(buildManualSections(BuildFlags.QR_UI), buildManualSections())
    }

    // ================ [v168] 调试维护的条目（构建层 S1 丙、丁）；[v177] 加「制造挂起现场」；[v178] 加「改坏畅课凭据」 ================

    private val maintenanceEntries = listOf(
        "「换票链探测」按钮",
        "「清除教务登录态」按钮",
        "「清除畅课登录态」按钮",
        "「立即自检一次」按钮",
        "「制造挂起现场」按钮",
        "「改坏畅课凭据」按钮"
    )
    private val withMaintenance = buildManualSections(qrUi = false, maintenance = true)
    private val withoutMaintenance = buildManualSections(qrUi = false, maintenance = false)

    @Test
    fun `maintenance build keeps the six entries at the end of the developer section`() {
        val developer = withMaintenance.single { it.title == "开发者选项" }
        assertEquals(maintenanceEntries, developer.entries.takeLast(6).map { it.controlName })
    }

    @Test
    fun `build without maintenance drops exactly the six entries and nothing else`() {
        assertEquals(entries(withMaintenance).size - 6, entries(withoutMaintenance).size)
        assertEquals(
            entries(withMaintenance).filterNot { it.controlName in maintenanceEntries },
            entries(withoutMaintenance)
        )
        assertEquals(withMaintenance.map { it.title }, withoutMaintenance.map { it.title })
    }

    @Test
    fun `the maintenance entries exist once each in the full manual`() {
        val fullEntries = entries(buildManualSections(qrUi = true, maintenance = true))
        maintenanceEntries.forEach { control ->
            assertEquals(control, 1, fullEntries.count { it.controlName == control })
        }
    }

    @Test
    fun `default follows the build flag of the running build for maintenance`() {
        assertEquals(buildManualSections(BuildFlags.QR_UI, BuildFlags.MAINTENANCE_TOOLS), buildManualSections())
    }
}
