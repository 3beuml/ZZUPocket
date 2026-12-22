package com.zzupocket.app.ui.schedule

import com.zzupocket.app.core.NavPaths

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zzupocket.app.core.log.AppLog
import com.zzupocket.app.core.AppError
import com.zzupocket.app.AppGraph
import com.zzupocket.app.core.Enrollment
import com.zzupocket.app.core.FailureAction
import com.zzupocket.app.core.FailurePresentation
import com.zzupocket.app.core.ScheduleText
import com.zzupocket.app.core.WeekMath
import com.zzupocket.app.core.toUserMessage
import com.zzupocket.app.ui.components.toPageFailure
import com.zzupocket.app.data.exam.ExamRepository
import com.zzupocket.app.data.gms.GradScheduleGateway
import com.zzupocket.app.data.prefs.UiPrefsStore
import com.zzupocket.app.data.repo.ScheduleRepository
import com.zzupocket.app.domain.Course
import com.zzupocket.app.domain.CourseChange
import com.zzupocket.app.domain.courseChangeBetween
import com.zzupocket.app.domain.Exam
import com.zzupocket.app.domain.hasExamWithin
import com.zzupocket.app.domain.ConflictDisplayChoice
import com.zzupocket.app.domain.GRAD_SEMESTER_ID
import com.zzupocket.app.domain.GradLesson
import com.zzupocket.app.domain.ScheduleBlock
import com.zzupocket.app.domain.KIND_NAME
import com.zzupocket.app.domain.KIND_ROOM
import com.zzupocket.app.domain.SOURCE_EAS
import com.zzupocket.app.domain.SOURCE_GMS
import com.zzupocket.app.domain.SOURCE_PLAN
import com.zzupocket.app.domain.isNestablePlan
import com.zzupocket.app.domain.scheduleBlocks
import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.Plan
import com.zzupocket.app.domain.PlanKind
import com.zzupocket.app.domain.PlanSpec
import com.zzupocket.app.domain.Semester
import com.zzupocket.app.domain.Session
import com.zzupocket.app.domain.WeekAlignment
import com.zzupocket.app.reminder.ClassReminderScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

import com.zzupocket.app.ui.widget.Widgets
import java.time.LocalDate
import com.zzupocket.app.core.GMS_COOKIE_URL
import com.zzupocket.app.core.runCatchingCancellable
import com.zzupocket.app.core.runCatchingWithTimeout

data class ScheduleUiState(
    val started: Boolean = false,
    val loading: Boolean = false,
    val loggedIn: Boolean = false,
    /**
     * 后台同步进行中（缓存先行模式下"点刷新"不再整页转圈，必须给一个轻反馈，
     * 否则内容没变化时用户以为没点成功——2026-11-16 用户实测）。
     */
    val syncing: Boolean = false,

    // ── 研究生课表（gmsstu / 研究生院那套系统）────────────────────────────
    /**
     * 学籍判定为"非本科"（本科教务拒绝了这个账号）。此时课表不在本科教务里，
     * 而要走进研究生系统 —— 见 `domain.AcademicTrack` 与 `data.gms.GradSchedulePort`。
     */
    val gradMode: Boolean = false,
    /** 研究生本周课表（服务端按当前周返回，所以没有日期也能正确显示） */
    val gmsLessons: List<GradLesson> = emptyList(),
    /**
     * 研究生整学期课表：已映射成本科的 [Session]/[Course]，直接复用同一套周网格。
     * 为空时课表页退回原来的登录/空态区块。
     */
    val gmsSemester: Semester? = null,
    val gmsSessions: List<Session> = emptyList(),
    val gmsCourses: List<Course> = emptyList(),
    /** 研究生视图当前教学周（优先由落库锚点按日期推算） */
    val gmsWeekIndex: Int = 1,
    /** 当前学期在研究生系统里的 term value（写锚点用） */
    val gmsTermValue: String? = null,
    /**
     * 周次是否已被锚定（落库过或用户手动校正过）。
     *
     * false 时说明这次是"猜"的：界面要给出「校正周次」入口，用户点一次就永久锚定。
     */
    val gmsAnchored: Boolean = false,

    // ── 教学周参数（本科/研究生共用；按学期存）─────────────────────────
    /** 第 1 周的起始日；null = 还没定（界面显示"待设置"） */
    val weekStart: LocalDate? = null,
    /** 每周起始日：周一/周日 */
    val weekStartDay: com.zzupocket.app.core.WeekStartDay = com.zzupocket.app.core.WeekStartDay.MONDAY,
    /** 本学期总周次（用户可改；null = 用数据里的最大周） */
    val weekTotal: Int? = null,
    /** 周次参数是否已确认（教务校历或用户设置 ⇒ true；纯推断 ⇒ false） */
    val weekConfirmed: Boolean = false,
    /** 周次参数来源，界面据此标注 */
    val weekSource: com.zzupocket.app.core.WeekSource = com.zzupocket.app.core.WeekSource.INFERRED,

    // ── 缓存状态（"先显示缓存、再后台刷新"）─────────────────────────────
    /** 当前课表数据的获取时间（毫秒）；null = 还没成功取过 */
    val dataFetchedAt: Long? = null,
    /** 正在后台刷新（有缓存时不显示转圈，只用于内部判断） */
    val refreshing: Boolean = false,
    /**
     * 缓存提示：**一行小灰字**，null = 什么都不显示。
     *
     * 规则（用户拍定）：刷新成功且内容一样 → 不提示；取不到 → 才显示"显示的是 HH:MM 的课表"，
     * 而不是红色错误——红色错误会让人以为是自己账号出了问题，历史上因此反复重登。
     */
    val cacheNotice: String? = null,
    /** true = 这条提示是"登录过期"，点它应该去重新登录而不是重试 */
    val cacheNoticeNeedsLogin: Boolean = false,
    /** [cacheNotice] 对应的统一失败呈现（有缓存但本次没刷新成功）→ 灰底 FailureCard */
    val cacheFailure: FailurePresentation? = null,
    /** 研究生视图的节次时刻（本科 periods 为空时用官方作息表兜底） */
    val gmsPeriods: List<Period> = emptyList(),
    /** gmsWeekIndex 是按哪一天对齐的；跨天后重新拉一次 */
    val gmsWeekResolvedOn: LocalDate? = null,
    val gmsBusy: Boolean = false,
    val gmsError: String? = null,
    /** [gmsError] 对应的统一失败呈现（研究生视图无缓存时的硬失败） */
    val gmsFailure: FailurePresentation? = null,
    /** WebView 登录器是否打开（状态放这儿，转屏/重组都不丢） */
    val gmsDialogOpen: Boolean = false,
    val error: String? = null,
    /** [error] 对应的统一失败呈现（标题/原因/动作/数据截至/可展开解释） */
    val failure: FailurePresentation? = null,
    /** 提示（不是错误），比如过滤后没有学期而回退到全部 */
    val notice: String? = null,
    /** 数据库里的全部学期，未经过滤；改入学年时用它重新过滤 */
    val allSemesters: List<Semester> = emptyList(),
    val semesters: List<Semester> = emptyList(),
    val selectedSemester: Semester? = null,
    val weekIndex: Int = 1,
    /**
     * [weekIndex] 是**按哪一天**算出来的。
     *
     * 光存周次是不够的：跨天（尤其跨周）之后必须重新对准当前周，而判断"该不该重算"
     * 只能靠这个日期。用户手动翻周不会改它 —— 同一天内翻的周是他自己的选择，
     * 隔天则应该自动回到当前周（真机问题：今天页第 4 周、课表页停在第 3 周）。
     * null = 还没解析出周次（课表页据此先不挂周次翻页器，见 WeekPager 的注释）。
     */
    val weekResolvedOn: LocalDate? = null,
    /** 整学期全部课；翻周时在内存里过滤，不闪空白也不发请求 */
    val allSessions: List<Session> = emptyList(),
    val periods: List<Period> = emptyList(),
    val courses: List<Course> = emptyList(),
    /** 本学期自己加的日程 */
    val plans: List<Plan> = emptyList(),
    /** 日程编辑框：null 且 [planEditorOpen] 为 true = 新建 */
    val editingPlan: Plan? = null,
    /** 新建时的预填（从课程详情点「＋ 添加课内安排」，issue #26）；null = 普通新建 */
    val planPrefill: PlanSpec? = null,
    /**
     * 课内安排的精简编辑（issue #26）：非空 = 当前编辑的是挂在某节课里的安排，
     * 编辑框只留名称/颜色/删除，位置信息以只读文案展示（[nestedEditContext]）。
     */
    val editingNestedPlan: Boolean = false,
    val nestedEditContext: String? = null,
    val planEditorOpen: Boolean = false,
    /** 撞课确认：待保存的内容 + 撞到的课名 */
    val pendingPlan: PlanSpec? = null,
    val pendingConflicts: List<String> = emptyList(),
    /** 补录保存/删除成功后的一次性确认（桌面小组件刷新已同步发生，无感失败也有开屏兜底） */
    val planNotice: String? = null,
    /**
     * 手动点刷新、且教务下发的课表**确实变了**时的摘要（弹窗用）。
     *
     * 内容没变就保持 null —— 用户点了刷新看到"什么也没发生"才是正确反馈，
     * 不该每次刷新都弹一次"课表已更新"。
     */
    val courseChange: CourseChange? = null,
    val detailCourse: Course? = null,
    /** detailCourse 的显示覆盖（名称 + 各时段教室）；null = 没查到/没有 */
    val detailOverrides: DisplayOverridesView? = null,
    /** detailCourse 里排的课内安排（issue #26）；空 = 没有 */
    val detailNestedPlans: List<Session> = emptyList(),
    val conflictChoices: List<ConflictDisplayChoice> = emptyList(),
    /** 正在查看「这节课的 N 条安排」浮层的那一块；null = 没打开 */
    val nestedSheetBlock: ScheduleBlock? = null,
    val detailConflict: ConflictDetails? = null,
    val conflictSaving: Boolean = false,
    val conflictError: String? = null,
    val conflictNotice: String? = null,
    /**
     * 待考安排（尚未结束的考试）。
     *
     * 考试是**一次性、精确时刻**的事件，不参与课表的「教学周 × 星期 × 节次」网格；
     * 这里只作为附带数据，供「本周考试」摘要条与考试清单使用。
     */
    val exams: List<Exam> = emptyList(),
) {
    /**
     * 该学期有哪些教学周（升序）。
     *
     * **会自动并入考试所在的周**：教务发布的考试常常落在最后一个教学周之后
     * （比如本学期 18 周课，期末考试排在 1 月第 19/20 周）。若只按
     * `semester.weekIndices` 给周次，那些考试算出的周号在列表里不存在，
     * 网格根本没有那一页，考试就被静默丢掉、永远看不到。
     *
     * 所以这里把「考试涉及的最晚周」并进来，保证考试一定有一页可放。
     */
    val weeks: List<Int>
        get() {
            val base = selectedSemester?.weekIndices.orEmpty()
            val examWeeks = examSessions.map { it.weekIndex }
            if (examWeeks.isEmpty()) return base
            val merged = (base + examWeeks).toSortedSet().toList()
            return merged
        }

    val weekCount: Int get() = weeks.size

    /**
     * 考试转成的 [Session]（与课程共用同一套网格/小组件渲染）。
     *
     * 未排定日期或时刻的考试不在其中 —— 它们落不到网格上，仍由「考试安排」页展示。
     */
    val examSessions: List<Session>
        get() {
            val semester = selectedSemester ?: return emptyList()
            val start = weekStart ?: return emptyList()
            return com.zzupocket.app.domain.ExamToSession.convertAll(
                exams = exams,
                semesterId = semester.id,
                periods = periods,
                weekOneStart = start,
                weekStartDay = weekStartDay.isoDay,
            )
        }

    /** 课程 + 考试，网格与小组件都用这一份。 */
    val allSessionsWithExams: List<Session> get() = allSessions + examSessions

    fun sessionsOf(week: Int): List<Session> =
        allSessionsWithExams.filter { it.weekIndex == week }

    /**
     * 顶栏要不要为考试让出一个图标位。
     *
     * 只在「最近一场考试落在 7 天内」时为真：教务通常考前三四周就发布安排，
     * 若一发布就占顶栏，考前一个月都要被这个图标挤占；真正需要它的是临考那几天。
     * 平时该干什么还是什么，考试本身仍可从首页 → 功能宫格 → 考试安排查到。
     */
    val examNearby: Boolean
        get() = exams.hasExamWithin(days = 7, now = java.time.LocalDateTime.now())

    /**
     * 第 [week] 教学周的第一天（按用户的每周起始日算）；算不出来返回 null。
     *
     * 与网格表头、日历导出共用同一套周次换算（[com.zzupocket.app.core.WeekMath]），
     * 保证「网格显示哪一周」与「考试摘要按哪一周过滤」永远一致。
     */
    fun weekStartDate(week: Int): java.time.LocalDate? {
        val start = weekStart ?: return null
        return com.zzupocket.app.core.WeekMath.dateOf(
            weekOneStart = start,
            week = week,
            weekday = weekStartDay.isoDay,
            startDay = weekStartDay,
        )
    }

    /** 研究生视图有哪些教学周（升序） */
    val gmsWeeks: List<Int> get() = gmsSemester?.weekIndices.orEmpty()
    val gmsWeekCount: Int get() = gmsSemester?.weekCount ?: 0

    fun gmsSessionsOf(week: Int): List<Session> = gmsSessions.filter { it.weekIndex == week }
}

/** 详情页看到的显示覆盖（issue #6 保底）：名称覆盖 + 各时段教室覆盖。
 *  rooms 键 = "weekday|startUnit"（全部周）或 "weekday|startUnit|1,3,5"（分周，单双周换教室时按教室分组）。 */
data class DisplayOverridesView(
    val name: String? = null,
    val rooms: Map<String, String> = emptyMap(),
) {
    val any: Boolean get() = name != null || rooms.isNotEmpty()
}

data class ConflictDetails(
    val block: ScheduleBlock,
    val matchingBlocks: List<ScheduleBlock>,
) {
    val weeks: List<Int> get() = matchingBlocks.map { it.weekIndex }.distinct().sorted()
    val editable: Boolean
        get() = block.sessions.none { it.source == SOURCE_GMS } || !block.scopeKey.isNullOrBlank()
}

/**
 * 课表页的状态与业务逻辑。
 *
 * 外部依赖全部做成构造参数（带默认值 = AppGraph 的真实实现），`viewModel()` 照常可用，
 * 单测可传假实现 —— 这是这个 1,600+ 行文件能在纯 JVM 单测里构造出来的前提：
 *
 *  - [repo] / [uiPrefs] / [examRepository]：真实类，单测用 mockk 替身；
 *  - [ports]：登录态 + 学籍探测的窄口子（见 [SchedulePorts]）；
 *  - [gms]：研究生课表的会话/拉取/映射端口（[com.zzupocket.app.data.gms.GradScheduleGateway]
 *    是 [com.zzupocket.app.data.gms.GradSchedulePort] 的超集，只多 5 个 DTO→领域映射方法）。
 *
 * 后两者为什么是接口而不是直接注入实现：`AuthRepository` 在 `data.auth`、
 * `GmsScheduleSource / GmsScheduleMapper` 等 gms 实现细节在 `data.gms`（已收口到
 * `GradScheduleGateway` / `GradSchedulePort` 后面），都不在
 * `tools/check-architecture.sh` 允许 ui 依赖的白名单里。
 */
class ScheduleViewModel(
    private val repo: ScheduleRepository = AppGraph.scheduleRepository,
    private val uiPrefs: UiPrefsStore = AppGraph.uiPrefsStore,
    private val ports: SchedulePorts = AppGraph.schedulePorts,
    private val gms: GradScheduleGateway = AppGraph.gradScheduleGateway,
    /** 考试是课表页的附加信息，失败不影响课表本身（见 [loadExams]）。 */
    private val examRepository: ExamRepository = AppGraph.examRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(ScheduleUiState())
    val state: StateFlow<ScheduleUiState> = _state.asStateFlow()

    /**
     * 手动刷新前的课表快照，用来在后台同步落地后比对"到底变没变"。
     *
     * 只能存在刷新这一刻：自动同步（进页面、跨天）不该弹窗，所以不设快照。
     * 同步分支消费一次即清空（见 [loadSemester]）。
     */
    private var refreshBaseline: Pair<Int, List<Session>>? = null

    init {
        // 0.31.6 及以前那枚"自动推断"的周次锚点会带着 +1 的错误，进 App 时先清理一次
        viewModelScope.launch { runCatchingCancellable { uiPrefs.migrateLegacyWeekAnchor() } }
        viewModelScope.launch { bootstrap() }
        viewModelScope.launch { observeEnrollmentYear() }
        // 学籍判定：本科教务认不认这个账号。判为"非本科"就切到研究生视图。
        // gradScheduleGateway 是 lazy 的，在协程里首次访问时参数已就绪。
        viewModelScope.launch {
            if (detectGradMode() && gms.hasSession()) {
                loadGmsWeek()
            }
        }
    }

    // ── 研究生课表（gmsstu / 研究生院那套系统）──────────────────────────

    /** 学籍只判一次（每个 ViewModel 生命周期内） */
    private var gradProbed = false

    /**
     * 学籍判定：拿同一枚令牌问一次本科教务的用户信息接口。
     *
     * 200 ⇒ 本科生（走现有链路，行为不变）；401/403 ⇒ 非本科（研究生）⇒ 课表走 gms。
     * **网络失败或意外状态码一律不猜**（保持本科链路），免得把本科生的课表弄没。
     */
    private suspend fun detectGradMode(): Boolean {
        if (gradProbed) return _state.value.gradMode
        gradProbed = true
        val track = runCatchingCancellable {
            // 探测本身是真网络调用：IO 线程的切换收在 AppGraph 的 SchedulePorts 实现里，
            // 这样单测传入的假端口可以完全跑在测试调度器上（不碰真实 IO 线程）。
            ports.detectAcademicTrack(ports.requireCasToken())
        }.getOrNull()
        // 断网/探测失败时不能把研究生打回本科视图：他已经登录过研究生系统、
        // 或者本地就有研究生课表缓存，这就是比一次探测更硬的证据。
        // 否则一断网就看不到缓存课表，"离线可用"对研究生等于没做。
        val gradByEvidence = if (track == com.zzupocket.app.domain.AcademicTrack.NOT_UNDERGRAD) {
            true
        } else if (track == null || track == com.zzupocket.app.domain.AcademicTrack.UNKNOWN) {
            val hasSession = runCatchingCancellable { gms.hasSession() }.getOrDefault(false)
            val hasCache = runCatchingCancellable {
                repo.cachedSessionCount(
                    SOURCE_GMS,
                    GRAD_SEMESTER_ID,
                ) > 0
            }.getOrDefault(false)
            hasSession || hasCache
        } else {
            false
        }
        if (gradByEvidence) _state.update { it.copy(gradMode = true) }
        return gradByEvidence
    }

    fun openGmsLogin() = _state.update { it.copy(gmsDialogOpen = true) }

    /**
     * 手动切到研究生视图（兜底入口）。
     *
     * 学籍探测只在「本科教务明确回 401/403」时敢判成研究生；校外网络异常、接口改版等情况
     * 一律判成不确定、保持本科视图 —— 那时用户会卡在「暂时没有课表数据」，找不到研究生入口。
     * 这个入口让他自己声明一次，探测结果不再回改（gradProbed 置位）。
     */
    fun useGradSchedule() {
        gradProbed = true
        _state.update { it.copy(gradMode = true, error = null, failure = null, gmsError = null, gmsFailure = null) }
        if (gms.hasSession()) {
            loadGmsWeek(force = true)
        } else {
            openGmsLogin()
        }
    }

    fun closeGmsLogin() = _state.update { it.copy(gmsDialogOpen = false) }

    /**
     * WebView 登录结束后调用：从 WebView 的 CookieManager 取回会话并采用，然后拉本周课表。
     *
     * 密码全程输在**学校自己的页面**上，我们只取它落下的会话 Cookie（不接触、不保存密码）。
     */
    fun adoptGmsSession() {
        _state.update { it.copy(gmsDialogOpen = false, gmsBusy = true, gmsError = null, gmsFailure = null) }
        viewModelScope.launch {
            // 若之前已经渲染过研究生课表缓存，失败卡要如实带「数据截至」。
            val gmsCachedAt = runCatching {
                repo.lastFetchedAt(SOURCE_GMS, GRAD_SEMESTER_ID)
            }.getOrNull()
            val cookie = runCatching {
                android.webkit.CookieManager.getInstance()
                    .getCookie(GMS_COOKIE_URL)
            }.getOrNull()
            val adopted = gms.onWebViewLogin(cookie)
            if (!adopted) {
                _state.update {
                    it.copy(
                        gmsBusy = false,
                        gmsError = "没拿到研究生系统的登录会话 —— 可能还没登录成功",
                        gmsFailure = AppError
                            .ReLoginRequired("没拿到研究生系统的登录会话，可能还没登录成功，请重新登录一次。")
                            .toPageFailure(dataAsOf = gmsCachedAt)
                            .copy(title = "还没拿到研究生系统的登录会话", actionLabel = "重新登录研究生系统"),
                    )
                }
                return@launch
            }
            // force：刚拿到的会话一定是新的，别被上一次还在跑的加载挡住
            loadGmsWeek(force = true)
        }
    }

    /**
     * 正在跑的研究生课表加载。
     *
     * ⚠️ 这里用 Job 而不是 `gmsBusy` 当并发闸门：0.31.4 曾经是
     * 「adoptGmsSession 先置 gmsBusy=true，再调 loadGmsWeek，而 loadGmsWeek 第一行
     * `if (gmsBusy) return`」——第一次走到就被自己挡住，gmsBusy 永远停在 true，
     * 界面无限转圈且不给任何错误（issue #2 报告者复现）。用 Job 判断就不会自锁。
     */
    private var gmsJob: kotlinx.coroutines.Job? = null

    /** 研究生课表三次请求的总预算；超了就给一句人话，别让界面无限转圈 */
    private val GMS_TIMEOUT_MS = 30_000L

    /** 研究生课表缓存有效期：24 小时（课表变动很小，一天最多后台刷一次） */
    private val GRAD_TTL_MS = 24L * 60 * 60 * 1000

    /** 本科课表同步的兜底超时：CAS 刷新 + 整学期课表两次请求的预算 */
    private val EAS_SYNC_TIMEOUT_MS = 30_000L

    /** `14:20` 这种口径的"获取时间" */
    private fun hhmm(millis: Long): String =
        java.time.Instant.ofEpochMilli(millis)
            .atZone(java.time.ZoneId.systemDefault())
            .toLocalTime()
            .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))

    /** 本科课表缓存有效期：24 小时（学期内基本不变，调课也罕见） */
    private val EAS_TTL_MS = 24L * 60 * 60 * 1000

    /**
     * 用缓存先把研究生视图渲染出来（不联网）。
     *
     * 缓存里只有"课表本身"，学期信息（第 1 周起始日等）来自周次设置，两者拼起来就能
     * 立刻画出网格。之后是否联网由调用方按 TTL 判断。
     */
    private suspend fun publishGmsFromCache(sessions: List<Session>, fetchedAt: Long?) {
        val today = LocalDate.now()
        val settings = runCatchingCancellable { uiPrefs.weekSettings(GRAD_SEMESTER_ID) }
            .getOrDefault(com.zzupocket.app.core.WeekSettings())
        val weeks = sessions.map { it.weekIndex }.distinct().sorted()
        val courses = runCatchingCancellable { repo.courses(GRAD_SEMESTER_ID) }
            .getOrDefault(emptyList())
        val choices = repo.conflictDisplayChoices(GRAD_SEMESTER_ID)
        val scope = repo.timetableScope(SOURCE_GMS, GRAD_SEMESTER_ID)
        val periods = _state.value.periods.ifEmpty { gms.defaultPeriods() }
        val start = settings.weekOneStart
        val week = start?.let { WeekMath.weekIndexAt(it, today) }
            ?.coerceIn(weeks.firstOrNull() ?: 1, weeks.lastOrNull() ?: Int.MAX_VALUE)
            ?: (weeks.firstOrNull() ?: 1)
        _state.update {
            it.copy(
                gmsBusy = false,
                gmsError = null,
                gmsFailure = null,
                gmsSessions = sessions,
                gmsTermValue = scope,
                gmsCourses = courses,
                conflictChoices = it.conflictChoices.filterNot { choice -> choice.semesterId == GRAD_SEMESTER_ID } + choices,
                gmsPeriods = periods,
                periods = periods,
                gmsWeekIndex = week,
                gmsSemester = Semester(
                    id = GRAD_SEMESTER_ID,
                    nameZh = "研究生课表",
                    schoolYear = "",
                    startDate = start,
                    endDate = null,
                    weekStartOnSunday = settings.startDay == com.zzupocket.app.core.WeekStartDay.SUNDAY,
                    weekIndices = weeks,
                    isCurrent = true,
                ),
                weekStart = start,
                weekStartDay = settings.startDay,
                weekTotal = settings.totalWeeks ?: weeks.lastOrNull(),
                weekConfirmed = settings.confirmed,
                weekSource = settings.source,
                gmsAnchored = settings.confirmed,
                dataFetchedAt = fetchedAt,
            )
        }
    }

    /**
     * 拉研究生整学期课表并映射成本科网格。
     *
     * 需要三次请求：学期列表 → 整学期课表 → 本周课表（只用它对当前教学周）。
     * 本周课表失败不阻塞整学期展示，只是表头不显示日期。
     *
     * @param force true = 取消在跑的那次重新拉（刷新按钮、登录完成后都该用它）
     */
    fun loadGmsWeek(force: Boolean = false) {
        if (!force && gmsJob?.isActive == true) return
        gmsJob?.cancel()
        gmsJob = viewModelScope.launch {
            // ① 有缓存就先渲染（秒开、断网也能看），再决定要不要联网
            val cached = runCatchingCancellable {
                repo.cachedSessions(SOURCE_GMS, GRAD_SEMESTER_ID)
            }.getOrDefault(emptyList())
            val fetchedAt = runCatchingCancellable {
                repo.lastFetchedAt(SOURCE_GMS, GRAD_SEMESTER_ID)
            }.getOrNull()
            if (cached.isNotEmpty()) {
                publishGmsFromCache(cached, fetchedAt)
                val fresh = !com.zzupocket.app.core.SyncPolicy.shouldRefresh(
                    now = System.currentTimeMillis(),
                    lastFetchedAt = fetchedAt,
                    ttlMs = GRAD_TTL_MS,
                )
                if (fresh && !force) return@launch
            }
            _state.update { it.copy(gmsBusy = cached.isEmpty(), gmsError = null, gmsFailure = null, refreshing = true) }
            // 兜底超时：网络卡住时给一句人话，而不是让界面永远转圈。
            // runCatchingWithTimeout 只把自己的 TimeoutCancellationException 收进 Result
            // （下面按超时文案呈现）；切换页面 / 被新一次刷新顶掉等外部取消原样上抛，
            // 不再被当成失败写状态（旧写法 runCatching { withTimeout ... } 会吞掉外部取消）。
            val result = runCatchingWithTimeout(GMS_TIMEOUT_MS) {
                // IO 线程切换收在 gateway 的默认实现里（GmsClient 的请求本身也在 IO），
                // 这样单测的假 gateway 可以完全跑在测试调度器上。
                val terms = gms.terms()
                val term = terms.firstOrNull { it.selected } ?: terms.firstOrNull()
                    ?: throw AppError.Parse("研究生系统没有返回学期")
                val entries = gms.weekEntries(term.value)
                // 本周课表失败不阻塞整学期展示；但必须用可取消捕获，
                // 否则外部取消 / 超时会在这里被吞成空列表继续走成功分支。
                val current = runCatchingCancellable { gms.currentWeek() }.getOrDefault(emptyList())
                Triple(term, entries, current)
            }
            result.onSuccess { (term, entries, current) ->
                val choices = repo.conflictDisplayChoices(GRAD_SEMESTER_ID)
                if (entries.isEmpty()) {
                    _state.update {
                        it.copy(
                            gmsBusy = false,
                            gmsError = "研究生系统没有返回本学期课表数据",
                            gmsFailure = AppError.Parse("研究生系统没有返回本学期课表数据")
                                .toPageFailure(dataAsOf = fetchedAt)
                                .copy(
                                    title = "研究生系统没有返回课表数据",
                                    reason = "研究生系统这次没有返回本学期的排课数据，可能学校还没发布，或接口有调整。",
                                    actionLabel = "重新加载",
                                    whatToDo = "点「重新加载」重试；如果一直为空，请到「${NavPaths.FEEDBACK}」导出日志反馈。",
                                ),
                        )
                    }
                    return@onSuccess
                }
                val today = LocalDate.now()
                val (guessedWeek, guessedUnique) = gms.currentWeekGuess(entries, current)
                val periods = _state.value.periods.ifEmpty { gms.defaultPeriods() }
                val sessions = gms.toSessions(entries, periods)
                val courses = gms.toCourses(sessions)
                val dataWeeks = entries.map { it.weekIndex }.distinct().sorted()

                // 周次参数：已设置就用；没有就把"唯一解"的推断结果填进去（标记待确认，绝不当成事实）
                var settings = runCatchingCancellable {
                    uiPrefs.weekSettings(GRAD_SEMESTER_ID)
                }.getOrDefault(com.zzupocket.app.core.WeekSettings())
                if (settings.weekOneStart == null) {
                    guessedWeek?.takeIf { guessedUnique }?.let { inferred ->
                        settings = settings.copy(
                            weekOneStart = WeekMath.weekOneStart(today, inferred, settings.startDay),
                            totalWeeks = dataWeeks.maxOrNull(),
                            confirmed = false,
                            source = com.zzupocket.app.core.WeekSource.INFERRED,
                        )
                        runCatchingCancellable {
                            uiPrefs.saveWeekSettings(GRAD_SEMESTER_ID, settings)
                        }
                    }
                }
                val semester = gms.toSemester(
                    term = term,
                    entries = entries,
                    current = current,
                    today = today,
                    anchoredMonday = settings.weekOneStart,
                )
                val rawWeek = if (settings.weekOneStart != null) {
                    WeekMath.weekIndexAt(settings.weekOneStart, today)
                } else {
                    guessedWeek ?: 1
                }
                val week = rawWeek.coerceIn(
                    semester.weekIndices.firstOrNull() ?: 1,
                    semester.weekIndices.lastOrNull() ?: Int.MAX_VALUE,
                )
                _state.update {
                    it.copy(
                        gmsBusy = false,
                        gmsError = null,
                        gmsFailure = null,
                        gmsTermValue = term.value,
                        gmsLessons = current,
                        gmsSemester = semester,
                        gmsSessions = sessions,
                        gmsCourses = courses,
                        conflictChoices = it.conflictChoices.filterNot { choice -> choice.semesterId == GRAD_SEMESTER_ID } + choices,
                        gmsWeekIndex = week,
                        gmsPeriods = periods,
                        gmsWeekResolvedOn = today,
                        gmsAnchored = settings.confirmed,
                        periods = periods,
                        weekStart = settings.weekOneStart,
                        weekStartDay = settings.startDay,
                        weekTotal = settings.totalWeeks ?: dataWeeks.maxOrNull(),
                        weekConfirmed = settings.confirmed,
                        weekSource = settings.source,
                        // 刷新成功：更新"获取时间"，清掉缓存提示；内容是否变化由指纹判断，
                        // 但界面本来就不显示提示，所以这里不需要分支
                        dataFetchedAt = System.currentTimeMillis(),
                        refreshing = false,
                        cacheNotice = null,
                        cacheNoticeNeedsLogin = false,
                        cacheFailure = null,
                        notice = if (settings.weekOneStart == null) {
                            "还没定教学周基准，先按第 $week 周显示；去「课程表设置」设一下开学日期"
                        } else if (!settings.confirmed) {
                            "周次基准是自动推断的，可能不准；去「课程表设置」确认一下"
                        } else null,
                    )
                }
                // 顺手落库（0.31.8 只写不读：读路径等周次验证通过后再接，所以对界面零影响）
                runCatchingCancellable {
                    repo.saveTimetable(
                        source = SOURCE_GMS,
                        semesterId = GRAD_SEMESTER_ID,
                        sessions = sessions,
                        courses = courses,
                        scopeKey = term.value,
                    )
                }
            }.onFailure { e ->
                // 被新一次刷新取消：静默，不要报错（新任务已经在跑）。
                // runCatchingWithTimeout 已把外部取消原样上抛、不会走到这里；
                // 保留这道判断作为兜底，避免将来换捕获方式又把取消当成业务失败。
                if (e is kotlinx.coroutines.CancellationException &&
                    e !is kotlinx.coroutines.TimeoutCancellationException
                ) {
                    return@onFailure
                }
                val msg = if (e is kotlinx.coroutines.TimeoutCancellationException) {
                    "研究生系统 ${GMS_TIMEOUT_MS / 1000} 秒内没有响应，请检查网络后重试"
                } else {
                    e.toUserMessage()
                }
                // 统一失败呈现：数据截至 = **研究生课表自己**上次成功落库的时间。
                // ⚠️ 不能取 _state.value.dataFetchedAt：本科课表加载时它会被写成本科缓存时间；
                // 「本科有缓存 → 切到研究生 → 首次加载失败」时会把本科时间当成研究生课表的数据截至。
                // 没有研究生课表缓存（gmsSessions 为空）时不显示数据截至。
                val dataAsOf = if (_state.value.gmsSessions.isNotEmpty()) fetchedAt else null
                val rawFailure = e.toPageFailure(dataAsOf = dataAsOf)
                val expired = e is AppError.ReLoginRequired
                // 有缓存就不报红错：改成一行小灰字，说明"这是什么时候的数据"。
                // 红色错误会让人以为账号出问题（历史 issue #2 反复重登就是这么来的）。
                if (_state.value.gmsSessions.isNotEmpty()) {
                    val at = dataAsOf?.let { hhmm(it) }
                    _state.update {
                        it.copy(
                            gmsBusy = false,
                            refreshing = false,
                            gmsError = null,
                            gmsFailure = null,
                            cacheNoticeNeedsLogin = expired,
                            // 研究生链路的重新登录是去学校页面登研究生系统，不是重登本科教务
                            cacheFailure = rawFailure.copy(
                                actionLabel = if (expired) "重新登录研究生系统" else rawFailure.actionLabel,
                            ),
                            cacheNotice = when {
                                at == null && expired -> "研究生登录已过期 · 重新登录"
                                at == null -> "暂时连不上研究生系统 · 点此重试"
                                expired -> "研究生登录已过期，以下是 $at 的课表 · 重新登录"
                                else -> "显示的是 $at 的课表 · 点此重试"
                            },
                        )
                    }
                } else {
                    _state.update {
                        it.copy(
                            gmsBusy = false,
                            refreshing = false,
                            gmsError = msg,
                            gmsFailure = rawFailure.copy(
                                actionLabel = if (rawFailure.action == FailureAction.RETRY) "重新加载" else rawFailure.actionLabel,
                            ),
                        )
                    }
                }
                // 记一次失败原因：将来要能说清是会话过期还是教务不可用
                runCatchingCancellable {
                    repo.markSyncError(
                        SOURCE_GMS,
                        GRAD_SEMESTER_ID,
                        msg,
                    )
                }
            }
        }
    }

    fun onResume() {
        // 从「课程表设置」改完周次参数回来：先把新参数读进来（纯本地，不联网）
        viewModelScope.launch { reloadWeekSettings() }
        if (!_state.value.started) {
            viewModelScope.launch { bootstrap() }
        } else if (_state.value.loggedIn != ports.isLoggedIn()) {
            viewModelScope.launch { bootstrap() }
        } else if (_state.value.gradMode) {
            // 研究生周次是用「本周课表」反推的；跨天后重新对齐一次。
            // 同一天切回课表页不重复拉取（3 个请求），避免无谓流量。
            if (_state.value.gmsWeekResolvedOn != LocalDate.now() && gmsJob?.isActive != true) {
                loadGmsWeek()
            }
        } else {
            // 切回课表页时不重建数据，但要**对准当前周**：跨天/跨周之后，
            // 停在旧周上会让用户看到上周的课（WeekAlignment 里有完整说明）。
            resyncWeekIfDayChanged()
        }
    }

    /**
     * 隔天就把显示周次重新对准当前周；同一天内用户手动翻过的周保留。
     *
     * 纯本地计算（`resolveCurrentWeek` 不发请求），所以直接在 resume 里同步调用。
     */
    private fun resyncWeekIfDayChanged() {
        val s = _state.value
        val semester = s.selectedSemester ?: return
        val today = LocalDate.now()
        if (!WeekAlignment.needsRealign(s.weekResolvedOn, today)) return
        val week = WeekAlignment.realigned(
            resolvedOn = s.weekResolvedOn,
            today = today,
            storedWeek = s.weekIndex,
            currentWeek = repo.resolveCurrentWeek(semester, today),
            firstWeek = semester.firstWeek,
        )
        _state.update { it.copy(weekIndex = week, weekResolvedOn = today) }
    }

    private suspend fun bootstrap() {
        // ⚠️ loggedIn 必须在**任何网络请求之前**就写进状态，否则会骗用户去反复重登：
        // 以前这里是"先 refreshSemesters()，直到最后才把 loggedIn 写进状态"，于是教务回 401/403
        // 时异常被 catch 掉，loggedIn 就停在默认的 false —— 界面同时显示红色「教务登录态已失效」
        // 与「登录后查看课表 + 登录按钮」（那两处分别由 error 与 !loggedIn 决定渲染），
        // 用户重登一次、界面一模一样，形成死循环（2026-10-14 用户报告）。
        // 本地令牌有效就按"已登录"渲染；教务被拒是另一回事，交给 error 说明。
        val loggedIn = ports.isLoggedIn()
        _state.update { it.copy(started = true, loading = true, error = null, failure = null, loggedIn = loggedIn) }
        try {
            var all = repo.semesters()
            if (all.isEmpty() && loggedIn) {
                // 学期列表拉不到不再炸整页（#15 复发：蜂窝下 refreshSemesters 抛
                // "网络不可达"，外层 catch 把整页打成红错+空白 —— 本地明明有整学期缓存）。
                // 失败就空着继续走：loadSemester 自己有"缓存优先 + 灰字"兜底。
                val refreshed = runCatchingCancellable { repo.refreshSemesters() }
                all = repo.semesters()
                // ⚠️ 但**本地也是空的**（新装/清数据）时不能再吞：selected 会是 null
                // → loading 永远 true → "正在获取课表…"无限转圈（2026-11-12 网关拦截
                // 期间新用户实测）。把真实原因亮出来。
                if (all.isEmpty()) {
                    refreshed.exceptionOrNull()?.let { e ->
                        _state.update {
                            it.copy(
                                loading = false,
                                error = e.toUserMessage(),
                                // 走到这里说明本地连一个学期都没有 ⇒ 确实没有可展示缓存，dataAsOf 传 null 是有意的。
                                failure = e.toPageFailure(),
                                loggedIn = loggedIn,
                            )
                        }
                        return
                    }
                }
            }
            val (visible, notice) = applyYearFilter(all)
            val selected = visible.firstOrNull { it.isCurrent } ?: visible.firstOrNull()
            _state.update {
                it.copy(
                    // loading 只表示"正在取课表/等学期列表"：未登录且本地没有学期时没有在跑的请求，
                    // 置 true 会让首装用户一直停在「正在获取课表…」转圈（应落到「登录后查看课表」）。
                    loading = selected == null && loggedIn,
                    loggedIn = loggedIn,
                    error = null,
                    failure = null,
                    notice = notice
                        ?: if (selected == null && loggedIn) "还没同步过学期列表，联网后重进课表页会自动同步" else null,
                    allSemesters = all,
                    semesters = visible,
                    selectedSemester = selected,
                )
            }
            if (selected != null) loadSemester(selected, loggedIn, forceSync = false)
        } catch (e: kotlinx.coroutines.CancellationException) {
            // 取消不是「本地库读取失败」：原样上抛，让协程正常结束，不写失败卡
            throw e
        } catch (e: Throwable) {
            // 走到这里说明本地库读取都失败了（不是网络）：真异常才红条
            _state.update {
                it.copy(
                    loading = false,
                    error = e.toUserMessage(),
                    failure = e.toPageFailure(dataAsOf = _state.value.dataFetchedAt),
                )
            }
        }
    }

    /**
     * 只保留入学年及以后的学期。
     *
     * 入学年**只认手动设置**（设置页那个输入框），不再拿学号前 4 位自动推断：
     * 推断错的时候会悄悄藏掉学期，用户完全找不到原因。
     * 没设置就不过滤。
     */
    private suspend fun applyYearFilter(all: List<Semester>): Pair<List<Semester>, String?> {
        val year = uiPrefs.flow.first().enrollmentYearOverride ?: return all to null
        // 手动填了入学年就彻底按它过滤：解析不出年份的学期也一起藏掉，
        // 否则永远会有漏网的老学期让人以为设置没生效。
        val filtered = all.filter {
            Enrollment.isVisible(it.schoolYear, it.nameZh, year, hideUnknown = true)
        }
        return if (filtered.isEmpty()) {
            all to "按 $year 年及以后过滤后没有学期，已显示全部"
        } else {
            filtered to null
        }
    }

    /** 入学年改动后立刻重算，不用退出重进课表 */
    private suspend fun observeEnrollmentYear() {
        uiPrefs.flow
            .map { it.enrollmentYearOverride }
            .distinctUntilChanged()
            .drop(1) // 首帧由 bootstrap 负责，避免和它抢着改状态
            .collect { reapplyYearFilter() }
    }

    private suspend fun reapplyYearFilter() {
        val all = _state.value.allSemesters
        if (all.isEmpty()) return
        val (visible, notice) = applyYearFilter(all)
        val currentId = _state.value.selectedSemester?.id
        val selected = visible.firstOrNull { it.id == currentId }
            ?: visible.firstOrNull { it.isCurrent }
            ?: visible.firstOrNull()
        _state.update { it.copy(semesters = visible, notice = notice, selectedSemester = selected) }
        if (selected != null && selected.id != currentId) {
            _state.update { it.copy(loading = true) }
            loadSemester(selected, ports.isLoggedIn(), forceSync = false)
        }
    }

    fun dismissNotice() = _state.update { it.copy(notice = null) }

    /** 关掉「课表有更新」弹窗 */
    fun dismissCourseChange() = _state.update { it.copy(courseChange = null) }

    /** 载入某学期的数据；没有缓存、缓存过期或强制刷新时才联网 */
    /**
     * 加载某学期的课表——**缓存先上屏，同步放后台**（stale-while-revalidate）。
     *
     * 为什么这么改：数据一直就在本地库里，旧实现却把网络同步挡在渲染前面——
     * 统一验证网关黑洞期每笔请求要吃满 15~30s 超时，"联网后半天才显示课表"
     * 就是这么来的（2026-11-15 实测）。现在进页毫秒级先画缓存（过期就配一行
     * 灰字），同步在后台静默跑，完成后再刷新画面。
     *
     * 例外：**本地完全没有数据**（新装/清数据）时必须同步才能画，失败直接报错
     * （2026-11-12 修的"无限转圈"保持不变）。
     */
    /**
     * 加载待考安排。
     *
     * 与课表**解耦**：考试拉取失败不影响课表渲染（它只是课表页上的附加信息），
     * 所以这里全程 runCatching，失败就保留缓存里的旧值。
     */
    private suspend fun loadExams(force: Boolean = false) {
        val loaded = runCatchingCancellable {
            if (force) examRepository.refresh(force = true) else examRepository.cachedExams()
        }.getOrElse { cause ->
            AppLog.w("ScheduleVM", "读取考试安排失败（不影响课表）", cause)
            // 考试数据 404/字段变更这类问题，用户只看到「暂无考试」，落盘才能定位
            com.zzupocket.app.core.log.RollingLog.event(
                "ScheduleVM",
                "读取考试安排失败（不影响课表）",
                cause,
            )
            emptyList()
        }
        if (loaded.isNotEmpty()) {
            _state.update { it.copy(exams = loaded) }
        }
        // 考试安排变了：起床闹钟（考试日单独响）与考试提醒都要按新数据重排。
        // 这两件事不是课程表刷新的一部分，手动刷新会单独 force 拉考试。
        if (force) {
            AppGraph.appContextOrNull()?.let { ctx ->
                ClassReminderScheduler.rescheduleAsync(ctx)
                com.zzupocket.app.automation.AutomationScheduler.rescheduleAsync(ctx)
            }
        }
    }

    private suspend fun loadSemester(semester: Semester, loggedIn: Boolean, forceSync: Boolean) {
        // 考试与课表解耦：先拉一次缓存值（不发网络），命中就立刻上屏；
        // 真正的刷新放在后面的同步分支里，避免多一次阻塞式网络请求拖慢课表首屏。
        loadExams(force = false)
        val fetchedAt = runCatchingCancellable {
            repo.lastFetchedAt(SOURCE_EAS, semester.id)
        }.getOrNull()
        val stale = com.zzupocket.app.core.SyncPolicy.shouldRefresh(
            now = System.currentTimeMillis(),
            lastFetchedAt = fetchedAt,
            ttlMs = EAS_TTL_MS,
        )
        val hasData = repo.hasCourseData(semester.id)

        // ① 缓存立即上屏（过期就配一行灰字，点击走 refresh()）
        val staleNotice = when {
            !hasData -> null
            fetchedAt == null -> "暂时连不上教务系统 · 点此重试"
            stale -> "显示的是 ${hhmm(fetchedAt)} 的课表 · 点此重试"
            else -> null
        }
        renderLocal(semester, staleNotice)

        val needSync = loggedIn && (forceSync || !hasData || stale)
        if (!needSync) {
            refreshBaseline = null
            return
        }

        // ② 本地无数据：同步必须在渲染前完成（否则画不出来），失败报错
        if (!hasData) {
            try {
                kotlinx.coroutines.withTimeout(EAS_SYNC_TIMEOUT_MS) {
                    repo.refreshCourseTable(semester.id)
                }
            } catch (e: Throwable) {
                // 用户离开页面导致的协程取消不是"刷新失败"，原样上抛让协程正常收尾
                if (e is kotlinx.coroutines.CancellationException &&
                    e !is kotlinx.coroutines.TimeoutCancellationException
                ) {
                    throw e
                }
                _state.update {
                    it.copy(
                        loading = false,
                        error = e.toUserMessage(),
                        // 本地完全没数据（hasData=false）才走这里 ⇒ 没有缓存可展示，dataAsOf 传 null 是有意的。
                        failure = e.toPageFailure(),
                    )
                }
                return
            }
            // 节次是渲染网格表头必需的，但 refreshCourseTable 不带它——同步成功后补一次
            if (repo.periods().isEmpty()) runCatchingCancellable { repo.refreshPeriods() }
            renderLocal(semester, null)
            // 课表数据变了：课程提醒的"下一节"要跟着重算（关着开关时只会撤旧闹钟）
            AppGraph.appContextOrNull()?.let {
                ClassReminderScheduler.rescheduleAsync(it)
            }
            return
        }

        // ③ 有缓存：后台静默刷新，不阻塞首屏；完成后若还停留在这个学期，静默更新画面
        viewModelScope.launch {
            var failure: Throwable? = null
            _state.update { it.copy(syncing = true) }
            try {
                kotlinx.coroutines.withTimeout(EAS_SYNC_TIMEOUT_MS) {
                    repo.refreshCourseTable(semester.id)
                }
                // 同上：节次缺失时顺手补齐
                if (repo.periods().isEmpty()) runCatchingCancellable { repo.refreshPeriods() }
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException &&
                    e !is kotlinx.coroutines.TimeoutCancellationException
                ) {
                    throw e
                }
                failure = e
            } finally {
                _state.update { it.copy(syncing = false) }
            }
            // 手动刷新：同步落地后比一次课表有没有真的变（内容一样就不弹窗）
            val baseline = refreshBaseline?.takeIf { it.first == semester.id }?.second
            refreshBaseline = null
            val change = if (baseline != null && failure == null) {
                runCatchingCancellable { repo.sessionsOfSemester(semester.id) }.getOrNull()
                    ?.let { courseChangeBetween(baseline, it) }
            } else {
                null
            }
            // 用户可能已切走学期（viewModelScope 取消会自动带走这里，这里只防切学期）
            if (_state.value.selectedSemester?.id != semester.id) return@launch
            renderLocal(
                semester,
                // 失败时按真实原因给提示：网关拦截/登录失效不能被写成"连不上教务系统"
                // （2026-11-16 用户实测：网关可达、同步成功，旧提示却清不掉；反向也要避免误报）
                cacheNotice = if (failure != null) noticeForSyncFailure(failure, staleNotice) else null,
                cacheFailure = failure?.toPageFailure(dataAsOf = _state.value.dataFetchedAt),
            )
            if (change != null) {
                _state.update { it.copy(courseChange = change) }
                // 变化已经落库：提醒与桌面小组件都读这份数据，这里顺手推一次
                // （小组件失败无声，开屏兜底仍在）
                AppGraph.appContextOrNull()?.let { ctx ->
                    runCatchingCancellable { Widgets.refreshAll(ctx) }
                        .onFailure { AppLog.w("ScheduleViewModel", "课表变化后刷新小组件失败", it) }
                }
            }
            // 后台同步完课表：重排课程提醒（无网络，只读刚落库的数据）
            AppGraph.appContextOrNull()?.let {
                ClassReminderScheduler.rescheduleAsync(it)
            }
        }
    }

    /**
     * 只读本地库并渲染一帧课表（周期/周次/课程/计划全部来自本地，**无教务请求**）。
     *
     * [cacheNotice] 的语义由 [keepNotice] 决定：
     *  - keepNotice=true  → 保留现有提示（不清掉之前的失败原因）
     *  - keepNotice=false → 用 [cacheNotice] 覆盖；**传 null = 清掉提示**（同步成功后清旧提示靠它）
     * ⚠️ 曾经写成 `cacheNotice ?: it.cacheNotice`：null 被当成"保留"，导致同步成功
     * 也清不掉"连不上教务系统"的旧提示（2026-11-16 用户实测：网关可达、同步一直在成功，
     * 界面却一直挂着失败提示）。
     */
    private suspend fun renderLocal(
        semester: Semester,
        cacheNotice: String?,
        keepNotice: Boolean = false,
        cacheFailure: FailurePresentation? = null,
    ) {
        val periods = repo.periods()
        val today = LocalDate.now()
        // 周次参数：按学期存；教务给了学期起始日就直接当权威值填进去（不需要用户确认）
        val settings = resolveWeekSettings(
            semesterId = semester.id,
            calendarStart = semester.startDate,
            dataWeeks = semester.weekIndices,
            today = today,
        )
        val week = if (settings.weekOneStart != null) {
            WeekMath
                .weekIndexAt(settings.weekOneStart, today)
                .coerceIn(semester.firstWeek ?: 1, semester.weekIndices.maxOrNull() ?: Int.MAX_VALUE)
        } else {
            WeekAlignment.currentWeek(
                currentWeek = repo.resolveCurrentWeek(semester, today),
                firstWeek = semester.firstWeek,
            )
        }
        val sessions = repo.sessionsOfSemester(semester.id)
        val courses = repo.courses(semester.id)
        val plans = repo.customPlans(semester.id)
        val choices = repo.conflictDisplayChoices(semester.id)
        _state.update {
            it.copy(
                loading = false,
                selectedSemester = semester,
                periods = periods,
                weekIndex = week,
                // 记下"这个周次是按今天算的"，resume 时才知道要不要重算
                weekResolvedOn = today,
                allSessions = sessions,
                courses = courses,
                plans = plans,
                conflictChoices = it.conflictChoices.filterNot { choice -> choice.semesterId == semester.id } + choices,
                weekStart = settings.weekOneStart,
                weekStartDay = settings.startDay,
                weekTotal = settings.totalWeeks,
                weekConfirmed = settings.confirmed,
                weekSource = settings.source,
                dataFetchedAt = runCatchingCancellable {
                    repo.lastFetchedAt(SOURCE_EAS, semester.id)
                }.getOrNull(),
                // 传入 null = 保留现有提示（后台刷新成功清掉过期提示正是靠它）
                cacheNotice = if (keepNotice) it.cacheNotice else cacheNotice,
                cacheFailure = if (keepNotice) it.cacheFailure else cacheFailure,
            )
        }
    }

    /**
     * 取某学期的周次参数，必要时自动填一次。
     *
     * 填充顺序（用户拍定的三档）：**教务校历 → 已有设置 → 推断**。自动值只填空白项；
     * 教务给的值视为权威（`confirmed = true`），推断出来的值必须标"待确认"。
     */
    private suspend fun resolveWeekSettings(
        semesterId: Int,
        calendarStart: LocalDate?,
        dataWeeks: List<Int>,
        today: LocalDate,
    ): com.zzupocket.app.core.WeekSettings {
        val saved = runCatchingCancellable { uiPrefs.weekSettings(semesterId) }
            .getOrDefault(com.zzupocket.app.core.WeekSettings())
        if (saved.weekOneStart != null) return saved
        if (calendarStart == null) return saved
        val start = WeekMath.startOfWeek(calendarStart, saved.startDay)
        val filled = saved.copy(
            weekOneStart = start,
            totalWeeks = saved.totalWeeks ?: dataWeeks.maxOrNull(),
            confirmed = true,
            source = com.zzupocket.app.core.WeekSource.CALENDAR,
        )
        runCatchingCancellable { uiPrefs.saveWeekSettings(semesterId, filled) }
        return filled
    }

    // ── 自定义日程 ──────────────────────────────────────────────────────

    /** 打开编辑框。[plan] 为空 = 新建 */
    fun openPlanEditor(plan: Plan? = null) {
        if (_state.value.selectedSemester == null) {
            _state.update { it.copy(notice = "还没有选中学期，先同步一次课表") }
            return
        }
        _state.update {
            it.copy(
                planEditorOpen = true,
                editingPlan = plan,
                planPrefill = null,
                editingNestedPlan = false,
                nestedEditContext = null,
            )
        }
    }

    /**
     * 从课程详情新建一条**课内安排**（issue #26）：把这节课的星期、节次、当前教学周
     * 直接预填好，用户只写要干嘛。保存时不会再弹撞课确认（因为它完整落在这门课里）。
     */
    fun openNestedPlanEditor(course: Course) {
        val semester = _state.value.selectedSemester ?: return
        val week = _state.value.weekIndex
        // 取这门课在**当前周**的那个时段；这周没有这门课就退回它最常见的那一段
        val slot = course.sessions.firstOrNull { it.weekIndex == week }
            ?: course.sessions.groupBy { Triple(it.weekday, it.startUnit, it.endUnit) }
                .maxByOrNull { it.value.size }?.value?.firstOrNull()
            ?: course.sessions.firstOrNull()
            ?: return
        viewModelScope.launch {
            // 这一周里所有能装的周（同课时段出现在哪些周）：默认预填这门课的所有周，
            // 这样"每周毛概都写作业"不用一周一条地加
            val sameSlotWeeks = course.sessions
                .filter { it.weekday == slot.weekday && it.startUnit == slot.startUnit && it.endUnit == slot.endUnit }
                .map { it.weekIndex }
                .distinct()
                .sorted()
            closeDetail()
            _state.update {
                it.copy(
                    planEditorOpen = true,
                    editingPlan = null,
                    editingNestedPlan = true,
                    nestedEditContext = "将排进这节课的格子 · " +
                        ScheduleText.weekdayName(slot.weekday) +
                        " 第 ${slot.startUnit}–${slot.endUnit} 节 · " +
                        ScheduleText.compressWeeks(sameSlotWeeks.ifEmpty { listOf(week) }),
                    planPrefill = PlanSpec(
                        semesterId = semester.id,
                        name = "",
                        weekday = slot.weekday,
                        startUnit = slot.startUnit,
                        endUnit = slot.endUnit,
                        weeks = sameSlotWeeks.ifEmpty { listOf(week) },
                        kind = PlanKind.EVENT,
                    ),
                )
            }
        }
    }

    fun closePlanEditor() = _state.update {
        it.copy(
            planEditorOpen = false,
            editingPlan = null,
            planPrefill = null,
            editingNestedPlan = false,
            nestedEditContext = null,
            pendingPlan = null,
            pendingConflicts = emptyList(),
        )
    }

    /** 保存前先看有没有和上课时间撞车；撞了就等用户确认，不撞直接存 */
    fun savePlan(spec: PlanSpec) {
        val semesterId = _state.value.selectedSemester?.id ?: return
        viewModelScope.launch {
            val conflicts = runCatchingCancellable { repo.planConflicts(semesterId, spec) }.getOrDefault(emptyList())
            if (conflicts.isNotEmpty()) {
                _state.update {
                    it.copy(
                        pendingPlan = spec,
                        pendingConflicts = conflicts.map { s ->
                            "${ScheduleText.weekdayName(s.weekday)}第 ${s.startUnit}-${s.endUnit} 节《${s.courseName}》"
                        },
                    )
                }
                return@launch
            }
            writePlan(spec)
        }
    }

    /** 用户确认"仍然保存" */
    fun confirmPendingPlan() {
        val spec = _state.value.pendingPlan ?: return
        viewModelScope.launch { writePlan(spec) }
    }

    fun dismissPendingPlan() = _state.update { it.copy(pendingPlan = null, pendingConflicts = emptyList()) }

    private suspend fun writePlan(spec: PlanSpec) {
        val semester = _state.value.selectedSemester ?: return
        var saved = false
        runCatchingCancellable { repo.savePlan(spec) }
            .onSuccess { saved = true }
            .onFailure { e ->
                _state.update {
                    it.copy(
                        error = e.toUserMessage(),
                        failure = e.toPageFailure(dataAsOf = _state.value.dataFetchedAt),
                    )
                }
            }
        closePlanEditor()
        if (saved) {
            // 桌面小组件读的就是这套 Session 数据（custom 源一并提供），
            // 但它的重画只在「打开 App / 课程边界」发生——补录后立刻去看桌面会停在旧画面，
            // 所以在保存点主动推一遍（无感，失败无声，开屏兜底仍在）。
            AppGraph.appContextOrNull()?.let { ctx ->
                runCatchingCancellable { Widgets.refreshAll(ctx) }
                    .onFailure { AppLog.w("ScheduleViewModel", "补录后刷新小组件失败", it) }
            }
            _state.update {
                it.copy(planNotice = "已保存到课表 · 「首页」与桌面小组件已同步")
            }
        }
        loadSemester(semester, ports.isLoggedIn(), forceSync = false)
    }

    fun deletePlan(code: String) {
        val semester = _state.value.selectedSemester ?: return
        viewModelScope.launch {
            var removed = false
            runCatchingCancellable { repo.deletePlan(semester.id, code) }
                .onSuccess { removed = true }
                .onFailure { e ->
                    _state.update {
                        it.copy(
                            error = e.toUserMessage(),
                            failure = e.toPageFailure(dataAsOf = _state.value.dataFetchedAt),
                        )
                    }
                }
            closePlanEditor()
            if (removed) {
                AppGraph.appContextOrNull()?.let { ctx ->
                    runCatchingCancellable { Widgets.refreshAll(ctx) }
                        .onFailure { AppLog.w("ScheduleViewModel", "删除补录后刷新小组件失败", it) }
                }
                _state.update {
                    it.copy(planNotice = "已从课表移除 · 桌面小组件已同步")
                }
            }
            loadSemester(semester, ports.isLoggedIn(), forceSync = false)
        }
    }

    /** 补录确认提示的关闭（展示几秒后由界面收起） */
    fun clearPlanNotice() = _state.update { it.copy(planNotice = null) }

    /** 点课程块：自定义日程开编辑框，教务课程开详情 */
    fun onSessionClick(session: Session) {
        if (session.source == SOURCE_PLAN) {
            openPlanEditor(_state.value.plans.firstOrNull { it.code == session.courseCode })
        } else {
            val pool = if (session.semesterId == GRAD_SEMESTER_ID) {
                _state.value.gmsCourses
            } else {
                _state.value.courses
            }
            pool.firstOrNull { it.code == session.courseCode }?.let(::openDetail)
        }
    }

    /** 选定显示课程后仍保留冲突入口，其他课程始终可以从详情顶部找到。 */
    fun onBlockClick(block: ScheduleBlock) {
        if (!block.isConflict) {
            onSessionClick(block.displaySession)
            return
        }
        showDetail(courseForSession(block.displaySession), conflictDetails(block, _state.value))
    }

    /**
     * 点格子上的叠层标记：打开「这节课的 N 条安排」浮层，一次看全、逐条编辑。
     *
     * 不再"只打开第一条"——那会让"显示 N 条"变成撒谎（多条时看不到剩下的）。
     */
    fun openNestedSheet(block: ScheduleBlock) {
        if (!block.hasNested) return
        _state.update { it.copy(nestedSheetBlock = block) }
    }

    fun closeNestedSheet() = _state.update { it.copy(nestedSheetBlock = null) }

    /** 点课程块里的「课内安排」角标：直接打开那条日程的精简编辑框（issue #26） */
    fun onNestedPlanClick(plan: Session) {
        // 与 editPlanFromSession 同一条纪律：找不到就绝不把 null 传给编辑框，
        // 否则打开的是新建框，用户以为在编辑、保存后多出一条重复日程。
        val target = _state.value.plans.firstOrNull { it.code == plan.courseCode }
        if (target == null) {
            _state.update { it.copy(notice = "这条安排的数据还没读出来，稍后再试") }
            return
        }
        openPlanEditor(target)
        // 精简模式：位置由挂着的那节课决定，不在这里给改。
        // 文案只说"这条安排自己的位置"，课程名在上面的详情/角标处已经交代过。
        _state.update {
            it.copy(
                editingNestedPlan = true,
                nestedEditContext = "已排进课表格子 · " +
                    ScheduleText.weekdayName(plan.weekday) +
                    " 第 ${plan.startUnit}–${plan.endUnit} 节 · " +
                    ScheduleText.compressWeeks(listOf(plan.weekIndex)),
            )
        }
    }

    /**
     * 从冲突详情里打开自定义日程的编辑框（可删除）。
     *
     * 冲突块点击走的是「冲突详情」而不是日程编辑框，之前自建日程一旦和别的课
     * 撞在一起就找不到删除入口，冲突也没法通过删掉它来解决。
     */
    fun editPlanFromSession(session: Session) {
        if (session.source != SOURCE_PLAN) return
        // ⚠️ 必须在这里就确认找到了那条日程：`plans` 为空（缓存刚被清、学期还没同步完）
        // 时若把 null 传下去，打开的是**新建**框——用户以为在编辑，保存后多出一条重复日程。
        // 宁可不打开，也不能给一个会写错的框。
        val plan = _state.value.plans.firstOrNull { it.code == session.courseCode }
        closeDetail()
        if (plan == null) {
            _state.update { it.copy(notice = "这条日程的数据还没读出来，稍后再试") }
            return
        }
        openPlanEditor(plan)
    }

    /**
     * 冲突课程详情：切换当前显示的课程。
     * （课内安排的显示开关已收敛为全局设置，单格/按周覆盖在没有入口后已删除。）
     */
    fun selectConflictCourse(session: Session) {
        val conflict = _state.value.detailConflict ?: return
        if (_state.value.conflictSaving || session !in conflict.block.sessions) return
        showDetail(courseForSession(session), conflict)
    }

    private fun courseForSession(session: Session): Course {
        val s = _state.value
        val pool = if (session.source == SOURCE_GMS) s.gmsCourses else s.courses
        if (session.source != SOURCE_PLAN) {
            pool.firstOrNull { it.semesterId == session.semesterId && it.code == session.courseCode }?.let { return it }
        }
        val all = if (session.source == SOURCE_GMS) s.gmsSessions else s.allSessions
        val rows = all.filter { it.semesterId == session.semesterId && it.source == session.source && it.courseCode == session.courseCode }
        return Course(
            key = "${session.semesterId}:${session.courseCode}", semesterId = session.semesterId,
            code = session.courseCode, nameZh = session.courseName, credits = 0.0, openDepartment = null,
            teachers = rows.mapNotNull { it.teacherName }.distinct(), sessions = rows.ifEmpty { listOf(session) },
        )
    }

    private fun conflictDetails(block: ScheduleBlock, state: ScheduleUiState): ConflictDetails {
        val all = if (block.sessions.first().source == SOURCE_GMS) state.gmsSessions else state.allSessions
        val matching = scheduleBlocks(all, state.conflictChoices, scopeKey = block.scopeKey)
            .filter { it.isConflict && it.conflictKey == block.conflictKey }
        return ConflictDetails(
            block = matching.firstOrNull { it.weekIndex == block.weekIndex } ?: block,
            matchingBlocks = matching.ifEmpty { listOf(block) },
        )
    }

    fun saveConflictDisplay(sessionKey: String?, weeks: Set<Int>) {
        val detail = _state.value.detailConflict ?: return
        if (_state.value.conflictSaving || !detail.editable || weeks.isEmpty() || !detail.weeks.containsAll(weeks)) return
        if (sessionKey != null && detail.block.sessions.none { detail.block.sessionKeyOf(it) == sessionKey }) return
        _state.update { it.copy(conflictSaving = true, conflictError = null, conflictNotice = null) }
        viewModelScope.launch {
            try {
                repo.saveConflictDisplay(detail.block, weeks, sessionKey)
                val choices = repo.conflictDisplayChoices(detail.block.semesterId)
                _state.update { current ->
                    val next = current.copy(
                        conflictChoices = current.conflictChoices.filterNot { it.semesterId == detail.block.semesterId } + choices,
                    )
                    if (current.detailConflict?.block?.conflictKey == detail.block.conflictKey) {
                        next.copy(
                            detailConflict = conflictDetails(detail.block, next), conflictSaving = false,
                            conflictNotice = "已保存第 ${ScheduleText.compressWeeks(weeks.sorted())}的显示 · 仅保存在本机",
                        )
                    } else next.copy(conflictSaving = false)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(conflictSaving = false, conflictError = e.toUserMessage()) }
            }
        }
    }

    fun selectSemester(id: Int) {
        val semester = _state.value.semesters.firstOrNull { it.id == id } ?: return
        viewModelScope.launch {
            // 换学期时把"周次是按哪天算的"一并清掉：新课表还没解析出周次之前，
            // 课表页会先不挂周次翻页器，避免拿旧学期的周次当初始页
            _state.update {
                it.copy(
                    loading = true,
                    error = null,
                    failure = null,
                    selectedSemester = semester,
                    weekResolvedOn = null,
                )
            }
            loadSemester(semester, ports.isLoggedIn(), forceSync = false)
        }
    }

    /** 切换教学周：纯本地，不发请求 */
    fun goToWeek(week: Int) {
        if (week !in _state.value.weeks) return
        _state.update { it.copy(weekIndex = week) }
    }

    /** 研究生视图切换教学周（同样纯本地） */
    fun goToGmsWeek(week: Int) {
        if (week !in _state.value.gmsWeeks) return
        _state.update { it.copy(gmsWeekIndex = week) }
    }

    /**
     * 设置「当前周次」—— 等价于反推开学日期，并把这次修改记为**用户设置**（已确认）。
     *
     * 研究生接口不返回当前第几周，反推在课程跨周重复时一定有歧义，所以这是最终裁决点。
     * 本科同样可用（比如周五那周其实是第 8 周，直接改这里最直观）。
     */
    fun setCurrentWeek(week: Int) {
        val s = _state.value
        val upper = s.weekTotal ?: s.weeks.lastOrNull() ?: s.gmsWeeks.lastOrNull() ?: week
        if (week < 1 || week > maxOf(upper, week)) return
        val today = LocalDate.now()
        applyWeekSettings(
            s.weekSettingsSnapshot().copy(
                weekOneStart = WeekMath.weekOneStart(today, week, s.weekStartDay),
                confirmed = true,
                source = com.zzupocket.app.core.WeekSource.USER,
            ),
            week = week,
            today = today,
        )
    }

    /** 设置「开学日期（第 1 周起始日）」；选到哪天都吸附到那一周的第一天 */
    fun setWeekStartDate(date: LocalDate) {
        val s = _state.value
        val start = WeekMath.startOfWeek(date, s.weekStartDay)
        val today = LocalDate.now()
        applyWeekSettings(
            s.weekSettingsSnapshot().copy(
                weekOneStart = start,
                confirmed = true,
                source = com.zzupocket.app.core.WeekSource.USER,
            ),
            week = WeekMath.weekIndexAt(start, today).coerceAtLeast(1),
            today = today,
        )
    }

    /** 设置「本学期总周次」；只影响显示范围，不删数据 */
    fun setWeekTotal(total: Int?) {
        val s = _state.value
        applyWeekSettings(
            s.weekSettingsSnapshot().copy(totalWeeks = total?.coerceIn(1, 30)),
            week = if (s.gradMode) s.gmsWeekIndex else s.weekIndex,
            today = LocalDate.now(),
        )
    }

    /** 设置「每周起始日」（周一/周日） */
    fun setWeekStartDay(day: com.zzupocket.app.core.WeekStartDay) {
        val s = _state.value
        applyWeekSettings(
            s.weekSettingsSnapshot().copy(
                startDay = day,
                weekOneStart = s.weekStart?.let { WeekMath.startOfWeek(it, day) },
            ),
            week = if (s.gradMode) s.gmsWeekIndex else s.weekIndex,
            today = LocalDate.now(),
        )
    }

    /** 重置为自动值：清掉本学期设置，下次进入按「教务校历 → 推断」重新填 */
    fun resetWeekSettings() {
        val id = weekSemesterId() ?: return
        _state.update {
            it.copy(
                weekStart = null,
                weekTotal = null,
                weekConfirmed = false,
                weekSource = com.zzupocket.app.core.WeekSource.INFERRED,
                gmsAnchored = false,
            )
        }
        viewModelScope.launch {
            runCatchingCancellable { uiPrefs.clearWeekSettings(id) }
            val s = _state.value
            if (s.gradMode) {
                loadGmsWeek(force = true)
            } else {
                s.selectedSemester?.let { loadSemester(it, ports.isLoggedIn(), forceSync = false) }
            }
        }
    }

    /** 当前正在看的学期在设置里的 id（研究生用合成 id） */
    private fun weekSemesterId(): Int? = if (_state.value.gradMode) {
        GRAD_SEMESTER_ID
    } else {
        _state.value.selectedSemester?.id
    }

    private fun ScheduleUiState.weekSettingsSnapshot() = com.zzupocket.app.core.WeekSettings(
        weekOneStart = weekStart,
        startDay = weekStartDay,
        totalWeeks = weekTotal,
        confirmed = weekConfirmed,
        source = weekSource,
    )

    /** 写设置 + 立刻按新基准重算当前周次（不重新联网） */
    private fun applyWeekSettings(
        settings: com.zzupocket.app.core.WeekSettings,
        week: Int,
        today: LocalDate,
    ) {
        val s = _state.value
        val bounded = week.coerceIn(1, settings.totalWeeks ?: maxOf(week, 1))
        _state.update {
            it.copy(
                weekStart = settings.weekOneStart,
                weekStartDay = settings.startDay,
                weekTotal = settings.totalWeeks,
                weekConfirmed = settings.confirmed,
                weekSource = settings.source,
                weekIndex = bounded,
                gmsWeekIndex = bounded,
                weekResolvedOn = today,
                gmsWeekResolvedOn = today,
                gmsAnchored = settings.confirmed,
                gmsSemester = if (s.gradMode && settings.weekOneStart != null) {
                    it.gmsSemester?.copy(startDate = settings.weekOneStart)
                } else {
                    it.gmsSemester
                },
                notice = null,
            )
        }
        val id = weekSemesterId() ?: return
        viewModelScope.launch { runCatchingCancellable { uiPrefs.saveWeekSettings(id, settings) } }
    }

    /**
     * 从设置页回来时重新读周次参数（纯本地，不联网）。
     *
     * 只更新"当前这一侧"（本科生更新 weekIndex、研究生更新 gmsWeekIndex），
     * 免得把本科的周次写到研究生视图上。
     */
    private suspend fun reloadWeekSettings() {
        val id = weekSemesterId() ?: return
        val st = runCatchingCancellable { uiPrefs.weekSettings(id) }.getOrNull() ?: return
        val start = st.weekOneStart ?: return
        val today = LocalDate.now()
        val week = WeekMath.weekIndexAt(start, today).coerceIn(1, st.totalWeeks ?: Int.MAX_VALUE)
        val grad = _state.value.gradMode
        _state.update {
            it.copy(
                weekStart = start,
                weekStartDay = st.startDay,
                weekTotal = st.totalWeeks,
                weekConfirmed = st.confirmed,
                weekSource = st.source,
                weekIndex = if (grad) it.weekIndex else week,
                gmsWeekIndex = if (grad) week else it.gmsWeekIndex,
                weekResolvedOn = if (grad) it.weekResolvedOn else today,
                gmsWeekResolvedOn = if (grad) today else it.gmsWeekResolvedOn,
                gmsAnchored = st.confirmed,
                gmsSemester = if (grad) it.gmsSemester?.copy(startDate = start) else it.gmsSemester,
                notice = if (st.confirmed) null else "周次基准待确认：去「课程表设置」确认一下开学日期",
            )
        }
    }

    fun refresh() {
        val semester = _state.value.selectedSemester
        viewModelScope.launch {
            // 上一轮的变更弹窗没关掉就再点刷新：以这次为准，先清掉旧摘要
            _state.update { it.copy(loading = true, error = null, failure = null, syncing = true, courseChange = null) }
            try {
                if (!ports.isLoggedIn()) {
                    _state.update {
                        it.copy(
                            loading = false,
                            error = "未登录，无法刷新课表",
                            failure = notLoggedInRefreshFailure(_state.value.dataFetchedAt),
                        )
                    }
                    return@launch
                }
                // ① 先把缓存画出来（loadSemester 渲染本地 + 同步放后台）：
                // 旧顺序是学期列表网络请求在前、loadSemester 在后，验证网关黑洞期光第一笔
                // 就吃满 15s 连接超时，期间整页 spinner 毫无变化——点刷新没反应
                // （2026-11-15 用户实测）就是这么来的。
                val cached = repo.semesters()
                val cachedSel = semester
                    ?: cached.firstOrNull { it.isCurrent }
                    ?: cached.firstOrNull()
                if (cachedSel != null) {
                    // 快照必须在同步前取：loadSemester 的后台分支拿它比对"变没变"。
                    // 本来就没数据（新装）不算变化，不设快照，也就不会弹窗。
                    refreshBaseline = if (repo.hasCourseData(cachedSel.id)) {
                        cachedSel.id to runCatchingCancellable { repo.sessionsOfSemester(cachedSel.id) }.getOrDefault(emptyList())
                    } else {
                        null
                    }
                    loadSemester(cachedSel, true, forceSync = true)
                }

            // ② 学期列表刷新：结果只影响学期清单，不影响首屏课表
            runCatchingCancellable { repo.refreshSemesters() }
            val all = repo.semesters()
            val (visible, notice) = applyYearFilter(all)
            val cur = _state.value.selectedSemester
            val sel = visible.firstOrNull { it.id == cur?.id } ?: visible.firstOrNull()
            _state.update {
                it.copy(
                    allSemesters = all,
                    semesters = visible,
                    notice = notice,
                    selectedSemester = sel,
                )
            }

            // ③ 兜底：全新账号（本地没有任何学期）必须同步学期才能加载；
            //    学期清单刷新后当前学期变了（罕见）也要补载
            when {
                sel == null && visible.isEmpty() ->
                    _state.update {
                        it.copy(
                            loading = false,
                            error = "暂时获取不到学期列表，请稍后重试",
                            failure = semesterListFailure(_state.value.dataFetchedAt),
                        )
                    }
                sel != null && sel.id != cachedSel?.id ->
                    loadSemester(sel, true, forceSync = false)
            }
            // 手动刷新顺带更新考试（用户点刷新时期望「所有东西都最新」）
            loadExams(force = true)
            } finally {
                _state.update { it.copy(syncing = false) }
            }
        }
    }

    fun openDetail(course: Course) = showDetail(course, null)

    private fun showDetail(course: Course, conflict: ConflictDetails?) {
        viewModelScope.launch {
            val ovs = runCatchingCancellable {
                repo.displayOverrides(course.semesterId).filter { it.courseCode == course.code }
            }.getOrDefault(emptyList())
            // 这门课里已经排了哪些课内安排（issue #26）：只算真正嵌套进去的，
            // 越界的那些仍按冲突/独立显示，不在详情里重复列一遍
            val nested = runCatchingCancellable {
                repo.sessionsOfSemester(course.semesterId)
                    .filter { it.isNestablePlan() }
                    .filter { plan -> course.sessions.any { it.weekIndex == plan.weekIndex && plan.startUnit >= it.startUnit && plan.endUnit <= it.endUnit } }
            }.getOrDefault(emptyList())
            _state.update {
                it.copy(
                    detailCourse = course,
                    detailConflict = conflict,
                    conflictError = null,
                    conflictNotice = null,
                    detailNestedPlans = nested,
                    detailOverrides = DisplayOverridesView(
                        name = ovs.firstOrNull { it.kind == KIND_NAME }?.value,
                        rooms = ovs
                            .filter { it.kind == KIND_ROOM && it.weekday != null && it.startUnit != null }
                            .associate {
                                "${it.weekday}|${it.startUnit}" +
                                    (it.weeks?.takeIf { w -> w.isNotBlank() }?.let { w -> "|$w" } ?: "") to it.value
                            },
                    ),
                )
            }
        }
    }

    fun closeDetail() = _state.update {
        it.copy(
            detailCourse = null, detailOverrides = null, detailNestedPlans = emptyList(),
            detailConflict = null, conflictError = null, conflictNotice = null,
        )
    }

    /**
     * 保存显示覆盖（issue #6 保底）：名称整门课；教室按时段，键 "weekday|startUnit"
     * （全部周）或 "weekday|startUnit|1,3,5"（分周——单双周换教室的课按教室分组各一条）。
     * 空白 = 清除该项。保存后重载学期数据并刷新详情快照，网格/今天/组件随之生效。
     */
    fun applyDisplayEdits(course: Course, name: String, roomEdits: Map<String, String>) {
        viewModelScope.launch {
            runCatchingCancellable {
                repo.saveDisplayNameOverride(course.semesterId, course.code, name)
                roomEdits.forEach { (key, value) ->
                    val parts = key.split("|")
                    val wd = parts.getOrNull(0)?.toIntOrNull() ?: return@forEach
                    val su = parts.getOrNull(1)?.toIntOrNull() ?: return@forEach
                    val weeks = parts.getOrNull(2)
                        ?.takeIf { it.isNotBlank() }
                        ?.split(',')?.mapNotNull { it.trim().toIntOrNull() }
                        ?.takeIf { it.isNotEmpty() }
                    repo.saveDisplayRoomOverride(course.semesterId, course.code, wd, su, weeks, value)
                }
            }
            reloadAfterDisplayEdit(course)
        }
    }

    /** 恢复一门课的教务原始显示 */
    fun resetDisplayOverrides(course: Course) {
        viewModelScope.launch {
            runCatchingCancellable { repo.clearDisplayOverrides(course.semesterId, course.code) }
            reloadAfterDisplayEdit(course)
        }
    }

    private suspend fun reloadAfterDisplayEdit(old: Course) {
        val conflict = _state.value.detailConflict
        val semester = _state.value.selectedSemester
        if (semester != null) {
            loadSemester(semester, ports.isLoggedIn(), forceSync = false)
        } else if (_state.value.gradMode) {
            // 研究生：缓存路径也要重新读一遍覆盖
            val cached = runCatchingCancellable {
                repo.cachedSessions(SOURCE_GMS, GRAD_SEMESTER_ID)
            }.getOrDefault(emptyList())
            if (cached.isNotEmpty()) {
                publishGmsFromCache(
                    cached,
                    runCatchingCancellable {
                        repo.lastFetchedAt(SOURCE_GMS, GRAD_SEMESTER_ID)
                    }.getOrNull(),
                )
            }
        }
        val fresh = _state.value.courses.firstOrNull { it.key == old.key }
            ?: _state.value.gmsCourses.firstOrNull { it.key == old.key }
            ?: old
        showDetail(fresh, conflict?.let { conflictDetails(it.block, _state.value) })

        // 小组件此刻还挂着改前的旧画面：它的重画只在「打开 App / 课程边界闹钟」两处
        // 定时发生，而用户刚编辑完就去桌面是最常见的路径 —— 必须在保存点主动推一遍。
        // 读的数据链路本身经 sessionsOn → withOverrides 是通的，缺的只是这一步刷新。
        AppGraph.appContextOrNull()?.let { ctx ->
            runCatchingCancellable { Widgets.refreshAll(ctx) }
                .onFailure { AppLog.w("ScheduleViewModel", "编辑显示后刷新小组件失败", it) }
        }
    }

    /** 课程总览用的排序（按课程名） */
    fun overviewCourses(): List<Course> = _state.value.courses.sortedBy { it.nameZh }
}

/**
 * 后台同步失败 → 一行准确的灰字提示（null 表示让 renderLocal 清掉提示）。
 *
 * 提到 top-level 是为了能直接单测：这是用户能看到的唯一「失败解释」，
 * 4 个分支各对应不同的下一步动作（去网关认证 / 重新登录 / 重试），
 * 映射错了用户就会做错事。
 */
internal fun noticeForSyncFailure(e: Throwable, staleNotice: String?): String = when (e) {
    is com.zzupocket.app.core.AppError.ZeroTrustAuthRequired ->
        "学校验证网关要求认证 · 点此重试"
    is com.zzupocket.app.core.AppError.ReLoginRequired ->
        "登录已失效 · 重新登录"
    is com.zzupocket.app.core.AppError.Network,
    is kotlinx.coroutines.TimeoutCancellationException ->
        staleNotice ?: "暂时连不上教务系统 · 点此重试"
    else -> "教务系统暂时异常 · 点此重试"
}

/** 未登录时点刷新：动作是重新登录（不是"登录已过期"，标题按实际情况写）。 */
private fun notLoggedInRefreshFailure(dataAsOf: Long?): FailurePresentation =
    AppError.ReLoginRequired("还没登录，所以暂时没法刷新课表，请先登录。", notLoggedIn = true)
        .toPageFailure(dataAsOf = dataAsOf)
        .copy(title = "还没登录，无法刷新课表")

/** 刷新后仍拿不到学期列表：按网络/服务波动处理，动作是稍后重试。 */
private fun semesterListFailure(dataAsOf: Long?): FailurePresentation =
    AppError.Network("暂时获取不到学期列表，请稍后重试")
        .toPageFailure(dataAsOf = dataAsOf)
        .copy(
            title = "暂时获取不到学期列表",
            reason = "学校服务暂时没有返回学期列表，可能是网络或学校服务波动。",
            actionLabel = "稍后重试",
            whatToDo = "稍等片刻后点右上角刷新重试；如果一直这样，请到「${NavPaths.FEEDBACK}」导出日志反馈。",
        )
