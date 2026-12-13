package com.zzupocket.app.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.zzupocket.app.AppGraph
import com.zzupocket.app.data.db.AppSettingsEntity
import com.zzupocket.app.data.db.CardTransactionEntity
import com.zzupocket.app.data.db.CourseEntity
import com.zzupocket.app.data.db.CourseSessionEntity
import com.zzupocket.app.data.db.EnergyReadingEntity
import com.zzupocket.app.data.db.FocusSessionEntity
import com.zzupocket.app.data.db.FocusTagEntity
import com.zzupocket.app.data.db.PeriodEntity
import com.zzupocket.app.data.db.RoomOccupancyEntity
import com.zzupocket.app.data.db.SemesterEntity
import com.zzupocket.app.data.db.TimetableSyncEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.random.Random

/**
 * README 截图用的演示数据注入器（**仅 debug 构建**）。
 *
 * 用法：
 * ```
 * adb shell am broadcast -a com.zzupocket.app.SEED_DEMO
 * ```
 *
 * ⚠️ 全部是**虚构数据**：课名、教师、教室、房间号、金额都是编的，
 * 不对应任何真实的人或房间。灌完直接截图，截完可以
 * `adb shell pm clear com.zzupocket.app` 清干净。
 *
 * 为什么走广播而不是界面入口：截图流程是脚本化的（adb 一条命令），
 * 不需要为了截图在正式代码里留一个"灌假数据"的按钮。
 */
class DemoSeedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            runCatching { seed() }
                .onFailure { android.util.Log.e("DemoSeed", "seed failed", it) }
            pending.finish()
        }
    }

    private suspend fun seed() {
        val db = AppGraph.db
        val now = System.currentTimeMillis()
        val today = Calendar.getInstance()
        val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)

        // ── 学期：把开学日对齐到本周一，让"今天"落在第 14 教学周 ──────────
        val monday = (today.clone() as Calendar).apply {
            set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val semesterStart = (monday.clone() as Calendar).apply { add(Calendar.WEEK_OF_YEAR, -13) }
        val semesterEnd = (semesterStart.clone() as Calendar).apply { add(Calendar.WEEK_OF_YEAR, 5) }
        val semesterId = 20261

        db.semesterDao().clearCurrent()
        db.semesterDao().upsertAll(
            listOf(
                SemesterEntity(
                    id = semesterId,
                    code = "2026-2027-1",
                    nameZh = "第一学期",
                    schoolYear = "2026-2027",
                    startDate = dateFmt.format(semesterStart.time),
                    endDate = dateFmt.format(semesterEnd.time),
                    weekStartOnSunday = false,
                    weekIndicesCsv = (1..18).joinToString(","),
                    isCurrent = true,
                    updatedAt = now,
                ),
            ),
        )

        // ── 节次：郑大主校区作息（虚构但合理）──────────────────────────────
        val periods = listOf(
            PeriodEntity(1, "第1节", 800, 845, "MORNING", 1, now),
            PeriodEntity(2, "第2节", 855, 940, "MORNING", 2, now),
            PeriodEntity(3, "第3节", 1000, 1045, "MORNING", 3, now),
            PeriodEntity(4, "第4节", 1055, 1140, "MORNING", 4, now),
            PeriodEntity(5, "第5节", 1400, 1445, "AFTERNOON", 1, now),
            PeriodEntity(6, "第6节", 1455, 1540, "AFTERNOON", 2, now),
            PeriodEntity(7, "第7节", 1600, 1645, "AFTERNOON", 3, now),
            PeriodEntity(8, "第8节", 1655, 1740, "AFTERNOON", 4, now),
            PeriodEntity(9, "第9节", 1900, 1945, "EVENING", 1, now),
            PeriodEntity(10, "第10节", 1955, 2040, "EVENING", 2, now),
        )
        db.periodDao().upsertAll(periods)

        // ── 课程与排课 ────────────────────────────────────────────────────
        // (课名, 教师, 教室, 星期 1-7, 起始节, 结束节, 学分)
        val courseSpecs = listOf(
            CourseSpec("数据结构与算法", "周明远", "北1-201", 1, 1, 2, 4.0),
            CourseSpec("数据结构与算法实验", "周明远", "北1-机房302", 3, 5, 6, 1.0),
            CourseSpec("计算机网络", "林书瑶", "北2-305", 2, 3, 4, 3.5),
            CourseSpec("操作系统原理", "陈启航", "北1-108", 4, 1, 2, 4.0),
            CourseSpec("概率论与数理统计", "许静姝", "北3-402", 5, 3, 4, 3.0),
            CourseSpec("大学英语（三）", "王一鸣", "南2-210", 2, 1, 2, 2.0),
            CourseSpec("软件工程导论", "赵文博", "北2-401", 4, 5, 6, 2.5),
            CourseSpec("数据库系统概论", "孙嘉禾", "北1-203", 1, 5, 6, 3.5),
            CourseSpec("数据库系统概论实验", "孙嘉禾", "北1-机房305", 5, 5, 6, 1.0),
            CourseSpec("毛泽东思想概论", "郑国栋", "南1-101", 3, 1, 2, 2.0),
            CourseSpec("算法设计与分析", "周明远", "北2-307", 2, 5, 6, 3.0),
            CourseSpec("计算机组成原理", "吴海涛", "北3-201", 4, 7, 8, 3.5),
            // 周末排课：让「今天」页在周末也有完整时间轴（周末实验 / 选修，真实存在这类安排）
            CourseSpec("数据结构与算法综合实验", "周明远", "北1-机房302", 7, 1, 2, 1.5),
            CourseSpec("科技论文写作（选修）", "何清源", "北2-204", 7, 5, 6, 1.0),
        )

        val courses = courseSpecs.mapIndexed { idx, spec ->
            CourseEntity(
                key = "$semesterId:C${1000 + idx}",
                semesterId = semesterId,
                code = "C${1000 + idx}",
                nameZh = spec.name,
                credits = spec.credits,
                openDepartment = "计算机与人工智能学院",
                teachersCsv = spec.teacher,
                updatedAt = now,
            )
        }
        db.courseDao().deleteBySemester(semesterId)
        db.courseDao().upsertAll(courses)

        val sessions = courseSpecs.flatMapIndexed { idx, spec ->
            val code = "C${1000 + idx}"
            val periodStart = periods.first { it.indexNo == spec.startUnit }
            val periodEnd = periods.first { it.indexNo == spec.endUnit }
            (1..18).mapNotNull { week ->
                // 单双周：让一部分课只在单周或双周上，截图里能看出周次差异
                val skip = when {
                    spec.name.contains("实验") && week % 2 == 0 -> true
                    spec.name == "算法设计与分析" && week % 2 == 1 -> true
                    else -> false
                }
                if (skip) return@mapNotNull null
                CourseSessionEntity(
                    id = "$semesterId:$code:$week:${spec.weekday}:${spec.startUnit}",
                    courseKey = "$semesterId:$code",
                    semesterId = semesterId,
                    source = "eas",
                    courseName = spec.name,
                    weekIndex = week,
                    weekday = spec.weekday,
                    startUnit = spec.startUnit,
                    endUnit = spec.endUnit,
                    date = null,
                    startTime = hhmm(periodStart.startTime),
                    endTime = hhmm(periodEnd.endTime),
                    teacherName = spec.teacher,
                    roomText = spec.room,
                    campusText = "主校区",
                    color = null,
                    experiment = spec.name.contains("实验"),
                    updatedAt = now,
                )
            }
        }
        db.courseSessionDao().deleteEasBySemester(semesterId)
        db.courseSessionDao().upsertAll(sessions)

        db.timetableSyncDao().upsert(
            TimetableSyncEntity(
                source = "eas",
                semesterId = semesterId,
                fetchedAt = now,
                lastError = null,
                lastErrorAt = null,
                contentHash = "demo-seed",
                cacheVersion = 1,
            ),
        )

        // ── 电费：两套表计各 60 天读数，余额随天数缓慢下降 + 每日波动 ─────
        val lightRoom = "2-101"
        val acRoom = "2-8101"
        db.settingsDao().upsert(
            AppSettingsEntity(
                id = 0,
                account = "2023000000",
                lightRoomId = lightRoom,
                acRoomId = acRoom,
                defaultCampusId = 2,
                lowBatteryThreshold = 10.0,
                updatedAt = now,
            ),
        )

        val rnd = Random(20261213)
        val lightReadings = mutableListOf<EnergyReadingEntity>()
        val acReadings = mutableListOf<EnergyReadingEntity>()
        var light = 186.4
        var ac = 92.8
        // 昨天 08:00 的基线读数：今天的"截至现在"用量 = 最新读数 − 这条
        val baselineTs = (today.clone() as Calendar).apply {
            add(Calendar.DAY_OF_YEAR, -1)
            set(Calendar.HOUR_OF_DAY, 8); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        lightReadings += EnergyReadingEntity("light", lightRoom, baselineTs, light, now)
        acReadings += EnergyReadingEntity("ac", acRoom, baselineTs, ac, now)
        for (dayOffset in 58 downTo 0) {
            val ts = (today.clone() as Calendar).apply {
                add(Calendar.DAY_OF_YEAR, -dayOffset)
                // 最新一条落在"此刻"，否则「今日用电量」会算成 0（截图里出现过）
                if (dayOffset == 0) {
                    set(Calendar.HOUR_OF_DAY, today.get(Calendar.HOUR_OF_DAY))
                    set(Calendar.MINUTE, today.get(Calendar.MINUTE))
                } else {
                    set(Calendar.HOUR_OF_DAY, 8); set(Calendar.MINUTE, 0)
                }
                set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            light -= 1.1 + rnd.nextDouble() * 1.4
            ac -= if (rnd.nextDouble() < 0.55) 0.6 + rnd.nextDouble() * 1.2 else 0.0
            lightReadings += EnergyReadingEntity("light", lightRoom, ts, light, now)
            acReadings += EnergyReadingEntity("ac", acRoom, ts, max(ac, 0.0), now)
        }
        lightReadings.forEach { db.energyDao().insert(it) }
        acReadings.forEach { db.energyDao().insert(it) }

        // ── 校园卡流水：近 45 天，食堂消费为主 + 两次充值 ──────────────────
        val merchants = listOf(
            "荷园一楼", "荷园二楼", "聚英园", "风味餐厅", "南苑餐厅",
            "校园超市", "图书馆咖啡", "北苑食堂", "丁香园",
        )
        val foods = listOf(
            "午餐", "晚餐", "早餐", "超市购物", "饮品", "水果", "夜宵",
        )
        val txns = mutableListOf<CardTransactionEntity>()
        var journo = 1
        for (dayOffset in 44 downTo 0) {
            val day = (today.clone() as Calendar).apply {
                add(Calendar.DAY_OF_YEAR, -dayOffset)
                // 先归零到午夜：today 带当前时分秒，直接 clone 会让"今天"的时间随机到未来
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }
            val count = if (dayOffset == 0) 2 else 2 + rnd.nextInt(3)
            repeat(count) { i ->
                val cal = (day.clone() as Calendar).apply {
                    set(Calendar.HOUR_OF_DAY, listOf(7, 12, 17, 19)[i % 4])
                    set(Calendar.MINUTE, rnd.nextInt(50))
                    set(Calendar.SECOND, rnd.nextInt(60))
                }
                // 今天不能出现"未来"的流水（截图里出现过 13:13 > 当前 12:54）
                if (cal.timeInMillis > now) {
                    cal.timeInMillis = now - (1 + rnd.nextInt(180)) * 60_000L
                }
                val amount = -(4.5 + rnd.nextDouble() * 16.0)
                txns += CardTransactionEntity(
                    journo = "DEMO${journo++}",
                    summary = foods[rnd.nextInt(foods.size)],
                    merchantName = merchants[rnd.nextInt(merchants.size)],
                    dateText = dateFmt.format(cal.time) + " " +
                        SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(cal.time),
                    ts = cal.timeInMillis,
                    amount = Math.round(amount * 100) / 100.0,
                    isRefund = false,
                    tradeType = "消费",
                    fetchedAt = now,
                )
            }
            // 每 15 天充一次值
            if (dayOffset % 15 == 7) {
                val cal = (day.clone() as Calendar).apply {
                    set(Calendar.HOUR_OF_DAY, 10); set(Calendar.MINUTE, 20)
                }
                txns += CardTransactionEntity(
                    journo = "DEMO${journo++}",
                    summary = "校园卡充值",
                    merchantName = "一卡通中心",
                    dateText = dateFmt.format(cal.time) + " 10:20:00",
                    ts = cal.timeInMillis,
                    amount = 200.0,
                    isRefund = false,
                    tradeType = "充值",
                    fetchedAt = now,
                )
            }
        }
        db.cardTransactionDao().clear()
        db.cardTransactionDao().upsertAll(txns)

        // ── 学习记录：近 30 天若干段，科目对应课名 ─────────────────────────
        val tagNames = listOf("数据结构与算法", "计算机网络", "操作系统原理", "英语六级", "算法设计与分析")
        val tagIds = tagNames.mapIndexed { idx, name ->
            db.focusTagDao().insert(
                FocusTagEntity(
                    name = name,
                    colorArgb = 0,
                    archived = false,
                    sortOrder = idx,
                    createdAt = now - 30L * 24 * 3600 * 1000,
                ),
            )
        }

        val focusRows = mutableListOf<FocusSessionEntity>()
        // 重灌时先把演示数据清掉：insertAll 用 REPLACE，但 id 是自增的，
        // 不清就会叠出重复记录（第一次灌完截图里就出现过两条一样的 09:11）
        db.focusSessionDao().all().forEach { db.focusSessionDao().delete(it.id) }
        for (dayOffset in 29 downTo 0) {
            // 休息日少一点，制造热力图深浅差异
            val weekday = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -dayOffset) }
                .get(Calendar.DAY_OF_WEEK)
            val sessionsToday = when {
                weekday == Calendar.SATURDAY || weekday == Calendar.SUNDAY ->
                    if (rnd.nextDouble() < 0.6) 1 else 0
                else -> 1 + rnd.nextInt(3)
            }
            repeat(sessionsToday) { i ->
                val tagIdx = rnd.nextInt(tagNames.size)
                val minutes = 35 + rnd.nextInt(70)
                val startCal = (today.clone() as Calendar).apply {
                    add(Calendar.DAY_OF_YEAR, -dayOffset)
                    set(Calendar.HOUR_OF_DAY, listOf(9, 14, 19, 20)[i % 4])
                    set(Calendar.MINUTE, rnd.nextInt(30))
                    set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                }
                val startedAt = startCal.timeInMillis
                val seconds = minutes * 60
                focusRows += FocusSessionEntity(
                    tagId = tagIds[tagIdx],
                    tagName = tagNames[tagIdx],
                    phase = "FOCUS",
                    startedAt = startedAt,
                    endedAt = startedAt + seconds * 1000L,
                    plannedSeconds = seconds,
                    actualSeconds = seconds,
                    completed = true,
                    sequenceInDay = i + 1,
                    note = "",
                    contextRef = "",
                    placeKind = listOf("LIBRARY", "DORM", "CLASSROOM")[rnd.nextInt(3)],
                    placeDetail = listOf("图书馆三层", "宿舍", "北1-自习室")[rnd.nextInt(3)],
                    isBackfilled = false,
                    pausedTotalMs = 0L,
                )
            }
        }
        db.focusSessionDao().insertAll(focusRows)

        // ── 教室占用：主校区几栋楼的当天快照 ──────────────────────────────
        val buildings = listOf(
            Triple(101L, "北1教学楼", "主校区"),
            Triple(102L, "北2教学楼", "主校区"),
            Triple(103L, "北3教学楼", "主校区"),
            Triple(201L, "南1教学楼", "主校区"),
        )
        val todayText = dateFmt.format(Date(now))
        val occupancy = mutableListOf<RoomOccupancyEntity>()
        var roomSeq = 1
        buildings.forEach { (bId, bName, campus) ->
            for (floor in 1..3) {
                for (roomNo in 1..6) {
                    val roomId = bId * 10000 + floor * 100 + roomNo
                    val code = "${bName.first()}$floor${roomNo.toString().padStart(2, '0')}"
                    // 约 55% 的教室有课，占用时段按节次拼
                    val occupied = rnd.nextDouble() < 0.55
                    val occupations = if (!occupied) "" else buildString {
                        val slots = listOf("800-845", "855-940", "1000-1045", "1400-1445", "1455-1540")
                        slots.filter { rnd.nextDouble() < 0.45 }.forEachIndexed { i, s ->
                            if (i > 0) append(",")
                            append(s)
                        }
                    }
                    occupancy += RoomOccupancyEntity(
                        date = todayText,
                        roomId = roomId,
                        campusId = 2L,
                        code = code,
                        buildingId = bId,
                        buildingName = bName,
                        campusName = campus,
                        occupations = occupations,
                        fetchedAt = now,
                    )
                    roomSeq++
                }
            }
        }
        db.roomOccupancyDao().upsertAll(occupancy)

        android.util.Log.i(
            "DemoSeed",
            "seeded: ${courses.size} courses, ${sessions.size} sessions, " +
                "${txns.size} txns, ${focusRows.size} focus rows, ${occupancy.size} rooms",
        )
    }

    /** 800 → "08:00"，与 domain 层 Period 的口径一致 */
    private fun hhmm(v: Int): String {
        val s = v.toString().padStart(4, '0')
        return "${s.substring(0, 2)}:${s.substring(2)}"
    }

    private data class CourseSpec(        val name: String,
        val teacher: String,
        val room: String,
        val weekday: Int,
        val startUnit: Int,
        val endUnit: Int,
        val credits: Double,
    )
}
