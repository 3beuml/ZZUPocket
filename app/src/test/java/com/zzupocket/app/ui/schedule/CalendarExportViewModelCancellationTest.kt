package com.zzupocket.app.ui.schedule

import androidx.lifecycle.viewModelScope
import com.zzupocket.app.core.WeekSettings
import com.zzupocket.app.data.calendar.CalendarExportPrefsStore
import com.zzupocket.app.data.calendar.CalendarSyncRepository
import com.zzupocket.app.domain.Semester
import com.zzupocket.app.domain.Session
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

/**
 * [CalendarExportViewModel] 的取消语义回归测试。
 *
 * 旧实现在 `syncNow()` / `removeImported()` 里用 `catch (cause: Throwable)` 包住整段
 * suspend 调用：取消被当成导出/移除失败，写出 `working=false + isError=true + 错误文案`
 * （页面关闭/作用域取消后仍写状态，把取消展示成失败）。
 */
class CalendarExportViewModelCancellationTest : com.zzupocket.app.ViewModelTestBase() {

    private val dispatcher = StandardTestDispatcher()
    private val created = mutableListOf<CalendarExportViewModel>()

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

    private val semester = Semester(
        id = 1,
        nameZh = "2025-2026 第一学期",
        schoolYear = "2025-2026",
        startDate = LocalDate.of(2026, 9, 7),
        endDate = LocalDate.of(2027, 1, 10),
        weekStartOnSunday = false,
        weekIndices = (1..18).toList(),
        isCurrent = true,
    )

    private fun build(
        exportSessions: suspend () -> List<Session> = { emptyList() },
        sync: CalendarSyncRepository = mockk(relaxed = true),
    ): CalendarExportViewModel = CalendarExportViewModel(
        semester = semester,
        weekSettings = WeekSettings(),
        exportSessions = exportSessions,
        syncRepository = sync,
        prefsStore = mockk<CalendarExportPrefsStore>(relaxed = true),
    ).also { created += it }

    @Test
    fun `导出进行中被取消时不能写成导出失败`() = runTest(dispatcher) {
        val vm = build(exportSessions = { awaitCancellation() })
        vm.syncNow()
        advanceTimeBy(100L)
        assertTrue("导出应已开始并处于 working", vm.state.value.working)
        assertNull(vm.state.value.message)

        vm.viewModelScope.cancel()
        advanceUntilIdle()

        val s = vm.state.value
        assertNull("取消不是导出失败，不能写错误文案", s.message)
        assertFalse("取消不是导出失败，不能置 isError", s.isError)
        assertTrue("取消不应走失败收尾把 working 改回 false", s.working)
    }

    @Test
    fun `移除已导入进行中被取消时不能写成移除失败`() = runTest(dispatcher) {
        val sync = mockk<CalendarSyncRepository>(relaxed = true)
        coEvery { sync.removeSemesterEvents(any()) } coAnswers { awaitCancellation() }
        val vm = build(sync = sync)
        vm.removeImported()
        advanceTimeBy(100L)
        assertTrue("移除应已开始并处于 working", vm.state.value.working)

        vm.viewModelScope.cancel()
        advanceUntilIdle()

        val s = vm.state.value
        assertNull("取消不是移除失败，不能写错误文案", s.message)
        assertFalse("取消不是移除失败，不能置 isError", s.isError)
        assertTrue("取消不应走失败收尾把 working 改回 false", s.working)
    }
}
