package com.zzupocket.app.ui.campus

import androidx.lifecycle.viewModelScope
import com.zzupocket.app.core.AppError
import com.zzupocket.app.data.repo.RoomRepository
import com.zzupocket.app.data.repo.ScheduleRepository
import com.zzupocket.app.domain.Building
import com.zzupocket.app.domain.Campus
import com.zzupocket.app.domain.Classroom
import com.zzupocket.app.domain.ClassroomOccupancy
import com.zzupocket.app.domain.ClassroomPage
import com.zzupocket.app.domain.PageInfo
import com.zzupocket.app.domain.Period
import io.mockk.coEvery
import io.mockk.mockk
import java.time.LocalDate
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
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
 * 空教室快速切换日期/校区/楼栋/分页/刷新时的**竞态回归**（红队审计 P0）。
 *
 * 旧实现每个操作各自 `viewModelScope.launch`、不取消旧任务、无代次校验：
 *  - 旧请求**结果**迟到 → 把 allRooms/groups 覆盖成旧日期/旧校区/旧筛选的数据，标题却是新的；
 *  - 旧请求**失败**迟到 → showNoSnapshotNotice/degradeToCache 清空或写旧 notice/failure，抹掉新画面；
 *  - 旧请求收尾 → 把新请求的 loading/loadingMore 提前关掉。
 *
 * 这里用 mockk 的 `RoomRepository`/`ScheduleRepository` + `CompletableDeferred` 精确控制返回时序。
 * 所有数据均为假数据（示例楼栋/示例教室/假日期）。日期刻意选在非今天：既让 setDate 成为
 * 进入页面的第一跳、稳定建立"d0 已加载"基线，也避免 `startPrefetchIfOnline` 触发
 * app 级 `RoomPrefetch`（单测不初始化 AppGraph）。
 *
 * 重点：旧请求用 [awaitIgnoringCancellation]（`suspendCoroutine`，不响应协程取消）模拟
 * "仓库不配合取消、旧结果照常返回"的最坏情况——**正确性必须由代次校验兜住**，
 * 不能只靠 `Job.cancel()`。bootstrap 抓取迟到则天然是"未被取消的旧请求"。
 */

/**
 * 竞态回归测试公共基座：每个用例独占一个 StandardTestDispatcher 的 Main，
 * 用例结束统一取消 viewModelScope，避免协程泄漏到下一个用例（见 ViewModelTestBase 注释）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
abstract class RoomViewModelRaceTestBase : com.zzupocket.app.ViewModelTestBase() {

    protected lateinit var dispatcher: TestDispatcher

    @Before
    fun setUpRace() {
        dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDownRace() {
        createdVms.forEach { runCatching { it.viewModelScope.cancel() } }
        createdVms.clear()
        Dispatchers.resetMain()
    }
}

/** 日期切换（setDate/shiftDate）乱序 + 节次筛选不换代次 */
@OptIn(ExperimentalCoroutinesApi::class)
class RoomViewModelRaceTest : RoomViewModelRaceTestBase() {

    // ── 场景：setDate 快速切换（D1 慢、D2 快）──────────────────────────────

    @Test
    fun setDate_lateOlderSuccess_isDiscarded_newerDateDataKept() = runTest(dispatcher) {
        val d1Gate = CompletableDeferred<ClassroomPage>()
        val d2Gate = CompletableDeferred<ClassroomPage>()
        val fx = stable {
            roomsRoute = { date, _, _ ->
                when (date) {
                    d1 -> awaitIgnoringCancellation(d1Gate)
                    d2 -> d2Gate.await()
                    else -> pageOf(d0Rooms())
                }
            }
        }
        val vm = fx.vm

        vm.setDate(d1)
        runCurrent()
        vm.setDate(d2)
        runCurrent()
        assertEquals(d2, vm.state.value.date)
        assertTrue("D2 未返回前应保持 loading", vm.state.value.loading)

        // D2 先返回并正确渲染
        d2Gate.complete(pageOf(d2Rooms()))
        advanceUntilIdle()
        assertEquals(d2, vm.state.value.date)
        assertEquals(listOf(2001L, 2002L), vm.state.value.roomIds())
        assertFalse(vm.state.value.loading)
        assertNull(vm.state.value.notice)
        assertNull(vm.state.value.failure)

        // D1 迟到返回（不配合取消）：结果必须被丢弃，不能把 D2 的表格覆盖成 D1 的
        d1Gate.complete(pageOf(d1Rooms()))
        advanceUntilIdle()
        assertEquals("日期应仍是 D2", d2, vm.state.value.date)
        assertEquals("表格应是 D2 的数据（D1 结果被丢弃）", listOf(2001L, 2002L), vm.state.value.roomIds())
        assertEquals(2, vm.state.value.loadedRooms)
        assertFalse(vm.state.value.loading)
        assertFalse(vm.state.value.loadingMore)
        assertNull("旧结果不能写旧 notice", vm.state.value.notice)
        assertNull(vm.state.value.failure)
        assertNull(vm.state.value.error)
        assertFalse(vm.state.value.fromCache)
    }

    @Test
    fun setDate_lateOlderFailure_doesNotClearNewerDataOrWriteOldNotice() = runTest(dispatcher) {
        val d1Gate = CompletableDeferred<ClassroomPage>()
        val d2Gate = CompletableDeferred<ClassroomPage>()
        val fx = stable {
            roomsRoute = { date, _, _ ->
                when (date) {
                    d1 -> awaitIgnoringCancellation(d1Gate)
                    d2 -> d2Gate.await()
                    else -> pageOf(d0Rooms())
                }
            }
        }
        val vm = fx.vm

        vm.setDate(d1)
        runCurrent()
        vm.setDate(d2)
        runCurrent()
        d2Gate.complete(pageOf(d2Rooms()))
        advanceUntilIdle()
        assertEquals(d2, vm.state.value.date)
        assertEquals(listOf(2001L, 2002L), vm.state.value.roomIds())
        val fetchedAt = vm.state.value.lastFetchedAt
        assertNotNull(fetchedAt)

        // D1 迟到失败（超时/网络异常）：不能清空 D2、不能写 "没有本地快照" 提示或失败卡
        d1Gate.completeExceptionally(AppError.Network("请求超时"))
        advanceUntilIdle()
        assertEquals("日期应仍是 D2", d2, vm.state.value.date)
        assertEquals("D2 画面不能被旧失败清空", listOf(2001L, 2002L), vm.state.value.roomIds())
        assertEquals(2, vm.state.value.loadedRooms)
        assertTrue("旧失败不能把新画面标成来自缓存", !vm.state.value.fromCache)
        assertEquals("旧失败不能改 lastFetchedAt", fetchedAt, vm.state.value.lastFetchedAt)
        assertFalse(vm.state.value.loading)
        assertFalse(vm.state.value.loadingMore)
        assertNull("旧失败不能写旧 notice", vm.state.value.notice)
        assertNull("旧失败不能写旧 failure", vm.state.value.failure)
        assertNull("旧失败不能写旧 error", vm.state.value.error)
        assertFalse(vm.state.value.failureSubtle)
    }

    @Test
    fun setDate_olderFailureWhileNewerInFlight_keepsNewerLoadingAndThenAppliesNewerData() = runTest(dispatcher) {
        val d1Gate = CompletableDeferred<ClassroomPage>()
        val d2Gate = CompletableDeferred<ClassroomPage>()
        val fx = stable {
            roomsRoute = { date, _, _ ->
                when (date) {
                    d1 -> awaitIgnoringCancellation(d1Gate)
                    d2 -> d2Gate.await()
                    else -> pageOf(d0Rooms())
                }
            }
        }
        val vm = fx.vm

        vm.setDate(d1)
        runCurrent()
        vm.setDate(d2)
        runCurrent()

        // 旧请求先失败，而新请求 D2 仍在路上：loading 必须保持 true，旧提示不能出现
        d1Gate.completeExceptionally(AppError.Network("请求超时"))
        advanceUntilIdle()
        assertEquals(d2, vm.state.value.date)
        assertTrue("旧请求失败不能把新请求的 loading 收掉", vm.state.value.loading)
        assertFalse(vm.state.value.loadingMore)
        assertNull(vm.state.value.notice)
        assertNull(vm.state.value.failure)
        assertNull(vm.state.value.error)
        // 新体验：切日期时旧表先清空（只留"正在加载…"占位），旧请求 D1 的失败绝不能把 D1 的数据画出来
        assertTrue("切日期后旧表已清空，等待新日期数据", vm.state.value.groups.isEmpty())
        assertEquals("旧请求失败不能写出任何旧数据", 0, vm.state.value.loadedRooms)
        assertFalse("D1 数据不能出现", vm.state.value.roomIds().contains(1101L))
        assertFalse("D0 旧表也不能留在 D2 标题下", vm.state.value.roomIds().contains(1001L))

        // 新请求 D2 返回后才收 loading，并渲染 D2 数据
        d2Gate.complete(pageOf(d2Rooms()))
        advanceUntilIdle()
        assertEquals(listOf(2001L, 2002L), vm.state.value.roomIds())
        assertFalse(vm.state.value.loading)
        assertNull(vm.state.value.notice)
        assertNull(vm.state.value.failure)
        assertNull(vm.state.value.error)
    }

    @Test
    fun setDate_olderSuccessWhileNewerInFlight_doesNotTurnOffNewerLoadingOrShowOldData() = runTest(dispatcher) {
        val d1Gate = CompletableDeferred<ClassroomPage>()
        val d2Gate = CompletableDeferred<ClassroomPage>()
        val fx = stable {
            roomsRoute = { date, _, _ ->
                when (date) {
                    d1 -> awaitIgnoringCancellation(d1Gate)
                    d2 -> d2Gate.await()
                    else -> pageOf(d0Rooms())
                }
            }
        }
        val vm = fx.vm

        vm.setDate(d1)
        runCurrent()
        vm.setDate(d2)
        runCurrent()

        // 旧请求 D1 先成功，新请求 D2 仍在路上：旧成功不能提前关掉新 loading，也不能把 D1 数据画到 D2 上
        d1Gate.complete(pageOf(d1Rooms()))
        advanceUntilIdle()
        assertEquals(d2, vm.state.value.date)
        assertTrue("旧请求成功不能提前关掉新请求的 loading", vm.state.value.loading)
        // 新体验：切日期时旧表先清空；旧 D1 的成功结果必须被丢弃，绝不能变成 D1 的 1101/1102 或旧 D0 的 1001/1002
        assertTrue("切日期后旧表已清空，等待新日期数据", vm.state.value.groups.isEmpty())
        assertEquals("旧日期 D1 的数据不能出现在新日期画面上", 0, vm.state.value.loadedRooms)
        assertFalse("旧请求成功不能把 D1 数据写进 allRooms/groups", vm.state.value.roomIds().contains(1101L))
        assertFalse("D0 旧表也不能留在 D2 标题下", vm.state.value.roomIds().contains(1001L))
        assertNull(vm.state.value.notice)
        assertNull(vm.state.value.failure)

        d2Gate.complete(pageOf(d2Rooms()))
        advanceUntilIdle()
        assertEquals(listOf(2001L, 2002L), vm.state.value.roomIds())
        assertFalse(vm.state.value.loading)
        assertNull(vm.state.value.notice)
        assertNull(vm.state.value.failure)
    }

    @Test
    fun setDate_newestFailure_stillShowsNoSnapshotNoticeAsBefore() = runTest(dispatcher) {
        val fx = stable {
            roomsRoute = { date, _, _ ->
                when (date) {
                    d1 -> throw AppError.Network("请求超时")
                    else -> pageOf(d0Rooms())
                }
            }
        }
        val vm = fx.vm

        vm.setDate(d1)
        advanceUntilIdle()
        assertEquals(d1, vm.state.value.date)
        assertFalse(vm.state.value.loading)
        assertFalse(vm.state.value.loadingMore)
        assertTrue(
            "当前代次的失败仍应显示无快照提示",
            vm.state.value.notice?.contains("这一天的空教室还没有本地快照") == true,
        )
        assertTrue(vm.state.value.groups.isEmpty())
        assertEquals(0, vm.state.value.loadedRooms)
        assertTrue(vm.state.value.fromCache)
        assertNull(vm.state.value.failure)
        assertNull(vm.state.value.error)
    }


    // ── 场景：节次筛选（不换代次）与在跑请求交错 ───────────────────────────

    @Test
    fun unitToggleDuringInFlightFetch_rebuildsGroupsWithLatestUnits() = runTest(dispatcher) {
        val d1Gate = CompletableDeferred<ClassroomPage>()
        val fx = stable {
            roomsRoute = { date, _, _ ->
                when (date) {
                    d1 -> d1Gate.await()
                    else -> pageOf(d0Rooms())
                }
            }
        }
        val vm = fx.vm

        vm.setDate(d1)
        runCurrent()
        assertEquals(d1, vm.state.value.date)
        assertTrue(vm.state.value.loading)

        // 请求在途时用户点了「第 1 节」：节次筛选只在本地过滤，不换代次、不取消请求
        vm.toggleUnit(1)
        assertEquals(setOf(1), vm.state.value.selectedUnits)

        // D1 返回：3001 第 1 节有课、3002 第 1 节空闲 → 只应显示 3002
        d1Gate.complete(
            pageOf(
                listOf(
                    room(
                        3001L,
                        "北1_301",
                        11L,
                        occupancies = listOf(ClassroomOccupancy(startTime = 800, endTime = 845, activityType = "Lesson")),
                    ),
                    room(3002L, "北1_302", 11L),
                ),
            ),
        )
        advanceUntilIdle()
        assertEquals(setOf(1), vm.state.value.selectedUnits)
        assertEquals("分组必须按最新选中节次重建（有课的那间不显示）", listOf(3002L), vm.state.value.roomIds())
        assertEquals(1, vm.state.value.visibleCount)
        assertFalse(vm.state.value.loading)
        assertFalse(vm.state.value.loadingMore)
        assertNull(vm.state.value.notice)
        assertNull(vm.state.value.failure)
    }

}

/** 校区（setCampus）与楼栋筛选（setBuildings）快速切换 */
@OptIn(ExperimentalCoroutinesApi::class)
class RoomViewModelRaceFilterTest : RoomViewModelRaceTestBase() {

    // ── 场景：setCampus 快速切换 ──────────────────────────────────────────

    @Test
    fun setCampus_lateOlderBuildingsAndData_areDiscarded() = runTest(dispatcher) {
        val c2BuildingsGate = CompletableDeferred<List<Building>>()
        var c2BuildingCalls = 0
        val fx = stable {
            buildingsRoute = { id ->
                if (id == 2L) {
                    c2BuildingCalls++
                    if (c2BuildingCalls == 1) {
                        awaitIgnoringCancellation(c2BuildingsGate)
                    } else {
                        listOf(south1)
                    }
                } else {
                    listOf(north1, north2)
                }
            }
            roomsRoute = { date, ids, _ ->
                when {
                    date == d0 && ids == listOf(21L) -> pageOf(listOf(room(2101L, "南1_101", 21L, "南校区")))
                    else -> pageOf(d0Rooms())
                }
            }
        }
        val vm = fx.vm

        // 切到南校区：旧请求挂在南校区楼栋字典上
        vm.setCampus(2L)
        runCurrent()
        assertEquals(2L, vm.state.value.campusId)
        assertTrue(vm.state.value.loading)

        // 用户马上切回主校区并成功加载
        vm.setCampus(1L)
        advanceUntilIdle()
        assertEquals(1L, vm.state.value.campusId)
        assertEquals(listOf(north1, north2), vm.state.value.buildings)
        assertEquals(listOf(1001L, 1002L), vm.state.value.roomIds())
        assertFalse(vm.state.value.loading)
        assertNull(vm.state.value.notice)

        // 旧校区迟到的楼栋字典：不能覆盖新校区 buildings，也不能再发旧校区请求
        c2BuildingsGate.complete(listOf(south1))
        advanceUntilIdle()
        assertEquals(1L, vm.state.value.campusId)
        assertEquals("旧校区迟到的楼栋字典不能覆盖新校区", listOf(north1, north2), vm.state.value.buildings)
        assertEquals("旧校区数据不能覆盖新校区表格", listOf(1001L, 1002L), vm.state.value.roomIds())
        assertEquals(1L, vm.state.value.campusId)
        assertFalse(vm.state.value.loading)
        assertFalse(vm.state.value.loadingMore)
        assertNull(vm.state.value.notice)
        assertNull(vm.state.value.failure)
    }

    @Test
    fun setCampus_lateOlderFetchFailure_doesNotClearNewerCampus() = runTest(dispatcher) {
        val c2RoomsGate = CompletableDeferred<ClassroomPage>()
        val fx = stable {
            buildingsRoute = { id -> if (id == 2L) listOf(south1) else listOf(north1, north2) }
            roomsRoute = { _, ids, _ ->
                if (ids == listOf(21L)) {
                    awaitIgnoringCancellation(c2RoomsGate)
                } else {
                    pageOf(d0Rooms())
                }
            }
        }
        val vm = fx.vm

        vm.setCampus(2L)
        runCurrent()
        // 旧校区请求已挂在 roomsPage 上
        assertEquals(2L, vm.state.value.campusId)

        vm.setCampus(1L)
        advanceUntilIdle()
        assertEquals(1L, vm.state.value.campusId)
        assertEquals(listOf(1001L, 1002L), vm.state.value.roomIds())
        val fetchedAt = vm.state.value.lastFetchedAt

        // 旧校区请求迟到失败：不能触发「这个校区还没有本地快照」把新校区数据清空或写旧提示
        c2RoomsGate.completeExceptionally(AppError.Network("请求超时"))
        advanceUntilIdle()
        assertEquals(1L, vm.state.value.campusId)
        assertEquals("新校区画面不能被旧校区失败清空", listOf(1001L, 1002L), vm.state.value.roomIds())
        assertEquals(2, vm.state.value.loadedRooms)
        assertEquals(fetchedAt, vm.state.value.lastFetchedAt)
        assertFalse(vm.state.value.loading)
        assertFalse(vm.state.value.loadingMore)
        assertNull(vm.state.value.notice)
        assertNull(vm.state.value.failure)
        assertNull(vm.state.value.error)
        assertFalse(vm.state.value.failureSubtle)
    }


    // ── 场景：setBuildings 快速切换 ───────────────────────────────────────

    @Test
    fun setBuildings_lateOlderSuccess_isDiscarded_newerFilterKept() = runTest(dispatcher) {
        val oldGate = CompletableDeferred<ClassroomPage>()
        val fx = stable {
            roomsRoute = { date, ids, _ ->
                when {
                    date == d0 && ids == listOf(11L) -> awaitIgnoringCancellation(oldGate)
                    date == d0 && ids == listOf(12L) -> pageOf(listOf(room(1202L, "北2_202", 12L)))
                    else -> pageOf(d0Rooms())
                }
            }
        }
        val vm = fx.vm

        vm.setBuildings(setOf(11L))
        runCurrent()
        // 旧筛选 {11} 的请求挂在 roomsPage 上
        vm.setBuildings(setOf(12L))
        advanceUntilIdle()
        assertEquals(setOf(12L), vm.state.value.selectedBuildings)
        assertEquals(listOf(1202L), vm.state.value.roomIds())
        assertFalse(vm.state.value.loading)
        assertNull(vm.state.value.notice)

        // 旧筛选迟到返回 11 栋的教室：不能把「已选 12」的表格换成 11 栋数据
        oldGate.complete(pageOf(listOf(room(1101L, "北1_101", 11L))))
        advanceUntilIdle()
        assertEquals("选中楼栋仍是 {12}", setOf(12L), vm.state.value.selectedBuildings)
        assertEquals("表格必须仍是 {12} 的数据", listOf(1202L), vm.state.value.roomIds())
        assertEquals(1, vm.state.value.loadedRooms)
        assertFalse(vm.state.value.loading)
        assertFalse(vm.state.value.loadingMore)
        assertNull(vm.state.value.notice)
        assertNull(vm.state.value.failure)
        assertNull(vm.state.value.error)
    }

    @Test
    fun setBuildings_lateOlderFailure_doesNotWriteOldNotice() = runTest(dispatcher) {
        val oldGate = CompletableDeferred<ClassroomPage>()
        val fx = stable {
            roomsRoute = { date, ids, _ ->
                when {
                    date == d0 && ids == listOf(11L) -> awaitIgnoringCancellation(oldGate)
                    date == d0 && ids == listOf(12L) -> pageOf(listOf(room(1202L, "北2_202", 12L)))
                    else -> pageOf(d0Rooms())
                }
            }
        }
        val vm = fx.vm

        vm.setBuildings(setOf(11L))
        runCurrent()
        vm.setBuildings(setOf(12L))
        advanceUntilIdle()
        assertEquals(setOf(12L), vm.state.value.selectedBuildings)
        assertEquals(listOf(1202L), vm.state.value.roomIds())
        val fetchedAt = vm.state.value.lastFetchedAt

        // 旧筛选迟到失败：不能把 "教务系统暂时异常" 等旧提示/失败写到新筛选画面上
        oldGate.completeExceptionally(AppError.Network("请求超时"))
        advanceUntilIdle()
        assertEquals(setOf(12L), vm.state.value.selectedBuildings)
        assertEquals(listOf(1202L), vm.state.value.roomIds())
        assertEquals(fetchedAt, vm.state.value.lastFetchedAt)
        assertNull("旧筛选失败不能写旧 notice", vm.state.value.notice)
        assertNull("旧筛选失败不能写旧 failure", vm.state.value.failure)
        assertNull(vm.state.value.error)
        assertFalse(vm.state.value.failureSubtle)
        assertFalse(vm.state.value.fromCache)
        assertFalse(vm.state.value.loading)
        assertFalse(vm.state.value.loadingMore)
    }

}

/** 分页 loadMore、刷新 refresh、bootstrap 抓取与切换交错 */
@OptIn(ExperimentalCoroutinesApi::class)
class RoomViewModelRacePagingTest : RoomViewModelRaceTestBase() {

    // ── 场景：loadMore 分页请求与日期切换交错 ──────────────────────────────

    @Test
    fun loadMore_inFlightWhenDateChanges_isDiscarded() = runTest(dispatcher) {
        val oldPageGate = CompletableDeferred<ClassroomPage>()
        val fx = stable {
            // d0 首页 16 间（≥ MIN_VISIBLE，避免自动续页）且共 2 页
            roomsRoute = { date, _, page ->
                when {
                    date == d0 && page == 1 -> pageOf(d0WideRooms(), currentPage = 1, totalPages = 2)
                    date == d0 -> awaitIgnoringCancellation(oldPageGate)
                    else -> pageOf(d2Rooms())
                }
            }
        }
        val vm = fx.vm
        assertEquals(16, vm.state.value.loadedRooms)

        vm.loadMore()
        runCurrent()
        assertTrue("loadMore 应把 loadingMore 置 true", vm.state.value.loadingMore)

        // 翻页途中用户切到 D2 并成功
        vm.setDate(d1)
        advanceUntilIdle()
        assertEquals(d1, vm.state.value.date)
        assertEquals(listOf(2001L, 2002L), vm.state.value.roomIds())
        assertFalse(vm.state.value.loading)
        assertFalse("切日期后旧的 loadingMore 必须收起", vm.state.value.loadingMore)
        assertEquals(1, vm.state.value.page)
        assertEquals(1, vm.state.value.totalPages)

        // 旧日期第 2 页迟到：不能把 D0 的第 2 页拼进 D1 的 allRooms/groups，也不能改分页信息
        oldPageGate.complete(
            pageOf(listOf(room(1099L, "北1_199", 11L)), currentPage = 2, totalPages = 2),
        )
        advanceUntilIdle()
        assertEquals(d1, vm.state.value.date)
        assertEquals("旧分页结果不能混进新日期表格", listOf(2001L, 2002L), vm.state.value.roomIds())
        assertEquals(2, vm.state.value.loadedRooms)
        assertEquals("page 仍是新日期的 1", 1, vm.state.value.page)
        assertEquals("totalPages 仍是新日期的 1", 1, vm.state.value.totalPages)
        assertFalse(vm.state.value.loading)
        assertFalse(vm.state.value.loadingMore)
        assertNull(vm.state.value.notice)
        assertNull(vm.state.value.failure)
        assertNull(vm.state.value.error)
    }

    @Test
    fun loadMore_lateFailureAfterDateChange_doesNotDegradeNewerDate() = runTest(dispatcher) {
        val oldPageGate = CompletableDeferred<ClassroomPage>()
        val fx = stable {
            roomsRoute = { date, _, page ->
                when {
                    date == d0 && page == 1 -> pageOf(d0WideRooms(), currentPage = 1, totalPages = 2)
                    date == d0 -> awaitIgnoringCancellation(oldPageGate)
                    else -> pageOf(d2Rooms())
                }
            }
        }
        val vm = fx.vm

        vm.loadMore()
        runCurrent()
        vm.setDate(d1)
        advanceUntilIdle()
        assertEquals(d1, vm.state.value.date)
        assertEquals(listOf(2001L, 2002L), vm.state.value.roomIds())
        assertFalse(vm.state.value.loadingMore)

        // 旧日期的分页请求迟到失败：不能把新日期画面降级成灰底失败/旧 notice
        oldPageGate.completeExceptionally(AppError.Network("请求超时"))
        advanceUntilIdle()
        assertEquals(d1, vm.state.value.date)
        assertEquals(listOf(2001L, 2002L), vm.state.value.roomIds())
        assertEquals(2, vm.state.value.loadedRooms)
        assertFalse(vm.state.value.fromCache)
        assertFalse(vm.state.value.failureSubtle)
        assertFalse(vm.state.value.loading)
        assertFalse(vm.state.value.loadingMore)
        assertNull("旧分页失败不能写旧 notice", vm.state.value.notice)
        assertNull("旧分页失败不能写旧 failure", vm.state.value.failure)
        assertNull(vm.state.value.error)
    }

    @Test
    fun loadMore_currentFailure_stillDegradesWithNotice() = runTest(dispatcher) {
        val fx = stable {
            roomsRoute = { date, _, page ->
                when {
                    date == d0 && page == 1 -> pageOf(d0WideRooms(), currentPage = 1, totalPages = 2)
                    date == d0 -> throw AppError.Network("请求超时")
                    else -> pageOf(d0Rooms())
                }
            }
        }
        val vm = fx.vm

        vm.loadMore()
        advanceUntilIdle()
        // 当前代次的 loadMore 失败仍按原逻辑降级（有数据 → 灰底失败 + 时间提示），不丢已有表格
        assertEquals(16, vm.state.value.loadedRooms)
        assertEquals(16, vm.state.value.roomIds().size)
        assertFalse(vm.state.value.loading)
        assertFalse("失败收尾不能把 loadingMore 卡在 true", vm.state.value.loadingMore)
        assertNotNull("当前代次失败仍应给出统一失败呈现", vm.state.value.failure)
        assertTrue(vm.state.value.failureSubtle)
        assertNotNull(vm.state.value.notice)
        assertTrue(vm.state.value.fromCache)
    }


    // ── 场景：refresh 与 setDate 交错 ─────────────────────────────────────

    @Test
    fun refresh_inFlightWhenDateChanges_isDiscarded() = runTest(dispatcher) {
        val refreshGate = CompletableDeferred<ClassroomPage>()
        var d1Calls = 0
        val fx = stable {
            roomsRoute = { date, _, _ ->
                when (date) {
                    d1 -> {
                        d1Calls++
                        if (d1Calls == 1) {
                            pageOf(d1Rooms())
                        } else {
                            // refresh 对 D1 的重新抓取：迟到且不配合取消
                            awaitIgnoringCancellation(refreshGate)
                        }
                    }
                    d2 -> pageOf(d2Rooms())
                    else -> pageOf(d0Rooms())
                }
            }
        }
        val vm = fx.vm

        vm.setDate(d1)
        advanceUntilIdle()
        assertEquals(d1, vm.state.value.date)
        assertEquals(listOf(1101L, 1102L), vm.state.value.roomIds())

        vm.refresh()
        runCurrent()
        assertTrue(vm.state.value.loading)
        assertEquals(2, d1Calls)

        // 刷新途中用户切到 D2 并成功
        vm.setDate(d2)
        advanceUntilIdle()
        assertEquals(d2, vm.state.value.date)
        assertEquals(listOf(2001L, 2002L), vm.state.value.roomIds())
        assertFalse(vm.state.value.loading)

        // 旧的 refresh 抓取迟到返回 D1 数据：不能覆盖 D2 画面
        refreshGate.complete(pageOf(d1Rooms()))
        advanceUntilIdle()
        assertEquals(d2, vm.state.value.date)
        assertEquals("旧 refresh 结果不能覆盖新日期表格", listOf(2001L, 2002L), vm.state.value.roomIds())
        assertEquals(2, vm.state.value.loadedRooms)
        assertFalse(vm.state.value.loading)
        assertFalse(vm.state.value.loadingMore)
        assertNull(vm.state.value.notice)
        assertNull(vm.state.value.failure)
        assertNull(vm.state.value.error)
    }

    @Test
    fun refresh_currentFailure_stillDegradesWithNotice() = runTest(dispatcher) {
        var d0Calls = 0
        val fx = stable {
            roomsRoute = { date, _, _ ->
                if (date == d0) {
                    d0Calls++
                    if (d0Calls > 1) throw AppError.Network("请求超时")
                }
                pageOf(d0Rooms())
            }
        }
        val vm = fx.vm

        vm.refresh()
        advanceUntilIdle()
        // 当前代次 refresh 失败：原有降级路径不变（灰底失败 + 时间提示 + 保留旧数据）
        assertEquals(d0, vm.state.value.date)
        assertEquals(listOf(1001L, 1002L), vm.state.value.roomIds())
        assertFalse(vm.state.value.loading)
        assertFalse(vm.state.value.loadingMore)
        assertNotNull("当前代次 refresh 失败仍应给出统一失败呈现", vm.state.value.failure)
        assertTrue(vm.state.value.failureSubtle)
        assertNotNull(vm.state.value.notice)
        assertTrue(vm.state.value.fromCache)
    }


    // ── 场景：bootstrap 的旧抓取被用户切换顶掉（旧请求未被取消）─────────────

    @Test
    fun bootstrap_lateFetchSuccessAfterDateSwitch_isDiscarded() = runTest(dispatcher) {
        val todayGate = CompletableDeferred<ClassroomPage>()
        val fx = newFixture {
            roomsRoute = { date, _, _ ->
                when (date) {
                    today -> awaitIgnoringCancellation(todayGate)
                    d2 -> pageOf(d2Rooms())
                    else -> pageOf(emptyList())
                }
            }
        }
        val vm = fx.vm

        // bootstrap 已推进到抓取今天的请求（bootstrap 任务不被用户切换取消）
        runCurrent()
        assertTrue(vm.state.value.loading)
        assertEquals(today, vm.state.value.date)
        assertEquals(1L, vm.state.value.campusId)

        // 用户切到 D2 并先成功
        vm.setDate(d2)
        advanceUntilIdle()
        assertEquals(d2, vm.state.value.date)
        assertEquals(listOf(2001L, 2002L), vm.state.value.roomIds())
        assertFalse(vm.state.value.loading)

        // bootstrap 的今天抓取迟到返回：代次校验必须丢弃，不能把旧日期数据写到 D2 上
        todayGate.complete(pageOf(listOf(room(9001L, "北1_901", 11L))))
        advanceUntilIdle()
        assertEquals("日期应仍是 D2", d2, vm.state.value.date)
        assertEquals("bootstrap 的旧结果不能覆盖 D2 表格", listOf(2001L, 2002L), vm.state.value.roomIds())
        assertEquals(2, vm.state.value.loadedRooms)
        assertFalse(vm.state.value.loading)
        assertFalse(vm.state.value.loadingMore)
        assertNull(vm.state.value.notice)
        assertNull(vm.state.value.failure)
        assertNull(vm.state.value.error)
        assertFalse(vm.state.value.fromCache)
    }

    @Test
    fun bootstrap_lateFetchFailureAfterDateSwitch_doesNotDegradeNewerDate() = runTest(dispatcher) {
        val todayGate = CompletableDeferred<ClassroomPage>()
        val fx = newFixture {
            roomsRoute = { date, _, _ ->
                when (date) {
                    today -> awaitIgnoringCancellation(todayGate)
                    d2 -> pageOf(d2Rooms())
                    else -> pageOf(emptyList())
                }
            }
        }
        val vm = fx.vm

        runCurrent()
        assertEquals(today, vm.state.value.date)
        assertTrue(vm.state.value.loading)

        vm.setDate(d2)
        advanceUntilIdle()
        assertEquals(d2, vm.state.value.date)
        assertEquals(listOf(2001L, 2002L), vm.state.value.roomIds())
        val fetchedAt = vm.state.value.lastFetchedAt

        // bootstrap 的旧抓取迟到失败：不能走 degradeToCache 给 D2 挂失败卡/清空数据
        todayGate.completeExceptionally(AppError.Network("请求超时"))
        advanceUntilIdle()
        assertEquals(d2, vm.state.value.date)
        assertEquals("D2 画面不能被 bootstrap 的旧失败清空", listOf(2001L, 2002L), vm.state.value.roomIds())
        assertEquals(2, vm.state.value.loadedRooms)
        assertEquals(fetchedAt, vm.state.value.lastFetchedAt)
        assertFalse(vm.state.value.fromCache)
        assertFalse(vm.state.value.failureSubtle)
        assertFalse(vm.state.value.loading)
        assertFalse(vm.state.value.loadingMore)
        assertNull("bootstrap 的旧失败不能写旧 notice", vm.state.value.notice)
        assertNull("bootstrap 的旧失败不能写旧 failure", vm.state.value.failure)
        assertNull("bootstrap 的旧失败不能写旧 error", vm.state.value.error)
    }

}

/**
 * 切日期/校区时的体验：**旧表不留在新标题下面**（先清空 + 加载占位），有本地快照仍先秒出；
 * 同一天点刷新保留旧表 + 转圈，不闪空。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RoomViewModelSwitchUxTest : RoomViewModelRaceTestBase() {

    @Test
    fun setDate_clearsOldTableImmediately_andShowsLoadingPlaceholder() = runTest(dispatcher) {
        val d1Gate = CompletableDeferred<ClassroomPage>()
        val fx = stable {
            roomsRoute = { date, _, _ ->
                if (date == d1) d1Gate.await() else pageOf(d0Rooms())
            }
        }
        val vm = fx.vm
        // 基线：d0 的表格、计数、数据截至都在
        assertEquals(listOf(1001L, 1002L), vm.state.value.roomIds())
        assertEquals(2, vm.state.value.loadedRooms)
        assertNotNull(vm.state.value.lastFetchedAt)

        vm.setDate(d1)
        runCurrent()

        val s = vm.state.value
        assertEquals(d1, s.date)
        assertTrue("切日期后应处于加载态", s.loading)
        assertTrue("旧日期的表格不能留在新日期标题下面", s.groups.isEmpty())
        assertEquals("旧计数必须清零", 0, s.loadedRooms)
        assertEquals("旧「显示 N 间」不能沿用", 0, s.visibleCount)
        assertNull("旧「数据截至」不能留在新日期标题下", s.lastFetchedAt)
        assertNull("旧提示不能沿用", s.notice)
        assertNull(s.failure)
        assertNull(s.error)
        assertFalse("清表后不是来自缓存", s.fromCache)
        assertEquals("占位文案要说清正在加载哪一天", "正在加载 主校区 ${d1.format(ROOM_DATE_FMT)} 的空教室…", roomLoadingLabel(s))

        // 新日期数据回来：正常填回
        d1Gate.complete(pageOf(d1Rooms()))
        advanceUntilIdle()
        assertEquals(listOf(1101L, 1102L), vm.state.value.roomIds())
        assertEquals(2, vm.state.value.loadedRooms)
        assertFalse(vm.state.value.loading)
        assertNotNull(vm.state.value.lastFetchedAt)
    }

    @Test
    fun setDate_withLocalSnapshot_stillShowsSnapshotFirst() = runTest(dispatcher) {
        val d1Gate = CompletableDeferred<ClassroomPage>()
        val snapshotAt = 1_766_000_000_000L
        val fx = stable {
            roomsRoute = { date, _, _ ->
                if (date == d1) d1Gate.await() else pageOf(d0Rooms())
            }
        }
        // d1 有本地快照（示例教室 4001）；联网刷新挂起
        coEvery { fx.scheduleRepo.cachedRoomSnapshot(d1.toString(), 1L) } returns
            com.zzupocket.app.data.repo.CachedRoomSnapshot(
                fetchedAt = snapshotAt,
                rows = listOf(
                    com.zzupocket.app.domain.RoomCacheRow(
                        roomId = 4001L,
                        code = "北1_401",
                        buildingId = 11L,
                        buildingName = "北1",
                        campusName = "主校区",
                        occupations = emptyList(),
                    ),
                ),
                campusId = 1L,
            )
        val vm = fx.vm

        vm.setDate(d1)
        runCurrent()
        // 缓存先行：旧表已清，但 d1 的快照应已毫秒级填回（即使联网请求还挂着）
        assertEquals(d1, vm.state.value.date)
        assertEquals("有本地快照时先出快照数据", listOf(4001L), vm.state.value.roomIds())
        assertFalse("快照已填回、数据可见，loading 收起（联网在后台继续）", vm.state.value.loading)
        assertEquals(snapshotAt, vm.state.value.lastFetchedAt)
        assertTrue(vm.state.value.fromCache)
        assertFalse("旧日期数据 1001 不能出现", vm.state.value.roomIds().contains(1001L))

        // 联网成功覆盖快照
        d1Gate.complete(pageOf(d1Rooms()))
        advanceUntilIdle()
        assertEquals(listOf(1101L, 1102L), vm.state.value.roomIds())
        assertFalse(vm.state.value.fromCache)
        assertFalse(vm.state.value.loading)
    }

    @Test
    fun setCampus_clearsOldTableImmediately_andKeepsSelectedUnits() = runTest(dispatcher) {
        val c2Gate = CompletableDeferred<ClassroomPage>()
        val fx = stable {
            buildingsRoute = { id -> if (id == 2L) listOf(south1) else listOf(north1, north2) }
            roomsRoute = { _, ids, _ ->
                if (ids == listOf(21L)) c2Gate.await() else pageOf(d0Rooms())
            }
        }
        val vm = fx.vm
        vm.toggleUnit(1)
        assertEquals(setOf(1), vm.state.value.selectedUnits)

        vm.setCampus(2L)
        runCurrent()

        val s = vm.state.value
        assertEquals(2L, s.campusId)
        assertTrue("切校区后应处于加载态", s.loading)
        assertTrue("旧校区（主校区）的表格不能留在南校区标题下面", s.groups.isEmpty())
        assertEquals(0, s.loadedRooms)
        assertNull("旧校区「数据截至」不能沿用", s.lastFetchedAt)
        assertNull(s.notice)
        assertEquals("节次筛选与切换目标无关，应保留", setOf(1), s.selectedUnits)
        assertEquals("南校区", s.campusName)
        assertEquals("正在加载 南校区 ${d0.format(ROOM_DATE_FMT)} 的空教室…", roomLoadingLabel(s))

        c2Gate.complete(pageOf(listOf(room(2101L, "南1_101", 21L, "南校区"))))
        advanceUntilIdle()
        assertEquals(listOf(2101L), vm.state.value.roomIds())
        assertFalse(vm.state.value.loading)
        assertFalse(vm.state.value.roomIds().contains(1001L))
    }

    @Test
    fun refresh_sameDate_keepsOldTableUntilNewDataArrives() = runTest(dispatcher) {
        val refreshGate = CompletableDeferred<ClassroomPage>()
        var calls = 0
        val fx = stable {
            roomsRoute = { date, _, _ ->
                calls++
                if (date == d0 && calls > 1) refreshGate.await() else pageOf(d0Rooms())
            }
        }
        val vm = fx.vm
        val fetchedAtBefore = vm.state.value.lastFetchedAt

        vm.refresh()
        runCurrent()
        // 同一天刷新：不清表、不闪空；旧表 + 数据截至仍在，转圈提示正在刷新
        assertTrue(vm.state.value.loading)
        assertEquals("同一天刷新保留旧表，不闪空", listOf(1001L, 1002L), vm.state.value.roomIds())
        assertEquals(2, vm.state.value.loadedRooms)
        assertEquals(fetchedAtBefore, vm.state.value.lastFetchedAt)
        assertEquals(d0, vm.state.value.date)

        refreshGate.complete(pageOf(listOf(room(1001L, "北1_101", 11L), room(1002L, "北2_201", 12L), room(1003L, "北1_102", 11L))))
        advanceUntilIdle()
        assertEquals(listOf(1001L, 1002L, 1003L), vm.state.value.roomIds())
        assertFalse(vm.state.value.loading)
    }

    @Test
    fun setCampusThenApplyBuildings_stillLoadsNewCampusBuildingsAndRooms() = runTest(dispatcher) {
        // 真机回归：筛选面板点「南校区」（setCampus）后立刻点「应用（全部）」（setBuildings(emptySet())）：
        // setBuildings 开启新一代会取消 setCampus 的加载任务；若没人补拉新校区楼栋字典，
        // fetch 会因 buildings 为空静默返回，页面停在「南校区 · 全部楼栋（0）· 显示 0 间」。
        // 用第一次拉南校区楼栋时挂起来模拟真实网络/读盘耗时，让 setBuildings 能抢在字典回来之前到达。
        var southBuildingCalls = 0
        val fx = stable {
            buildingsRoute = { id ->
                if (id == 2L) {
                    southBuildingCalls++
                    if (southBuildingCalls == 1) awaitCancellation() else listOf(south1)
                } else {
                    listOf(north1, north2)
                }
            }
            roomsRoute = { _, ids, _ ->
                if (ids == listOf(21L)) pageOf(listOf(room(2101L, "南1_101", 21L, "南校区"))) else pageOf(d0Rooms())
            }
        }
        val vm = fx.vm
        assertEquals(listOf(1001L, 1002L), vm.state.value.roomIds())

        vm.setCampus(2L)
        runCurrent()
        assertEquals("setCampus 应挂在新校区楼栋字典上", 1, southBuildingCalls)
        vm.setBuildings(emptySet()) // 模拟筛选面板「应用（全部）」
        advanceUntilIdle()

        val s = vm.state.value
        assertEquals(2L, s.campusId)
        assertEquals("新校区的楼栋字典必须补回来，不能停在 0 栋", listOf(south1), s.buildings)
        assertEquals("不能停在「显示 0 间」", listOf(2101L), s.roomIds())
        assertFalse("加载必须结束，不能卡在 loading", s.loading)
        assertFalse("不能残留旧校区数据", s.roomIds().contains(1001L))
        assertNull("正常加载成功不应有失败提示", s.failure)
        assertNull(s.notice)
    }
}

// ── 测试夹具（所有日期/校区/楼栋/教室均为假数据）────────────────────────

private val createdVms = mutableListOf<RoomViewModel>()

// ── 测试夹具 ─────────────────────────────────────────────────────────

/**
 * 建一个已稳定加载 d0 的 VM 基线：
 *  - 构造后立刻 setDate(d0)（d0 非今天）：bootstrap 的初始代次 0 被用户代次 1 顶掉，
 *    稳定后的画面来自 d0 的 roomsPage；同时避免 `startPrefetchIfOnline` 启动 app 级预取；
 *  - 所有日期/校区/楼栋/教室均为假数据。
 */
@OptIn(ExperimentalCoroutinesApi::class)
private suspend fun TestScope.stable(configure: Fixture.() -> Unit = {}): Fixture {
    val fx = newFixture(configure)
    fx.vm.setDate(d0)
    advanceUntilIdle()
    val state = fx.vm.state.value
    assertEquals("基线应稳定在 d0", d0, state.date)
    assertFalse("基线不应仍在 loading", state.loading)
    assertFalse("基线不应仍在 loadingMore", state.loadingMore)
    assertTrue("基线应已展示 d0 的数据", state.groups.isNotEmpty())
    assertNull("基线不应有 notice", state.notice)
    assertNull("基线不应有 failure", state.failure)
    assertEquals(1L, state.campusId)
    return fx
}

@Suppress("LongMethod") // 夹具需要注册多条 mockk 路由
private fun newFixture(configure: Fixture.() -> Unit = {}): Fixture {
    val fx = Fixture()
    fx.configure()
    val roomRepo: RoomRepository = fx.roomRepo
    val scheduleRepo: ScheduleRepository = fx.scheduleRepo
    coEvery { scheduleRepo.periods() } returns testPeriods
    coEvery { scheduleRepo.currentSemester() } returns null
    coEvery { scheduleRepo.roomSnapshotSummary() } returns emptyList()
    coEvery { scheduleRepo.cachedRoomSnapshotAnyCampus(any()) } returns null
    coEvery { scheduleRepo.cachedRoomSnapshot(any(), any()) } returns null
    coEvery { roomRepo.campuses(any()) } returns listOf(campusMain, campusSouth)
    coEvery { roomRepo.buildings(any(), any()) } coAnswers {
        fx.buildingsRoute(firstArg<Long>())
    }
    coEvery {
        roomRepo.roomsPage(
            date = any(),
            buildingIds = any(),
            page = any(),
            pageSize = any(),
            force = any(),
        )
    } coAnswers {
        fx.roomsRoute(firstArg<LocalDate>(), secondArg<List<Long>>(), thirdArg<Int>())
    }
    fx.vm = RoomViewModel(repo = roomRepo, scheduleRepoProvider = { scheduleRepo }).also { createdVms += it }
    return fx
}

private class Fixture {
    val roomRepo: RoomRepository = mockk(relaxed = true)
    val scheduleRepo: ScheduleRepository = mockk(relaxed = true)

    /** 按校区返回楼栋字典；默认主校区（1）有北1/北2，南校区（2）有南1 */
    var buildingsRoute: suspend (Long) -> List<Building> =
        { id -> if (id == 2L) listOf(south1) else listOf(north1, north2) }

    /** 按 (date, buildingIds, page) 返回教室页；默认 d0 返回两间示例教室 */
    var roomsRoute: suspend (LocalDate, List<Long>, Int) -> ClassroomPage =
        { date, _, _ -> if (date == d0) pageOf(d0Rooms()) else pageOf(emptyList()) }

    lateinit var vm: RoomViewModel
}

private fun RoomUiState.roomIds(): List<Long> =
    groups.flatMap { it.second }.map { it.id }.sorted()


// 固定假日期：非今天（避免触发自动预取），且都在"未来"便于区分
private val today: LocalDate = LocalDate.now()
private val d0: LocalDate = today.plusDays(3)
private val d1: LocalDate = today.plusDays(4)
private val d2: LocalDate = today.plusDays(5)

private val testPeriods = listOf(
    Period(indexNo = 1, nameZh = "第1节", startTime = 800, endTime = 845, dayPart = "MORNING", segmentIndex = 0),
    Period(indexNo = 2, nameZh = "第2节", startTime = 855, endTime = 940, dayPart = "MORNING", segmentIndex = 1),
)
private val campusMain = Campus(id = 1L, nameZh = "主校区")
private val campusSouth = Campus(id = 2L, nameZh = "南校区")
private val north1 = Building(id = 11L, nameZh = "北1", campusAssoc = 1L)
private val north2 = Building(id = 12L, nameZh = "北2", campusAssoc = 1L)
private val south1 = Building(id = 21L, nameZh = "南1", campusAssoc = 2L)

private fun room(
    id: Long,
    nameZh: String,
    buildingId: Long,
    campusName: String = "主校区",
    occupancies: List<ClassroomOccupancy> = emptyList(),
): Classroom = Classroom(
    id = id,
    nameZh = nameZh,
    code = "FAKE-$id",
    buildingId = buildingId,
    campusNameZh = campusName,
    roomOccupationInfoVms = occupancies,
)

private fun pageOf(
    rooms: List<Classroom>,
    currentPage: Int = 1,
    totalPages: Int = 1,
): ClassroomPage = ClassroomPage(
    data = rooms,
    page = PageInfo(
        currentPage = currentPage,
        rowsInPage = rooms.size,
        rowsPerPage = 30,
        totalRows = rooms.size,
        totalPages = totalPages,
    ),
)

/** d0 基线数据：北1 与 北2 各一间示例教室（id 1001/1002） */
private fun d0Rooms(): List<Classroom> = listOf(
    room(1001L, "北1_101", 11L),
    room(1002L, "北2_201", 12L),
)

/** d0 宽表：16 间（≥ MIN_VISIBLE，不会自动续页），用于分页测试 */
private fun d0WideRooms(): List<Classroom> = (1..16).map { i ->
    val inNorth2 = i > 8
    room(
        id = 1000L + i,
        nameZh = if (inNorth2) "北2_${200 + (i - 8)}" else "北1_${100 + i}",
        buildingId = if (inNorth2) 12L else 11L,
    )
}

private fun d1Rooms(): List<Classroom> = listOf(
    room(1101L, "北1_111", 11L),
    room(1102L, "北2_211", 12L),
)

private fun d2Rooms(): List<Classroom> = listOf(
    room(2001L, "北1_201", 11L),
    room(2002L, "北2_202", 12L),
)

/**
 * 不响应协程取消的等待：模拟"仓库不配合取消、旧请求照常返回结果/抛业务异常"。
 * `suspendCoroutine` 不会因 Job 取消而恢复；旧协程恢复后必须靠代次校验被丢弃。
 */
@OptIn(ExperimentalCoroutinesApi::class)
private suspend fun <T> awaitIgnoringCancellation(deferred: CompletableDeferred<T>): T =
    suspendCoroutine { cont ->
        deferred.invokeOnCompletion { cause ->
            if (cause == null) {
                cont.resume(deferred.getCompleted())
            } else {
                cont.resumeWithException(cause)
            }
        }
    }
