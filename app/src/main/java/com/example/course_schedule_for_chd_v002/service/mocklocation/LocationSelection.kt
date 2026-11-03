package com.example.course_schedule_for_chd_v002.service.mocklocation

import com.example.course_schedule_for_chd_v002.domain.model.CheckInLocation

/**
 * [v114] 触发签到辅助时，决定使用哪个已保存位置的规则。
 * [v126] 教室匹配升级为 tag 集合语义（checkin-assist-v2 B1 / ADR-0007）：
 * - 课程名命中：linkedCourseIds 包含 courseName（由调用方补全：通知提取 → 课表推断）
 * - 教室命中：位置教室 tag 集合与「匹配教室集合」**任一交集即命中**
 * - 匹配教室集合 = 当前周活跃卡教室（activeRooms，调用方按 isWeekInRange 过滤出活跃卡解析）；
 *   本周无活跃卡时回退该课全教室并集（fallbackRooms，S6 分周换教室课）
 * [v134] 课程也升级为集合语义：多门课共用同一位置时，任一课程名命中即选中。
 * [v144] 教室优先两级匹配（用户反馈：一门课可能有多个教室，课程名歧义大）：
 * 第一级用「匹配教室集合」（当前节次活跃卡教室，无活跃卡回退全并集）精确圈定，
 * 教室级零命中才走第二级课程名匹配——当前节次教室是课表确定值，歧义最小。
 *
 * 各级内：唯一命中 → 直接用；多条命中且记忆在其中 → 用记忆。
 * [v150] 多候选自动选（ADR-0012，修订 ADR-0003 手选语义；2026-11-03 用户裁决）：
 * 级内多条命中且无记忆 → **按列表序自动选第一个**（Auto 携 chosenFromCandidates 供通知/日志
 * 留痕「N 个候选按优先级自动选用」）；**两级都零命中仍交手选**——无任何匹配信号时盲选
 * 风险不可接受（与「宁可降级不可乱试」纪律一致）。
 *
 * 纯函数，便于单元测试。
 */
object LocationSelection {

    sealed class Result {
        /** 无可用位置 */
        object Empty : Result()
        /**
         * 自动选用某位置。[v150] chosenFromCandidates = 该级命中候选总数（默认 1），
         * >1 时即「多候选按优先级自动选用」，消费方据此在通知中留错配追溯痕迹
         */
        data class Auto(val location: CheckInLocation, val chosenFromCandidates: Int = 1) : Result()
        /** 需用户手动选择，给出候选列表（[v150] 起仅两级零命中时出现） */
        data class NeedManual(val candidates: List<CheckInLocation>) : Result()
    }

    /**
     * [v148] v4 D1 选择轨迹（grill W01 Q10 链路可见性）：两级匹配各级命中的位置名 + 终态，
     * 供位置闸留痕（R1 教训：只有 SKIP_AMBIGUOUS(n=3) 一行，断点定位靠事后拉库推测）。
     */
    data class TracedResult(
        val result: Result,
        /** 第一级（教室 tag）命中的位置名列表 */
        val roomTierHits: List<String>,
        /** 第二级（课程名）命中的位置名列表 */
        val courseTierHits: List<String>
    )

    /**
     * @param locations 全部已保存位置
     * @param courseName 课程名提示（通知提取或课表推断；可空）
     * @param activeRooms 当前周活跃卡教室集合（空 = 无活跃卡）
     * @param fallbackRooms 该课全教室并集（activeRooms 为空时回退匹配用；课程未识别时为空）
     * @param rememberedLocationId 该课程上次手动选择的位置 ID（可空）
     */
    fun select(
        locations: List<CheckInLocation>,
        courseName: String?,
        activeRooms: Set<String>,
        fallbackRooms: Set<String>,
        rememberedLocationId: Long?
    ): Result = selectTraced(locations, courseName, activeRooms, fallbackRooms, rememberedLocationId).result

    /** [v148] 带轨迹版（select 的实现本体）：两级命中名单随终态一并返回（单一实现防口径漂移） */
    fun selectTraced(
        locations: List<CheckInLocation>,
        courseName: String?,
        activeRooms: Set<String> = emptySet(),
        fallbackRooms: Set<String> = emptySet(),
        rememberedLocationId: Long? = null
    ): TracedResult {
        if (locations.isEmpty()) return TracedResult(Result.Empty, emptyList(), emptyList())
        if (locations.size == 1) return TracedResult(Result.Auto(locations.first()), emptyList(), emptyList())

        // 匹配教室集合：活跃卡优先，无活跃卡回退全并集
        val matchRooms = (if (activeRooms.isNotEmpty()) activeRooms else fallbackRooms)
            .map { normalizeRoom(it) }.filter { it.isNotEmpty() }.toSet()

        // [v144] 第一级：教室匹配（当前节次教室歧义最小，优先于课程名）
        val roomMatched = locations.filter { loc ->
            matchRooms.isNotEmpty() && loc.linkedRoomNames.any { normalizeRoom(it) in matchRooms }
        }

        // [v144] 第二级：教室零命中 → 课程名匹配（多教室课在此兜底）
        val courseMatched = locations.filter { loc ->
            courseName != null && courseName in loc.linkedCourseIds
        }
        val trace = TracedResult(
            result = Result.NeedManual(locations), // 兜底终态，下方各级命中时覆盖
            roomTierHits = roomMatched.map { it.name },
            courseTierHits = courseMatched.map { it.name }
        )

        resolveTier(roomMatched, rememberedLocationId)?.let { return trace.copy(result = it) }
        resolveTier(courseMatched, rememberedLocationId)?.let { return trace.copy(result = it) }

        // 两级都零命中：记忆兜底 → 全部候选
        rememberedLocationId?.let { rid ->
            locations.firstOrNull { it.id == rid }?.let { return trace.copy(result = Result.Auto(it)) }
        }
        return trace
    }

    /**
     * [v144] 单级消解：空集 → null（交给下一级）；唯一 → Auto；多条 → 记忆在其中用记忆。
     * [v150] 多条且无记忆 → 按列表序自动选第一个（ADR-0012），Auto 携候选数供追溯；
     * 不再返回本级 NeedManual（手选仅保留给两级零命中的全量兜底）。
     */
    private fun resolveTier(
        matched: List<CheckInLocation>,
        rememberedLocationId: Long?
    ): Result? {
        if (matched.isEmpty()) return null
        if (matched.size == 1) return Result.Auto(matched.first())
        rememberedLocationId?.let { rid ->
            matched.firstOrNull { it.id == rid }?.let { return Result.Auto(it) }
        }
        return Result.Auto(matched.first(), matched.size)
    }

    /** [v126] 教室名归一化：去教务主教室标记 `*` 前缀与空白（课表 "*WM2301机房" 与手输 tag "WM2301机房" 等价匹配）。
     *  [v144] internal：locationMatchBasis（AutoCheckInEngine 顶层函数）推导匹配依据需同一归一化口径 */
    internal fun normalizeRoom(room: String): String = room.trim().removePrefix("*").trim()
}
