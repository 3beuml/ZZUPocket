package com.zzupocket.app.ui.schedule

import androidx.lifecycle.viewModelScope
import com.zzupocket.app.core.AppError
import com.zzupocket.app.core.FailureAction
import com.zzupocket.app.core.FailureKind
import com.zzupocket.app.core.WeekSettings
import com.zzupocket.app.data.exam.ExamRepository
import com.zzupocket.app.data.gms.GmsClient
import com.zzupocket.app.data.gms.GmsScheduleGateway
import com.zzupocket.app.data.gms.GmsScheduleMapper
import com.zzupocket.app.data.prefs.UiPrefsStore
import com.zzupocket.app.data.repo.ScheduleRepository
import com.zzupocket.app.domain.AcademicTrack
import com.zzupocket.app.domain.Course
import com.zzupocket.app.domain.GradLesson
import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.PlanKind
import com.zzupocket.app.domain.PlanSpec
import com.zzupocket.app.domain.Semester
import com.zzupocket.app.domain.Session
import com.zzupocket.app.domain.UiPrefs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.time.LocalDate

/**
 * [ScheduleViewModel] 的 VM 层单测。
 *
 * ## 为什么这批测试重要
 *
 * `ScheduleViewModel` 是全仓最大的文件（1,600+ 行），也是此前**唯一一个完全没测试**的
 * 核心 ViewModel。审计（`07-仓库现状审计与改进清单.md`）把它列为 P0-2。
 *
 * 之所以一直没测，是因为构造函数里硬编码了 `AppGraph.authRepository` /
 * `gmsScheduleSource` / `gmsScheduleMapper` / `examRepository` 等单例 —— 纯 JVM 起不来。
 * 本轮把它们改成了可注入的 [SchedulePorts] + [GmsScheduleGateway] + `ExamRepository`，
 * 于是可以在测试调度器上完整跑 `bootstrap` / `detectGradMode` / `loadGmsWeek` 这些状态流转。
 *
 * ## 覆盖重点
 *
 * 1. **失败文案映射**（`noticeForSyncFailure`）——用户看到的唯一「失败解释」，映射错就会做错事；
 * 2. **首屏状态**（`bootstrap`）——未登录不误报、入学年过滤不藏错学期；
 * 3. **学籍分流**（`detectGradMode`）——研究生证据兜底、失败不把研究生打回本科；
 * 4. **研究生课表加载**（`loadGmsWeek` / `useGradSchedule` / `adoptGmsSession`）——
 *    空数据 / 失败 / 成功三种出口，以及「无会话时先弹登录」。
 *
 * 不覆盖：UI 渲染、Room 读写、真实 gms 映射规则（分别由 Compose / androidTest /
 * `GmsScheduleMapperTest` 覆盖）。
 */
class ScheduleViewModelTest : com.zzupocket.app.ViewModelTestBase() {

    private val dispatcher = StandardTestDispatcher()
    private val created = mutableListOf<ScheduleViewModel>()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        created.forEach { runCatching { it.viewModelScope.cancel() } }
        created.clear()
        Dispatchers.resetMain()
    }

    // ── 夹具 ────────────────────────────────────────────────────────

    private class FakePorts(
        var loggedIn: Boolean = true,
        var track: AcademicTrack? = AcademicTrack.UNDERGRAD,
    ) : SchedulePorts {
        override fun isLoggedIn(): Boolean = loggedIn
        override suspend fun requireCasToken(): String = "test-token"
        override suspend fun detectAcademicTrack(token: String): AcademicTrack? = track
    }

    /** 用真实的 [GmsScheduleMapper] 做领域映射，只把「数据源」换成可编程的假输入。 */
    private class FakeGms(
        var session: Boolean = false,
        var loginAccepted: Boolean = false,
        var terms: List<GmsClient.TermDto> = emptyList(),
        var entries: List<GmsClient.WeekEntry> = emptyList(),
        var current: List<GradLesson> = emptyList(),
        var failWith: Throwable? = null,
    ) : GmsScheduleGateway {
        /** 非 null 时 currentWeek() 改为执行它（用来模拟「本周课表接口卡住」）。 */
        var currentWeekBlock: (suspend () -> List<GradLesson>)? = null

        override fun hasSession(): Boolean = session
        override fun onWebViewLogin(cookieHeader: String?): Boolean = loginAccepted
        override suspend fun terms(): List<GmsClient.TermDto> {
            failWith?.let { throw it }
            return terms
        }
        override suspend fun weekEntries(termCode: String): List<GmsClient.WeekEntry> {
            failWith?.let { throw it }
            return entries
        }
        override suspend fun currentWeek(): List<GradLesson> = currentWeekBlock?.invoke() ?: current
        override fun defaultPeriods(): List<Period> = GmsScheduleMapper.defaultPeriods()
        override fun currentWeekGuess(
            termEntries: List<GmsClient.WeekEntry>,
            currentWeekEntries: List<GradLesson>,
        ): Pair<Int?, Boolean> = GmsScheduleMapper.currentWeekGuess(termEntries, currentWeekEntries)
        override fun toSessions(
            entries: List<GmsClient.WeekEntry>,
            periods: List<Period>,
        ): List<Session> = GmsScheduleMapper.toSessions(entries, periods)
        override fun toCourses(sessions: List<Session>): List<Course> =
            GmsScheduleMapper.toCourses(sessions)
        override fun toSemester(
            term: GmsClient.TermDto,
            entries: List<GmsClient.WeekEntry>,
            current: List<GradLesson>,
            today: LocalDate,
            anchoredMonday: LocalDate?,
        ): Semester = GmsScheduleMapper.toSemester(
            term = term,
            entries = entries,
            current = current,
            today = today,
            anchoredMonday = anchoredMonday,
            anchoredWeek = null,
        )
    }

    private fun semester(
        id: Int = 1,
        schoolYear: String = "2025-2026",
        nameZh: String = "2025-2026 第一学期",
        current: Boolean = true,
        startDate: LocalDate? = LocalDate.of(2026, 9, 7),
    ) = Semester(
        id = id,
        nameZh = nameZh,
        schoolYear = schoolYear,
        startDate = startDate,
        endDate = startDate?.plusWeeks(18),
        weekStartOnSunday = false,
        weekIndices = (1..18).toList(),
        isCurrent = current,
    )

    private fun period(index: Int = 1) = Period(
        indexNo = index,
        nameZh = "第$index 节",
        startTime = 800 + (index - 1) * 60,
        endTime = 845 + (index - 1) * 60,
        dayPart = "MORNING",
        segmentIndex = index,
    )

    private fun weekEntry(
        weekIndex: Int = 3,
        weekday: Int = 1,
        period: Int = 1,
        name: String = "示例课程 A",
    ) = GmsClient.WeekEntry(
        weekIndex = weekIndex,
        weekday = weekday,
        period = period,
        courseName = name,
        courseCode = "TEST-001",
        className = null,
        teacher = "示例教师",
        room = "示例楼 A-101",
    )

    private class Fixture(
        val vm: ScheduleViewModel,
        val repo: ScheduleRepository,
        val uiPrefs: UiPrefsStore,
        val gms: FakeGms,
        val ports: FakePorts,
    )

    // 测试夹具的便利构造器：参数全有默认值、只为不同场景组合；不是生产代码，
    // 拆成 builder 反而让每个用例更啰嗦。
    @Suppress("LongParameterList")
    private fun buildVm(
        loggedIn: Boolean = true,
        track: AcademicTrack? = AcademicTrack.UNDERGRAD,
        semesters: List<Semester> = emptyList(),
        prefs: UiPrefs = UiPrefs(),
        gms: FakeGms = FakeGms(),
        hasCourseData: Boolean = true,
        cachedGmsCount: Int = 0,
        lastFetchedAt: Long? = null,
    ): Fixture {
        val repo = mockk<ScheduleRepository>(relaxed = true)
        coEvery { repo.semesters() } returns semesters
        coEvery { repo.lastFetchedAt(any(), any()) } returns (lastFetchedAt ?: System.currentTimeMillis())
        coEvery { repo.hasCourseData(any()) } returns hasCourseData
        coEvery { repo.periods() } returns listOf(period(1), period(2))
        coEvery { repo.sessionsOfSemester(any()) } returns emptyList()
        coEvery { repo.courses(any()) } returns emptyList()
        coEvery { repo.customPlans(any()) } returns emptyList()
        coEvery { repo.conflictDisplayChoices(any()) } returns emptyList()
        coEvery { repo.cachedSessions(any(), any()) } returns emptyList()
        coEvery { repo.cachedSessionCount(any(), any()) } returns cachedGmsCount
        every { repo.resolveCurrentWeek(any(), any()) } returns 1
        coEvery { repo.timetableScope(any(), any()) } returns null

        val uiPrefs = mockk<UiPrefsStore>(relaxed = true)
        every { uiPrefs.flow } returns flowOf(prefs)
        coEvery { uiPrefs.weekSettings(any()) } returns WeekSettings()

        val exams = mockk<ExamRepository>(relaxed = true)
        coEvery { exams.cachedExams() } returns emptyList()
        coEvery { exams.refresh(any()) } returns emptyList()

        val ports = FakePorts(loggedIn = loggedIn, track = track)
        val vm = ScheduleViewModel(
            repo = repo,
            uiPrefs = uiPrefs,
            ports = ports,
            gms = gms,
            examRepository = exams,
        ).also { created += it }
        return Fixture(vm, repo, uiPrefs, gms, ports)
    }

    // ── 1. noticeForSyncFailure：失败文案映射 ──────────────────────

    @Test
    fun `网关认证失败给出可执行的下一步`() {
        val msg = noticeForSyncFailure(AppError.ZeroTrustAuthRequired("need auth"), null)
        assertEquals("学校验证网关要求认证 · 点此重试", msg)
    }

    @Test
    fun `登录失效提示重新登录`() {
        val msg = noticeForSyncFailure(AppError.ReLoginRequired(), null)
        assertEquals("登录已失效 · 重新登录", msg)
    }

    @Test
    fun `网络失败且有旧提示时保留旧提示`() {
        // 旧提示里可能有"显示的是 08:30 的课表"这类信息，不能被一句泛泛的连不上盖掉
        val stale = "显示的是 08:30 的课表 · 点此重试"
        val msg = noticeForSyncFailure(AppError.Network("net"), stale)
        assertEquals(stale, msg)
    }

    @Test
    fun `网络失败且无旧提示时给出重试提示`() {
        assertEquals(
            "暂时连不上教务系统 · 点此重试",
            noticeForSyncFailure(AppError.Network("net"), null),
        )
    }

    @Test
    fun `超时按网络失败处理`() {
        // TimeoutCancellationException 的构造器是 internal，用真实的 withTimeout 生成一个
        val timeout = runCatching {
            kotlinx.coroutines.runBlocking {
                kotlinx.coroutines.withTimeout(1L) { kotlinx.coroutines.delay(50L) }
            }
        }.exceptionOrNull()
        assertTrue("应拿到超时异常", timeout is kotlinx.coroutines.TimeoutCancellationException)
        assertEquals(
            "暂时连不上教务系统 · 点此重试",
            noticeForSyncFailure(timeout!!, null),
        )
    }

    @Test
    fun `其它异常统一归为教务系统异常`() {
        assertEquals(
            "教务系统暂时异常 · 点此重试",
            noticeForSyncFailure(AppError.Server(500, "oops"), null),
        )
        assertEquals(
            "教务系统暂时异常 · 点此重试",
            noticeForSyncFailure(AppError.Parse("bad"), "old notice"),
        )
    }

    // ── 2. bootstrap：首屏状态与入学年过滤 ─────────────────────────

    @Test
    fun `未登录时不触发学期同步且状态不卡在 loading 之前`() = runTest(dispatcher) {
        val f = buildVm(loggedIn = false, semesters = emptyList())
        advanceUntilIdle()

        val s = f.vm.state.value
        assertTrue("首屏必须标记 started", s.started)
        assertFalse("未登录应标记 loggedIn=false", s.loggedIn)
        assertFalse("未登录且没有本地学期时应落到登录入口，不能一直卡在 loading 转圈", s.loading)
        assertNull("未登录不该报错", s.error)
        assertNull("没有学期 → 无选中学期", s.selectedSemester)
    }

    @Test
    fun `已登录且有本地学期时直接渲染课表`() = runTest(dispatcher) {
        val sem = semester(id = 1, schoolYear = "2025-2026")
        val f = buildVm(semesters = listOf(sem))
        advanceUntilIdle()

        val s = f.vm.state.value
        assertEquals(sem, s.selectedSemester)
        assertFalse("有缓存且未过期时不应停在 loading", s.loading)
    }

    @Test
    fun `入学年过滤：更早的学期被隐藏、匹配的保留`() = runTest(dispatcher) {
        val old = semester(id = 1, schoolYear = "2024-2025", nameZh = "2024-2025 第一学期", current = false)
        val new = semester(id = 2, schoolYear = "2025-2026", nameZh = "2025-2026 第一学期", current = true)
        val f = buildVm(semesters = listOf(old, new), prefs = UiPrefs(enrollmentYearOverride = 2025))
        advanceUntilIdle()

        val s = f.vm.state.value
        assertEquals("只应保留 2025 年及以后的学期", listOf(new), s.semesters)
        assertEquals(new, s.selectedSemester)
    }

    // ── 3. detectGradMode：学籍分流 ────────────────────────────────

    @Test
    fun `教务明确返回非本科时切到研究生视图`() = runTest(dispatcher) {
        val f = buildVm(track = AcademicTrack.NOT_UNDERGRAD, gms = FakeGms(session = false))
        advanceUntilIdle()

        assertTrue("应进入研究生模式", f.vm.state.value.gradMode)
    }

    @Test
    fun `探测失败但已有研究生会话时按证据保持研究生视图`() = runTest(dispatcher) {
        // 探测结果是 null（断网/接口异常）→ 不能把研究生打回本科视图
        val f = buildVm(
            track = null,
            gms = FakeGms(
                session = true,
                terms = listOf(GmsClient.TermDto(value = "2025-2026-1", text = "第一学期", selected = true)),
                entries = listOf(weekEntry()),
            ),
        )
        advanceUntilIdle()

        assertTrue("有研究生会话时应判为研究生", f.vm.state.value.gradMode)
    }

    @Test
    fun `探测失败且无会话无缓存时保持本科视图`() = runTest(dispatcher) {
        val f = buildVm(track = null, gms = FakeGms(session = false), cachedGmsCount = 0)
        advanceUntilIdle()

        assertFalse("没有任何研究生证据时不应切到研究生", f.vm.state.value.gradMode)
    }

    // ── 4. 研究生课表加载 ──────────────────────────────────────────

    @Test
    fun `无研究生会话时手动切研究生视图只弹登录框`() = runTest(dispatcher) {
        val f = buildVm(track = AcademicTrack.UNDERGRAD, gms = FakeGms(session = false))
        advanceUntilIdle()

        f.vm.useGradSchedule()
        advanceUntilIdle()

        val s = f.vm.state.value
        assertTrue("应切到研究生视图", s.gradMode)
        assertTrue("没有会话时应弹出登录 WebView", s.gmsDialogOpen)
    }

    @Test
    fun `研究生系统返回空课表时给出明确错误而不是空白`() = runTest(dispatcher) {
        val gms = FakeGms(
            session = true,
            terms = listOf(GmsClient.TermDto(value = "2025-2026-1", text = "第一学期", selected = true)),
            entries = emptyList(),
        )
        val f = buildVm(track = AcademicTrack.UNDERGRAD, gms = gms)
        advanceUntilIdle()

        f.vm.useGradSchedule()
        advanceUntilIdle()

        val s = f.vm.state.value
        assertEquals("研究生系统没有返回本学期课表数据", s.gmsError)
        assertFalse("失败后不能卡在 gmsBusy", s.gmsBusy)
    }

    @Test
    fun `研究生课表成功加载后会话与课程进入状态`() = runTest(dispatcher) {
        val gms = FakeGms(
            session = true,
            terms = listOf(GmsClient.TermDto(value = "2025-2026-1", text = "第一学期", selected = true)),
            entries = listOf(weekEntry(weekIndex = 3)),
        )
        val f = buildVm(track = AcademicTrack.UNDERGRAD, gms = gms)
        advanceUntilIdle()

        f.vm.useGradSchedule()
        advanceUntilIdle()

        val s = f.vm.state.value
        assertNull("成功时不应留有 gmsError：${s.gmsError}", s.gmsError)
        assertFalse("成功后不能卡在 gmsBusy", s.gmsBusy)
        assertTrue("课表应写入 gmsSessions", s.gmsSessions.isNotEmpty())
        assertNotNull("应生成研究生学期", s.gmsSemester)
        assertEquals("2025-2026-1", s.gmsTermValue)
    }

    @Test
    fun `研究生拉取失败且无缓存时报出可读错误`() = runTest(dispatcher) {
        val gms = FakeGms(
            session = true,
            failWith = AppError.Network("研究生系统连不上"),
        )
        val f = buildVm(track = AcademicTrack.UNDERGRAD, gms = gms)
        advanceUntilIdle()

        f.vm.useGradSchedule()
        advanceUntilIdle()

        val s = f.vm.state.value
        assertNotNull("无缓存时应把失败原因摆出来", s.gmsError)
        assertTrue("错误文案不能为空", s.gmsError!!.isNotBlank())
        assertFalse("失败后不能卡在 gmsBusy", s.gmsBusy)
        val failure = s.gmsFailure
        assertNotNull("研究生硬失败也要有统一失败呈现", failure)
        assertEquals(FailureKind.CAMPUS_NETWORK_REQUIRED, failure!!.kind)
        assertEquals(FailureAction.OPEN_WIFI_SETTINGS, failure.action)
        assertEquals("打开 Wi-Fi 设置", failure.actionLabel)
        assertTrue("下一步要能指导切到校园网后重试", failure.whatToDo.contains("重试"))
        assertNull("无缓存时没有数据截至时间", failure.dataAsOf)
    }

    @Test
    fun `本科有缓存时切研究生首次加载失败不能用本科缓存时间当研究生数据截至`() = runTest(dispatcher) {
        // 回归：旧写法 dataAsOf = _state.value.dataFetchedAt 在「本科有缓存 → 切研究生 → 首次加载失败」
        // 时会拿到本科课表的缓存时间，失败卡把它当成研究生课表的「数据截至」。
        val tsEas = 1_766_000_000_000L
        val gms = FakeGms(session = true, failWith = AppError.Network("研究生系统连不上"))
        val f = buildVm(semesters = listOf(semester(id = 1)), lastFetchedAt = tsEas, gms = gms)
        advanceUntilIdle()
        assertEquals("先有本科课表缓存时间", tsEas, f.vm.state.value.dataFetchedAt)

        f.vm.useGradSchedule()
        advanceUntilIdle()

        val s = f.vm.state.value
        assertTrue("没有研究生课表缓存", s.gmsSessions.isEmpty())
        val failure = s.gmsFailure
        assertNotNull("研究生首次加载失败要有失败呈现", failure)
        assertNull(
            "没有研究生缓存时不能显示数据截至，更不能把本科缓存时间当研究生数据截至",
            failure!!.dataAsOf,
        )
    }

    @Test
    fun `adoptGmsSession 网关拒绝时给出明确提示`() = runTest(dispatcher) {
        val gms = FakeGms(session = false, loginAccepted = false)
        val f = buildVm(track = AcademicTrack.UNDERGRAD, gms = gms)
        advanceUntilIdle()

        f.vm.adoptGmsSession()
        advanceUntilIdle()

        val s = f.vm.state.value
        assertTrue(
            "应提示没拿到会话，实际：${s.gmsError}",
            s.gmsError?.contains("没拿到研究生系统的登录会话") == true,
        )
        assertFalse("失败后不能卡在 gmsBusy", s.gmsBusy)
        val failure = s.gmsFailure
        assertNotNull("没拿到会话也应给出统一失败呈现", failure)
        assertEquals(FailureKind.RELOGIN_REQUIRED, failure!!.kind)
        assertEquals(FailureAction.RELOGIN, failure.action)
        assertEquals("重新登录研究生系统", failure.actionLabel)
    }

    // ── 5. P1-1：失败卡不能在有缓存时谎称「没有缓存」 ───────────────

    @Test
    fun `保存补录失败且已有课表缓存时失败卡带数据截至`() = runTest(dispatcher) {
        val ts = 1_766_000_000_000L
        val f = buildVm(semesters = listOf(semester(id = 1)), lastFetchedAt = ts)
        advanceUntilIdle()
        assertEquals("先有课表缓存时间", ts, f.vm.state.value.dataFetchedAt)

        coEvery { f.repo.planConflicts(any(), any()) } returns emptyList()
        coEvery { f.repo.savePlan(any()) } throws IOException("save boom")
        val spec = PlanSpec(
            semesterId = 1,
            name = "示例补录",
            weekday = 1,
            startUnit = 1,
            endUnit = 2,
            weeks = listOf(1, 2),
            kind = PlanKind.EVENT,
        )
        f.vm.savePlan(spec)
        advanceUntilIdle()

        val failure = f.vm.state.value.failure
        assertNotNull("保存补录失败要有失败卡", failure)
        assertEquals("有缓存时兜底失败必须带数据截至", ts, failure!!.dataAsOf)
        assertTrue("数据页仍显示数据截至行", failure.showDataAsOf)
        assertEquals(FailureKind.CAMPUS_NETWORK_REQUIRED, failure.kind)
    }

    @Test
    fun `删除补录失败且已有课表缓存时失败卡带数据截至`() = runTest(dispatcher) {
        val ts = 1_766_000_000_000L
        val f = buildVm(semesters = listOf(semester(id = 1)), lastFetchedAt = ts)
        advanceUntilIdle()
        coEvery { f.repo.deletePlan(any(), any()) } throws IOException("delete boom")

        f.vm.deletePlan("PLAN-1")
        advanceUntilIdle()

        val failure = f.vm.state.value.failure
        assertNotNull("删除补录失败要有失败卡", failure)
        assertEquals("有缓存时兜底失败必须带数据截至", ts, failure!!.dataAsOf)
        assertTrue(failure.showDataAsOf)
    }

    @Test
    fun `未登录点刷新且已有课表缓存时失败卡带数据截至`() = runTest(dispatcher) {
        val ts = 1_766_000_000_000L
        val f = buildVm(loggedIn = false, semesters = listOf(semester(id = 1)), lastFetchedAt = ts)
        advanceUntilIdle()
        assertEquals("未登录也应先渲染本地课表缓存", ts, f.vm.state.value.dataFetchedAt)

        f.vm.refresh()
        advanceUntilIdle()

        val failure = f.vm.state.value.failure
        assertNotNull("未登录点刷新要给出失败卡", failure)
        assertEquals(FailureKind.RELOGIN_REQUIRED, failure!!.kind)
        assertEquals(FailureAction.RELOGIN, failure.action)
        assertEquals("已有课表缓存时不能显示「当前没有缓存数据」", ts, failure.dataAsOf)
        assertTrue("数据页仍显示数据截至行", failure.showDataAsOf)
    }

    // ── 5. 取消 / 超时语义（cancellation debt 回归）────────────────────

    @Test
    fun `研究生本周课表接口卡住时整体超时仍然生效并给出超时提示`() = runTest(dispatcher) {
        // 非取消路径行为保持：本周课表接口卡住时，30s 超时仍给出原来的超时提示/失败呈现，
        // 不卡 gmsBusy/refreshing。（事实前提：kotlinx-coroutines 1.9.0 的 withTimeout 在块内
        // 吞掉取消后仍会抛 TimeoutCancellationException，所以这条在旧实现上也成立；
        // 留着是防止改用 runCatchingWithTimeout 后把超时文案与状态收尾改坏。）
        val gms = FakeGms(
            session = true,
            terms = listOf(GmsClient.TermDto(value = "2025-2026-1", text = "第一学期", selected = true)),
            entries = listOf(weekEntry(weekIndex = 3)),
        )
        gms.currentWeekBlock = { awaitCancellation() }
        val f = buildVm(track = AcademicTrack.UNDERGRAD, gms = gms)
        advanceUntilIdle()

        f.vm.useGradSchedule()
        advanceTimeBy(30_001L)
        advanceUntilIdle()

        val s = f.vm.state.value
        assertEquals(
            "研究生系统 30 秒内没有响应，请检查网络后重试",
            s.gmsError,
        )
        assertNotNull("超时应给出统一失败呈现", s.gmsFailure)
        assertFalse("超时后不能卡在 gmsBusy", s.gmsBusy)
        assertFalse("超时后不能卡在 refreshing", s.refreshing)
        assertTrue("超时不应把课表当成功写进状态", s.gmsSessions.isEmpty())
        assertTrue("超时不应写入学期标识", s.gmsTermValue.isNullOrBlank())
    }

    @Test
    fun `研究生加载在读缓存时被取消不能继续写 gmsBusy 等状态`() = runTest(dispatcher) {
        // 回归：旧实现 `runCatching { repo.cachedSessions(...) }.getOrDefault(emptyList())`
        // 会把取消吞成「没有缓存」，接着照常写 gmsBusy=true / refreshing=true；
        // 若后续请求又被取消，界面就停在「一直在刷新」。
        val gms = FakeGms(
            session = true,
            terms = listOf(GmsClient.TermDto(value = "2025-2026-1", text = "第一学期", selected = true)),
            entries = listOf(weekEntry(weekIndex = 3)),
        )
        val f = buildVm(track = AcademicTrack.UNDERGRAD, gms = gms)
        advanceUntilIdle()
        coEvery { f.repo.cachedSessions(any(), any()) } coAnswers { awaitCancellation() }

        f.vm.useGradSchedule()
        advanceTimeBy(100L) // 已进入 cachedSessions() 挂起
        f.vm.viewModelScope.cancel()
        advanceUntilIdle()

        val s = f.vm.state.value
        assertFalse("取消后不应把 gmsBusy 写成 true", s.gmsBusy)
        assertFalse("取消后不应把 refreshing 写成 true", s.refreshing)
        assertNull("取消不是失败，不能写 gmsFailure", s.gmsFailure)
        assertNull("取消不是失败，不能写 gmsError", s.gmsError)
        assertTrue("取消后不应把课表当成功写进状态", s.gmsSessions.isEmpty())
    }

    @Test
    fun `课表 bootstrap 在学期同步中被取消时不能把取消写成失败`() = runTest(dispatcher) {
        // 回归：旧实现 runCatching { repo.refreshSemesters() } 吞掉取消后，
        // 把异常当「学期列表刷新失败」写入 failure（取消被展示成「出了点意外」失败卡）；
        // 外层 catch (e: Throwable) 同样会把取消误收成失败。
        val f = buildVm(loggedIn = true, semesters = emptyList())
        coEvery { f.repo.refreshSemesters() } coAnswers { awaitCancellation() }
        // 让 init 的 bootstrap 走到 refreshSemesters 并挂起
        advanceTimeBy(1_000L)
        f.vm.viewModelScope.cancel()
        advanceUntilIdle()

        val s = f.vm.state.value
        assertNull("取消不是失败，不能写 failure", s.failure)
        assertNull("取消不是失败，不能写 error", s.error)
    }
}
