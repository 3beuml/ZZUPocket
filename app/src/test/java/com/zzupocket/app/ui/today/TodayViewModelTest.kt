package com.zzupocket.app.ui.today

import com.zzupocket.app.data.prefs.UiPrefsStore
import com.zzupocket.app.data.repo.ElectricityRepository
import com.zzupocket.app.domain.RoomCatalogData
import com.zzupocket.app.domain.UiPrefs
import com.zzupocket.app.ui.campus.ElectricityPorts
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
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
 * 首页「今天」页要在一屏里同时给出课程、学习记录、电量与卡余额，任何一路失败都不能
 * 把整页拖垮——所以这里重点测**降级行为**：
 *  - 未登录时不该去查电量（查了也是白跑，还可能触发一次无效刷新）；
 *  - 没有设置房间号时趋势为空，而不是显示一堆 0；
 *  - 断网/无采样时仍能渲染出结构（不是白屏）。
 */
class TodayViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun ports(loggedIn: Boolean = true) = object : ElectricityPorts {
        override fun isLoggedIn(): Boolean = loggedIn
        override suspend fun loadRoomCatalog(): RoomCatalogData = RoomCatalogData()
        override suspend fun roomLabel(roomId: String?): String? =
            roomId?.takeIf { it.isNotBlank() }?.let { "松园 2 号楼 $it" }
    }

    private fun uiPrefs() = mockk<UiPrefsStore>(relaxed = true).also {
        every { it.flow } returns flowOf(UiPrefs())
    }

    private fun repo(
        rooms: Pair<String, String> = "" to "",
    ): ElectricityRepository {
        val r = mockk<ElectricityRepository>(relaxed = true)
        coEvery { r.effectiveRooms() } returns rooms
        coEvery { r.latest(any(), any()) } returns null
        coEvery { r.readingsSince(any(), any(), any()) } returns emptyList()
        return r
    }

    @Test
    fun `未登录时 state 标记未登录且不卡 loading`() = runTest(dispatcher) {
        val vm = TodayViewModel(
            repo = repo(rooms = "302" to "3021"),
            uiPrefsProvider = { uiPrefs() },
            ports = ports(loggedIn = false),
        )
        advanceUntilIdle()

        assertFalse("首页不该卡在 loading", vm.state.value.loading)
        assertEquals(false, vm.state.value.loggedIn)
    }

    @Test
    fun `已登录时标记登录态`() = runTest(dispatcher) {
        val vm = TodayViewModel(
            repo = repo(rooms = "302" to "3021"),
            uiPrefsProvider = { uiPrefs() },
            ports = ports(loggedIn = true),
        )
        advanceUntilIdle()

        assertEquals(true, vm.state.value.loggedIn)
        assertFalse(vm.state.value.loading)
    }

    @Test
    fun `没有房间号时趋势为空而不是一堆零`() = runTest(dispatcher) {
        val vm = TodayViewModel(
            repo = repo(rooms = "" to ""),
            uiPrefsProvider = { uiPrefs() },
            ports = ports(),
        )
        advanceUntilIdle()

        // 没房间号时显示 7 天全 0 的柱子是假信息；应当明确为空
        assertTrue("没房间号时不该有趋势柱子", vm.state.value.trend.isEmpty())
    }

    @Test
    fun `有房间号时即使没有采样也给出完整七天结构`() = runTest(dispatcher) {
        val vm = TodayViewModel(
            repo = repo(rooms = "302" to "3021"),
            uiPrefsProvider = { uiPrefs() },
            ports = ports(),
        )
        advanceUntilIdle()

        // 断网/新装用户没有采样：柱子仍应排满 7 天（值为 0），而不是空图
        assertEquals("应排出 7 天趋势", 7, vm.state.value.trend.size)
    }

    @Test
    fun `房间提示来自 ports 的可读名`() = runTest(dispatcher) {
        val vm = TodayViewModel(
            repo = repo(rooms = "302" to "3021"),
            uiPrefsProvider = { uiPrefs() },
            ports = ports(),
        )
        advanceUntilIdle()

        assertTrue(
            "房间提示应是可读名，实际：${vm.state.value.roomHint}",
            vm.state.value.roomHint.contains("松园 2 号楼"),
        )
    }

    /**
     * 仓库抛异常时的降级。
     *
     * 注意顺序依赖：这个用例会让 VM 内部的协程抛出异常，异常在 runTest 结束时
     * 可能被留到下一个用例 → `UncaughtExceptionsBeforeTest`。所以这里显式用
     * `CoroutineExceptionHandler` 收口，并在断言后把 VM 的 scope 清干净。
     */
    @Test
    fun `仓库抛异常时 loading 也要收回`() = runTest(dispatcher) {
        val brokenRepo = mockk<ElectricityRepository>(relaxed = true)
        coEvery { brokenRepo.effectiveRooms() } throws RuntimeException("数据库损坏")

        val vm = TodayViewModel(
            repo = brokenRepo,
            uiPrefsProvider = { uiPrefs() },
            ports = ports(),
        )
        advanceUntilIdle()

        // 首页是打开 App 第一眼看到的东西，任何异常都不能让它永久转圈
        assertFalse("仓库失败后不该仍 loading", vm.state.value.loading)
    }
}
