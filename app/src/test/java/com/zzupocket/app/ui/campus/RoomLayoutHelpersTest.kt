package com.zzupocket.app.ui.campus

import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.Campus
import com.zzupocket.app.ui.components.toPageFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 空教室表格的**节次分界与分组**纯函数（阶段 4 拆分后补的护栏）。
 *
 * 为什么值得单测：这三个函数决定表格里「宽实线（上/下午分界）」与
 * 「窄虚线（两节连排分界）」画在哪，以及表头「上午 / 下午 / 晚上」各跨几列。
 * 拆错时的表现是**分隔线整体错位一格或标签跨错时段** —— 界面不崩、单测不报，
 * 只能靠人眼盯着格子看，是最容易漏的一类回归。
 *
 * 规则来源（见 `unitDividers` 注释）：
 *  1. dayPart 相邻变化 = 会话分界（SESSION，画宽实线）；
 *  2. dayPart 缺失时兜底看时间差：间隔 ≥ 60 分钟算午休/晚饭 = 会话分界；
 *  3. 其余情况按「两节连排」配对：距上次会话起点为偶数处画 PAIR（窄虚线）；
 *  4. 会话分界会重置配对计数 —— 上午只有 3 节时，第 3 节独自贴着时段线，
 *     不会被配进下午。
 */
class RoomLayoutHelpersTest {

    private fun period(
        index: Int,
        start: Int,
        end: Int,
        dayPart: String = "MORNING",
    ) = Period(
        indexNo = index,
        nameZh = "第${index}节",
        startTime = start,
        endTime = end,
        dayPart = dayPart,
        segmentIndex = 1,
    )

    /** 上午 4 节（08:00–11:50），下午 4 节（14:00–17:40），晚上 2 节（19:00–20:40） */
    private fun standardPeriods(): List<Period> = listOf(
        period(1, 800, 845),
        period(2, 855, 940),
        period(3, 1010, 1055),
        period(4, 1105, 1150),
        period(5, 1400, 1445, "AFTERNOON"),
        period(6, 1455, 1540, "AFTERNOON"),
        period(7, 1600, 1645, "AFTERNOON"),
        period(8, 1655, 1740, "AFTERNOON"),
        period(9, 1900, 1945, "EVENING"),
        period(10, 1955, 2040, "EVENING"),
    )

    // ── minutesOf：HHmm → 分钟 ────────────────────────────────────────

    @Test
    fun `HHmm 换算成分钟`() {
        assertEquals(0, minutesOf(0))
        assertEquals(8 * 60, minutesOf(800))
        assertEquals(8 * 60 + 45, minutesOf(845))
        assertEquals(11 * 60 + 50, minutesOf(1150))
        assertEquals(23 * 60 + 59, minutesOf(2359))
    }

    @Test
    fun `换算跨小时不串位`() {
        // 0959 → 0959 而不是被当成 9 点 59 分以外的值
        assertEquals(9 * 60 + 59, minutesOf(959))
        // 整点不带分钟
        assertEquals(13 * 60, minutesOf(1300))
    }

    // ── dayPartLabel：时段中文名 ──────────────────────────────────────

    @Test
    fun `时段标签中英对应`() {
        assertEquals("上午", dayPartLabel("MORNING"))
        assertEquals("下午", dayPartLabel("AFTERNOON"))
        assertEquals("晚上", dayPartLabel("EVENING"))
    }

    @Test
    fun `未知或空 dayPart 返回空串（标签行留空而不是瞎猜）`() {
        assertEquals("", dayPartLabel(""))
        assertEquals("", dayPartLabel("NOON"))
        assertEquals("", dayPartLabel("morning")) // 大小写敏感：接口给的就是大写
    }

    // ── unitDividers：分界画在哪 ──────────────────────────────────────

    @Test
    fun `标准 4-4-2 作息的分界位置`() {
        val marks = unitDividers(standardPeriods())
        // 索引 0 是第一节，永远不分界
        assertNull(marks[0])
        // 上午内部：2|3 之间是两节连排分界
        assertEquals(UnitDivider.PAIR, marks[2])
        // 第 4 节 → 第 5 节：上午转下午，会话分界
        assertEquals(UnitDivider.SESSION, marks[4])
        // 下午内部：6|7 之间配对
        assertEquals(UnitDivider.PAIR, marks[6])
        // 第 8 节 → 第 9 节：下午转晚上，会话分界
        assertEquals(UnitDivider.SESSION, marks[8])
        assertEquals(10, marks.size)
    }

    @Test
    fun `上午只有 3 节时不把第 3 节配进下午`() {
        // 关键回归：会话分界必须重置配对计数，否则 3-4 会被配成一对、
        // 而它们其实分属上午和下午（第 4 节在这里是下午第一节）
        val periods = listOf(
            period(1, 800, 845),
            period(2, 855, 940),
            period(3, 1010, 1055),
            period(4, 1400, 1445, "AFTERNOON"),
        )
        val marks = unitDividers(periods)
        assertEquals(UnitDivider.PAIR, marks[2])       // 上午 2|3
        assertEquals(UnitDivider.SESSION, marks[3])    // 3|4 = 时段分界，不是配对
    }

    @Test
    fun `dayPart 缺失时用时间差兜底识别午休`() {
        // 接口没给 dayPart：靠「间隔 ≥ 60 分钟」认出这是午休
        val periods = listOf(
            period(1, 800, 845, ""),
            period(2, 855, 940, ""),
            period(3, 1400, 1445, ""),  // 与上一节间隔 460 分钟
            period(4, 1455, 1540, ""),
        )
        val marks = unitDividers(periods)
        // 配对规则：距上次会话起点为**偶数**处才画 PAIR。索引 1 是奇数位 → 无分界；
        // 索引 3 距起点 1（SESSION 在索引 2）→ 也是奇数位 → 无分界。
        assertNull(marks[1])
        assertEquals(UnitDivider.SESSION, marks[2])    // 2|3 是午休分界（间隔 260 分钟）
        assertNull(marks[3])
    }

    @Test
    fun `课间不足 60 分钟不算会话分界`() {
        // 55 分钟间隔（比如 11:50 下课、12:45 上课）不到阈值，仍按两节配对
        val periods = listOf(
            period(1, 800, 845, ""),
            period(2, 855, 1200, ""),   // endTime 1200
            period(3, 1255, 1340, ""),  // 与 1200 间隔 55 分钟
        )
        val marks = unitDividers(periods)
        // 55 分钟 < 60 → 不产生 SESSION；索引 1 是奇数位 → 无分界
        assertNull(marks[1])
        // 索引 2 距起点 0 → 偶数位 → PAIR（证明它确实没被误判成时段分界）
        assertEquals(UnitDivider.PAIR, marks[2])
    }

    @Test
    fun `只有一节课时不产生任何分界`() {
        val marks = unitDividers(listOf(period(1, 800, 845)))
        assertEquals(1, marks.size)
        assertNull(marks[0])
    }

    @Test
    fun `空列表返回空分界`() {
        assertEquals(emptyList<UnitDivider?>(), unitDividers(emptyList()))
    }

    @Test
    fun `只有一对课时不画任何分界`() {
        // marks[i] 画在**第 i 节之前**（UI 里 periods.forEachIndexed { index, _ ->
        // marks.getOrNull(index)?.let { UnitDividerMark(...) } }）。
        // 配对规则是「距上次会话起点的偶数位才画 PAIR」，索引 1 是奇数位 → 无分界，
        // 所以只有两节课时看不到两节连排的窄虚线（对 4-4-2 作息，它出现在索引 2/6）。
        val periods = listOf(
            period(1, 800, 845),
            period(2, 855, 940),
        )
        val marks = unitDividers(periods)
        assertNull(marks[1])
    }

    // ── sessionGroups：表头各跨几列 ──────────────────────────────────

    @Test
    fun `标准 4-4-2 作息分成上午下午晚上三组`() {
        val periods = standardPeriods()
        val groups = sessionGroups(periods, unitDividers(periods))
        assertEquals(listOf("上午" to 4, "下午" to 4, "晚上" to 2), groups)
    }

    @Test
    fun `分组总列数恒等于节次数`() {
        val periods = standardPeriods()
        val groups = sessionGroups(periods, unitDividers(periods))
        assertEquals(periods.size, groups.sumOf { it.second })
    }

    @Test
    fun `dayPart 缺失时整体算一组且标签为空`() {
        val periods = listOf(
            period(1, 800, 845, ""),
            period(2, 855, 940, ""),
            period(3, 1010, 1055, ""),
            period(4, 1105, 1150, ""),
        )
        val groups = sessionGroups(periods, unitDividers(periods))
        assertEquals(listOf("" to 4), groups)
    }

    @Test
    fun `空节次列表返回空分组`() {
        assertEquals(emptyList<Pair<String, Int>>(), sessionGroups(emptyList(), emptyList()))
    }

    @Test
    fun `切日期校区的加载占位文案说清正在加载哪一天哪个校区`() {
        val s = RoomUiState(
            campuses = listOf(Campus(id = 2L, nameZh = "南校区")),
            campusId = 2L,
            date = java.time.LocalDate.of(2026, 12, 22),
            loading = true,
        )
        assertEquals("正在加载 南校区 12月22日 的空教室…", roomLoadingLabel(s))
    }

    @Test
    fun `清表只清旧画面字段，节次筛选等无关状态保留`() {
        val old = RoomUiState(
            loading = false,
            loadingMore = true,
            error = "旧错误",
            failure = com.zzupocket.app.core.AppError.Network("x").toPageFailure(),
            failureSubtle = true,
            errorNeedsRelogin = true,
            groups = listOf("北1" to emptyList()),
            loadedRooms = 16,
            page = 2,
            totalPages = 3,
            lastFetchedAt = 1_766_000_000_000L,
            fromCache = true,
            notice = "旧提示",
            hiddenVirtual = 4,
            selectedUnits = setOf(1, 2),
            selectedBuildings = setOf(11L),
            localSnapshots = emptyList(),
            savingDay = java.time.LocalDate.of(2026, 12, 20),
            saveResult = "旧保存结果",
            showFilter = true,
        )
        val cleared = old.clearedForSwitch()
        // 清掉的：旧画面/旧计数/旧时间/旧提示/旧失败
        org.junit.Assert.assertTrue(cleared.loading)
        org.junit.Assert.assertFalse(cleared.loadingMore)
        assertNull(cleared.error)
        assertNull(cleared.failure)
        org.junit.Assert.assertFalse(cleared.failureSubtle)
        org.junit.Assert.assertFalse(cleared.errorNeedsRelogin)
        org.junit.Assert.assertTrue(cleared.groups.isEmpty())
        assertEquals(0, cleared.loadedRooms)
        assertEquals(1, cleared.page)
        assertEquals(1, cleared.totalPages)
        assertNull(cleared.lastFetchedAt)
        org.junit.Assert.assertFalse(cleared.fromCache)
        assertNull(cleared.notice)
        assertEquals(0, cleared.hiddenVirtual)
        // 保留的：筛选/面板/保存进度等与切换目标无关的状态
        assertEquals(setOf(1, 2), cleared.selectedUnits)
        assertEquals(setOf(11L), cleared.selectedBuildings)
        assertEquals(java.time.LocalDate.of(2026, 12, 20), cleared.savingDay)
        assertEquals("旧保存结果", cleared.saveResult)
        org.junit.Assert.assertTrue(cleared.showFilter)
    }
}
