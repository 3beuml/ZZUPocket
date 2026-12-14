package com.zzupocket.app.ui.today

import androidx.lifecycle.viewModelScope
import com.zzupocket.app.data.prefs.UiPrefsStore
import com.zzupocket.app.data.repo.ElectricityRepository
import com.zzupocket.app.domain.RoomCatalogData
import com.zzupocket.app.domain.UiPrefs
import com.zzupocket.app.ui.campus.ElectricityPorts
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [TodayViewModel] 的单测。
 *
 * 首页「今天」要在一屏里同时给出课程、学习记录、电量与卡余额，所以这里盯的是
 * 「没有数据时不要给出假信息」：没设房间号时不该排出一堆 0 的柱子。
 *
 * ## 关于 VM 清理（踩过的坑）
 *
 * ViewModel 的 `viewModelScope` 属于全局状态，用例结束时必须 cancel，否则残留协程
 * 会把异常带进下一个用例、报成 `UncaughtExceptionsBeforeTest`（指向无辜的测试）。
 *
 * 但**不能在用例体内 cancel**：`cancel()` 自己抛 CancellationException，
 * runTest 会把它记成未捕获异常。所以统一记在 [created] 里，到 [tearDown] 处理。
 */
class TodayViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val created = mutableListOf<TodayViewModel>()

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

    private fun makeVm(
        repo: ElectricityRepository,
        ports: ElectricityPorts,
    ): TodayViewModel = TodayViewModel(
        repo = repo,
        uiPrefsProvider = { uiPrefs() },
        ports = ports,
    ).also { created += it }

    private fun ports(loggedIn: Boolean = true) = object : ElectricityPorts {
        override fun isLoggedIn(): Boolean = loggedIn
        override suspend fun loadRoomCatalog(): RoomCatalogData = RoomCatalogData()
        override suspend fun roomLabel(roomId: String?): String? =
            roomId?.takeIf { it.isNotBlank() }?.let { "松园 2 号楼 $it" }
    }

    private fun uiPrefs() = mockk<UiPrefsStore>(relaxed = true).also {
        every { it.flow } returns flowOf(UiPrefs())
    }

    private fun repo(rooms: Pair<String, String> = "" to ""): ElectricityRepository {
        val r = mockk<ElectricityRepository>(relaxed = true)
        coEvery { r.effectiveRooms() } returns rooms
        coEvery { r.latest(any(), any()) } returns null
        coEvery { r.readingsSince(any(), any(), any()) } returns emptyList()
        return r
    }

    @Test
    fun `未登录时 state 标记未登录且不卡 loading`() = runTest(dispatcher) {
        val vm = makeVm(repo(rooms = "302" to "3021"), ports(loggedIn = false))
        advanceUntilIdle()

        assertFalse("首页不该卡在 loading", vm.state.value.loading)
        assertEquals(false, vm.state.value.loggedIn)
    }

    @Test
    fun `已登录时标记登录态`() = runTest(dispatcher) {
        val vm = makeVm(repo(rooms = "302" to "3021"), ports(loggedIn = true))
        advanceUntilIdle()

        assertEquals(true, vm.state.value.loggedIn)
        assertFalse(vm.state.value.loading)
    }

    @Test
    fun `没有房间号时趋势为空而不是一堆零`() = runTest(dispatcher) {
        val vm = makeVm(repo(rooms = "" to ""), ports())
        advanceUntilIdle()

        // 没房间号时显示 7 天全 0 是假信息；应当明确为空
        assertTrue("没房间号时不该有趋势柱子", vm.state.value.trend.isEmpty())
    }

    @Test
    fun `有房间号时即使没有采样也给出完整七天结构`() = runTest(dispatcher) {
        val vm = makeVm(repo(rooms = "302" to "3021"), ports())
        advanceUntilIdle()

        // 断网/新装用户没有采样：柱子仍应排满 7 天（值为 0），而不是空图
        assertEquals("应排出 7 天趋势", 7, vm.state.value.trend.size)
    }

    @Test
    fun `房间提示来自 ports 的可读名`() = runTest(dispatcher) {
        val vm = makeVm(repo(rooms = "302" to "3021"), ports())
        advanceUntilIdle()

        assertTrue(
            "房间提示应是可读名，实际：${vm.state.value.roomHint}",
            vm.state.value.roomHint.contains("松园 2 号楼"),
        )
    }
}
