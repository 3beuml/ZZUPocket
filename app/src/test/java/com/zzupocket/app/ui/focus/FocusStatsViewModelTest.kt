package com.zzupocket.app.ui.focus

import com.zzupocket.app.data.repo.FocusRepository
import com.zzupocket.app.domain.FocusRecord
import com.zzupocket.app.domain.FocusTag
import com.zzupocket.app.domain.Phase
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * [FocusStatsViewModel] 的纯 JVM 单测。
 *
 * 这个 VM 是「薄数据源」：只把仓库的记录与标签表转成 StateFlow，汇总交给纯函数
 * [com.zzupocket.app.domain.FocusStats]。因此这里验证**取数口径**，不验证统计公式
 * （公式在 FocusStatsTest 里）。
 *
 * 注意：`stateIn(WhileSubscribed)` 在测试里要用 `first()` 主动订阅一次取值，
 * 不能 `collect` 然后 return —— 那会留下永不结束的协程，runTest 会报 UncompletedCoroutinesError。
 */
class FocusStatsViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun record(id: Long, day: LocalDate) = FocusRecord(
        id = id,
        tagId = null,
        tagName = "示例课程 A",
        phase = Phase.FOCUS,
        startedAt = day.atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
        endedAt = day.atTime(9, 25).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
        actualSeconds = 1500,
        completed = true,
    )

    @Test
    fun `records 从仓库原样透传`() = runTest(dispatcher) {
        val day = LocalDate.now().minusDays(1)
        val list = listOf(record(1L, day), record(2L, day))
        val repo = mockk<FocusRepository>(relaxed = true)
        every { repo.observeRecords(any()) } returns flowOf(list)
        every { repo.observeTags() } returns flowOf(emptyList())

        val vm = FocusStatsViewModel(focusRepository = repo)
        // WhileSubscribed + StandardTestDispatcher：先启动订阅，再推进调度器让上游数据流转进来，
        // 否则 first() 只会拿到 stateIn 的初始值 emptyList。
        val job = launch { vm.records.collect {} }
        advanceUntilIdle()

        val values = vm.records.value
        assertEquals(2, values.size)
        assertEquals(list.map { it.id }, values.map { it.id })
        job.cancel()
    }

    @Test
    fun `tags 从仓库原样透传`() = runTest(dispatcher) {
        val tags = listOf(FocusTag(id = 1L, name = "数学"))
        val repo = mockk<FocusRepository>(relaxed = true)
        every { repo.observeRecords(any()) } returns flowOf(emptyList())
        every { repo.observeTags() } returns flowOf(tags)

        val vm = FocusStatsViewModel(focusRepository = repo)
        val job = launch { vm.tags.collect {} }
        advanceUntilIdle()

        val values = vm.tags.value
        assertEquals(1, values.size)
        assertEquals("数学", values.first().name)
        job.cancel()
    }

    /**
     * 查询下界是「今天往前 400 天」——统计页支持年视图，窗口必须够宽。
     * 这条防止将来重构把窗口改小，导致年统计静默缺数据。
     */
    @Test
    fun `查询窗口覆盖 400 天以上`() = runTest(dispatcher) {
        val sinceSlot = slot<Long>()
        val repo = mockk<FocusRepository>(relaxed = true)
        every { repo.observeRecords(capture(sinceSlot)) } returns flowOf(emptyList())
        every { repo.observeTags() } returns flowOf(emptyList())

        FocusStatsViewModel(focusRepository = repo).records.first()

        val cutoff = Instant.ofEpochMilli(sinceSlot.captured).atZone(ZoneId.systemDefault()).toLocalDate()
        val daysBack = ChronoUnit.DAYS.between(cutoff, LocalDate.now())
        assertTrue("统计窗口应覆盖 400 天，实际 $daysBack 天", daysBack >= 399)
    }
}
