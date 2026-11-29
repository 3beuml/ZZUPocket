package com.zzupocket.app.domain

import java.security.MessageDigest

/** 冲突显示用于周网格和首页时间轴；原始课程与小组件日程均保留。 */
data class ConflictDisplayChoice(
    val semesterId: Int,
    val conflictKey: String,
    val weekIndex: Int,
    val sessionKey: String,
)

/** 一段连续节次；sessions 始终保留这一段的全部课程，包括用户选择不显示的课。 */
data class ScheduleBlock(
    val startUnit: Int,
    val endUnit: Int,
    val sessions: List<Session>,
    val selectedSessionKey: String? = null,
    val scopeKey: String? = null,
    /**
     * 课内安排（issue #26）：完整落在这一块课程里的自定义日程。
     *
     * 它们**不参与** [sessions] 的冲突判定 —— 那正是 issue #26 要解决的问题。
     * 为空 = 这节课里没有排别的安排（绝大多数课程的常态）。
     */
    val nested: List<Session> = emptyList(),
    /** 显式保存的课内安排显示方式；null = 没选过，用 [NestedDisplayMode.DEFAULT] */
    val nestedMode: NestedDisplayMode? = null,
) {
    val semesterId: Int get() = sessions.first().semesterId
    val weekIndex: Int get() = sessions.first().weekIndex
    val weekday: Int get() = sessions.first().weekday
    val isConflict: Boolean get() = sessions.size > 1
    val selectedSession: Session?
        get() = sessions.firstOrNull { it.conflictDisplayKey() == selectedSessionKey }
    val showPlaceholder: Boolean get() = isConflict && selectedSession == null
    val displaySession: Session get() = selectedSession ?: sessions.first()

    /** 有课内安排 = 渲染层走分割布局 */
    val hasNested: Boolean get() = nested.isNotEmpty()

    /** 实际生效的课内安排显示方式 */
    val effectiveNestedMode: NestedDisplayMode get() = nestedMode ?: NestedDisplayMode.DEFAULT

    /** 这一格当前该显示的课内安排（空 = 用户选择了不显示角标，或本来就没有） */
    val visibleNested: List<Session>
        get() = if (effectiveNestedMode == NestedDisplayMode.COURSE) emptyList() else nested

    /**
     * 课名始终完整显示。
     *
     * 2026-11-29 起格子内不再渲染安排名（只有左下角角标），所以不存在"把格子让给安排"
     * 的形态了；这个属性保留是为了让调用处语义明确、并留作将来扩展。
     */
    @Suppress("unused")
    val showCourseTitle: Boolean get() = true

    /**
     * 课内安排的稳定标识：**不含周次、日期、名称、颜色**，
     * 改名/改色/重新同步都不会让用户已选的显示方式失效。
     */
    val nestedKey: String
        get() = stableKey(
            listOf("nested-v1", semesterId.toString(), scopeKey.orEmpty(), weekday.toString(), startUnit.toString(), endUnit.toString()) +
                nested.map { it.nestedPlanKey() }.sorted(),
        )

    /** 不含周次、日期、课程名/教室等显示文本；重命名、重新同步和接口排序不影响选择。 */
    val conflictKey: String
        get() = stableKey(
            listOf("conflict-v1", semesterId.toString(), scopeKey.orEmpty(), weekday.toString(), startUnit.toString(), endUnit.toString()) +
                sessions.map { it.conflictDisplayKey() }.sorted(),
        )
}

/** 同一门课不同时段、不同来源、理论/实验分别定位，允许对各周做不同选择。 */
fun Session.conflictDisplayKey(): String = stableKey(
    listOf(source, courseCode, weekday.toString(), startUnit.toString(), endUnit.toString(), experiment.toString()),
)

/** 课内安排的稳定标识：同一门课的两个不同时段（1-2 与 3-4）必须区分开。 */
fun Session.nestedPlanKey(): String = stableKey(
    listOf(source, courseCode, weekday.toString(), startUnit.toString(), endUnit.toString()),
)

/**
 * 按当天每一节的实际占用切段，只有占用集合不变的相邻节次才合并。
 * 例如甲 1–4、乙 3–6 → 甲 1–2 / 冲突 3–4 / 乙 5–6，不能整段跳过乙。
 * 各学期/周/星期独立计算；已有选择只在课程集合和重叠范围都没变时生效。
 *
 * 课内安排（issue #26）在这一步之前就被摘出来：完整落在某门课里的自定义日程
 * 不再参与切段，而是挂到那块课程上（[ScheduleBlock.nested]），规则见 [nestPlansIntoCourse]。
 */
fun scheduleBlocks(
    sessions: List<Session>,
    choices: List<ConflictDisplayChoice> = emptyList(),
    maxUnit: Int = 10,
    scopeKey: String? = null,
    nestedChoices: List<NestedDisplayChoice> = emptyList(),
    /**
     * 课内安排的**全局默认**显示方式（设置页那项）。单格保存的选择优先于它；
     * null = 用 [NestedDisplayMode.DEFAULT]。
     */
    nestedDefault: NestedDisplayMode? = null,
): List<ScheduleBlock> {
    val byChoice = choices.associateBy { Triple(it.semesterId, it.conflictKey, it.weekIndex) }
    val nestedByChoice = nestedChoices.associateBy { Triple(it.semesterId, it.nestedKey, it.weekIndex) }
    return sessions
        .filter { it.weekIndex > 0 && it.weekday in 1..7 && it.startUnit > 0 && it.endUnit >= it.startUnit }
        .groupBy { Triple(it.semesterId, it.weekIndex, it.weekday) }
        .flatMap { (_, day) ->
            val (courses, plans) = day.distinctBy { it.id }.partition { !it.isNestablePlan() }
            val nesting = nestPlansIntoCourse(courses, plans)
            val ordered = (courses + nesting.leftovers).sortedWith(
                compareBy({ it.startUnit }, { it.courseCode }, { it.source }, { it.endUnit }, { it.experiment }, { it.id }),
            )
            val blocks = mutableListOf<ScheduleBlock>()
            for (unit in 1..maxUnit) {
                val active = ordered.filter { unit in it.startUnit..it.endUnit }
                if (active.isEmpty()) continue
                val previous = blocks.lastOrNull()
                if (previous != null && previous.endUnit == unit - 1 && previous.sessions == active) {
                    blocks[blocks.lastIndex] = previous.copy(endUnit = unit)
                } else {
                    blocks += ScheduleBlock(unit, unit, active, scopeKey = scopeKey)
                }
            }
            blocks.map { block ->
                val choice = if (block.isConflict) {
                    byChoice[Triple(block.semesterId, block.conflictKey, block.weekIndex)]
                } else null
                // 课内安排只挂在"这一整块恰好就是这门课"的块上：课程和别的课撞在同一格时
                // 仍是冲突占位，日程退回独立显示（可见、不丢）。
                val hostId = block.sessions.singleOrNull()?.id
                val nested = nesting.plansByHost[hostId].orEmpty()
                // ⚠️ nestedKey 依赖 nested 的内容：必须先 copy 再取键，否则算的是空集合的键，
                // 用户保存的显示方式永远匹配不上。
                val filled = block.copy(selectedSessionKey = choice?.sessionKey, nested = nested)
                // 优先级：单格已保存的选择 > 全局默认 > 内置默认（课程 + 安排）
                val remembered = nested.let {
                    if (it.isEmpty()) {
                        null
                    } else {
                        nestedByChoice[Triple(filled.semesterId, filled.nestedKey, filled.weekIndex)]?.mode
                    }
                } ?: nestedDefault.takeIf { nested.isNotEmpty() }
                filled.copy(nestedMode = remembered)
            }
        }
        .sortedWith(compareBy({ it.semesterId }, { it.weekIndex }, { it.weekday }, { it.startUnit }))
}

/** [nestPlansIntoCourse] 的结果。 */
internal data class NestingResult(
    /** 宿主课程 session id → 挂在它下面的安排（按起始节次排好） */
    val plansByHost: Map<String, List<Session>>,
    /** 没能嵌进去的安排：越界、或落进冲突段 —— 留在原处按老规则显示 */
    val leftovers: List<Session>,
)

/**
 * 把课内安排挂到它完整落在其中的那门课上（纯函数，单测见 `NestedPlansTest`）。
 *
 * 规则：
 *  - **完整包含**才嵌套：安排 3–4 落在课程 3–4 / 3–5 里 → 嵌套；
 *  - **部分越界**（安排 4–5、课程 3–4）→ 不嵌套，两边都留在原处，照旧按冲突显示。
 *    不做"裁剪成重叠段再塞进去"：那会让用户以为整条安排都在课上；
 *  - 判定按**逐节占用集合**：安排覆盖的每一节都必须"只被这一门课占用"。
 *    所以课程本身和别的课撞在同一段时，那门课不接安排，安排留在原处（仍然可见）；
 *    "甲 1–2 / 冲突 3–4 / 乙 5–6" 这种部分重叠里，落在 1–2 的安排照常能嵌进甲；
 *  - 同一条安排可能有多门课都完整装得下（理论上：两条完全相同的课记录）→ 取**最紧凑**
 *    的那门（包含它的节数最少），并列时取起始节更晚的，再并列按课程代码/id，保证结果稳定；
 *  - 同一节课挂多条安排互不影响（渲染层限额显示）。
 */
internal fun nestPlansIntoCourse(courses: List<Session>, plans: List<Session>): NestingResult {
    if (plans.isEmpty()) return NestingResult(emptyMap(), emptyList())
    if (courses.isEmpty()) return NestingResult(emptyMap(), plans)

    // 每一节被哪些课占着（多门课 = 那一节本来就是冲突，不往里塞安排）
    val coursesByUnit: Map<Int, List<Session>> = courses
        .flatMap { course -> (course.startUnit..course.endUnit).map { it to course } }
        .groupBy({ it.first }, { it.second })

    fun hostOf(plan: Session): Session? =
        courses
            .filter { course ->
                (plan.startUnit..plan.endUnit).all { unit ->
                    coursesByUnit[unit]?.singleOrNull()?.id == course.id
                }
            }
            .minWithOrNull(
                compareBy<Session>(
                    { it.endUnit - it.startUnit },
                    { -it.startUnit },
                    { it.courseCode },
                    { it.id },
                ),
            )

    val byHost = LinkedHashMap<String, MutableList<Session>>()
    val leftovers = mutableListOf<Session>()
    plans.forEach { plan ->
        val host = hostOf(plan)
        if (host == null) leftovers += plan else byHost.getOrPut(host.id) { mutableListOf() } += plan
    }
    return NestingResult(
        plansByHost = byHost.mapValues { (_, list) ->
            list.sortedWith(compareBy({ it.startUnit }, { it.courseCode }, { it.id }))
        },
        leftovers = leftovers,
    )
}

internal fun stableKey(parts: List<String>): String {
    val digest = MessageDigest.getInstance("SHA-256")
        .digest(parts.joinToString("") { "${it.length}:$it" }.toByteArray(Charsets.UTF_8))
    val hex = "0123456789abcdef"
    return buildString(digest.size * 2) {
        digest.forEach { byte ->
            val value = byte.toInt() and 0xff
            append(hex[value ushr 4])
            append(hex[value and 15])
        }
    }
}
