package com.example.course_schedule_for_chd_v002.service.checkin.polling

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [v152] E2 判型扩展矩阵单测（L1 §1 / §7 契约；既有矩阵在 TronClassPollParseTest）：
 * - source="qr" → QR（ignoreCase："QR"/"Qr"）；
 * - number 冲突安全侧：isNumber=true + source="qr" → NUMBER（number 证据优先不变）；
 * - QR 与 radar 冲突：QR 分支优先级第二位（source="qr" + isRadar=true → QR）；
 * - type 字段不参与判型（恒 "another"，契约继续）；
 * - 判据缺失仍 UNKNOWN（现有行为零改动锚）。
 */
class RollcallKindQrExtensionTest {

    @Test
    fun `source qr maps to QR`() {
        assertEquals(RollcallKind.QR, TronClassPoller.rollcallKind("qr", null, null))
        assertEquals(RollcallKind.QR, TronClassPoller.rollcallKind("qr", false, false))
    }

    @Test
    fun `source qr is case insensitive`() {
        assertEquals(RollcallKind.QR, TronClassPoller.rollcallKind("QR", null, null))
        assertEquals(RollcallKind.QR, TronClassPoller.rollcallKind("Qr", false, false))
    }

    @Test
    fun `number conflict keeps safety side - isNumber wins over source qr`() {
        // 安全侧纪律（L1 §1 优先级 1）：误判 NUMBER = 不提交（引导手输），不得被 qr 分支越过
        assertEquals(
            RollcallKind.NUMBER,
            TronClassPoller.rollcallKind("qr", isNumber = true, isRadar = null)
        )
        assertEquals(
            RollcallKind.NUMBER,
            TronClassPoller.rollcallKind("qr", isNumber = true, isRadar = true)
        )
        assertEquals(
            RollcallKind.NUMBER,
            TronClassPoller.rollcallKind("number", isNumber = null, isRadar = null)
        )
    }

    @Test
    fun `qr outranks radar evidence - priority 2 over 3`() {
        assertEquals(
            RollcallKind.QR,
            TronClassPoller.rollcallKind("qr", isNumber = false, isRadar = true)
        )
    }

    @Test
    fun `radar evidence still maps to RADAR when no qr source`() {
        assertEquals(RollcallKind.RADAR, TronClassPoller.rollcallKind("radar", null, null))
        assertEquals(RollcallKind.RADAR, TronClassPoller.rollcallKind(null, false, true))
    }

    @Test
    fun `missing evidence still UNKNOWN`() {
        assertEquals(RollcallKind.UNKNOWN, TronClassPoller.rollcallKind(null, null, null))
        assertEquals(RollcallKind.UNKNOWN, TronClassPoller.rollcallKind("bluetooth", false, false))
        assertEquals(RollcallKind.UNKNOWN, TronClassPoller.rollcallKind("", false, false))
    }

    @Test
    fun `ongoing rollcall with qr source gets QR kind`() {
        // 经 OngoingRollcall.kind 的完整链路（parseOngoingRollcalls → rollcallKind 单源）
        val json = """{"rollcalls":[{"id":664449,"source":"qr","isNumber":false,"isRadar":false}]}"""
        val found = TronClassPoller.parseOngoingRollcalls(json)
            as TronClassPollResult.FoundCheckIn
        assertEquals(RollcallKind.QR, found.rollcalls[0].kind)
    }

    @Test
    fun `type another never participates in kind`() {
        // type 恒 "another"（v150 实测），继续不参与判型：type 提供不了任何证据
        val json = """{"rollcalls":[{"id":1,"type":"another","source":"qr"}]}"""
        val found = TronClassPoller.parseOngoingRollcalls(json)
            as TronClassPollResult.FoundCheckIn
        assertEquals(RollcallKind.QR, found.rollcalls[0].kind)
        assertEquals(RollcallKind.UNKNOWN, TronClassPoller.rollcallKind(null, null, null))
    }
}
