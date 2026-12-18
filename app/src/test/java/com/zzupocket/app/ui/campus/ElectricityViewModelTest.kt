package com.zzupocket.app.ui.campus

import com.zzupocket.app.core.AppError
import com.zzupocket.app.core.FailureAction
import com.zzupocket.app.core.FailureKind
import com.zzupocket.app.data.prefs.UiPrefsStore
import kotlinx.coroutines.cancel
import androidx.lifecycle.viewModelScope
import com.zzupocket.app.data.repo.ElectricityRepository
import com.zzupocket.app.domain.RoomCatalogData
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/**
 * [ElectricityViewModel] 的 bootstrap 健壮性测试。
 *
 * 电费页历史上有过两个严重问题，这两条就是回归点：
 *  1. **加载态没有出口**（0.36.x「无限转圈」）：任何一步失败都必须把 loading 收回；
 *  2. **换登录/换房间后显示上一个人的数据**：房间号变化要能反映到 state。
 *
 * 依赖全部经[ElectricityPorts]注入，所以这里不碰 AppGraph —— 这也是那个接口存在的理由。
 */
class ElectricityViewModelTest : com.zzupocket.app.ViewModelTestBase() {

    private val dispatcher = StandardTestDispatcher()

    /** 所有被创建的 VM（tearDown 里统一 cancel，避免协程泄漏到下一个测试类） */
    private val created = mutableListOf<ElectricityViewModel>()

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

    private fun ports(loggedIn: Boolean = true) = object : ElectricityPorts {
        override fun isLoggedIn(): Boolean = loggedIn
        override suspend fun loadRoomCatalog(): RoomCatalogData = RoomCatalogData()
        override suspend fun roomLabel(roomId: String?): String? =
            roomId?.let { "松园 2 号楼 $it" }
    }

    private fun prefsStore(): UiPrefsStore {
        val store = mockk<UiPrefsStore>(relaxed = true)
        every { store.flow } returns flowOf(com.zzupocket.app.domain.UiPrefs())
        return store
    }

    private fun repo(
        rooms: Pair<String, String> = "" to "",
        onRefresh: () -> Unit = {},
    ): ElectricityRepository {
        val repo = mockk<ElectricityRepository>(relaxed = true)
        coEvery { repo.effectiveRooms() } returns rooms
        coEvery { repo.settings() } returns mockk(relaxed = true)
        coEvery { repo.readingsSince(any(), any(), any()) } returns emptyList()
        coEvery { repo.latest(any(), any()) } returns null
        coEvery { repo.readingCount() } returns 0
        return repo
    }

    @Test
    fun `已登录时 bootstrap 走完不卡 loading`() = runTest(dispatcher) {
        val vm = ElectricityViewModel(
            repo = repo(rooms = "302" to "3021"),
            prefsStore = prefsStore(),
            ports = ports(loggedIn = true),
        ).also { created += it }
        advanceUntilIdle()

        // 关键回归点：bootstrap 结束后 loading 必须收回，否则刷新按钮被永久拦下
        assertFalse("bootstrap 结束后不应仍处于 loading", vm.state.value.loading)
        assertEquals(true, vm.state.value.loggedIn)
    }

    @Test
    fun `未登录时也能走完 bootstrap 并标记未登录`() = runTest(dispatcher) {
        val vm = ElectricityViewModel(
            repo = repo(),
            prefsStore = prefsStore(),
            ports = ports(loggedIn = false),
        ).also { created += it }
        advanceUntilIdle()

        assertFalse(vm.state.value.loading)
        assertEquals(false, vm.state.value.loggedIn)
    }

    @Test
    fun `房间表读取失败不影响页面可用`() = runTest(dispatcher) {
        val failingPorts = object : ElectricityPorts {
            override fun isLoggedIn(): Boolean = true
            override suspend fun loadRoomCatalog(): RoomCatalogData = throw RuntimeException("读不到")
            override suspend fun roomLabel(roomId: String?): String? = null
        }
        val vm = ElectricityViewModel(
            repo = repo(),
            prefsStore = prefsStore(),
            ports = failingPorts,
        ).also { created += it }
        advanceUntilIdle()

        // 房间表只是锦上添花，读失败不该把整页拖垮
        assertFalse("房间表失败后不应仍 loading", vm.state.value.loading)
    }

    @Test
    fun `没有设置房间号时不会崩`() = runTest(dispatcher) {
        val vm = ElectricityViewModel(
            repo = repo(rooms = "" to ""),
            prefsStore = prefsStore(),
            ports = ports(),
        ).also { created += it }
        advanceUntilIdle()

        assertFalse(vm.state.value.loading)
        // 没房间号时两路表计都不该有数据（不是"0 度"，而是没有）
        assertNull(vm.state.value.light?.kwh)
        assertNull(vm.state.value.ac?.kwh)
    }

    @Test
    fun `刷新失败时给出统一失败呈现与数据截至时间`() = runTest(dispatcher) {
        val repo = repo(rooms = "302" to "3021")
        val ts = 1_766_000_000_000L
        coEvery { repo.refreshAll(any(), any()) } returns ElectricityRepository.Snapshot(
            light = ElectricityRepository.MeterState(
                accountType = "light", roomId = "302", kwh = 12.0, fetchedAt = ts, error = null,
            ),
            ac = ElectricityRepository.MeterState(
                accountType = "ac", roomId = "3021", kwh = null, fetchedAt = null,
                error = AppError.ZeroTrustAuthRequired("网关拦截"),
            ),
        )
        val vm = ElectricityViewModel(
            repo = repo,
            prefsStore = prefsStore(),
            ports = ports(loggedIn = true),
        ).also { created += it }
        advanceUntilIdle()

        val f = vm.state.value.failure
        assertNotNull("失败后应有统一失败呈现", f)
        assertEquals(FailureKind.GATEWAY_AUTH_REQUIRED, f!!.kind)
        assertEquals(FailureAction.OPEN_GATEWAY_AUTH, f.action)
        assertEquals("用浏览器完成校园网认证", f.actionLabel)
        assertEquals("数据截至应取缓存读数的获取时间", ts, f.dataAsOf)
        assertNotNull("既有 error 文案字段保留给兼容调用", vm.state.value.error)
    }
}
