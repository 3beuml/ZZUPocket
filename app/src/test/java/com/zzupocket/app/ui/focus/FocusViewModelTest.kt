package com.zzupocket.app.ui.focus

import com.zzupocket.app.data.prefs.FocusPrefsStore
import kotlinx.coroutines.cancel
import androidx.lifecycle.viewModelScope
import com.zzupocket.app.data.repo.FocusRepository
import com.zzupocket.app.data.repo.ScheduleRepository
import com.zzupocket.app.domain.FocusPrefs
import com.zzupocket.app.focus.PomodoroEngine
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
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

/**
 * [FocusViewModel] 的单测。
 *
 * 计时本身由 [PomodoroEngine] 负责，所以这里只测 ViewModel 自己的职责：
 *  1. **init 时种默认标签**（首次进来要有「听课/自习/背单词/写代码」四个可选科目）；
 *  2. **默认科目沿用上次用的**，没有历史时落到「自习」；
 *  3. 选择/取消选择科目的行为。
 *
 * 这几条都是「第一次打开学习记录」时的体验，之前完全靠人肉验证。
 */
class FocusViewModelTest : com.zzupocket.app.ViewModelTestBase() {

    private val dispatcher = StandardTestDispatcher()

    /** 所有被创建的 VM（tearDown 里统一 cancel，避免协程泄漏到下一个测试类） */
    private val created = mutableListOf<FocusViewModel>()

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

    /**
     * 构造被测 VM。
     *
     * `state` 是 6 个流 combine 出来的，任何一个没值都不会 emit，
     * 所以 engine.state / observeTags / observeCourseNames 全要 stub。
     */
    private fun makeVm(
        lastTagName: String = "",
    ): FocusViewModel {
        val engine = mockk<PomodoroEngine>(relaxed = true)
        every { engine.state } returns kotlinx.coroutines.flow.MutableStateFlow(
            com.zzupocket.app.focus.TimerUi(),
        )

        val prefsStore = mockk<FocusPrefsStore>(relaxed = true)
        val prefs = FocusPrefs(lastTagName = lastTagName)
        coEvery { prefsStore.current() } returns prefs
        every { prefsStore.flow } returns flowOf(prefs)
        every { prefsStore.countdownsFlow } returns flowOf(emptyList())
        every { prefsStore.countdownsEnabledFlow } returns flowOf(false)

        val repo = mockk<FocusRepository>(relaxed = true)
        coEvery { repo.ensureDefaultTags() } returns emptyList()
        coEvery { repo.tags() } returns emptyList()
        every { repo.observeTags() } returns flowOf(emptyList())
        every { repo.observeRecords(any()) } returns flowOf(emptyList())

        val scheduleRepo = mockk<ScheduleRepository>(relaxed = true)
        coEvery { scheduleRepo.currentSemester() } returns null
        every { scheduleRepo.observeCourseNames() } returns flowOf(emptyList())

        return FocusViewModel(engine, prefsStore, repo, scheduleRepo).also { created += it }
    }

    @Test
    fun `init 会种默认标签`() = runTest(dispatcher) {
        val engine = mockk<PomodoroEngine>(relaxed = true)
        val prefsStore = mockk<FocusPrefsStore>(relaxed = true)
        coEvery { prefsStore.current() } returns FocusPrefs()
        every { prefsStore.flow } returns flowOf(FocusPrefs())

        val repo = mockk<FocusRepository>(relaxed = true)
        coEvery { repo.ensureDefaultTags() } returns emptyList()

        val scheduleRepo = mockk<ScheduleRepository>(relaxed = true)
        coEvery { scheduleRepo.currentSemester() } returns null

        FocusViewModel(engine, prefsStore, repo, scheduleRepo)
        advanceUntilIdle()

        // 第一次进学习记录，四个默认科目必须先种好，否则用户看到的是空列表
        coVerify { repo.ensureDefaultTags() }
    }

    @Test
    fun `默认科目沿用上次使用的标签`() = runTest(dispatcher) {
        val vm = makeVm(lastTagName = "背单词")
        // state 用 WhileSubscribed：必须先有订阅者，combine 才会跑起来把 tagName 灌进去
        val job = launch { vm.state.collect {} }
        advanceUntilIdle()

        // 省一次点击：上次记的是背单词，这次打开还是它
        assertEquals("背单词", vm.state.value.tagName)
        job.cancel()
    }

    @Test
    fun `没有历史标签时默认落到自习`() = runTest(dispatcher) {
        val vm = makeVm(lastTagName = "")
        val job = launch { vm.state.collect {} }
        advanceUntilIdle()

        // 一开始就是「未分类」还得手动改一次，用户反馈过这个问题
        assertEquals(DEFAULT_SUBJECT, vm.state.value.tagName)
        job.cancel()
    }

    @Test
    fun `上次标签是空白串时也落到默认值`() = runTest(dispatcher) {
        val vm = makeVm(lastTagName = "   ")
        val job = launch { vm.state.collect {} }
        advanceUntilIdle()

        assertEquals(DEFAULT_SUBJECT, vm.state.value.tagName)
        job.cancel()
    }

    @Test
    fun `选择标签会更新选中项`() = runTest(dispatcher) {
        val vm = makeVm()
        val job = launch { vm.state.collect {} }
        advanceUntilIdle()

        vm.selectTag("写代码")
        advanceUntilIdle()
        assertEquals("写代码", vm.state.value.tagName)
        job.cancel()
    }

    @Test
    fun `再次点击同一个标签会取消选择`() = runTest(dispatcher) {
        val vm = makeVm(lastTagName = "听课")
        val job = launch { vm.state.collect {} }
        advanceUntilIdle()
        assertEquals("听课", vm.state.value.tagName)

        vm.toggleTag("听课")
        advanceUntilIdle()
        assertEquals("", vm.state.value.tagName)
        job.cancel()
    }
}
