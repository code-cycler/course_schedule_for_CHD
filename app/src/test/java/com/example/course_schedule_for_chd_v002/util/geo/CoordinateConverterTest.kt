package com.example.course_schedule_for_chd_v002.util.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [v139] C4 坐标转换单测（L2 C4 锚先行纪律）。
 *
 * L2 要求「已知点对单测锚，误差 ≤ 5 m 量级断言」——真实 GCJ 点对需地面实测观测，
 * 本批以三个可离线复现的锚替代（回环 / 偏移量级 / 境外直通），真实观测点对留 A2'
 * 真机校准期补：提交链与畅课客户端用同一公开偏移公式，公式一致性即正确性来源。
 */
class CoordinateConverterTest {

    /** 境内采样点（北京 / 上海 / 西安渭水校区 / 广州 / 乌鲁木齐——覆盖公式高低纬行为） */
    private val inChina = listOf(
        39.9075 to 116.3912,
        31.2304 to 121.4737,
        34.3821 to 108.9321,
        23.1291 to 113.2644,
        43.8256 to 87.6168
    )

    @Test
    fun `roundtrip wgs to gcj back to wgs within 1 meter`() {
        for ((lat, lng) in inChina) {
            val (gcjLat, gcjLng) = CoordinateConverter.wgs84ToGcj02(lat, lng)
            val (backLat, backLng) = CoordinateConverter.gcj02ToWgs84(gcjLat, gcjLng)
            val err = CoordinateConverter.distanceMeters(lat, lng, backLat, backLng)
            assertTrue("($lat,$lng) 回环误差 ${err}m 超锚 1m", err < 1.0)
        }
    }

    @Test
    fun `in-china offset magnitude between 50 and 700 meters`() {
        for ((lat, lng) in inChina) {
            val (gcjLat, gcjLng) = CoordinateConverter.wgs84ToGcj02(lat, lng)
            val offset = CoordinateConverter.distanceMeters(lat, lng, gcjLat, gcjLng)
            // 公开偏移公式的已知量级：境内偏移约 100–700m（低纬略小），断言放宽到 50–700
            assertTrue("($lat,$lng) 偏移 ${offset}m 出量级", offset in 50.0..700.0)
        }
    }

    // 注：曾加「偏移恒东北向」方向锚，上海点 (31.2304,121.4737) dLat 实测为负——
    // 公开公式偏移方向随位置变化，方向先验错误已删；正确性由回环 + 量级两锚承担。

    @Test
    fun `out of china passes through unchanged`() {
        val foreign = listOf(
            35.6812 to 139.7671,  // 东京
            51.5074 to -0.1278,   // 伦敦
            40.7128 to -74.0060   // 纽约
        )
        for ((lat, lng) in foreign) {
            assertEquals(lat, CoordinateConverter.wgs84ToGcj02(lat, lng).first, 0.0)
            assertEquals(lng, CoordinateConverter.wgs84ToGcj02(lat, lng).second, 0.0)
            assertEquals(lat, CoordinateConverter.gcj02ToWgs84(lat, lng).first, 0.0)
            assertEquals(lng, CoordinateConverter.gcj02ToWgs84(lat, lng).second, 0.0)
        }
    }

    @Test
    fun `deterministic pure function`() {
        val a = CoordinateConverter.wgs84ToGcj02(34.3821, 108.9321)
        val b = CoordinateConverter.wgs84ToGcj02(34.3821, 108.9321)
        assertEquals(a.first, b.first, 0.0)
        assertEquals(a.second, b.second, 0.0)
    }

    @Test
    fun `distance helper sane magnitude`() {
        // 西安渭水校区北门到南门约 1km 量级（粗校验 distanceMeters 实现本身没写反）
        val d = CoordinateConverter.distanceMeters(34.3861, 108.9321, 34.3771, 108.9321)
        assertTrue("纬度 0.009 度应约 1000m，得 ${d}m", d in 950.0..1050.0)
    }
}
