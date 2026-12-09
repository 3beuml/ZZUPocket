package com.zzupocket.app.domain

import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * 学习记录的分段/归组纯函数层（学习记录重构 · 批次 0）。
 *
 * 不碰 Android 与 Room：输入要么是裸参数、要么是 [FocusRecord]（与数据库实体解耦），
 * 全部可直接单测。口径见 `docs/design/学习记录重构.md` 的 D2/D4/D5/D7/D8 与 4.2、5.4。
 */
object FocusSegments {

    // ── 封口 ──────────────────────────────────────────────────────────────

    /** 封口结果：结束时刻与实际秒数（已扣暂停）。 */
    data class Sealed(val endedAt: Long, val actualSeconds: Int)

    /**
     * 封口计算。
     *
     * 运行中（`pausedAt == 0`）封在 now；暂停中封在 **pausedAt** 而不是 now——
     * 暂停期间没有学习发生，且只有封在 pausedAt 才能与下一段零间隙，
     * D7 的相邻折叠不会散开（4.2 的边界口径）。
     */
    fun sealAt(startedAt: Long, now: Long, pausedTotalMs: Long, pausedAt: Long): Sealed {
        val endedAt = if (pausedAt > 0L) pausedAt else now
        val rawMs = endedAt - startedAt - pausedTotalMs.coerceAtLeast(0L)
        val seconds = (rawMs / 1000L).coerceAtLeast(0L).toInt()
        return Sealed(endedAt, seconds)
    }

    // ── 换科目分段 ────────────────────────────────────────────────────────

    /** 换科目的边界：旧段怎么封、新段从哪开始。 */
    data class SplitBoundary(
        val sealed: Sealed,
        /** 新记录的 startedAt，恒等于 [Sealed.endedAt]（时间连续不变量）。 */
        val newStartedAt: Long,
        /** 新记录继承的暂停状态；0 = 新段不在暂停中。 */
        val newPausedAt: Long,
    )

    /**
     * 换科目的边界计算（4.2）。新科目标签不参与边界计算，由调用方落到新记录上。
     *
     * 运行中：边界 = now，新段不在暂停（newPausedAt = 0）。
     * 暂停中：边界 = pausedAt，新段从 pausedAt 起步并继承暂停（newPausedAt = pausedAt）。
     */
    fun splitMidSession(
        startedAt: Long,
        now: Long,
        pausedTotalMs: Long,
        pausedAt: Long,
    ): SplitBoundary {
        val sealed = sealAt(startedAt, now, pausedTotalMs, pausedAt)
        val newPausedAt = if (pausedAt > 0L) pausedAt else 0L
        return SplitBoundary(sealed, sealed.endedAt, newPausedAt)
    }

    // ── 跨凌晨 4 点裁剪（读时） ───────────────────────────────────────────

    /**
     * 读时裁剪：把一条**已封口**记录落到某一天（按凌晨 4 点分界）的窗口
     * `[dayStart, dayEnd)` 内；返回裁剪后的记录，与窗口无重叠时返回 null。
     *
     * 存储永远保持用户输入的原始事实（D14 口径），统计侧统一在这里归日——
     * 旧数据（不重跑落库逻辑）也能被正确归日。
     *
     * 暂停明细未落库（只有已扣暂停的 actualSeconds），暂停恰好跨界时按墙钟占比
     * 摊派 actualSeconds，有分钟级误差——精确裁剪需要暂停区间存储，超出本设计。
     */
    fun clipAcrossDay(record: FocusRecord, dayStart: Long, dayEnd: Long): FocusRecord? {
        if (record.endedAt <= record.startedAt) return null // 未封口或零长度：不参与归日
        val overlapStart = maxOf(record.startedAt, dayStart)
        val overlapEnd = minOf(record.endedAt, dayEnd)
        val overlapMs = overlapEnd - overlapStart
        if (overlapMs <= 0L) return null
        val wallSpanMs = record.endedAt - record.startedAt
        val actual = record.actualSeconds.coerceAtLeast(0)
        // 对原始记录的累计秒数取差，避免相邻窗口独立舍入后总时长增减。
        fun cumulativeSeconds(at: Long): Int =
            (actual * ((at - record.startedAt).toDouble() / wallSpanMs.toDouble()))
                .roundToInt()
                .coerceIn(0, actual)
        val clippedSeconds = cumulativeSeconds(overlapEnd) - cumulativeSeconds(overlapStart)
        return record.copy(
            startedAt = overlapStart,
            endedAt = overlapEnd,
            actualSeconds = clippedSeconds,
        )
    }

    // ── 相邻折叠（D7） ────────────────────────────────────────────────────

    /** 折叠后的"一次学习"：按时间升序的一组相邻段。 */
    data class FocusChain(val records: List<FocusRecord>)

    /**
     * 相邻折叠：同一天（按 [FocusStats.DAY_START_HOUR] 的 4 点分界）+
     * 首尾相接（间隙 ≤ [maxGapMs]，0 允许——换科目即零间隙分段）+
     * 均为真实计时产生。
     *
     * 补录记录自成单链、不参与折叠，也不打断真实段之间的折叠；
     * 未封口记录（endedAt = 0）同样作为单链返回。输入不要求有序。
     */
    fun groupAdjacent(
        records: List<FocusRecord>,
        isBackfilled: (FocusRecord) -> Boolean,
        maxGapMs: Long = 2 * 60 * 1000L,
        zone: ZoneId = FocusStats.zone(),
    ): List<FocusChain> {
        val sorted = records.sortedBy { it.startedAt }
        val chains = mutableListOf<FocusChain>()
        var current = mutableListOf<FocusRecord>()
        var prev: FocusRecord? = null

        fun flush() {
            if (current.isNotEmpty()) {
                chains += FocusChain(current.toList())
                current = mutableListOf()
            }
        }

        for (r in sorted) {
            val p = prev
            val gap = if (p == null) Long.MIN_VALUE else r.startedAt - p.endedAt
            val canFold = p != null &&
                r.endedAt > 0L && p.endedAt > 0L &&
                !isBackfilled(r) && !isBackfilled(p) &&
                FocusStats.dayKey(r.startedAt, zone) == FocusStats.dayKey(p.startedAt, zone) &&
                gap in 0..maxGapMs
            if (canFold) {
                current += r
            } else {
                flush()
                current = mutableListOf(r)
            }
            prev = r
        }
        flush()
        return chains
    }

    // ── 拆分与合并（D15，批次 4） ─────────────────────────────────────────

    /**
     * 在 atMs 处把一条**已封口**记录切成两段。暂停明细未落库，实际秒数按墙钟占比
     * 摊派；第二段 = 原值 − 第一段，保证两段总和精确等于原时长（验收硬项）。
     * atMs 不在 (startedAt, endedAt) 开区间内或记录未封口 → null。
     */
    fun splitAt(record: FocusRecord, atMs: Long): Pair<FocusRecord, FocusRecord>? {
        if (record.endedAt <= 0L) return null
        if (atMs <= record.startedAt || atMs >= record.endedAt) return null
        val wallSpan = record.endedAt - record.startedAt
        val firstWall = atMs - record.startedAt
        val actual = record.actualSeconds.coerceAtLeast(0)
        val firstSeconds = (actual * firstWall.toDouble() / wallSpan)
            .roundToInt()
            .coerceIn(0, actual)
        val secondSeconds = actual - firstSeconds
        val first = record.copy(endedAt = atMs, actualSeconds = firstSeconds)
        val second = record.copy(id = 0L, startedAt = atMs, actualSeconds = secondSeconds)
        return first to second
    }

    /**
     * 合并相邻两段（拍板 #7）：科目/地点/备注取**前段**；actual = 两段之和 + 中间 gap。
     * pausedTotalMs 在 FocusRecord 上没有——由仓库层把两行的暂停毫秒相加，
     * 保持"跨度 − 实际 ≈ 暂停"不变量。相邻性校验（间隙 ≤ 2 分钟）由调用方负责。
     */
    fun mergePair(first: FocusRecord, second: FocusRecord): FocusRecord =
        first.copy(
            endedAt = maxOf(first.endedAt, second.endedAt),
            actualSeconds = first.actualSeconds.coerceAtLeast(0) +
                second.actualSeconds.coerceAtLeast(0) +
                ((second.startedAt - first.endedAt).coerceAtLeast(0L) / 1000L).toInt(),
        )

    // ── 一次学习的小计 ────────────────────────────────────────────────────

    data class TagSeconds(val tagId: Long?, val tagName: String, val seconds: Int)

    data class ChainTotals(
        /** 净学习秒数（不含休息）。 */
        val studySeconds: Int,
        /** 休息秒数（不进任何统计口径，仅供折叠行"含休息 X 分"显示）。 */
        val restSeconds: Int,
        /** 各科小计，按秒数从多到少。 */
        val perTag: List<TagSeconds>,
        val spanStart: Long,
        val spanEnd: Long,
    )

    /**
     * 一条链的净时长与各科小计。学习段 = `phase == FOCUS`，休息段 = 其余 phase，
     * 与 [FocusStats.focusRecords] 的口径一致。
     *
     * 聚合键与 D18 的口径一致：有 tagId 按 tagId（显示该组第一个出现的名字），
     * 无 tagId 按名（课表直开、未建标签的记录）。
     */
    fun chainTotals(chain: FocusChain): ChainTotals {
        val ordered = chain.records.sortedBy { it.startedAt }
        if (ordered.isEmpty()) return ChainTotals(0, 0, emptyList(), 0L, 0L)

        var study = 0
        var rest = 0
        var spanStart = Long.MAX_VALUE
        var spanEnd = Long.MIN_VALUE
        val tagSeconds = LinkedHashMap<String, TagSeconds>()

        for (r in ordered) {
            val seconds = r.actualSeconds.coerceAtLeast(0)
            spanStart = minOf(spanStart, r.startedAt)
            spanEnd = maxOf(spanEnd, if (r.endedAt > 0L) r.endedAt else r.startedAt)
            if (r.phase.isBreak) {
                rest += seconds
                continue
            }
            study += seconds
            val name = r.tagName.trim().ifEmpty { FocusStats.UNTAGGED }
            val key = r.tagId?.let { "id:$it" } ?: "name:$name"
            val existing = tagSeconds[key]
            tagSeconds[key] = if (existing == null) {
                TagSeconds(r.tagId, name, seconds)
            } else {
                existing.copy(seconds = existing.seconds + seconds)
            }
        }

        return ChainTotals(
            studySeconds = study,
            restSeconds = rest,
            perTag = tagSeconds.values.sortedWith(
                compareByDescending<TagSeconds> { it.seconds }.thenBy { it.tagName }
            ),
            spanStart = spanStart,
            spanEnd = spanEnd,
        )
    }
}
