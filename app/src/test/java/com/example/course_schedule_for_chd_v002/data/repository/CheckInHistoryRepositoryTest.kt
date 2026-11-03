package com.example.course_schedule_for_chd_v002.data.repository

import com.example.course_schedule_for_chd_v002.data.local.database.CheckInHistoryDao
import com.example.course_schedule_for_chd_v002.data.local.database.entity.CheckInHistoryEntity
import com.example.course_schedule_for_chd_v002.service.checkin.polling.RollcallKind
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * [v152] E2 签到历史仓库单测（L1 §5.1–5.2 契约）。
 *
 * 取舍说明：项目测试栈无 Robolectric / room-testing（纯 JVM，AGP 依赖零新增约束），
 * Room in-memory 起不了——对齐既有 CourseRepositoryImplTest 范式，mockk 注入 DAO，
 * 验证 record() 事件→实体转换单源（kind.name / channel.label 闭集落库）与
 * recent/all/clear 委托；「occurredAt 倒序」由 DAO SQL `ORDER BY occurredAt DESC`
 * 语义 + Flow 委托锚定（SQL 真执行留给装机验证）。
 */
class CheckInHistoryRepositoryTest {

    private lateinit var dao: CheckInHistoryDao
    private lateinit var repository: CheckInHistoryRepository

    @Before
    fun setup() {
        dao = mockk(relaxed = true)
        repository = CheckInHistoryRepository(dao)
    }

    private fun event(
        rollcallId: String = "664449",
        kind: RollcallKind = RollcallKind.QR,
        outcome: String = "SUBMITTED",
        channel: CheckInChannel = CheckInChannel.MANUAL,
        sourceRaw: String? = "qr",
        courseHint: String? = "高等数学",
        errorCode: String? = null,
        occurredAt: Long = 1_700_000_000_000
    ) = CheckInHistoryEvent(
        rollcallId = rollcallId, kind = kind, outcome = outcome, channel = channel,
        sourceRaw = sourceRaw, courseHint = courseHint, errorCode = errorCode,
        occurredAt = occurredAt
    )

    @Test
    fun `record converts event to entity with closed-set columns`() = runTest {
        coEvery { dao.insert(any()) } returns 1L

        val id = repository.record(
            event(kind = RollcallKind.QR, channel = CheckInChannel.GUIDANCE, errorCode = "qr_code_expired")
        )

        assertEquals(1L, id)
        val slot = slot<CheckInHistoryEntity>()
        coVerify(exactly = 1) { dao.insert(capture(slot)) }
        val saved = slot.captured
        assertEquals("664449", saved.rollcallId)
        assertEquals("QR", saved.kind)              // RollcallKind.name 闭集
        assertEquals("Guidance", saved.channel)     // channel.label 闭集
        assertEquals("qr", saved.sourceRaw)
        assertEquals("高等数学", saved.courseHint)
        assertEquals("qr_code_expired", saved.errorCode)
        assertEquals(1_700_000_000_000, saved.occurredAt)
    }

    @Test
    fun `record maps every kind and channel enum value`() = runTest {
        coEvery { dao.insert(any()) } returns 1L
        // 闭集全量映射：kind 四值 / channel 四值（列值即 .name/.label）
        RollcallKind.entries.forEach { kind ->
            CheckInChannel.entries.forEach { channel ->
                repository.record(event(kind = kind, channel = channel))
            }
        }
        coVerify(exactly = RollcallKind.entries.size * CheckInChannel.entries.size) {
            dao.insert(any())
        }
    }

    @Test
    fun `recent delegates with limit and returns dao flow`() = runTest {
        val rows = listOf(
            CheckInHistoryEntity(
                id = 2, rollcallId = "b", kind = "QR", outcome = "SKIP_QR_DETECTED",
                channel = "Guidance", occurredAt = 2_000L
            ),
            CheckInHistoryEntity(
                id = 1, rollcallId = "a", kind = "NUMBER", outcome = "SUBMITTED",
                channel = "Auto", occurredAt = 1_000L
            )
        ) // 模拟 DAO 按 occurredAt 倒序返回
        coEvery { dao.recent(10) } returns flowOf(rows)

        val flow = repository.recent(10)
        val got = flow.first()
        assertEquals(rows, got)
        assertEquals(2_000L, got[0].occurredAt) // 倒序锚：新事件在前
        assertEquals(1_000L, got[1].occurredAt)
        coVerify(exactly = 1) { dao.recent(10) }
    }

    @Test
    fun `all delegates to dao`() = runTest {
        val rows = listOf<CheckInHistoryEntity>()
        coEvery { dao.all() } returns rows
        assertEquals(rows, repository.all())
        coVerify(exactly = 1) { dao.all() }
    }

    @Test
    fun `clear delegates to dao`() = runTest {
        coEvery { dao.clear() } just Runs
        repository.clear()
        coVerify(exactly = 1) { dao.clear() }
    }

    @Test
    fun `count delegates to dao`() = runTest {
        coEvery { dao.count() } returns 7
        assertEquals(7, repository.count())
    }

    @Test
    fun `nullable fields survive conversion`() = runTest {
        coEvery { dao.insert(any()) } returns 1L
        repository.record(
            event(sourceRaw = null, courseHint = null, errorCode = null)
        )
        val slot = slot<CheckInHistoryEntity>()
        coVerify { dao.insert(capture(slot)) }
        assertEquals(null, slot.captured.sourceRaw)
        assertEquals(null, slot.captured.courseHint)
        assertEquals(null, slot.captured.errorCode)
    }
}
