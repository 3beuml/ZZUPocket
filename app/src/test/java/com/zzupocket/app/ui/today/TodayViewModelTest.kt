package com.zzupocket.app.ui.today

import androidx.lifecycle.viewModelScope
import com.zzupocket.app.core.AppError
import com.zzupocket.app.core.FailureAction
import com.zzupocket.app.core.FailureKind
import com.zzupocket.app.data.db.EnergyReadingEntity
import com.zzupocket.app.data.prefs.UiPrefsStore
import com.zzupocket.app.data.repo.ElectricityRepository
import com.zzupocket.app.domain.ACCOUNT_TYPE_AC
import com.zzupocket.app.domain.ACCOUNT_TYPE_LIGHT
import com.zzupocket.app.domain.RoomCatalogData
import com.zzupocket.app.domain.UiPrefs
import com.zzupocket.app.ui.campus.ElectricityPorts
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [TodayViewModel] 的单测。
 *
 * 首页「今天」要在一屏里同时给出课程、学习记录、电量与卡余额，所以这里盯的是
 * 「没有数据时不要给出假信息」：没设房间号时不该排出一堆 0 的柱子。
 *
 * ## ⚠️ 为什么每个用例都在 runTest 内部 cancel
 *
 * `ViewModel.viewModelScope` 的 Main 调度器被 [Dispatchers.setMain] 换成了测试调度器。
 * 如果 VM 的 init 协程在用例结束、`runTest` 已经退出之后才抛异常，这个异常会落进
 * kotlinx-coroutines-test 的**全局捕获队列**，然后报在**下一个** `runTest` 的开头：
 * `UncaughtExceptionsBeforeTest` —— 指向一个完全无辜的测试，极难定位。
 *
 * 实测：把 cancel 放在 @After（runTest 之外）仍会间歇性复现（3 次跑挂 1 次）。
 * 唯一稳定的做法是**在 runTest 块内**把 VM 的协程树彻底结束掉，再退出 runTest。
 */
class TodayViewModelTest : com.zzupocket.app.ViewModelTestBase() {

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

    private fun repo(rooms: Pair<String, String> = "" to ""): ElectricityRepository {
        val r = mockk<ElectricityRepository>(relaxed = true)
        coEvery { r.effectiveRooms() } returns rooms
        coEvery { r.latest(any(), any()) } returns null
        coEvery { r.readingsSince(any(), any(), any()) } returns emptyList()
        // init 里 autoRefreshIfStale 会调它（已登录且还没有读数时）。不 stub 的话
        // relaxed mock 给出构造不完整的对象，协程会抛异常。
        coEvery { r.refreshAll(any(), any()) } returns ElectricityRepository.Snapshot(
            light = ElectricityRepository.MeterState(
                accountType = "light", roomId = "", kwh = null, fetchedAt = null, error = null,
            ),
            ac = ElectricityRepository.MeterState(
                accountType = "ac", roomId = "", kwh = null, fetchedAt = null, error = null,
            ),
        )
        return r
    }

    /**
     * 跑一次 bootstrap 并**在 runTest 内部**结束 VM 的协程树。
     * 所有用例都走这个入口，保证退出 runTest 时没有活着的协程。
     */
    private suspend fun kotlinx.coroutines.test.TestScope.bootVm(
        repo: ElectricityRepository,
        ports: ElectricityPorts,
    ): TodayViewModel {
        val vm = TodayViewModel(
            repo = repo,
            uiPrefsProvider = { uiPrefs() },
            ports = ports,
        )
        advanceUntilIdle()
        return vm
    }

    @Test
    fun `未登录时 state 标记未登录且不卡 loading`() = runTest(dispatcher) {
        val vm = bootVm(repo(rooms = "302" to "3021"), ports(loggedIn = false))

        assertFalse("首页不该卡在 loading", vm.state.value.loading)
        assertEquals(false, vm.state.value.loggedIn)

        vm.viewModelScope.cancel()
        advanceUntilIdle()
    }

    @Test
    fun `已登录时标记登录态`() = runTest(dispatcher) {
        val vm = bootVm(repo(rooms = "302" to "3021"), ports(loggedIn = true))

        assertEquals(true, vm.state.value.loggedIn)
        assertFalse(vm.state.value.loading)

        vm.viewModelScope.cancel()
        advanceUntilIdle()
    }

    @Test
    fun `没有房间号时趋势为空而不是一堆零`() = runTest(dispatcher) {
        val vm = bootVm(repo(rooms = "" to ""), ports())

        // 没房间号时显示 7 天全 0 是假信息；应当明确为空
        assertTrue("没房间号时不该有趋势柱子", vm.state.value.trend.isEmpty())

        vm.viewModelScope.cancel()
        advanceUntilIdle()
    }

    @Test
    fun `有房间号时即使没有采样也给出完整七天结构`() = runTest(dispatcher) {
        val vm = bootVm(repo(rooms = "302" to "3021"), ports())

        // 断网/新装用户没有采样：柱子仍应排满 7 天（值为 0），而不是空图
        assertEquals("应排出 7 天趋势", 7, vm.state.value.trend.size)

        vm.viewModelScope.cancel()
        advanceUntilIdle()
    }

    @Test
    fun `房间提示来自 ports 的可读名`() = runTest(dispatcher) {
        val vm = bootVm(repo(rooms = "302" to "3021"), ports())

        assertTrue(
            "房间提示应是可读名，实际：${vm.state.value.roomHint}",
            vm.state.value.roomHint.contains("松园 2 号楼"),
        )

        vm.viewModelScope.cancel()
        advanceUntilIdle()
    }

    @Test
    fun `刷新失败时给出统一失败呈现与数据截至时间`() = runTest(dispatcher) {
        val ts = 1_766_000_000_000L
        val r = repo(rooms = "302" to "3021")
        coEvery { r.refreshAll(any(), any()) } returns ElectricityRepository.Snapshot(
            light = ElectricityRepository.MeterState(
                accountType = "light", roomId = "302", kwh = 12.5, fetchedAt = ts, error = null,
            ),
            ac = ElectricityRepository.MeterState(
                accountType = "ac", roomId = "3021", kwh = null, fetchedAt = null,
                error = AppError.ReLoginRequired("一卡通会话已过期，请重新登录"),
            ),
        )
        val vm = bootVm(r, ports(loggedIn = true))

        val f = vm.state.value.failure
        assertNotNull("失败后应有统一失败呈现", f)
        assertEquals(FailureKind.RELOGIN_REQUIRED, f!!.kind)
        assertEquals("重新登录", f.actionLabel)
        assertEquals("数据截至应取成功那一路的读数时间", ts, f.dataAsOf)
        assertTrue("应保留可展开解释", f.why.isNotBlank() && f.whatToDo.isNotBlank())

        vm.viewModelScope.cancel()
        advanceUntilIdle()
    }

    @Test
    fun `网关拦截时失败呈现动作为一键浏览器认证`() = runTest(dispatcher) {
        val r = repo(rooms = "302" to "3021")
        coEvery { r.refreshAll(any(), any()) } returns ElectricityRepository.Snapshot(
            light = ElectricityRepository.MeterState(
                accountType = "light", roomId = "302", kwh = null, fetchedAt = null,
                error = AppError.ZeroTrustAuthRequired("网关拦截"),
            ),
            ac = ElectricityRepository.MeterState(
                accountType = "ac", roomId = "3021", kwh = null, fetchedAt = null, error = null,
            ),
        )
        val vm = bootVm(r, ports(loggedIn = true))

        val f = vm.state.value.failure!!
        assertEquals(FailureKind.GATEWAY_AUTH_REQUIRED, f.kind)
        assertEquals(FailureAction.OPEN_GATEWAY_AUTH, f.action)
        assertEquals("用浏览器完成校园网认证", f.actionLabel)
        assertNull("没有缓存时数据截至为空", f.dataAsOf)

        vm.viewModelScope.cancel()
        advanceUntilIdle()
    }

    @Test
    fun `兜底失败时有缓存读数就必须带数据截至，不能谎称没有缓存`() = runTest(dispatcher) {
        val ts = System.currentTimeMillis() - 6 * 60_000L
        val r = repo(rooms = "302" to "3021")
        coEvery { r.latest(ACCOUNT_TYPE_LIGHT, "302") } returns EnergyReadingEntity(
            accountType = ACCOUNT_TYPE_LIGHT,
            roomId = "302",
            ts = ts,
            kwh = 12.5,
            updatedAt = ts,
        )
        coEvery { r.latest(ACCOUNT_TYPE_AC, "3021") } returns null
        // 刷新本身抛异常（不是仓库内逐表计处理掉的业务失败），走兜底 onFailure 路径。
        coEvery { r.refreshAll(any(), any()) } throws IOException("refresh boom")
        val vm = bootVm(r, ports(loggedIn = true))

        // init 的 autoRefreshIfStale 因缓存超过 5 分钟触发刷新 → 抛异常 → 兜底失败卡。
        val bootFailure = vm.state.value.failure
        assertNotNull("刷新异常也要有失败呈现", bootFailure)
        assertEquals("有缓存时数据截至取缓存读数时间", ts, bootFailure!!.dataAsOf)
        assertTrue("有缓存时仍显示数据截至行", bootFailure.showDataAsOf)

        // 用户手动刷新再次抛异常：仍带缓存时间。
        vm.refresh()
        advanceUntilIdle()
        assertEquals(ts, vm.state.value.failure!!.dataAsOf)

        // 回到前台自动刷新失败：仍带缓存时间。
        vm.onResume()
        advanceUntilIdle()
        assertEquals(ts, vm.state.value.failure!!.dataAsOf)

        vm.viewModelScope.cancel()
        advanceUntilIdle()
    }

    @Test
    fun `刷新进行中被取消时不能把取消写成失败状态`() = runTest(dispatcher) {
        // 回归：旧实现用 runCatching 包住整个 doRefresh，取消异常被吞成 onFailure，
        // 于是页面退出/作用域取消后会写出「失败卡 + stale」，把取消误报成网络失败。
        val r = repo(rooms = "302" to "3021")
        coEvery { r.refreshAll(any(), any()) } coAnswers { awaitCancellation() }
        val vm = bootVm(r, ports(loggedIn = true))
        assertTrue("刷新应已开始并停在 loading", vm.state.value.loading)

        vm.viewModelScope.cancel()
        advanceUntilIdle()

        val s = vm.state.value
        assertNull("取消不是失败，不能写统一失败呈现", s.failure)
        assertNull("取消不是失败，不能写逐表计错误", s.light.error)
        assertFalse("取消不是失败，不能把数据标成 stale", s.stale)
    }
}
