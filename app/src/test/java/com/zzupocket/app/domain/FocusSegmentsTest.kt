package com.zzupocket.app.domain

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusSegmentsTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    private fun at(
        h: Int,
        mi: Int = 0,
        s: Int = 0,
        d: Int = 28,
        mo: Int = 11,
        y: Int = 2026,
    ): Long = ZonedDateTime.of(y, mo, d, h, mi, s, 0, zone).toInstant().toEpochMilli()

    private var nextId = 1L

    private fun focus(
        startedAt: Long,
        endedAt: Long,
        actualSeconds: Int,
        tagName: String = "高数",
        tagId: Long? = null,
        phase: Phase = Phase.FOCUS,
        completed: Boolean = false,
        id: Long? = null,
    ) = FocusRecord(
        id = id ?: nextId++,
        tagId = tagId,
        tagName = tagName,
        phase = phase,
        startedAt = startedAt,
        endedAt = endedAt,
        actualSeconds = actualSeconds,
        completed = completed,
    )

    /** 补录记录用 id=99 标记，配合谓词模拟"来源列"（批次 2b 才落库）。 */
    private val backfillIds = setOf(99L)
    private val isBackfilled: (FocusRecord) -> Boolean = { it.id in backfillIds }

    // ── sealAt：封口 ──────────────────────────────────────────────────────

    @Test
    fun `运行中封在 now`() {
        val sealed = FocusSegments.sealAt(
            startedAt = at(14),
            now = at(15, mi = 2, s = 30),
            pausedTotalMs = 0,
            pausedAt = 0,
        )
        assertEquals(at(15, mi = 2, s = 30), sealed.endedAt)
        assertEquals(3750, sealed.actualSeconds) // 1 小时 2 分 30 秒
    }

    @Test
    fun `暂停中封在 pausedAt 而不是 now`() {
        val sealed = FocusSegments.sealAt(
            startedAt = at(14),
            now = at(15), // 暂停 20 分钟后才点换科目
            pausedTotalMs = 10 * 60 * 1000L,
            pausedAt = at(14, mi = 40),
        )
        assertEquals(at(14, mi = 40), sealed.endedAt)
        assertEquals(30 * 60, sealed.actualSeconds) // 40 分 − 早期暂停 10 分
    }

    @Test
    fun `亚秒向下取整`() {
        val sealed = FocusSegments.sealAt(at(14), at(14) + 90_500L, 0, 0)
        assertEquals(90, sealed.actualSeconds)
    }

    @Test
    fun `运行中时钟回拨不为负`() {
        val sealed = FocusSegments.sealAt(at(14), at(14) - 5_000L, 0, 0)
        assertEquals(0, sealed.actualSeconds)
    }

    @Test
    fun `暂停中时钟回拨不为负`() {
        val sealed = FocusSegments.sealAt(at(14), at(14), 0, pausedAt = at(14) - 3_000L)
        assertEquals(at(14) - 3_000L, sealed.endedAt)
        assertEquals(0, sealed.actualSeconds)
    }

    @Test
    fun `暂停累计超过跨度不为负`() {
        val sealed = FocusSegments.sealAt(at(14), at(14) + 60_000L, pausedTotalMs = 120_000L, pausedAt = 0)
        assertEquals(0, sealed.actualSeconds)
    }

    // ── splitMidSession：换科目边界 ───────────────────────────────────────

    @Test
    fun `运行中换科目边界为 now 且新段不在暂停`() {
        val b = FocusSegments.splitMidSession(startedAt = at(14), now = at(14, mi = 30), pausedTotalMs = 0, pausedAt = 0)
        assertEquals(at(14, mi = 30), b.sealed.endedAt)
        assertEquals(30 * 60, b.sealed.actualSeconds)
        assertEquals(at(14, mi = 30), b.newStartedAt)
        assertEquals(0L, b.newPausedAt)
    }

    @Test
    fun `暂停中换科目边界为 pausedAt 且新段继承暂停`() {
        val b = FocusSegments.splitMidSession(
            startedAt = at(14),
            now = at(15, mi = 10), // 暂停 30 分钟后才换科目
            pausedTotalMs = 0,
            pausedAt = at(14, mi = 40),
        )
        assertEquals(at(14, mi = 40), b.sealed.endedAt)
        assertEquals(40 * 60, b.sealed.actualSeconds) // 暂停中的 30 分钟不算
        assertEquals(at(14, mi = 40), b.newStartedAt)
        assertEquals(at(14, mi = 40), b.newPausedAt) // 新段继承暂停
    }

    @Test
    fun `时间连续不变量 newStartedAt 等于旧段封口时刻`() {
        val running = FocusSegments.splitMidSession(at(9), at(9, mi = 25), 0, 0)
        assertEquals(running.sealed.endedAt, running.newStartedAt)
        val paused = FocusSegments.splitMidSession(at(9), at(10), 0, pausedAt = at(9, mi = 50))
        assertEquals(paused.sealed.endedAt, paused.newStartedAt)
    }

    @Test
    fun `开始后立即暂停再换科目产生零秒旧段`() {
        val b = FocusSegments.splitMidSession(
            startedAt = at(14),
            now = at(14, mi = 10),
            pausedTotalMs = 0,
            pausedAt = at(14) + 1_000L,
        )
        assertEquals(1, b.sealed.actualSeconds)
        assertEquals(at(14) + 1_000L, b.newStartedAt)
    }

    @Test
    fun `多次暂停后换科目正确扣减暂停`() {
        val b = FocusSegments.splitMidSession(
            startedAt = at(14),
            now = at(14, mi = 45),
            pausedTotalMs = 15 * 60 * 1000L,
            pausedAt = 0,
        )
        assertEquals(30 * 60, b.sealed.actualSeconds)
    }

    // ── clipAcrossDay：读时归日裁剪 ───────────────────────────────────────

    @Test
    fun `整段在窗口内原样返回`() {
        val r = focus(startedAt = at(10), endedAt = at(11), actualSeconds = 3600)
        val clipped = FocusSegments.clipAcrossDay(r, dayStart = at(4), dayEnd = at(4, d = 29))
        assertEquals(at(10), clipped!!.startedAt)
        assertEquals(at(11), clipped.endedAt)
        assertEquals(3600, clipped.actualSeconds)
    }

    @Test
    fun `整段在窗口外返回 null`() {
        val before = focus(startedAt = at(10, d = 27), endedAt = at(11, d = 27), actualSeconds = 3600)
        val after = focus(startedAt = at(10, d = 29), endedAt = at(11, d = 29), actualSeconds = 3600)
        assertNull(FocusSegments.clipAcrossDay(before, at(4), at(4, d = 29)))
        assertNull(FocusSegments.clipAcrossDay(after, at(4), at(4, d = 29)))
    }

    @Test
    fun `起点在窗口前裁到 dayStart 并按占比摊派`() {
        // 02:00–05:00（3 小时墙钟），actual 7200 秒；窗口内只占 04:00–05:00（1/3）
        val r = focus(startedAt = at(2), endedAt = at(5), actualSeconds = 7200)
        val clipped = FocusSegments.clipAcrossDay(r, dayStart = at(4), dayEnd = at(4, d = 29))
        assertEquals(at(4), clipped!!.startedAt)
        assertEquals(at(5), clipped.endedAt)
        assertEquals(2400, clipped.actualSeconds)
    }

    @Test
    fun `终点在窗口后裁到 dayEnd 并按占比摊派`() {
        // 23:00–次日 08:00（9 小时墙钟），actual 18000 秒；窗口内只占 23:00–04:00（5/9）
        val r = focus(startedAt = at(23), endedAt = at(8, d = 29), actualSeconds = 18000)
        val clipped = FocusSegments.clipAcrossDay(r, dayStart = at(4), dayEnd = at(4, d = 29))
        assertEquals(at(23), clipped!!.startedAt)
        assertEquals(at(4, d = 29), clipped.endedAt)
        assertEquals(10000, clipped.actualSeconds)
    }

    @Test
    fun `记录横跨整个窗口时两端都裁`() {
        // 27 日 23:00 – 29 日 08:00（33 小时墙钟），actual 22000；窗口恰好 24 小时
        val r = focus(startedAt = at(23, d = 27), endedAt = at(8, d = 29), actualSeconds = 22000)
        val clipped = FocusSegments.clipAcrossDay(r, dayStart = at(4), dayEnd = at(4, d = 29))
        assertEquals(at(4), clipped!!.startedAt)
        assertEquals(at(4, d = 29), clipped.endedAt)
        assertEquals(16000, clipped.actualSeconds)
    }

    @Test
    fun `逐日裁剪之和等于原实际秒数`() {
        val r = focus(startedAt = at(23, d = 27), endedAt = at(8), actualSeconds = 18000)
        val prevDay = FocusSegments.clipAcrossDay(r, dayStart = at(4, d = 27), dayEnd = at(4))!!
        val today = FocusSegments.clipAcrossDay(r, dayStart = at(4), dayEnd = at(4, d = 29))!!
        assertEquals(10000, prevDay.actualSeconds)
        assertEquals(8000, today.actualSeconds)
        assertEquals(18000, prevDay.actualSeconds + today.actualSeconds)
    }

    @Test
    fun `奇数秒跨四点裁剪不会多计一秒`() {
        // 一小时墙钟扣除一秒暂停，两个半小时不能都舍入成 1800 秒。
        val r = focus(startedAt = at(3, mi = 30), endedAt = at(4, mi = 30), actualSeconds = 3599)
        val prevDay = FocusSegments.clipAcrossDay(r, at(4, d = 27), at(4))!!
        val today = FocusSegments.clipAcrossDay(r, at(4), at(4, d = 29))!!
        assertEquals(1800, prevDay.actualSeconds)
        assertEquals(1799, today.actualSeconds)
        assertEquals(r.actualSeconds, prevDay.actualSeconds + today.actualSeconds)
    }

    @Test
    fun `跨三个日窗裁剪不会少计一秒`() {
        // 33 小时墙钟扣除五秒暂停，逐窗独立舍入会少计一秒。
        val r = focus(startedAt = at(23, d = 27), endedAt = at(8, d = 29), actualSeconds = 118795)
        val days = (27..29).map { day ->
            FocusSegments.clipAcrossDay(r, at(4, d = day), at(4, d = day + 1))!!
        }
        assertEquals(r.actualSeconds, days.sumOf { it.actualSeconds })
        val lastTwoDays = FocusSegments.clipAcrossDay(r, at(4), at(4, d = 30))!!
        assertEquals(lastTwoDays.actualSeconds, days.drop(1).sumOf { it.actualSeconds })
    }

    @Test
    fun `actualSeconds 为零但墙钟有跨度时返回零秒记录`() {
        val r = focus(startedAt = at(10), endedAt = at(11), actualSeconds = 0)
        val clipped = FocusSegments.clipAcrossDay(r, at(4), at(4, d = 29))
        assertEquals(0, clipped!!.actualSeconds)
    }

    @Test
    fun `未封口与零长度记录不参与归日`() {
        assertNull(FocusSegments.clipAcrossDay(focus(startedAt = at(10), endedAt = 0, actualSeconds = 0), at(4), at(4, d = 29)))
        assertNull(FocusSegments.clipAcrossDay(focus(startedAt = at(10), endedAt = at(10), actualSeconds = 0), at(4), at(4, d = 29)))
    }

    // ── groupAdjacent：相邻折叠 ───────────────────────────────────────────

    @Test
    fun `间隙一分钟的同日记录折成一次学习`() {
        val chains = FocusSegments.groupAdjacent(
            listOf(
                focus(startedAt = at(10), endedAt = at(11), actualSeconds = 3600),
                focus(startedAt = at(11, mi = 1), endedAt = at(12), actualSeconds = 3600),
            ),
            isBackfilled,
            zone = zone,
        )
        assertEquals(1, chains.size)
        assertEquals(2, chains[0].records.size)
    }

    @Test
    fun `间隙恰两分钟折叠两分零一秒不折叠`() {
        val exactlyTwoMin = FocusSegments.groupAdjacent(
            listOf(
                focus(startedAt = at(10), endedAt = at(11), actualSeconds = 3600),
                focus(startedAt = at(11, mi = 2), endedAt = at(12), actualSeconds = 3600),
            ),
            isBackfilled,
            zone = zone,
        )
        assertEquals(1, exactlyTwoMin.size)

        val twoMinOneSec = FocusSegments.groupAdjacent(
            listOf(
                focus(startedAt = at(14), endedAt = at(15), actualSeconds = 3600),
                focus(startedAt = at(15, mi = 2, s = 1), endedAt = at(16), actualSeconds = 3600),
            ),
            isBackfilled,
            zone = zone,
        )
        assertEquals(2, twoMinOneSec.size)
    }

    @Test
    fun `间隙超过两分钟分成两条链`() {
        val chains = FocusSegments.groupAdjacent(
            listOf(
                focus(startedAt = at(10), endedAt = at(11), actualSeconds = 3600),
                focus(startedAt = at(11, mi = 5), endedAt = at(12), actualSeconds = 3600),
            ),
            isBackfilled,
            zone = zone,
        )
        assertEquals(2, chains.size)
    }

    @Test
    fun `跨凌晨四点的相邻记录不折叠`() {
        val chains = FocusSegments.groupAdjacent(
            listOf(
                focus(startedAt = at(3, mi = 50), endedAt = at(4, mi = 10), actualSeconds = 1200), // 前一天
                focus(startedAt = at(4, mi = 10), endedAt = at(5), actualSeconds = 3000), // 当天
            ),
            isBackfilled,
            zone = zone,
        )
        assertEquals(2, chains.size)
    }

    @Test
    fun `补录自成单链不与相邻真实段折叠`() {
        val chains = FocusSegments.groupAdjacent(
            listOf(
                focus(startedAt = at(10), endedAt = at(11), actualSeconds = 3600),
                focus(id = 99, startedAt = at(11, mi = 1), endedAt = at(12), actualSeconds = 3600),
                focus(startedAt = at(12, mi = 1), endedAt = at(13), actualSeconds = 3600),
            ),
            isBackfilled,
            zone = zone,
        )
        assertEquals(3, chains.size)
        assertEquals(1, chains[1].records.size)
    }

    @Test
    fun `补录不打断真实段之间的折叠`() {
        val chains = FocusSegments.groupAdjacent(
            listOf(
                focus(id = 99, startedAt = at(8), endedAt = at(9), actualSeconds = 3600),
                focus(startedAt = at(10), endedAt = at(11), actualSeconds = 3600),
                focus(startedAt = at(11, mi = 1), endedAt = at(12), actualSeconds = 3600),
            ),
            isBackfilled,
            zone = zone,
        )
        assertEquals(2, chains.size)
        assertEquals(2, chains[1].records.size)
    }

    @Test
    fun `乱序输入输出仍按时间升序`() {
        val later = focus(startedAt = at(11, mi = 1), endedAt = at(12), actualSeconds = 3600)
        val earlier = focus(startedAt = at(10), endedAt = at(11), actualSeconds = 3600)
        val chains = FocusSegments.groupAdjacent(listOf(later, earlier), isBackfilled, zone = zone)
        assertEquals(1, chains.size)
        assertEquals(earlier.id, chains[0].records[0].id)
        assertEquals(later.id, chains[0].records[1].id)
    }

    @Test
    fun `未封口记录作为单链返回`() {
        val chains = FocusSegments.groupAdjacent(
            listOf(
                focus(startedAt = at(10), endedAt = at(11), actualSeconds = 3600),
                focus(startedAt = at(11, mi = 0, s = 30), endedAt = 0, actualSeconds = 0),
            ),
            isBackfilled,
            zone = zone,
        )
        assertEquals(2, chains.size)
    }

    @Test
    fun `空列表与单条记录`() {
        assertTrue(FocusSegments.groupAdjacent(emptyList(), isBackfilled, zone = zone).isEmpty())
        val single = FocusSegments.groupAdjacent(
            listOf(focus(startedAt = at(10), endedAt = at(11), actualSeconds = 3600)),
            isBackfilled,
            zone = zone,
        )
        assertEquals(1, single.size)
        assertEquals(1, single[0].records.size)
    }

    // ── chainTotals：一次学习的小计 ───────────────────────────────────────

    @Test
    fun `纯学习链的净时长与跨度`() {
        val chain = FocusSegments.FocusChain(
            listOf(
                focus(startedAt = at(10), endedAt = at(11), actualSeconds = 3600, tagName = "高数"),
                focus(startedAt = at(11, mi = 1), endedAt = at(12), actualSeconds = 3600, tagName = "英语"),
            ),
        )
        val t = FocusSegments.chainTotals(chain)
        assertEquals(7200, t.studySeconds)
        assertEquals(0, t.restSeconds)
        assertEquals(2, t.perTag.size)
        assertEquals(at(10), t.spanStart)
        assertEquals(at(12), t.spanEnd)
    }

    @Test
    fun `休息段单列不进学习小计`() {
        val chain = FocusSegments.FocusChain(
            listOf(
                focus(startedAt = at(14), endedAt = at(15), actualSeconds = 2400, tagName = "高数"),
                focus(startedAt = at(15), endedAt = at(16), actualSeconds = 480, phase = Phase.SHORT_BREAK, tagName = ""),
                focus(startedAt = at(16), endedAt = at(17), actualSeconds = 2400, tagName = "高数"),
            ),
        )
        val t = FocusSegments.chainTotals(chain)
        assertEquals(4800, t.studySeconds)
        assertEquals(480, t.restSeconds)
        assertEquals(1, t.perTag.size)
        assertEquals("高数", t.perTag[0].tagName)
    }

    @Test
    fun `各科小计按秒数从多到少`() {
        val chain = FocusSegments.FocusChain(
            listOf(
                focus(startedAt = at(10), endedAt = at(11), actualSeconds = 600, tagName = "英语"),
                focus(startedAt = at(11, mi = 1), endedAt = at(12), actualSeconds = 2400, tagName = "高数"),
            ),
        )
        val t = FocusSegments.chainTotals(chain)
        assertEquals("高数", t.perTag[0].tagName)
        assertEquals("英语", t.perTag[1].tagName)
    }

    @Test
    fun `相同 tagId 的记录合并小计并显示先出现的名字`() {
        val chain = FocusSegments.FocusChain(
            listOf(
                focus(startedAt = at(10), endedAt = at(11), actualSeconds = 2400, tagName = "高数", tagId = 5),
                focus(startedAt = at(11, mi = 1), endedAt = at(12), actualSeconds = 1200, tagName = "高等数学", tagId = 5),
            ),
        )
        val t = FocusSegments.chainTotals(chain)
        assertEquals(1, t.perTag.size)
        assertEquals(5L, t.perTag[0].tagId)
        assertEquals("高数", t.perTag[0].tagName)
        assertEquals(3600, t.perTag[0].seconds)
    }

    @Test
    fun `空链返回零值`() {
        val t = FocusSegments.chainTotals(FocusSegments.FocusChain(emptyList()))
        assertEquals(0, t.studySeconds)
        assertEquals(0, t.restSeconds)
        assertEquals(0, t.perTag.size)
        assertEquals(0L, t.spanStart)
        assertEquals(0L, t.spanEnd)
    }

    // ── 拆分与合并（D15，批次 4） ─────────────────────────────────────────

    private val splitSource = FocusRecord(
        id = 50, tagId = null, tagName = "高数", phase = Phase.FOCUS,
        startedAt = 0L, endedAt = 3_600_000L, actualSeconds = 3000, completed = false,
    )

    @Test
    fun `拆分后两段总和精确等于原时长`() {
        val (first, second) = FocusSegments.splitAt(splitSource, 1_800_000L)!!
        assertEquals(1_800_000L, first.endedAt)
        assertEquals(1_800_000L, second.startedAt)
        assertEquals(3000, first.actualSeconds + second.actualSeconds)
        assertEquals(splitSource.tagName, second.tagName)
    }

    @Test
    fun `拆分时刻贴近端点时占比摊派不越界`() {
        val (first, second) = FocusSegments.splitAt(splitSource, 3_599_000L)!!
        assertEquals(splitSource.actualSeconds, first.actualSeconds + second.actualSeconds)
        assertTrue(first.actualSeconds >= second.actualSeconds)
    }

    @Test
    fun `拆分时刻不在开区间内返回 null`() {
        assertNull(FocusSegments.splitAt(splitSource, 0L))
        assertNull(FocusSegments.splitAt(splitSource, 3_600_000L))
        assertNull(FocusSegments.splitAt(splitSource.copy(endedAt = 0L), 1_000L))
    }

    @Test
    fun `合并取前段字段并把 gap 计入实际秒数`() {
        val first = splitSource.copy(endedAt = 3_600_000L, actualSeconds = 3000)
        val second = first.copy(id = 51, startedAt = 3_630_000L, endedAt = 5_400_000L, actualSeconds = 1700)
        val merged = FocusSegments.mergePair(first, second)
        assertEquals(5_400_000L, merged.endedAt)
        assertEquals(3000 + 1700 + 30, merged.actualSeconds) // gap 30 秒计入
        assertEquals("高数", merged.tagName)
    }

    @Test
    fun `乱序输入的小计与升序一致`() {
        val first = focus(startedAt = at(10), endedAt = at(11), actualSeconds = 3600, tagName = "高数")
        val second = focus(startedAt = at(11, mi = 1), endedAt = at(12), actualSeconds = 1200, tagName = "英语")
        val sorted = FocusSegments.chainTotals(FocusSegments.FocusChain(listOf(first, second)))
        val shuffled = FocusSegments.chainTotals(FocusSegments.FocusChain(listOf(second, first)))
        assertEquals(sorted, shuffled)
    }
}
