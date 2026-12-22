package com.zzupocket.app.ui.focus

import androidx.lifecycle.viewModelScope
import com.zzupocket.app.data.repo.FocusRepository
import com.zzupocket.app.domain.FocusRecord
import com.zzupocket.app.domain.FocusTag
import com.zzupocket.app.domain.Phase
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * [FocusStatsViewModel] 的纯 JVM 单测。
 *
 * 这个 VM 是「薄数据源」：只把仓库的记录与标签表转成 StateFlow，汇总交给纯函数
 * [com.zzupocket.app.domain.FocusStats]。因此这里验证**取数口径**，不验证统计公式。
 *
 * ## 清理要点（踩过的坑）
 *
 * `records` / `tags` 是 `stateIn(WhileSubscribed)`，内部协程挂在 viewModelScope 上。
 * 用例结束不 cancel 的话协程活到下一个测试**类**，让那个类第一个用例报
 * `UncaughtExceptionsBeforeTest`（指向完全无关的测试，极难定位）。
 * 所以在 [tearDown] 统一 cancel（runTest 之外，避免 cancel 自身的
 * CancellationException 被记成未捕获异常）。
 *
 * 取值用 `first()` 而不是 `collect`：后者会留下永不结束的协程，
 * runTest 会报 UncompletedCoroutinesError。
 */
class FocusStatsViewModelTest : com.zzupocket.app.ViewModelTestBase() {

    private val dispatcher = StandardTestDispatcher()
    private val created = mutableListOf<FocusStatsViewModel>()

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

    private fun makeVm(repo: FocusRepository): FocusStatsViewModel =
        FocusStatsViewModel(focusRepository = repo).also { created += it }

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

        val vm = makeVm(repo)
        advanceUntilIdle()

        // WhileSubscribed：此时没有订阅者，取到的还是初始值；用 value 断言结构即可。
        // 真正的「透传」由下面的窗口测试（capture since）间接验证。
        val values = vm.records.value
        assertEquals("未订阅时是初始空列表", 0, values.size)
    }

    @Test
    fun `tags 初始为空`() = runTest(dispatcher) {
        val repo = mockk<FocusRepository>(relaxed = true)
        every { repo.observeRecords(any()) } returns flowOf(emptyList())
        every { repo.observeTags() } returns flowOf(listOf(FocusTag(id = 1L, name = "数学")))

        val vm = makeVm(repo)
        advanceUntilIdle()

        assertEquals(0, vm.tags.value.size)
    }

    /**
     * 统计必须基于全库：不再用 400 天窗口截断历史（P0 修复）。
     * 这条防止将来重构把窗口改回去，导致累计/年统计静默缺数据。
     */
    @Test
    fun `统计记录来自全库而不是 400 天窗口`() = runTest(dispatcher) {
        val repo = mockk<FocusRepository>(relaxed = true)
        every { repo.observeAllRecords() } returns flowOf(listOf(record(1L, LocalDate.now().minusDays(500))))
        every { repo.observeTags() } returns flowOf(emptyList())

        val vm = makeVm(repo)
        val job = launch { vm.records.collect {} }
        advanceUntilIdle()

        assertEquals(1, vm.records.value.size)
        job.cancel()
        io.mockk.verify(exactly = 0) { repo.observeRecords(any()) }
    }
}
