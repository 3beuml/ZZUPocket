package com.zzupocket.app.reminder

import com.zzupocket.app.domain.Exam
import com.zzupocket.app.ui.today.TimelineEntry
import com.zzupocket.app.ui.today.TimelineKind
import java.time.LocalDate
import java.time.ZoneId

/**
 * 一条待提醒的「事件」（课程或考试）。
 *
 * 纯数据，不含 Android 依赖，方便单测。时间统一用 epoch 毫秒（本地时区换算），
 * 闹钟直接用它，不在触发时再算一次 —— 避免跨天/跨周时算到别的课上去。
 *
 * 为什么课程与考试共用这一个结构：项目里**同一时刻只允许一枚闹钟**
 * （固定 requestCode 的 PendingIntent，重设即覆盖）。两边若各排各的，
 * 后设的会盖掉先设的，结果是「排了考试就丢了课程提醒」。所以两边都产出本结构，
 * 交给同一个 planner 竞争「谁先到」，赢的那条占用这枚闹钟，触发后再重排成链。
 */
data class ClassReminderPlan(
    /** 去重键：课程唯一键 + 开始时间戳，同一节课反复排程只会提醒一次 */
    val key: String,
    val title: String,
    /** 地点时间副标题，如 "08:00 · 南2 206" */
    val subtitle: String,
    /** 事件开始时刻（epoch ms） */
    val startAt: Long,
    /** 闹钟触发时刻 = startAt - leadMinutes（epoch ms） */
    val notifyAt: Long,
    /** 未解决冲突的课 */
    val isConflict: Boolean,
    /** 事件种类：决定通知文案与图标；默认 COURSE 保持既有调用点不变 */
    val kind: ReminderKind = ReminderKind.COURSE,
)

/** 提醒的事件种类。 */
enum class ReminderKind {
    /** 上课前提醒 */
    COURSE,

    /** 考前提醒（前一天晚上 / 前一小时） */
    EXAM,
}

/** 考试提醒的三个可配置项：开关、考前提前量、考前一天时刻。 */
data class ExamReminderConfig(
    val enabled: Boolean = true,
    val leadMinutes: Int = 60,
    val dayBeforeMinute: Int = 20 * 60,
)

/** 把「某天第几分钟」换算成 epoch 毫秒（本地时区） */
internal fun epochOf(date: LocalDate, minuteOfDay: Int, zone: ZoneId = ZoneId.systemDefault()): Long =
    date.atStartOfDay(zone).plusMinutes(minuteOfDay.toLong()).toInstant().toEpochMilli()

/**
 * 课程提醒的纯计算层：从今天起向后扫描若干天，找第一节"还没开始"的课。
 *
 * 为什么独立出来：跨天、跨周末、同一天多节课、冲突占位、提前量边界这些情况
 * 全部可以在 JVM 单测里覆盖，不依赖 AlarmManager / 通知 / Activity。
 *
 * 口径与首页时间轴一致：调用方传入每一天的 [TimelineEntry]（已按 displayBlocks
 * 处理过冲突与按周选择），这里只做「挑下一节 + 算触发时刻」。
 */
object ClassReminderPlanner {

    /** 最多向后找几天：覆盖跨周末（周五晚上找下周一）与长假，再多没有意义 */
    const val DEFAULT_SCAN_DAYS = 14

    /**
     * @param today 今天
     * @param nowMillis 当前时刻（epoch ms）
     * @param leadMinutes 提前分钟数（1..60）
     * @param scanDays 向后扫描天数
     * @param entriesOn 取某天的课程时间轴；返回空表表示那天没课
     * @param excludeKey 要排除的去重键（刚提醒过的那节，避免重复通知同一节课）
     * @param exams 待考安排（可为空）。考试与课程**一起竞争**「下一个提醒」，
     *   因为两者共用同一枚闹钟；[exams] 为空时行为与只有课程时完全一致。
     * @param examConfig 考试提醒配置（null = 不启用）
     * @return 最早到点的那条提醒；没有则 null
     */
    fun planNext(
        today: LocalDate,
        nowMillis: Long,
        leadMinutes: Int,
        scanDays: Int = DEFAULT_SCAN_DAYS,
        entriesOn: (LocalDate) -> List<TimelineEntry>,
        excludeKey: String? = null,
        exams: List<Exam> = emptyList(),
        examConfig: ExamReminderConfig? = null,
    ): ClassReminderPlan? {
        val zone = ZoneId.systemDefault()
        val leadMs = leadMinutes.coerceIn(1, 60) * 60_000L

        var best: ClassReminderPlan? = null

        fun consider(candidate: ClassReminderPlan) {
            if (candidate.key == excludeKey) return
            // 注意：**不丢弃 notifyAt 已过去的课程**。提前窗口刚过、课还没开始时
            // （如 09:55 看 10:00 的课、提前 15 分钟），仍要返回它，交给 arm()
            // 立刻触发 —— 否则这一节会被静默吞掉，用户直接错过提醒。
            // 考试的提醒点则必须真的在将来才有意义（"明天考试"在考试当天傍晚发出来是错的）。
            if (candidate.kind == ReminderKind.EXAM && candidate.notifyAt <= nowMillis) return
            val current = best ?: run { best = candidate; return }
            // 排序键用 notifyAt，但过期的课程统一视为"现在"：否则其极小的 notifyAt
            // 会永远压住所将来更近的考试提醒。这样「过期的课立刻响」仍是最高优先级，
            // 而多个过期课之间也不会打乱原有先后。
            val candidateAt = maxOf(candidate.notifyAt, nowMillis)
            val currentAt = maxOf(current.notifyAt, nowMillis)
            if (candidateAt < currentAt ||
                (candidateAt == currentAt && candidate.kind == ReminderKind.COURSE && current.kind != ReminderKind.COURSE)
            ) {
                best = candidate
            }
        }

        for (offset in 0 until scanDays) {
            val date = today.plusDays(offset.toLong())
            val candidates = entriesOn(date)
                .filter { it.kind == TimelineKind.COURSE && it.endMin > it.startMin }
                .sortedBy { it.startMin }

            for (course in candidates) {
                val startAt = epochOf(date, course.startMin, zone)
                // 只找还没开始的课。正在上的课（已开始未结束）跳过去找下一节：
                // "上课前提醒"对已经坐在教室的人没有意义。
                if (startAt <= nowMillis) continue

                // 冲突占位课按课程名集合做唯一键，避免与同名普通课混为一谈；
                // 普通课用 日期+开始分钟+课名，保证重新排程时仍认得是同一节。
                val idPart = if (course.hasUnresolvedConflict) {
                    "conflict:" + course.conflictCourseNames.sorted().joinToString("/")
                } else {
                    course.title
                }
                consider(
                    ClassReminderPlan(
                        key = "$startAt|$idPart",
                        title = course.title,
                        subtitle = course.subtitle,
                        startAt = startAt,
                        notifyAt = startAt - leadMs,
                        isConflict = course.hasUnresolvedConflict,
                        kind = ReminderKind.COURSE,
                    ),
                )
            }
        }

        if (examConfig?.enabled == true) {
            exams.forEach { exam -> considerExam(exam, nowMillis, zone, examConfig, ::consider) }
        }

        return best
    }

    /**
     * 一场考试产出**两个**提醒点，都作为候选参与竞争。
     *
     * 为什么不给单一提前量：考试与上课性质不同。提前一天是「该复习了」的准备信号，
     * 提前一小时是「该出发了」的行动信号；只给一个，总有一头落空
     * （给 1 小时则准备不及，给 1 天则临场又忘了）。
     *
     * 前一天提醒固定落在 **20:00**：白天用户在上课/自习，通知容易被忽略；
     * 晚上回到宿舍/自习室才看得到。
     */
    private fun considerExam(
        exam: Exam,
        nowMillis: Long,
        zone: ZoneId,
        config: ExamReminderConfig,
        consider: (ClassReminderPlan) -> Unit,
    ) {
        val date = exam.date ?: return
        val start = exam.startTime ?: return
        val startAt = date.atTime(start).atZone(zone).toInstant().toEpochMilli()
        if (startAt <= nowMillis) return

        val leadMinutes = config.leadMinutes.coerceIn(1, 180)
        val leadMs = leadMinutes * 60_000L
        val title = exam.displayTitle
        // 副标题统一成「时刻 · 地点（含座位）」：与课程提醒同一套视觉语言
        val timeRange = if (exam.endTime != null) "$start-${exam.endTime}" else "$start"
        val detail = listOfNotNull(timeRange, exam.placeAndSeat).joinToString(" · ")

        // ① 考前一天（默认 20:00，自定义为当天第 examDayBeforeMinute 分钟）
        val dayBeforeAt = date.minusDays(1).atStartOfDay(zone)
            .plusMinutes(config.dayBeforeMinute.coerceIn(0, 1439).toLong())
            .toInstant().toEpochMilli()
        consider(
            ClassReminderPlan(
                key = "exam|${exam.key}|${ExamReminderSuffix.DAY_BEFORE}",
                title = "明天考试 · $title",
                subtitle = detail,
                startAt = startAt,
                notifyAt = dayBeforeAt,
                isConflict = false,
                kind = ReminderKind.EXAM,
            ),
        )

        // ② 考前提前量（默认 1 小时，可自定义 1..180 分钟）
        consider(
            ClassReminderPlan(
                key = "exam|${exam.key}|${ExamReminderSuffix.HOUR_BEFORE}",
                title = "${examLeadLabel(leadMinutes)}考试 · $title",
                subtitle = detail,
                startAt = startAt,
                notifyAt = startAt - leadMs,
                isConflict = false,
                kind = ReminderKind.EXAM,
            ),
        )
    }

    /** 考前提醒标题：默认 60 分钟仍沿用「1 小时后」，自定义值如实写分钟数。 */
    private fun examLeadLabel(minutes: Int): String =
        if (minutes == 60) "1 小时后" else "${minutes} 分钟后"

    /**
     * 「下一场考试的两个提醒点」——仅供设置页预览（不参与闹钟竞争排序）。
     * 返回仍晚于 [nowMillis] 的提醒点，按时间升序；同一场考试前一天提醒已过时只返回考前提醒。
     */
    fun upcomingExamReminders(
        exams: List<Exam>,
        nowMillis: Long,
        config: ExamReminderConfig = ExamReminderConfig(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<ExamReminderPoint> {
        val next = exams
            .filter { it.date != null && it.startTime != null }
            .mapNotNull { exam ->
                val startAt = exam.date!!.atTime(exam.startTime!!).atZone(zone).toInstant().toEpochMilli()
                if (startAt <= nowMillis) null else exam to startAt
            }
            .minByOrNull { it.second }
            ?: return emptyList()
        val (exam, startAt) = next
        val leadMinutes = config.leadMinutes.coerceIn(1, 180)
        val dayBeforeAt = exam.date!!.minusDays(1).atStartOfDay(zone)
            .plusMinutes(config.dayBeforeMinute.coerceIn(0, 1439).toLong())
            .toInstant().toEpochMilli()
        val hourBeforeAt = startAt - leadMinutes * 60_000L
        return buildList {
            if (dayBeforeAt > nowMillis) {
                add(ExamReminderPoint(exam.key, exam.displayTitle, dayBeforeAt, isDayBefore = true, leadMinutes = leadMinutes))
            }
            if (hourBeforeAt > nowMillis) {
                add(ExamReminderPoint(exam.key, exam.displayTitle, hourBeforeAt, isDayBefore = false, leadMinutes = leadMinutes))
            }
        }.sortedBy { it.notifyAt }
    }

    /** 考试前一天提醒的默认钟点（20:00） */
    const val EXAM_DAY_BEFORE_HOUR = 20

    /** 考前 1 小时（默认提前量） */
    const val EXAM_HOUR_BEFORE_MS = 60 * 60_000L
}

/** 设置页预览用的一个考试提醒点。 */
data class ExamReminderPoint(
    val examKey: String,
    val examTitle: String,
    val notifyAt: Long,
    val isDayBefore: Boolean,
    val leadMinutes: Int,
)

/** 考试两个提醒点的 key 后缀，用于去重键区分。 */
object ExamReminderSuffix {
    const val DAY_BEFORE = "d1"
    const val HOUR_BEFORE = "h1"
}
