package com.zzupocket.app.ui.campus

import com.zzupocket.app.core.AppError
import com.zzupocket.app.core.FailureAction
import com.zzupocket.app.core.FailureKind
import com.zzupocket.app.data.repo.RoomRepository
import com.zzupocket.app.data.repo.ScheduleRepository
import com.zzupocket.app.domain.Campus
import androidx.lifecycle.viewModelScope
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 可测性验证：仓库类是 final class，用 mockk 的 inline mock 替身，
 * 在纯 JVM 单测里把 [RoomViewModel] 的 bootstrap 跑完。
 *
 * 这个测试的价值在于证明「构造注入 + mockk」这条路可行：
 * 以前 ViewModel 写死 `AppGraph.xxx`，这种测试根本无法存在。
 */
class RoomViewModelTest : com.zzupocket.app.ViewModelTestBase() {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        // viewModelScope 内部用 Dispatchers.Main；纯 JVM 单测必须换成测试调度器。
        Dispatchers.setMain(dispatcher)
    }

    /**
     * 所有创建的 VM（tearDown 统一 cancel）。
     *
     * 基类的 ViewModelTestBase 只负责「吸收别人留下的异常」，
     * 自己留下的必须自己清 —— 否则协程会活到下一个测试类继续制造遗留异常。
     */
    private val created = mutableListOf<RoomViewModel>()

    @After
    fun tearDown() {
        created.forEach { runCatching { it.viewModelScope.cancel() } }
        created.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun bootstrap_loadsDictionaryAndLeavesLoadingState() = runTest(dispatcher) {
        val scheduleRepo = mockk<ScheduleRepository>(relaxed = true)
        coEvery { scheduleRepo.periods() } returns emptyList()
        coEvery { scheduleRepo.currentSemester() } returns null
        coEvery { scheduleRepo.roomSnapshotSummary() } returns emptyList()

        val campus = Campus(id = 2L, nameZh = "主校区")
        val roomRepo = mockk<RoomRepository>(relaxed = true)
        coEvery { roomRepo.campuses(any()) } returns listOf(campus)
        coEvery { roomRepo.buildings(any(), any()) } returns emptyList()

        val vm = RoomViewModel(repo = roomRepo, scheduleRepoProvider = { scheduleRepo }).also { created += it }
        advanceUntilIdle()

        // 字典回来了：校区被选中、课程节次按空表落位。
        assertEquals(listOf(campus), vm.state.value.campuses)
        assertEquals(2L, vm.state.value.campusId)
        // bootstrap 走完后不该卡在 loading —— 这是 0.36.2「无限转圈」事故的回归点。
        assertFalse("bootstrap 结束后不应仍处于 loading", vm.state.value.loading)
    }

    /**
     * 断网/教务不可达时的降级：不能卡在 loading，也不能让红条吞掉可用的快照。
     *
     * 对应 0.36.2「加载态必须有出口，静默 return 会变成永久死锁」那次事故。
     */
    @Test
    fun bootstrap_whenDictionaryFails_leavesLoadingStateAndShowsNotice() = runTest(dispatcher) {
        val scheduleRepo = mockk<ScheduleRepository>(relaxed = true)
        coEvery { scheduleRepo.periods() } returns emptyList()
        coEvery { scheduleRepo.currentSemester() } returns null
        coEvery { scheduleRepo.roomSnapshotSummary() } returns emptyList()
        coEvery { scheduleRepo.cachedRoomSnapshotAnyCampus(any()) } returns null

        val roomRepo = mockk<RoomRepository>(relaxed = true)
        coEvery { roomRepo.campuses(any()) } throws RuntimeException("断网")

        val vm = RoomViewModel(repo = roomRepo, scheduleRepoProvider = { scheduleRepo }).also { created += it }
        advanceUntilIdle()

        // 关键断言：部署失败的路径也必须把 loading 收回来，否则刷新按钮会被守卫永久拦下。
        assertFalse("字典失败后不应仍处于 loading", vm.state.value.loading)
        // 没有快照时应当有明确错误文案，而不是白屏。
        assertTrue("字典失败且无快照时应给出错误提示", !vm.state.value.error.isNullOrBlank())
    }

    @Test
    fun bootstrap_gatewayBlocked_showsBrowserAuthFailureCard() = runTest(dispatcher) {
        val scheduleRepo = mockk<ScheduleRepository>(relaxed = true)
        coEvery { scheduleRepo.periods() } returns emptyList()
        coEvery { scheduleRepo.currentSemester() } returns null
        coEvery { scheduleRepo.roomSnapshotSummary() } returns emptyList()
        coEvery { scheduleRepo.cachedRoomSnapshotAnyCampus(any()) } returns null

        val roomRepo = mockk<RoomRepository>(relaxed = true)
        coEvery { roomRepo.campuses(any()) } throws
            AppError.ZeroTrustAuthRequired("校园网安全网关要求认证", needsAppLogin = false)

        val vm = RoomViewModel(repo = roomRepo, scheduleRepoProvider = { scheduleRepo }).also { created += it }
        advanceUntilIdle()

        val f = vm.state.value.failure
        assertNotNull("无快照失败时应给出统一失败呈现", f)
        assertEquals(FailureKind.GATEWAY_AUTH_REQUIRED, f!!.kind)
        assertEquals(FailureAction.OPEN_GATEWAY_AUTH, f.action)
        assertEquals("用浏览器完成校园网认证", f.actionLabel)
        assertFalse("无缓存时用醒目样式而不是灰底", vm.state.value.failureSubtle)
        assertTrue("下一步要说清用浏览器打开教务系统完成认证", f.whatToDo.contains("浏览器"))
    }

    @Test
    fun bootstrap_notLoggedIn_showsNotLoggedInInsteadOfExpired() = runTest(dispatcher) {
        val scheduleRepo = mockk<ScheduleRepository>(relaxed = true)
        coEvery { scheduleRepo.periods() } returns emptyList()
        coEvery { scheduleRepo.currentSemester() } returns null
        coEvery { scheduleRepo.roomSnapshotSummary() } returns emptyList()
        coEvery { scheduleRepo.cachedRoomSnapshotAnyCampus(any()) } returns null

        val roomRepo = mockk<RoomRepository>(relaxed = true)
        // 全新安装：本机没有令牌 → AuthRepository.requireCasToken 抛「未登录」而不是「过期」
        coEvery { roomRepo.campuses(any()) } throws
            AppError.ReLoginRequired("还没登录，请先登录", notLoggedIn = true)

        val vm = RoomViewModel(repo = roomRepo, scheduleRepoProvider = { scheduleRepo }).also { created += it }
        advanceUntilIdle()

        val f = vm.state.value.failure
        assertNotNull("失败时应给出统一失败呈现", f)
        assertEquals(FailureKind.RELOGIN_REQUIRED, f!!.kind)
        assertEquals("还没有登录", f.title)
        assertEquals("去登录", f.actionLabel)
        assertEquals(FailureAction.RELOGIN, f.action)
        assertTrue("旧 error 字段也应说还没登录", vm.state.value.error?.contains("还没登录") == true)
        assertFalse("新装用户不该被说成登录已过期", f.title.contains("过期"))
    }
}
