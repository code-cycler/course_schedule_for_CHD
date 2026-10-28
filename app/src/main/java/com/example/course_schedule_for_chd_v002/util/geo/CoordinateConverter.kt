package com.example.course_schedule_for_chd_v002.util.geo

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * [v139] C4 WGS-84 ⇄ GCJ-02 坐标转换（纯函数，JVM 可测）。
 *
 * 畅课雷达签到提交 body 要求 GCJ-02（B5 §6.1：畅课客户端上报前已做 WGS84→GCJ02 转换），
 * 而本 App 位置库 [com.example.course_schedule_for_chd_v002.domain.model.CheckInLocation]
 * 与 Android 系统 Mock 定位统一 WGS-84——提交链经 [wgs84ToGcj02] 转换后上报；
 * C3 地图选点若走高德瓦片（GCJ-02）则回传经 [gcj02ToWgs84] 转回 WGS-84 入库，两端共用本单例。
 *
 * 算法 = 公开 GCJ-02 偏移公式（业界通用实现）；境外坐标（本算法适用域外）原样返回。
 * 逆变换用不动点迭代（w ← g − delta(w)，三次）精确逆解，回环误差厘米级——见单测锚。
 * 真实「已知点对」观测锚（误差 ≤5m 断言）留 A2' 真机校准期补（本批以回环锚 + 偏移量级锚替代）。
 */
object CoordinateConverter {

    /** 克拉索夫斯基椭球长半轴（GCJ-02 偏移公式参数） */
    private const val A = 6378245.0

    /** 第一偏心率平方 */
    private const val EE = 0.00669342162296594323

    /** WGS-84 → GCJ-02；境外（公式适用域外）原样返回 */
    fun wgs84ToGcj02(wgsLat: Double, wgsLng: Double): Pair<Double, Double> {
        if (isOutOfChina(wgsLat, wgsLng)) return wgsLat to wgsLng
        val (dLat, dLng) = delta(wgsLat, wgsLng)
        return (wgsLat + dLat) to (wgsLng + dLng)
    }

    /** GCJ-02 → WGS-84；境外原样返回。迭代精确逆解（三次，回环误差远小于简式一次修正的米级） */
    fun gcj02ToWgs84(gcjLat: Double, gcjLng: Double): Pair<Double, Double> {
        if (isOutOfChina(gcjLat, gcjLng)) return gcjLat to gcjLng
        var wgsLat = gcjLat
        var wgsLng = gcjLng
        repeat(3) {
            val (dLat, dLng) = delta(wgsLat, wgsLng)
            wgsLat = gcjLat - dLat
            wgsLng = gcjLng - dLng
        }
        return wgsLat to wgsLng
    }

    /** GCJ-02 公式适用域判定（中国疆界外包矩形外不偏移） */
    fun isOutOfChina(lat: Double, lng: Double): Boolean =
        lng < 72.004 || lng > 137.8347 || lat < 0.8293 || lat > 55.8271

    /** 两点近似平面距离（米）——单测锚与偏移量级断言用 */
    fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = (lat2 - lat1) * 111_320.0
        val dLng = (lng2 - lng1) * 111_320.0 * cos(Math.toRadians((lat1 + lat2) / 2))
        return sqrt(dLat * dLat + dLng * dLng)
    }

    /** 偏移量（度）：公开 GCJ-02 公式（transformLat/Lng + 椭球修正） */
    private fun delta(lat: Double, lng: Double): Pair<Double, Double> {
        var dLat = transformLat(lng - 105.0, lat - 35.0)
        var dLng = transformLng(lng - 105.0, lat - 35.0)
        val radLat = Math.toRadians(lat)
        var magic = sin(radLat)
        magic = 1 - EE * magic * magic
        val sqrtMagic = sqrt(magic)
        dLat = (dLat * 180.0) / ((A * (1 - EE)) / (magic * sqrtMagic) * PI)
        dLng = (dLng * 180.0) / (A / sqrtMagic * cos(radLat) * PI)
        return dLat to dLng
    }

    private fun transformLat(x: Double, y: Double): Double {
        var ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(y * PI) + 40.0 * sin(y / 3.0 * PI)) * 2.0 / 3.0
        ret += (160.0 * sin(y / 12.0 * PI) + 320.0 * sin(y * PI / 30.0)) * 2.0 / 3.0
        return ret
    }

    private fun transformLng(x: Double, y: Double): Double {
        var ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0
        ret += (150.0 * sin(x / 12.0 * PI) + 300.0 * sin(x / 30.0 * PI)) * 2.0 / 3.0
        return ret
    }
}
