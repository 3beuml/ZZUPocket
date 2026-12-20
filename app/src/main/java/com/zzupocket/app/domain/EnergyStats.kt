package com.zzupocket.app.domain

import java.time.LocalDate
import java.time.ZoneId

/** 一次电量读数（同一表计的余额采样） */
data class EnergySample(val ts: Long, val kwh: Double)

/** 某一天的用电量（度）。[estimated] = 这天有推断成分（落在这一天里的采样间隔太长） */
data class DayUsage(
    val light: Double = 0.0,
    val ac: Double = 0.0,
    val estimated: Boolean = false,
) {
    val total: Double get() = light + ac
}

/**
 * 用电量统计。
 *
 * ⚠️ **学校不提供历史用电量**（P4-0 实测：两个房间都回"所选房间不支持查询历史用电量"，
 * 原因是"未配置厂商"）。所以用电量只能靠**本机采样余额 + 差分**推算：
 *
 *  - 只把**正向下降**算作用电；余额上升是充值/补差，自动剔除（`max(0, 上一 - 当前)`）；
 *    这样充值不会把当天的消耗抹平 —— 充值前已经发生的消耗仍被前面的区间计入。
 *  - 一次采样的差值按**时间比例**拆到它跨过的每一天（[daily]）。间隔短的时候这基本等于实抄；
 *    间隔超过 [DENSE_INTERVAL_MS] 时只是推断，跨到的每一天都标成 `estimated`
 *    （界面上用虚线区分，不假装精确）。
 *  - 「日均」一律**按时间折算**（[usageRatePerDay]）：用电量 ÷ 采样实际覆盖的天数，
 *    不数"有用电的天"。数天数的话采样一稀就错：两天没打开 App，中间用掉的电全算在一天头上。
 *
 * 这套口径与社区项目 ZZU-Electricity-Monitor 的做法一致（它也是定时采样 + 同样累加）。
 */
object EnergyStats {

    /** 采样间隔超过这个时长就算"不够密"，落在这段间隔里的天标成估算 */
    const val DENSE_INTERVAL_MS = 6 * 60 * 60 * 1000L

    private const val DAY_MS = 24 * 60 * 60 * 1000L

    /**
     * 低于这个度数算「电量偏低」（欠费另算，是 `kwh < 0`）。
     * 阈值与 ZZU-Electricity-Monitor 一致。
     *
     * 放在这里是为了让**今天页和桌面小组件共用一个数** ——
     * 两边口径不一致的话，用户会在 App 里看到红色、桌面上却是普通颜色，比不提醒还让人困惑。
     */
    const val LOW_KWH = 10.0

    fun dayKey(ts: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate =
        java.time.Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()

    /** 某一天 0 点的时间戳（自然日划分，和校园卡消费同一个口径） */
    fun dayStart(day: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Long =
        day.atStartOfDay(zone).toInstant().toEpochMilli()

    /** 相邻两次采样之间的用电量；余额上升（充值）返回 0 */
    fun usageBetween(previous: EnergySample, current: EnergySample): Double =
        (previous.kwh - current.kwh).coerceAtLeast(0.0)

    /**
     * 把一次采样的差值按时间比例拆到它跨过的每个自然日。
     *
     * 23:00 → 次日 01:00 用了 2 度：前后两天各 1 度，而不是 2 度全算在次日的头上。
     * 拆的时候假设"这段时间用电是均匀的"，所以间隔一长这就只是推断（见 [estimatedDays]）。
     * 两次读数同一时刻（时长为 0）时整笔记在后一次所在的那天。
     */
    private fun splitByDay(
        previous: EnergySample,
        current: EnergySample,
        used: Double,
        zone: ZoneId,
    ): Map<LocalDate, Double> {
        val totalMs = current.ts - previous.ts
        if (totalMs <= 0L) return mapOf(dayKey(current.ts, zone) to used)
        val out = LinkedHashMap<LocalDate, Double>()
        var segmentStart = previous.ts
        while (true) {
            val day = dayKey(segmentStart, zone)
            val segmentEnd = minOf(current.ts, dayStart(day.plusDays(1), zone))
            val segmentMs = (segmentEnd - segmentStart).toDouble()
            if (segmentMs > 0.0) out[day] = (out[day] ?: 0.0) + used * segmentMs / totalMs.toDouble()
            if (segmentEnd >= current.ts) break
            segmentStart = segmentEnd
        }
        return out
    }

    /**
     * 把一串采样换算成"每天的用电量"。
     * 传进来的顺序无所谓，内部会按时间排序。
     */
    fun daily(samples: List<EnergySample>, zone: ZoneId = ZoneId.systemDefault()): Map<LocalDate, Double> {
        if (samples.size < 2) return emptyMap()
        val out = HashMap<LocalDate, Double>()
        val sorted = samples.sortedBy { it.ts }
        for (i in 1 until sorted.size) {
            val prev = sorted[i - 1]
            val curr = sorted[i]
            val used = usageBetween(prev, curr)
            if (used <= 0.0) continue
            splitByDay(prev, curr, used, zone).forEach { (day, kwh) ->
                out[day] = (out[day] ?: 0.0) + kwh
            }
        }
        return out
    }

    /**
     * 哪些天的数据带估算成分：落在**间隔超过 [DENSE_INTERVAL_MS]** 的采样里的天。
     *
     * 间隔短的时候，按时间比例拆分基本等于实抄，跨了午夜也不算估算。
     * 间隔一长，拆到每一天上的数就只是推断 —— 这段间隔跨到的每一天都标出来。
     * （以前是"跨天就标"，而 4 小时一采几乎每天都会跨一次午夜，结果天天都是估算，标记就没了信息量。）
     */
    fun estimatedDays(samples: List<EnergySample>, zone: ZoneId = ZoneId.systemDefault()): Set<LocalDate> {
        if (samples.size < 2) return emptySet()
        val out = HashSet<LocalDate>()
        val sorted = samples.sortedBy { it.ts }
        for (i in 1 until sorted.size) {
            val prev = sorted[i - 1]
            val curr = sorted[i]
            val used = usageBetween(prev, curr)
            if (used > 0.0 && curr.ts - prev.ts > DENSE_INTERVAL_MS) {
                out.addAll(splitByDay(prev, curr, used, zone).keys)
            }
        }
        return out
    }

    /** 双表合并成"每天：照明 + 空调" */
    fun mergeDaily(
        light: List<EnergySample>,
        ac: List<EnergySample>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Map<LocalDate, DayUsage> {
        val lightDaily = daily(light, zone)
        val acDaily = daily(ac, zone)
        val estimated = estimatedDays(light, zone) + estimatedDays(ac, zone)
        return (lightDaily.keys + acDaily.keys).associateWith { day ->
            DayUsage(
                light = lightDaily[day] ?: 0.0,
                ac = acDaily[day] ?: 0.0,
                estimated = day in estimated,
            )
        }
    }

    /** 最近 [days] 天（含今天）的用量序列，缺失的天补 0 —— 画柱状图要连续 */
    fun series(
        daily: Map<LocalDate, DayUsage>,
        today: LocalDate,
        days: Int,
    ): List<Pair<LocalDate, DayUsage>> =
        (days - 1 downTo 0).map { offset ->
            val day = today.minusDays(offset.toLong())
            day to (daily[day] ?: DayUsage())
        }

    /** 一个可以计入的区间：相邻两次采样之间的时长，和这段时间里的用电量 */
    private data class Span(val ms: Long, val kwh: Double)

    /**
     * 相邻两次采样之间"可以计入"的区间（传进来的须已按时间排序）。
     *
     * 丢掉两种区间：
     *  - 余额上升（充值 / 补差）：这段时间到底用了多少无从得知，用电量和时长都不计入。
     *    时长必须一起丢，否则"充了 100 度之后的那几个小时"会被当成没用电，把日均摊低。
     *  - 时长为 0（同一时刻的重复读数）。
     *
     * 余额没变的区间**保留**，用电量记 0：那段时间确实没用电，"一周只开一晚空调"就该按一周摊。
     */
    private fun spans(sorted: List<EnergySample>): List<Span> {
        val out = ArrayList<Span>()
        for (i in 1 until sorted.size) {
            val prev = sorted[i - 1]
            val curr = sorted[i]
            val ms = curr.ts - prev.ts
            val delta = prev.kwh - curr.kwh
            if (ms <= 0L || delta < 0.0) continue
            out += Span(ms, delta)
        }
        return out
    }

    /**
     * **单个表计**的日均用量（度 / 天）= Σ用电量 ÷ Σ时长，按采样实际覆盖的时间折算。
     *
     * 不能数"有用电的天"再求平均：采样一稀就错得离谱。两天没打开 App，中间用掉的 6 度
     * 全算在后一次读数那一天，日均成了 6 度/天（实际 1 度/天），「还能用几天」一下少 6 倍。
     *
     * 一段能计入的时间都没有（不足两次读数、或全是充值）时返回 0。
     */
    fun usageRatePerDay(samples: List<EnergySample>): Double {
        val list = spans(samples.sortedBy { it.ts })
        val ms = list.sumOf { it.ms }
        if (ms <= 0L) return 0.0
        return list.sumOf { it.kwh } * DAY_MS / ms
    }

    /**
     * 两路表计合计的日均 = 照明的速率 + 空调的速率（"两路都开着时一天用多少"）。
     *
     * 不能把两路的读数混成一串交给 [usageRatePerDay]：相邻两次读数会来自不同的表。
     * 也不能把两路的用电量和时长分别加总再相除：空调只采到一天时，
     * 它那一天的用量会被摊到照明覆盖的整段时间上。
     */
    fun combinedDailyRate(light: List<EnergySample>, ac: List<EnergySample>): Double =
        usageRatePerDay(light) + usageRatePerDay(ac)

    /** 按当前余额和日均用量估"还能用几天"；日均为 0 时返回 null */
    fun daysLeft(balanceKwh: Double, averageDaily: Double): Double? =
        if (averageDaily <= 0.0) null else (balanceKwh / averageDaily).coerceAtLeast(0.0)

    /**
     * 「还能用几天」的**统一口径**：按表计各自、最近这么多天的日均。
     *
     * 这个常数存在的唯一理由是**让 App 电费页与桌面小组件算出同一个数**。
     * 两边各自写窗口（曾经是电费页 120 天、小组件 7 天）时，同一个余额会算出
     * 差很多的天数 —— 真机实测同一笔余额：电费页「15.9 天」、小组件「可用约 28 天」，
     * 用户根本没法判断该信哪个（更糟的是电费页那个是错的，见 [recentDailyAverage]）。
     */
    const val DAYS_LEFT_WINDOW_DAYS = 7

    /**
     * **单个表计**最近 [days] 天（含今天）的日均用量。
     *
     * 为什么不能拿 [combinedDailyRate] 顶替：那个是"照明 + 空调合计"的日均。
     * 用合计日均去除某一表的余额，等于假设"照明和空调的钱可以混着花"——
     * 两路的可用天数会一起被低估（真机上照明少算 12 天、空调少算 15 天）。
     * 按时间折算（[usageRatePerDay]），所以"这几天没怎么用电"会把日均拉低 —— 那是实话：
     * 用得少，剩下的就能用更久；一点都没用则没有日均，不显示天数。
     *
     * @param samples 该表计的余额采样；比窗口旧的会被丢掉（传进来的是宽窗口也无所谓）
     */
    fun recentDailyAverage(
        samples: List<EnergySample>,
        days: Int = DAYS_LEFT_WINDOW_DAYS,
        today: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): Double {
        if (days <= 0) return 0.0
        return usageRatePerDay(samples.filter { it.ts >= windowStart(days, today, zone) })
    }

    /**
     * 「还能用几天」这个数的估算成分重不重。
     *
     * 窗口里参与折算的时长，超过一半来自间隔超过 [DENSE_INTERVAL_MS] 的区间时为 true
     * （后台采样被系统掐了、好几天没打开 App、刚装好只有两次读数）。
     * 数字已经按时间折算过，但依据很薄 —— 界面要写成「约 N 天」并说明原因，不当成实数摆。
     */
    fun daysLeftIsEstimated(
        samples: List<EnergySample>,
        days: Int = DAYS_LEFT_WINDOW_DAYS,
        today: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        if (days <= 0) return false
        val list = spans(samples.filter { it.ts >= windowStart(days, today, zone) }.sortedBy { it.ts })
        val covered = list.sumOf { it.ms }
        if (covered <= 0L) return false
        val sparse = list.filter { it.ms > DENSE_INTERVAL_MS }.sumOf { it.ms }
        return sparse * 2 > covered
    }

    /** 窗口第一天 0 点：最近 [days] 天（含 [today]） */
    private fun windowStart(days: Int, today: LocalDate, zone: ZoneId): Long =
        dayStart(today.minusDays((days - 1).toLong()), zone)

    /** 余额 + 该表计采样 → 还能用几天（口径就是上面的 [recentDailyAverage]） */
    fun daysLeftFor(
        balanceKwh: Double,
        samples: List<EnergySample>,
        days: Int = DAYS_LEFT_WINDOW_DAYS,
        today: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): Double? = daysLeft(balanceKwh, recentDailyAverage(samples, days, today, zone))

    /** 度数 → 电费（元） */
    fun cost(kwh: Double, pricePerKwh: Double): Double = kwh * pricePerKwh

    /** 默认电价：河南居民合表电价，用户可在设置里改 */
    const val DEFAULT_PRICE_PER_KWH = 0.568
}
