package com.zzupocket.app.data.repo

import android.util.Log
import androidx.room.withTransaction
import com.zzupocket.app.data.auth.AuthRepository
import com.zzupocket.app.data.db.AppDatabase
import com.zzupocket.app.data.db.CourseEntity
import com.zzupocket.app.data.db.CourseSessionEntity
import com.zzupocket.app.data.db.DisplayOverrideEntity
import com.zzupocket.app.data.db.KvCacheEntity
import com.zzupocket.app.data.db.PeriodEntity
import com.zzupocket.app.data.db.SemesterEntity
import com.zzupocket.app.data.db.RoomOccupancyEntity
import com.zzupocket.app.data.db.TimetableSyncEntity
import com.zzupocket.app.domain.RoomOccupation
import com.zzupocket.app.data.eas.EasClient
import com.zzupocket.app.domain.Course
import com.zzupocket.app.domain.ConflictDisplayChoice
import com.zzupocket.app.domain.NestedDisplayChoice
import com.zzupocket.app.domain.NestedDisplayMode
import com.zzupocket.app.domain.ScheduleBlock
import com.zzupocket.app.domain.conflictDisplayKey
import com.zzupocket.app.domain.nestPlansIntoCourse
import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.Plan
import com.zzupocket.app.domain.PlanSpec
import com.zzupocket.app.domain.Semester
import com.zzupocket.app.domain.Session
import com.zzupocket.app.domain.WeekAlignment
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.time.LocalDate

/**
 * 课表仓库。
 *
 * 设计要点：**拉一次整学期，之后全部本地算**。切周、课程详情、课程总览都不再发请求，
 * 所以课表页很快而且**离线可用**。
 *
 * 教学周号由服务端下发（每条上课记录自带 `weekIndex`），"今天的课"优先按**真实日期**匹配
 * ——这样学校调休/调课时不需要任何特殊处理。
 */
class ScheduleRepository(
    private val db: AppDatabase,
    private val eas: EasClient,
    private val auth: AuthRepository,
) {

    // ── 同步 ─────────────────────────────────────────────────────────────

    /** 拉学期列表；如果服务端给了当前学期就标记它，否则按日期推断 */
    suspend fun refreshSemesters() {
        val token = auth.requireCasToken()
        val list = eas.fetchSemesters(token)
        if (list.isEmpty()) return

        val currentId = runCatching { eas.fetchCurrentSemester(token)?.id }.getOrNull()
            ?: inferCurrentSemesterId(list)

        val now = System.currentTimeMillis()
        db.withTransaction {
            db.semesterDao().upsertAll(
                list.map { it.toEntity(isCurrent = it.id == currentId, now = now) },
            )
            db.semesterDao().clearCurrent()
            if (currentId != null) db.semesterDao().markCurrent(currentId)
        }
    }

    /** 服务端没给当前学期时，用日期推断：今天的日期落在哪个学期区间里 */
    private fun inferCurrentSemesterId(list: List<EasClient.SemesterDto>): Int? {
        val today = LocalDate.now().toString()
        return list.firstOrNull { s ->
            val a = s.startDate?.take(10)
            val b = s.endDate?.take(10)
            a != null && b != null && today >= a && today <= b
        }?.id ?: list.firstOrNull()?.id
    }

    /**
     * 拉整学期课表并落库。
     * 只清理 `source = "eas"` 的记录 —— **自定义日程不能被误删**（P3 起会有）。
     */
    suspend fun refreshCourseTable(semesterId: Int) {
        val token = auth.requireCasToken()
        val sessions = eas.fetchCourseTable(token, semesterId)
        val semester = semester(semesterId)
        val now = System.currentTimeMillis()

        val sessionEntities = sessions.map { s ->
            // ⚠️ 学校的**临时补课**经常只给日期、不给教学周/星期（`weekIndex`/`weekday` 是 0）。
            // 按日期把这两样补出来：这样它既能在"今天"按日期匹配到，
            // 也能落进对应教学周的网格里（否则网格永远看不到它）。
            val derived = weekdayAndWeekOf(semester, s.date)
            val weekday = if (s.weekday in 1..7) s.weekday else derived?.first ?: 0
            val weekIndex = if (s.weekIndex > 0) s.weekIndex else derived?.second ?: 0
            CourseSessionEntity(
                // 主键带上日期：同一门课在同一周同一天同一节的**补课**不能覆盖正常那节课，
                // 两条都得留（以前 id 不含日期，后写的一条会把前一条顶掉）
                id = sessionIdOf(semesterId, s.courseCode, weekIndex, weekday, s.startUnit, s.date, s.experiment),
                courseKey = courseKeyOf(semesterId, s.courseCode),
                semesterId = semesterId,
                source = SOURCE_EAS,
                courseName = s.courseName,
                weekIndex = weekIndex,
                weekday = weekday,
                startUnit = s.startUnit,
                endUnit = s.endUnit,
                date = s.date,
                startTime = com.zzupocket.app.core.ScheduleText.timeOfDay(s.startTime),
                endTime = com.zzupocket.app.core.ScheduleText.timeOfDay(s.endTime),
                teacherName = s.teacherName,
                roomText = s.roomText,
                campusText = s.campusText,
                color = null,
                experiment = s.experiment,
                updatedAt = now,
            )
        }

        // 一门课 = 按课程代码聚合，sessions 全部挂在它下面
        val courseEntities = sessions.groupBy { it.courseCode }.map { (code, list) ->
            val first = list.first()
            CourseEntity(
                key = courseKeyOf(semesterId, code),
                semesterId = semesterId,
                code = code,
                nameZh = first.courseName,
                credits = first.credits,
                openDepartment = first.openDepartment,
                teachersCsv = first.teachers.joinToString(","),
                updatedAt = now,
            )
        }

        db.withTransaction {
            db.courseSessionDao().deleteEasBySemester(semesterId)
            db.courseDao().deleteBySemester(semesterId)
            db.courseDao().upsertAll(courseEntities)
            db.courseSessionDao().upsertAll(sessionEntities)
            // 本科也记同步状态：界面要显示"获取于 HH:MM"，缓存优先也要按 TTL 判断
            db.timetableSyncDao().upsert(
                TimetableSyncEntity(
                    source = SOURCE_EAS,
                    semesterId = semesterId,
                    fetchedAt = now,
                    lastError = null,
                    lastErrorAt = null,
                    contentHash = sessionEntities.map { e ->
                        "${e.weekIndex}|${e.weekday}|${e.startUnit}|${e.endUnit}|${e.courseName}|" +
                            "${e.roomText.orEmpty()}|${e.teacherName.orEmpty()}"
                    }.sorted().joinToString("\n").hashCode().toString(),
                    cacheVersion = CACHE_VERSION,
                ),
            )
        }
        logGridCollisions(sessionEntities)
    }

    /** 节次时刻表（作息）。内容基本不变，拉一次长期有效。 */
    suspend fun refreshPeriods() {
        val token = auth.requireCasToken()
        val list = eas.fetchPeriods(token)
        if (list.isEmpty()) return
        val now = System.currentTimeMillis()
        db.periodDao().upsertAll(
            list.mapNotNull { p ->
                if (p.indexNo <= 0) null else PeriodEntity(
                    indexNo = p.indexNo,
                    nameZh = p.nameZh,
                    startTime = p.startTime,
                    endTime = p.endTime,
                    dayPart = p.dayPart,
                    segmentIndex = p.segmentIndex,
                    updatedAt = now,
                )
            },
        )
    }

    // ── 读取 ─────────────────────────────────────────────────────────────

    fun observeSemesters(): Flow<List<Semester>> =
        db.semesterDao().observeAll().map { list -> list.map { it.toDomain() } }

    fun observeCourses(semesterId: Int): Flow<List<Course>> =
        combine(
            db.courseDao().observeBySemester(semesterId),
            db.courseSessionDao().observeBySemester(semesterId),
        ) { courses, sessions ->
            buildCourses(courses, sessions.map { it.toDomain() }.withOverrides(semesterId))
                .withNameOverrides(semesterId)
        }

    fun observePeriods(): Flow<List<Period>> =
        db.periodDao().observeAll().map { list -> list.map { it.toDomain() } }

    /** 番茄钟标签候选：课名 */
    fun observeCourseNames(): Flow<List<String>> = db.courseDao().observeAllNames()

    suspend fun periods(): List<Period> = db.periodDao().all().map { it.toDomain() }

    suspend fun semesters(): List<Semester> = db.semesterDao().all().map { it.toDomain() }

    suspend fun semester(id: Int): Semester? =
        db.semesterDao().all().firstOrNull { it.id == id }?.toDomain()

    suspend fun currentSemester(): Semester? =
        db.semesterDao().current()?.toDomain() ?: db.semesterDao().all().firstOrNull()?.toDomain()

    suspend fun courses(semesterId: Int): List<Course> = loadCourses(semesterId)

    private suspend fun loadCourses(semesterId: Int): List<Course> =
        buildCourses(
            db.courseDao().bySemester(semesterId),
            db.courseSessionDao().bySemester(semesterId).map { it.toDomain() }.withOverrides(semesterId),
        ).withNameOverrides(semesterId)

    private fun buildCourses(
        courses: List<CourseEntity>,
        sessions: List<Session>,
    ): List<Course> {
        val byCode = sessions.groupBy { it.courseCode }
        return courses.map { c ->
            Course(
                key = c.key,
                semesterId = c.semesterId,
                code = c.code,
                nameZh = c.nameZh,
                credits = c.credits,
                openDepartment = c.openDepartment,
                teachers = c.teachersCsv.split(",").filter { it.isNotBlank() },
                sessions = byCode[c.code].orEmpty(),
            )
        }
    }

    // ── 本地计算 ─────────────────────────────────────────────────────────

    /**
     * 由学期起始日推算某一天属于第几教学周；落在学期外（假期）返回 null。
     *
     * 算法在 [WeekAlignment.indexOf]（纯函数、有单测）：对齐到周首再算，
     * 这样即使 startDate 是周中某天也不会错一周。
     */
    fun resolveCurrentWeek(semester: Semester, today: LocalDate = LocalDate.now()): Int? =
        WeekAlignment.indexOf(
            startDate = semester.startDate,
            weekStartOnSunday = semester.weekStartOnSunday,
            weekIndices = semester.weekIndices,
            date = today,
        )

    /**
     * 只有日期、没有周网格信息的记录（临时补课）：按日期算出「星期 + 教学周」。
     *
     * 星期直接用 ISO（周一=1…周日=7，与教务一致）；教学周用同一套对齐算法，
     * 落到学期周次之外（比如假期补课）就返回 0 —— 那种记录只能按日期匹配显示，不硬塞进某一周。
     */
    private fun weekdayAndWeekOf(semester: Semester?, date: String?): Pair<Int, Int>? {
        val d = date?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
        val week = semester?.let { resolveCurrentWeek(it, d) } ?: 0
        return d.dayOfWeek.value to week
    }

    /**
     * 某一天的课。
     *
     * **优先按真实日期匹配**（教务每条记录都带 date），这样学校调休/调课自动正确；
     * 只有少数记录没有日期时才回退到「星期 + 教学周」。
     */
    suspend fun sessionsOn(
        semesterId: Int,
        date: LocalDate,
        currentWeek: Int? = null,
    ): List<Session> {
        val all = db.courseSessionDao().bySemester(semesterId).map { it.toDomain() }
            .withOverrides(semesterId)
        val iso = date.toString()
        val byDate = all.filter { it.date == iso }
        val wd = date.dayOfWeek.value // ISO: 周一=1 … 周日=7，与教务的 weekday 一致
        val withoutDate = if (currentWeek == null) {
            emptyList()
        } else {
            all.filter { it.date == null && it.weekday == wd && it.weekIndex == currentWeek }
        }
        return (byDate + withoutDate).distinctBy { it.id }.sortedBy { it.startUnit }
    }

    /** 某一教学周的全部课（用于周课表网格） */
    suspend fun sessionsOfWeek(semesterId: Int, weekIndex: Int): List<Session> =
        db.courseSessionDao().bySemester(semesterId)
            .map { it.toDomain() }
            .filter { it.weekIndex == weekIndex }

    /**
     * 整学期全部课。
     * 界面一次性拿全，翻周时在内存里过滤 —— 这样滑周不会闪空白，也不发请求。
     */
    suspend fun sessionsOfSemester(semesterId: Int): List<Session> =
        db.courseSessionDao().bySemester(semesterId).map { it.toDomain() }.withOverrides(semesterId)

    fun observeSessionsOfWeek(semesterId: Int, weekIndex: Int): Flow<List<Session>> =
        db.courseSessionDao().observeBySemester(semesterId).map { list ->
            list.map { it.toDomain() }.withOverrides(semesterId).filter { it.weekIndex == weekIndex }
        }

    suspend fun hasCourseData(semesterId: Int): Boolean =
        db.courseSessionDao().countBySemester(semesterId) > 0

    /**
     * 诊断：**同一个 (周, 星期, 起始节次) 上有多门课**的格子有多少个（`ScheduleGrid` 标签）。
     *
     * 用于核对接口/入库记录；网格现在显示冲突占位，并允许用户按周选择显示课程。
     * 这里只统计同起始节次，不作为 UI 的冲突判断。只记坐标与条数，不含课程名/教室。
     */
    private fun logGridCollisions(rows: List<CourseSessionEntity>) {
        runCatching {
            val dated = rows.filter { it.weekIndex > 0 && it.weekday in 1..7 }
            val collisions = dated
                .groupBy { Triple(it.weekIndex, it.weekday, it.startUnit) }
                .filter { (_, list) -> list.map { it.courseKey }.distinct().size > 1 }
            val dates = rows.mapNotNull { it.date }.distinct().sorted()
            // 星期分布：**周末有没有课**是判断"这个接口给不给补课"的关键 ——
            // 学校自己的课表能显示周六/周日的补课，如果这里一周七天里只有周一到周五，
            // 基本可以断定这个接口只返回常规周课表，补课来自别处。
            val weekdayCounts = (1..7).joinToString(" ") { d ->
                val n = dated.count { it.weekday == d }
                "周${"一二三四五六日"[d - 1]}$n"
            }
            Log.i(
                TAG_GRID,
                "课表入库：${rows.size} 条，日期 ${dates.size} 天（${dates.joinToString(",")}）；" +
                    "星期分布($weekdayCounts)；" +
                    "同起始节次多门课的格子 ${collisions.size} 个：" +
                    collisions.entries.take(12).joinToString(" ") { (k, v) ->
                        "第${k.first}周${k.second}/${k.third}节×${v.map { it.courseKey }.distinct().size}"
                    },
            )
        }
    }

    // ── 自定义日程 ──────────────────────────────────────────────────────

    /**
     * 一个自定义日程 = 若干周的同一条记录（每周一行），和教务课程一个存法。
     * 这样网格、今天、翻周全都不用改；教务刷新时也只删 source = 'eas' 的行。
     */
    suspend fun customPlans(semesterId: Int): List<Plan> =
        db.courseSessionDao().bySemesterAndSource(semesterId, SOURCE_CUSTOM)
            .groupBy { it.courseKey }
            .map { (courseKey, rows) ->
                val head = rows.minByOrNull { it.weekIndex } ?: rows.first()
                Plan(
                    // 表格里没有单列 courseCode，日程标识就存在 courseKey 里
                    code = courseKey.removePrefix("$semesterId:"),
                    semesterId = semesterId,
                    name = head.courseName,
                    weekday = head.weekday,
                    startUnit = head.startUnit,
                    endUnit = head.endUnit,
                    weeks = rows.map { it.weekIndex }.distinct().sorted(),
                    roomText = head.roomText,
                    colorKey = head.color,
                    teacherName = head.teacherName,
                )
            }
            .sortedWith(compareBy({ it.weekday }, { it.startUnit }))

    /** 新建或改写一个日程；返回它的 code（新建时是刚生成的） */
    suspend fun savePlan(spec: PlanSpec): String {
        val wanted = com.zzupocket.app.domain.PlanKind.codePrefix(spec.kind)
        // 类型记在 code 前缀上：编辑时如果换了类型（日程↔课程），前缀也要跟着换，
        // 否则读回来的 kind 还是旧的（2026-10-25 真机验证时踩到）
        val code = spec.code
            ?.takeIf { it.isNotBlank() }
            ?.let { if (it.startsWith(wanted)) it else wanted + it.drop(1) }
            ?: newPlanCode(spec.kind)
        val dao = db.courseSessionDao()
        // 先删旧行：改了周次/时段之后不能留下孤儿记录
        dao.deleteByCourseKey(courseKeyOf(spec.semesterId, code))

        val periods = periods().associateBy { it.indexNo }
        val startTime = periods[spec.startUnit]?.startText
        val endTime = periods[spec.endUnit]?.endText
        val now = System.currentTimeMillis()
        val rows = spec.weeks.distinct().sorted().map { week ->
            CourseSessionEntity(
                id = sessionIdOf(spec.semesterId, code, week, spec.weekday, spec.startUnit),
                courseKey = courseKeyOf(spec.semesterId, code),
                semesterId = spec.semesterId,
                source = SOURCE_CUSTOM,
                courseName = spec.name.trim(),
                weekIndex = week,
                weekday = spec.weekday,
                startUnit = spec.startUnit,
                endUnit = spec.endUnit,
                // 自定义日程不绑定真实日期：它按"教学周 + 星期"重复，
                // 学校调休时不会跟着跑（那本来也不是这门"课"的事）。
                date = null,
                startTime = startTime,
                endTime = endTime,
                teacherName = spec.teacherName?.trim()?.takeIf { it.isNotEmpty() },
                roomText = spec.roomText?.trim()?.takeIf { it.isNotEmpty() },
                campusText = null,
                color = spec.colorKey,
                updatedAt = now,
            )
        }
        if (rows.isNotEmpty()) dao.upsertAll(rows)
        return code
    }

    suspend fun deletePlan(semesterId: Int, code: String) =
        db.courseSessionDao().deleteByCourseKey(courseKeyOf(semesterId, code))

    /**
     * 这个日程和哪些课撞了（同一天、周次有交集、节次有重叠）。只提醒不阻止。
     *
     * **完整落在某门课里的日程不算撞课**（issue #26）：在毛概 3–4 节里排「写物理作业」
     * 是学生常规操作，不该再弹"和上课时间重叠"；只有部分越界（4–5 节）才提醒，
     * 因为那半截确实落在别人课上或空档里。判定复用课表格子的同一套规则
     * （[com.zzupocket.app.domain.nestPlansIntoCourse]），避免"界面不显示冲突、
     * 保存时却弹冲突"这种自相矛盾。
     *
     * 同时查**本科学期和研究生课表**：以前只看 `source='eas'`，研究生加日程时
     * 永远不会被提示撞课。
     */
    suspend fun planConflicts(semesterId: Int, spec: PlanSpec): List<Session> {
        val weeks = spec.weeks.toSet()
        if (weeks.isEmpty()) return emptyList()
        // 只把教务课/手动补录的课当"撞课对象"：日程撞日程不算撞课
        val courses = (sessionsOfSemester(semesterId) + gradSessionsForConflictCheck(semesterId))
            .filter { it.source != SOURCE_CUSTOM }
            .filter { it.weekday == spec.weekday && it.weekIndex in weeks }
        if (courses.isEmpty()) return emptyList()

        // 逐周判断：这一周里"完整包含"它的课不提醒（那是课内安排），只有越界才提醒。
        val overlappingWeeks = weeks.filter { week ->
            val coursesThatWeek = courses.filter { it.weekIndex == week }
            if (coursesThatWeek.isEmpty()) return@filter false
            val probe = Session(
                id = "pending-plan", semesterId = semesterId, source = SOURCE_CUSTOM,
                courseCode = spec.code ?: "pending-plan", courseName = spec.name,
                weekIndex = week, weekday = spec.weekday, startUnit = spec.startUnit,
                endUnit = spec.endUnit, date = null, startTime = null, endTime = null,
                teacherName = null, roomText = null, campusText = null, color = null,
            )
            // leftovers 非空 = 至少有一条没被某门课完整装下 → 需要提醒
            nestPlansIntoCourse(coursesThatWeek, listOf(probe)).leftovers.isNotEmpty()
        }
        return courses
            .filter { it.weekIndex in overlappingWeeks }
            .filter { it.startUnit <= spec.endUnit && spec.startUnit <= it.endUnit }
            .distinctBy { it.courseName to it.startUnit }
            .sortedBy { it.startUnit }
    }

    /** 研究生课表存在合成学期 id 下；查撞课时一并看它（只有本科学期时通常为空）。 */
    private suspend fun gradSessionsForConflictCheck(semesterId: Int): List<Session> {
        val gradId = com.zzupocket.app.data.gms.GmsScheduleMapper.GRAD_SEMESTER_ID
        if (semesterId == gradId) return emptyList()
        return runCatching { sessionsOfSemester(gradId) }.getOrDefault(emptyList())
    }

    /** 已保存的学号 —— 用来推断入学年（学号前 4 位） */
    suspend fun settingsAccount(): String? = db.settingsDao().get()?.account

    // ── 课表缓存：写入与同步状态（本科/研究生共用）──────────────────────

    /**
     * 把某个来源的课表整体写入（先按来源删、再插；**不会碰 `custom` 日程**）。
     *
     * 研究生走这条：`semesterId = GmsScheduleMapper.GRAD_SEMESTER_ID`、`source = "gms"`。
     *
     * @return true = 内容与上次不同（界面上课表确实变了）；false = 只是刷新了一遍，内容一模一样
     *   —— 后者按用户要求**界面一个字都不该动**，但"获取时间"仍会更新。
     */
    suspend fun saveTimetable(
        source: String,
        semesterId: Int,
        sessions: List<Session>,
        courses: List<Course>,
        fetchedAt: Long = System.currentTimeMillis(),
        scopeKey: String? = null,
    ): Boolean {
        val hash = timetableHash(sessions)
        val existing = db.timetableSyncDao().get(source, semesterId)
        val changed = existing?.contentHash != hash
        val courseEntities = courses.map { c ->
            CourseEntity(
                key = courseKeyOf(semesterId, c.code),
                semesterId = semesterId,
                code = c.code,
                nameZh = c.nameZh,
                credits = c.credits,
                openDepartment = c.openDepartment,
                teachersCsv = c.teachers.joinToString(","),
                updatedAt = fetchedAt,
            )
        }
        val sessionEntities = sessions.map { s ->
            CourseSessionEntity(
                id = s.id,
                courseKey = courseKeyOf(semesterId, s.courseCode),
                semesterId = semesterId,
                source = source,
                courseName = s.courseName,
                weekIndex = s.weekIndex,
                weekday = s.weekday,
                startUnit = s.startUnit,
                endUnit = s.endUnit,
                date = s.date,
                startTime = s.startTime,
                endTime = s.endTime,
                    teacherName = s.teacherName,
                    roomText = s.roomText,
                    campusText = s.campusText,
                    color = s.color,
                    experiment = s.experiment,
                    updatedAt = fetchedAt,
                )
        }
        db.withTransaction {
            db.courseSessionDao().deleteBySemesterAndSource(semesterId, source)
            db.courseDao().deleteBySemester(semesterId)
            db.courseDao().upsertAll(courseEntities)
            db.courseSessionDao().upsertAll(sessionEntities)
            if (scopeKey != null) {
                // 研究生共用合成 semesterId，缓存实际 term value，避免显示选择跨学期串用。
                db.kvCacheDao().put(KvCacheEntity(timetableScopeKey(source, semesterId), scopeKey, fetchedAt, 0L))
            }
            db.timetableSyncDao().upsert(
                TimetableSyncEntity(
                    source = source,
                    semesterId = semesterId,
                    fetchedAt = fetchedAt,
                    lastError = null,
                    lastErrorAt = null,
                    contentHash = hash,
                    cacheVersion = CACHE_VERSION,
                ),
            )
        }
        return changed
    }

    /**
     * 最近一次成功抓取的时间（毫秒）；null = 从没成功过，或缓存结构版本已过时。
     *
     * 版本过时返回 null 的效果是"当作没有缓存、重新拉"，比拿旧结构渲染出错更稳。
     */
    suspend fun lastFetchedAt(source: String, semesterId: Int): Long? {
        val row = db.timetableSyncDao().get(source, semesterId) ?: return null
        if (row.cacheVersion != CACHE_VERSION) return null
        return row.fetchedAt.takeIf { it > 0L }
    }

    /** 缓存结构版本；改字段就 +1，旧缓存会被当作不存在 */
    private fun timetableHash(sessions: List<Session>): String = sessions
        .map {
            "${it.weekIndex}|${it.weekday}|${it.startUnit}|${it.endUnit}|" +
                "${it.courseName}|${it.roomText.orEmpty()}|${it.teacherName.orEmpty()}"
        }
        .sorted()
        .joinToString("\n")
        .hashCode()
        .toString()

    /** 记一次失败原因（供「失败但保留缓存」的提示用；不要吞掉调用方的异常） */
    suspend fun markSyncError(source: String, semesterId: Int, error: String) {
        val now = System.currentTimeMillis()
        val existing = db.timetableSyncDao().get(source, semesterId)
        if (existing == null) {
            db.timetableSyncDao().upsert(
                TimetableSyncEntity(source, semesterId, 0L, error.take(200), now),
            )
        } else {
            db.timetableSyncDao().markError(source, semesterId, error.take(200), now)
        }
    }

    /** 某个来源已经缓存了多少节课（判断"有没有缓存可显示"用） */
    suspend fun cachedSessionCount(source: String, semesterId: Int): Int =
        db.courseSessionDao().bySemesterAndSource(semesterId, source).size

    /** 读某个来源的缓存（返回领域模型；没有缓存就是空表） */
    suspend fun cachedSessions(source: String, semesterId: Int): List<Session> =
        db.courseSessionDao().bySemesterAndSource(semesterId, source)
            .map { it.toDomain() }.withOverrides(semesterId)

    fun observeTimetableSync(source: String, semesterId: Int): Flow<TimetableSyncEntity?> =
        db.timetableSyncDao().observe(source, semesterId)

    /** 与课表缓存同生命周期的学期标识；元数据不使用通用缓存的 TTL。 */
    suspend fun timetableScope(source: String, semesterId: Int): String? =
        db.kvCacheDao().get(timetableScopeKey(source, semesterId))?.payload

    private fun timetableScopeKey(source: String, semesterId: Int) = "timetable-scope:$source:$semesterId"

    /**
     * 清掉某个来源的缓存（退出登录时用）。
     *
     * 课表是按账号抓的，退出后不该留在设备上；`custom` 日程不在此列（那是用户自己的数据）。
     */
    suspend fun clearTimetable(source: String, semesterId: Int) {
        db.withTransaction {
            db.courseSessionDao().deleteBySemesterAndSource(semesterId, source)
            db.courseDao().deleteBySemester(semesterId)
            db.timetableSyncDao().clearBySource(source)
            db.kvCacheDao().remove(timetableScopeKey(source, semesterId))
            // 显示覆盖跟课表同生命周期：按账号抓的数据退出后不该留在设备上
            if (source != SOURCE_CUSTOM) db.displayOverrideDao().deleteBySemester(semesterId)
        }
    }

    // ── 显示覆盖（issue #6 保底）：用户自定义教务课程的显示 ──────────────

    /** 某学期全部显示覆盖（详情页编辑用） */
    suspend fun displayOverrides(semesterId: Int): List<DisplayOverrideEntity> =
        db.displayOverrideDao().bySemester(semesterId)

    suspend fun conflictDisplayChoices(semesterId: Int): List<ConflictDisplayChoice> =
        readConflictDisplayChoices(displayOverrides(semesterId))

    /** 某学期的课内安排显示方式（issue #26）；与冲突显示共用同一张覆盖表。 */
    suspend fun nestedDisplayChoices(semesterId: Int): List<NestedDisplayChoice> =
        readNestedDisplayChoices(displayOverrides(semesterId))

    /**
     * 保存课内安排的显示方式（issue #26）：一周一条，改部分周不影响其他周。
     *
     * 复用 `display_overrides` 的 `kind = "nested"`：`courseCode` 存课内安排的稳定标识，
     * `value` 存 [NestedDisplayMode] 的名字，`weeks` 存单个周号。**零迁移**。
     * 与冲突选择互不干扰（两种 kind 分开读）。
     */
    suspend fun saveNestedDisplay(block: ScheduleBlock, weeks: Set<Int>, mode: NestedDisplayMode) {
        require(block.hasNested && weeks.isNotEmpty() && weeks.all { it > 0 })
        db.withTransaction {
            weeks.forEach { week ->
                val id = "${block.semesterId}|$KIND_NESTED|${block.nestedKey}|$week"
                db.displayOverrideDao().upsert(
                    DisplayOverrideEntity(
                        id = id, semesterId = block.semesterId, courseCode = block.nestedKey,
                        kind = KIND_NESTED, weekday = block.weekday, startUnit = block.startUnit,
                        weeks = week.toString(), value = mode.name, updatedAt = System.currentTimeMillis(),
                    ),
                )
            }
        }
    }

    /**
     * 冲突选择复用本地显示覆盖表；一周一条，改部分周不会清掉其他周的选择。
     * null = 恢复冲突占位。课程同步只改课表表，不触碰这些记录。
     */
    suspend fun saveConflictDisplay(block: ScheduleBlock, weeks: Set<Int>, sessionKey: String?) {
        require(block.isConflict && weeks.isNotEmpty() && weeks.all { it > 0 })
        require(sessionKey == null || block.sessions.any { it.conflictDisplayKey() == sessionKey })
        db.withTransaction {
            weeks.forEach { week ->
                val id = "${block.semesterId}|$KIND_CONFLICT|${block.conflictKey}|$week"
                if (sessionKey == null) {
                    db.displayOverrideDao().deleteById(id)
                } else {
                    db.displayOverrideDao().upsert(
                        DisplayOverrideEntity(
                            id = id, semesterId = block.semesterId, courseCode = block.conflictKey,
                            kind = KIND_CONFLICT, weekday = block.weekday, startUnit = block.startUnit,
                            weeks = week.toString(), value = sessionKey, updatedAt = System.currentTimeMillis(),
                        ),
                    )
                }
            }
        }
    }

    /**
     * 保存/清除课程名覆盖。[value] 空白 = 清除（恢复教务原名）。
     * @return 落库后的值（null = 已无覆盖）
     */
    suspend fun saveDisplayNameOverride(semesterId: Int, courseCode: String, value: String?): String? {
        val id = nameOverrideId(semesterId, courseCode)
        val v = value?.trim().orEmpty()
        if (v.isEmpty()) {
            db.displayOverrideDao().deleteById(id)
        } else {
            db.displayOverrideDao().upsert(
                DisplayOverrideEntity(
                    id = id, semesterId = semesterId, courseCode = courseCode,
                    kind = KIND_NAME, weekday = null, startUnit = null,
                    value = v, updatedAt = System.currentTimeMillis(),
                ),
            )
        }
        return v.ifEmpty { null }
    }

    /**
     * 保存/清除某时段的教室覆盖（同一门课不同时段可不同教室）。空白 = 清除。
     *
     * [weeks] 为 null = 该时段**全部周**（保存前清场：把该时段既有的分周覆盖一并删掉，
     * 否则旧值会在没被新保存覆盖的周上阴魂不散）；非 null = 只作用这些教学周
     * （单双周换教室的场景，编辑框会按教室分组各存一条）。
     */
    suspend fun saveDisplayRoomOverride(
        semesterId: Int,
        courseCode: String,
        weekday: Int,
        startUnit: Int,
        weeks: List<Int>?,
        value: String?,
    ): String? {
        val v = value?.trim().orEmpty()
        val plan = roomOverrideClears(weeks, v.isNotEmpty())
        if (plan.clearSlot) {
            // 「全部周」是该时段的唯一真相：先清光分周条目再落这一条
            db.displayOverrideDao().deleteRoomBySlot(semesterId, courseCode, weekday, startUnit)
        }
        if (plan.deleteAllRow) {
            db.displayOverrideDao().deleteById(roomOverrideId(semesterId, courseCode, weekday, startUnit, null))
        }
        if (plan.deleteExactRow) {
            // 分周覆盖清空 = 恢复教务原值：这一组的行必须删掉，否则清空悄悄失效
            db.displayOverrideDao().deleteById(roomOverrideId(semesterId, courseCode, weekday, startUnit, weeks))
        }
        if (v.isNotEmpty()) {
            db.displayOverrideDao().upsert(
                DisplayOverrideEntity(
                    id = roomOverrideId(semesterId, courseCode, weekday, startUnit, weeks),
                    semesterId = semesterId, courseCode = courseCode,
                    kind = KIND_ROOM, weekday = weekday, startUnit = startUnit,
                    weeks = weeks?.joinToString(","),
                    value = v, updatedAt = System.currentTimeMillis(),
                ),
            )
        }
        return v.ifEmpty { null }
    }

    /** 清掉一门课的全部覆盖（恢复默认） */
    suspend fun clearDisplayOverrides(semesterId: Int, courseCode: String) =
        db.displayOverrideDao().deleteByCourse(semesterId, courseCode)

    private suspend fun overridesOrNull(semesterId: Int): List<DisplayOverrideEntity>? =
        runCatching { db.displayOverrideDao().bySemester(semesterId) }.getOrNull()

    private suspend fun List<Session>.withOverrides(semesterId: Int): List<Session> {
        val ovs = overridesOrNull(semesterId) ?: return this
        if (ovs.isEmpty()) return this
        return applyDisplayOverrides(this, ovs)
    }

    /** 课程名覆盖作用于 [Course.nameZh]（详情页/总览的标题） */
    private suspend fun List<Course>.withNameOverrides(semesterId: Int): List<Course> {
        val ovs = overridesOrNull(semesterId)?.filter { it.kind == KIND_NAME } ?: return this
        if (ovs.isEmpty()) return this
        val by = ovs.associate { it.courseCode to it.value }
        return map { c -> by[c.code]?.let { c.copy(nameZh = it) } ?: c }
    }

    private fun nameOverrideId(semesterId: Int, courseCode: String) =
        "$semesterId|$courseCode|$KIND_NAME"

    private fun roomOverrideId(
        semesterId: Int,
        courseCode: String,
        weekday: Int,
        startUnit: Int,
        weeks: List<Int>?,
    ) = "$semesterId|$courseCode|$KIND_ROOM|$weekday|$startUnit|" + (weeks?.joinToString(",") ?: "all")

    // ── 空教室快照（只缓存当天；跨天即失效）────────────────────────────

    /** 写某一天、某校区的教室占用快照（覆盖写，并顺手清掉更早的） */
    suspend fun saveRoomSnapshot(
        date: String,
        campusId: Long,
        rows: List<RoomCacheRow>,
        fetchedAt: Long = System.currentTimeMillis(),
        replace: Boolean = true,
    ) {
        db.withTransaction {
            // replace = 全量替换（该日期+校区的新一轮抓取）；append = 翻页累积——
            // 旧实现预取分页时每页都 replace，**每页互相删**，最终快照只剩最后一页
            // 的教室（2026-11-11 用户实测：12/13 日快照同形、部分日期缺楼）。
            if (replace) db.roomOccupancyDao().deleteByDateAndCampus(date, campusId)
            db.roomOccupancyDao().upsertAll(
                rows.map { r ->
                    RoomOccupancyEntity(
                        date = date,
                        roomId = r.roomId,
                        campusId = campusId,
                        code = r.code,
                        buildingId = r.buildingId,
                        buildingName = r.buildingName,
                        campusName = r.campusName,
                        occupations = r.occupations.joinToString(",") {
                            "${it.startTime}-${it.endTime}"
                        },
                        fetchedAt = fetchedAt,
                    )
                },
            )
            // 保留窗口：**昨天 ~ 今天+5**，共 7 天（2026-11-05 用户拍定：昨天 1 天 +
            // 今天起 6 天）。昨天也要留 —— 断网时翻回去能看"昨天此时"的占用。
            // ⚠️ 必须按**今天**算，不能按"这次抓取的日期"算 —— 否则切到未来某天抓一次，
            // 会把今天的快照顺手删掉（旧实现正是这样）。
            pruneOutsideRetentionWindow()
        }
    }

    /** 保留窗口清理：只保留 [昨天, 今天+ROOM_KEEP_DAYS-2]；调用方须在事务内 */
    private suspend fun pruneOutsideRetentionWindow() {
        val today = java.time.LocalDate.now()
        db.roomOccupancyDao().pruneOutside(
            minDate = today.minusDays(1).toString(),
            maxDate = today.plusDays(ROOM_KEEP_DAYS - 2L).toString(),
        )
    }

    /**
     * 分批落库：某一天、某校区、**某一批楼栋**的占用快照（全量分批管线用）。
     *
     * ⚠️ 事务内只删/写**本批楼栋**的行 —— 整天 replace 会把其他批已落库的行删掉，
     * 2026-11-11"预取每页互相覆盖"的教训在批粒度上同样成立。各批都落库后
     * 该天就是完整快照；中途断网时已完成批（核心楼在最前）保留。
     *
     * 空结果不写：把好数据删了又没有替代行等于误删（空响应多为瞬态），
     * 该批留给调用方标成"未完成"、下次重试。
     */
    suspend fun saveRoomSnapshotBatch(
        date: String,
        campusId: Long,
        buildingIds: List<Long>,
        rows: List<RoomCacheRow>,
        fetchedAt: Long = System.currentTimeMillis(),
    ) {
        if (buildingIds.isEmpty() || rows.isEmpty()) return
        db.withTransaction {
            db.roomOccupancyDao().deleteByDateCampusBuildings(date, campusId, buildingIds)
            db.roomOccupancyDao().upsertAll(
                rows.map { r ->
                    RoomOccupancyEntity(
                        date = date,
                        roomId = r.roomId,
                        campusId = campusId,
                        code = r.code,
                        buildingId = r.buildingId,
                        buildingName = r.buildingName,
                        campusName = r.campusName,
                        occupations = r.occupations.joinToString(",") {
                            "${it.startTime}-${it.endTime}"
                        },
                        fetchedAt = fetchedAt,
                    )
                },
            )
            pruneOutsideRetentionWindow()
        }
    }

    /** 读某一天、某校区的快照；没有返回 null（调用方据此决定"没数据可用"） */
    suspend fun cachedRoomSnapshot(date: String, campusId: Long): CachedRoomSnapshot? {
        val rows = db.roomOccupancyDao().byDateAndCampus(date, campusId)
        return rowsToSnapshot(date, rows)
    }

    /** 某天某校区快照里各楼栋最后一次抓取时间（楼栋 → max(fetchedAt)）；没有该楼行则不在 map 里 */
    suspend fun roomSnapshotFetchedAtByBuilding(date: String, campusId: Long): Map<Long, Long> =
        db.roomOccupancyDao().byDateAndCampus(date, campusId)
            .groupBy { it.buildingId }
            .mapValues { (_, rows) -> rows.maxOf { it.fetchedAt } }

    /** 本地快照清单（诊断页"空教室本地快照"卡）：哪几天有、各存了多少间/多少栋 */
    suspend fun roomSnapshotSummary(): List<com.zzupocket.app.data.db.RoomSnapshotSummary> =
        db.roomOccupancyDao().summary()

    /**
     * 读某一天的快照，**不指定校区**（多校区时取最近抓取的那组）。
     *
     * 断网时 `campuses()` 拿不到列表、推不出 campusId —— 空教室页的快照渲染
     * 不能被校区字典卡住（2026-11-05 用户蜂窝实测：明明有快照却整页红条）。
     * 返回的 [CachedRoomSnapshot.campusId] 让调用方知道该信哪一校区。
     */
    suspend fun cachedRoomSnapshotAnyCampus(date: String): CachedRoomSnapshot? {
        val rows = db.roomOccupancyDao().byDate(date)
        if (rows.isEmpty()) return null
        val best = rows.groupBy { it.campusId }
            .maxByOrNull { (_, group) -> group.maxOf { it.fetchedAt } }
            ?: return null
        return rowsToSnapshot(date, best.value)
    }

    private suspend fun rowsToSnapshot(date: String, rows: List<RoomOccupancyEntity>): CachedRoomSnapshot? {
        if (rows.isEmpty()) return null
        val campusId = rows.first().campusId
        val at = db.roomOccupancyDao().fetchedAt(date, campusId) ?: return null
        return CachedRoomSnapshot(
            fetchedAt = at,
            campusId = campusId,
            rows = rows.map { e ->
                RoomCacheRow(
                    roomId = e.roomId,
                    code = e.code,
                    buildingId = e.buildingId,
                    buildingName = e.buildingName,
                    campusName = e.campusName,
                    occupations = e.occupations.split(',')
                        .mapNotNull { part ->
                            val a = part.substringBefore('-').toIntOrNull()
                            val b = part.substringAfter('-', "").toIntOrNull()
                            if (a != null && b != null) RoomOccupation(a, b) else null
                        },
                )
            },
        )
    }

    companion object {
        const val SOURCE_EAS = "eas"
        const val SOURCE_CUSTOM = "custom"

        /** 显示覆盖的类型：课程名（整门课）/ 教室（单时段） */
        const val KIND_NAME = "name"
        const val KIND_ROOM = "room"
        const val KIND_CONFLICT = "conflict"

        /** 课内安排（issue #26）的显示方式，按周保存，与冲突选择分开读 */
        const val KIND_NESTED = "nested"

        internal fun readConflictDisplayChoices(rows: List<DisplayOverrideEntity>): List<ConflictDisplayChoice> =
            rows.filter { it.kind == KIND_CONFLICT }.mapNotNull { row ->
                val week = row.weeks?.toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
                ConflictDisplayChoice(row.semesterId, row.courseCode, week, row.value)
            }

        internal fun readNestedDisplayChoices(rows: List<DisplayOverrideEntity>): List<NestedDisplayChoice> =
            rows.filter { it.kind == KIND_NESTED }.mapNotNull { row ->
                val week = row.weeks?.toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
                val mode = NestedDisplayMode.of(row.value) ?: return@mapNotNull null
                NestedDisplayChoice(row.semesterId, row.courseCode, week, mode)
            }

        /**
         * 把显示覆盖应用到 Session 列表（纯函数，单测见 DisplayOverrideTest）。
         *
         * 名称覆盖键 = (semesterId, courseCode)，替换 courseName（网格/今天/组件全生效）；
         * 教室覆盖键 = (semesterId, courseCode, weekday, startUnit) + 周次——
         * `weeks == null` 作用该时段全部周；否则只作用 [DisplayOverrideEntity.weeks]
         * 列的教学周（单双周换教室的课拆成两条互不干扰），**精确周优先于全部周**。
         */
        fun applyDisplayOverrides(
            sessions: List<Session>,
            overrides: List<DisplayOverrideEntity>,
        ): List<Session> {
            if (overrides.isEmpty()) return sessions
            val nameBy = overrides.filter { it.kind == KIND_NAME }
                .associate { (it.semesterId to it.courseCode) to it.value }
            val roomBy = overrides.filter { it.kind == KIND_ROOM && it.weekday != null && it.startUnit != null }
                .groupBy { Triple(it.semesterId, it.courseCode, it.weekday!! to it.startUnit!!) }
            return sessions.map { s ->
                var out = s
                nameBy[s.semesterId to s.courseCode]?.let { out = out.copy(courseName = it) }
                roomBy[Triple(s.semesterId, s.courseCode, s.weekday to s.startUnit)]
                    ?.let { slotOverrides ->
                        val exact = slotOverrides.firstOrNull { parseWeeks(it.weeks)?.contains(s.weekIndex) == true }
                        val anyWeek = slotOverrides.firstOrNull { it.weeks == null }
                        (exact ?: anyWeek)?.let { out = out.copy(roomText = it.value) }
                    }
                out
            }
        }

        /** "1,3,5" → {1,3,5}；null/空/全非法 → null（= 全部周） */
        internal fun parseWeeks(csv: String?): Set<Int>? =
            csv?.takeIf { it.isNotBlank() }
                ?.split(',')?.mapNotNull { it.trim().toIntOrNull() }
                ?.takeIf { it.isNotEmpty() }?.toSet()

        /** 分周教室覆盖保存前的清场计划（纯函数，单测见 DisplayOverrideTest） */
        internal data class RoomOverrideClears(
            /** 清掉该时段**全部**行（「全部周」覆盖写前清场） */
            val clearSlot: Boolean,
            /** 只删「全部周」那一条 */
            val deleteAllRow: Boolean,
            /** 只删带周次的那一条（分周覆盖清空时） */
            val deleteExactRow: Boolean,
        )

        /**
         * 教室覆盖保存前删什么（纯函数）：
         * - 全部周覆盖（weeks == null）：该时段整体清场——它要是该时段的唯一真相；
         * - 分周覆盖带值：只清「全部周」那一条，再落本组的行；
         * - 分周覆盖清空（编辑框「清空恢复默认」）：全部周那条与**本组的行**都删——
         *   漏掉后者的话清空悄悄失效，旧值阴魂不散（2026-11-18 白天班修复）。
         */
        internal fun roomOverrideClears(weeks: List<Int>?, hasValue: Boolean): RoomOverrideClears = when {
            weeks == null -> RoomOverrideClears(clearSlot = true, deleteAllRow = false, deleteExactRow = false)
            hasValue -> RoomOverrideClears(clearSlot = false, deleteAllRow = true, deleteExactRow = false)
            else -> RoomOverrideClears(clearSlot = false, deleteAllRow = true, deleteExactRow = true)
        }

        /**
         * 课表缓存结构版本；改字段就 +1，旧缓存会被当作不存在。
         *
         * v2（2026-10-25）：研究生解析修复（一格多条 `<br/>`）会改变同一接口的解析结果，
         * 而缓存 TTL 是 24 小时——不升版本的话，升级后旧解析结果（缺周次）最长滞留一天。
         * v3（2026-10-25）：本科 course-table 改带 `hasExperiment=true`（issue #7 真修复），
         * 实验排课的 experiment 标志来自新响应——旧缓存里全是 false，必须重拉一次。
         * 升版本的效果：`lastFetchedAt` 视为无缓存 → 立即触发一次后台刷新；
         * 旧缓存仍先显示（内容哈希没变的界面纹丝不动，变了才更新）。
         */
        // v4：同课程同时间的理论/实验使用不同主键，重拉一次恢复旧版本被覆盖的记录。
        const val CACHE_VERSION = 4

        /** 空教室快照保留天数（昨天 1 天 + 今天起 6 天） */
        const val ROOM_KEEP_DAYS = 7

        /**
         * 快照"完整"的最少教室数：全量校园远超此数；少于它视为残缺
         * （2026-11-16/24 实测：UI 分页只落第一页 30 间）。
         * 纯启发式——只用于面板标注与补全跳过判定；分批管线落库的都是
         * "完整才落库"的结果。
         */
        const val SNAPSHOT_COMPLETE_MIN_ROOMS = 100

        private const val TAG_GRID = "ScheduleGrid"

        fun courseKeyOf(semesterId: Int, courseCode: String) = "$semesterId:$courseCode"

        /**
         * 稳定主键：同一学期 + 同一门课 + 同一周 + 同一天 + 同一节 + **同一日期** = 同一节课。
         *
         * [date] 必须进主键：学校的**补课**可能和正常课落在同一周同一天同一节
         * （比如把周二的课补在某周周二），不含日期就会互相覆盖，只剩一条。
         * 自定义日程没有日期（按周重复），传 null 即可。
         */
        fun sessionIdOf(
            semesterId: Int,
            courseCode: String,
            weekIndex: Int,
            weekday: Int,
            startUnit: Int,
            date: String? = null,
            experiment: Boolean = false,
        ) = "$semesterId:$courseCode:$weekIndex:$weekday:$startUnit:${date.orEmpty()}" +
            if (experiment) ":experiment" else ""

        /** code 前缀记类型：C = 手动补录的课程，P = 普通日程（老数据全是 P） */
        fun newPlanCode(kind: com.zzupocket.app.domain.PlanKind = com.zzupocket.app.domain.PlanKind.EVENT): String =
            com.zzupocket.app.domain.PlanKind.codePrefix(kind) + System.currentTimeMillis().toString(36)
    }
}

// ── 实体 ↔ 领域模型 ─────────────────────────────────────────────────────

private fun EasClient.SemesterDto.toEntity(isCurrent: Boolean, now: Long) = SemesterEntity(
    id = id,
    code = code,
    nameZh = nameZh,
    schoolYear = schoolYear,
    startDate = startDate?.take(10),
    endDate = endDate?.take(10),
    weekStartOnSunday = weekStartOnSunday,
    weekIndicesCsv = weekIndices.joinToString(","),
    isCurrent = isCurrent,
    updatedAt = now,
)

private fun SemesterEntity.toDomain() = Semester(
    id = id,
    nameZh = nameZh,
    schoolYear = schoolYear,
    startDate = startDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
    endDate = endDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
    weekStartOnSunday = weekStartOnSunday,
    weekIndices = weekIndicesCsv.split(",").mapNotNull { it.trim().toIntOrNull() }.sorted(),
    isCurrent = isCurrent,
)

private fun CourseSessionEntity.toDomain() = Session(
    id = id,
    semesterId = semesterId,
    source = source,
    courseCode = courseKey.substringAfterLast(':'),
    courseName = courseName,
    weekIndex = weekIndex,
    weekday = weekday,
    startUnit = startUnit,
    endUnit = endUnit,
    date = date,
    startTime = startTime,
    endTime = endTime,
    teacherName = teacherName,
    roomText = roomText,
    campusText = campusText,
    color = color,
    experiment = experiment,
)

private fun PeriodEntity.toDomain() = Period(
    indexNo = indexNo,
    nameZh = nameZh,
    startTime = startTime,
    endTime = endTime,
    dayPart = dayPart,
    segmentIndex = segmentIndex,
)

/** 空教室快照里的一行（原始占用时间段，展示时再按节次表算格子） */
data class RoomCacheRow(
    val roomId: Long,
    val code: String,
    val buildingId: Long,
    val buildingName: String,
    val campusName: String,
    val occupations: List<RoomOccupation>,
)

/** 某天某校区的教室占用快照 */
data class CachedRoomSnapshot(
    val fetchedAt: Long,
    val rows: List<RoomCacheRow>,
    /** 快照属于哪个校区（anyCampus 查询时由数据自带；指定校区查询 = 传入的那个） */
    val campusId: Long? = null,
)
