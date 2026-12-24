package com.zzupocket.app.ui.campus

import androidx.lifecycle.viewModelScope
import com.zzupocket.app.data.prefs.RoomVisitStore
import com.zzupocket.app.data.repo.CachedRoomSnapshot
import com.zzupocket.app.data.repo.ScheduleRepository
import com.zzupocket.app.domain.RoomCacheRow
import com.zzupocket.app.domain.RoomOccupation
import com.zzupocket.app.domain.RoomSnapshotSummary
import com.zzupocket.app.domain.RoomVisit
import com.zzupocket.app.domain.RoomVisitDraft
import com.zzupocket.app.domain.RoomVisitRoomOption
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 空教室到访 ViewModel：点按记录、撤销、修改、删除、未来日期拒绝。 */
@OptIn(ExperimentalCoroutinesApi::class)
class RoomVisitViewModelTest : com.zzupocket.app.ViewModelTestBase() {

    private val dispatcher = StandardTestDispatcher()
    private val created = mutableListOf<RoomVisitViewModel>()
    private val visits = MutableStateFlow<List<RoomVisit>>(emptyList())
    private val scheduleRepo = mockk<ScheduleRepository>(relaxed = true)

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

    private fun store(relaxed: Boolean = true): RoomVisitStore {
        val s = mockk<RoomVisitStore>(relaxed = relaxed)
        coEvery { s.flow } returns visits
        return s
    }

    private fun vm(store: RoomVisitStore): RoomVisitViewModel =
        RoomVisitViewModel(store, scheduleRepoProvider = { scheduleRepo }).also { created += it }

    private fun summary(date: String) = RoomSnapshotSummary(
        date = date, campusId = 2L, campusName = "主校区", rooms = 2, buildings = 1, fetchedAt = 100,
    )

    private fun snapshotRow(roomId: Long, buildingName: String, code: String) = RoomCacheRow(
        roomId = roomId,
        code = code,
        buildingId = 101L,
        buildingName = buildingName,
        campusName = "主校区",
        occupations = listOf(RoomOccupation(800, 845)),
    )

    @Test
    fun `点教室号记一次到访并发出撤销事件`() = runTest(dispatcher) {
        val store = store()
        val saved = RoomVisit(id = 1, date = "2026-12-23", roomId = 10, label = "北1 101", building = "北1", recordedAt = 100)
        val draft = slot<RoomVisitDraft>()
        coEvery { store.add(capture(draft), any()) } returns saved
        val vm = vm(store)
        val undoEvents = mutableListOf<RoomVisitUndo>()
        val job = launch { vm.undo.collect { undoEvents += it } }
        advanceUntilIdle()

        vm.record(LocalDate.of(2026, 12, 23), 10, "北1 101", "北1")
        advanceUntilIdle()

        assertEquals("北1 101", draft.captured.label)
        assertEquals("北1", draft.captured.building)
        assertEquals(10L, draft.captured.roomId)
        assertEquals(LocalDate.of(2026, 12, 23), draft.captured.date)
        assertEquals(1, undoEvents.size)
        assertTrue(undoEvents.single().message.contains("北1 101"))
        // 新增的撤销 = 删掉刚记的这条
        assertEquals(RoomVisitUndoKind.ADD, undoEvents.single().kind)
        job.cancel()
    }

    @Test
    fun `撤销新增会删掉刚记的那条`() = runTest(dispatcher) {
        val store = store()
        val saved = RoomVisit(id = 7, date = "2026-12-23", roomId = 10, label = "北1 101", building = "北1", recordedAt = 100)
        coEvery { store.remove(7L) } returns saved
        val vm = vm(store)
        advanceUntilIdle()

        vm.applyUndo(RoomVisitUndo(saved, "已记下", RoomVisitUndoKind.ADD))
        advanceUntilIdle()

        coVerify { store.remove(7L) }
        coVerify(exactly = 0) { store.restore(any()) }
    }

    @Test
    fun `未来日期不能记到访`() = runTest(dispatcher) {
        val store = store()
        val vm = vm(store)
        val messages = mutableListOf<String>()
        val job = launch { vm.message.collect { messages += it } }
        advanceUntilIdle()

        vm.record(LocalDate.now().plusDays(1), 10, "北1 101", "北1")
        advanceUntilIdle()

        coVerify(exactly = 0) { store.add(any(), any()) }
        assertEquals(listOf("未来日期不能记到访"), messages)
        job.cancel()
    }

    @Test
    fun `修改弹窗打开后保存更新日期和教室`() = runTest(dispatcher) {
        val store = store()
        val original = RoomVisit(id = 1, date = "2026-12-20", roomId = 10, label = "北1 101", building = "北1", recordedAt = 100)
        coEvery { store.update(any(), any()) } returns true
        val vm = vm(store)
        advanceUntilIdle()

        vm.openEditor(original)
        advanceUntilIdle()
        val editor = vm.state.value.editor
        assertNotNull(editor)
        assertEquals(1L, editor!!.editingId)
        assertEquals("北1 101", editor.label)

        vm.updateEditor { it.copy(date = LocalDate.of(2026, 12, 21), roomId = 20, label = "南2 202", building = "南2") }
        vm.saveEditor()
        advanceUntilIdle()

        val draft = slot<RoomVisitDraft>()
        coVerify { store.update(1L, capture(draft)) }
        assertEquals("南2 202", draft.captured.label)
        assertEquals(20L, draft.captured.roomId)
        assertEquals("南2", draft.captured.building)
        assertEquals(LocalDate.of(2026, 12, 21), draft.captured.date)
        assertNull(vm.state.value.editor)
    }

    @Test
    fun `删除后发出撤销事件且撤销能恢复`() = runTest(dispatcher) {
        val store = store()
        val original = RoomVisit(id = 1, date = "2026-12-20", roomId = 10, label = "北1 101", building = "北1", recordedAt = 100)
        coEvery { store.remove(1L) } returns original
        val vm = vm(store)
        val undoEvents = mutableListOf<RoomVisitUndo>()
        val job = launch { vm.undo.collect { undoEvents += it } }
        advanceUntilIdle()

        vm.remove(original)
        advanceUntilIdle()
        assertEquals(original, undoEvents.single().visit)
        assertTrue(undoEvents.single().message.contains("已删除"))
        assertEquals(RoomVisitUndoKind.DELETE, undoEvents.single().kind)

        vm.applyUndo(RoomVisitUndo(original, "已删除", RoomVisitUndoKind.DELETE))
        advanceUntilIdle()
        coVerify { store.restore(original) }
        job.cancel()
    }

    @Test
    fun `打开修改弹窗时从最近一天的快照加载教室候选`() = runTest(dispatcher) {
        val store = store()
        val original = RoomVisit(id = 1, date = "2026-12-20", roomId = 10, label = "北1 101", building = "北1", recordedAt = 100)
        coEvery { scheduleRepo.roomSnapshotSummary() } returns listOf(summary("2026-12-22"), summary("2026-12-21"))
        coEvery { scheduleRepo.cachedRoomSnapshotAnyCampus("2026-12-22") } returns CachedRoomSnapshot(
            fetchedAt = 100,
            rows = listOf(
                snapshotRow(11L, "北1教学楼", "北102"),
                snapshotRow(10L, "北1教学楼", "北101"),
            ),
        )
        val vm = vm(store)
        advanceUntilIdle()

        vm.openEditor(original)
        advanceUntilIdle()

        val options = vm.state.value.roomOptions
        assertEquals(
            listOf(RoomVisitRoomOption(10L, "北101"), RoomVisitRoomOption(11L, "北102")),
            options,
        )
        assertEquals(false, vm.state.value.loadingRooms)
    }

    @Test
    fun `没有快照时候选为空但原教室仍保留可保存`() = runTest(dispatcher) {
        val store = store()
        val original = RoomVisit(id = 1, date = "2026-12-20", roomId = 10, label = "北1 101", building = "北1", recordedAt = 100)
        coEvery { scheduleRepo.roomSnapshotSummary() } returns emptyList()
        coEvery { store.update(any(), any()) } returns true
        val vm = vm(store)
        advanceUntilIdle()

        vm.openEditor(original)
        advanceUntilIdle()
        assertTrue(vm.state.value.roomOptions.isEmpty())
        assertEquals("北1 101", vm.state.value.editor?.label)

        // 只改日期、不改教室：仍能保存成功（roomId/label 保留原值）
        vm.updateEditor { it.copy(date = LocalDate.of(2026, 12, 21)) }
        vm.saveEditor()
        advanceUntilIdle()
        val draft = slot<RoomVisitDraft>()
        coVerify { store.update(1L, capture(draft)) }
        assertEquals(10L, draft.captured.roomId)
        assertEquals("北1 101", draft.captured.label)
        assertEquals(LocalDate.of(2026, 12, 21), draft.captured.date)
    }
}
