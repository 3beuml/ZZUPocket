package com.zzupocket.app.data.repo

import com.zzupocket.app.data.gms.GradSchedulePort
import com.zzupocket.app.data.prefs.UiPrefsStore
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDate

/**
 * [TodayTimetable] 的取消语义回归测试。
 *
 * 旧实现在每个分支外面包 `runCatching { ... }`，而里面全是 suspend 的 Room / DataStore 读取：
 *  - 取消被吞掉后会继续读研究生分支，把「半截结果」当正常返回值（今日页/组件可能拿到空课表）；
 *  - [TodayTimetable.currentWeekAt] 被取消时还会退回去用研究生周次，把取消伪装成「本周有课」。
 * 现在统一改用 `runCatchingCancellable`：非取消失败仍按原来的「空表 / null / fallback」处理，
 * 取消必须原样上抛给调用方的 withTimeoutOrNull / 协程作用域。
 */
class TodayTimetableCancellationTest {

    private val date = LocalDate.of(2026, 12, 18)
    private val repo = mockk<ScheduleRepository>(relaxed = true)
    private val prefs = mockk<UiPrefsStore>(relaxed = true)

    private suspend fun <T> assertCancellationThrown(cancel: CancellationException, block: suspend () -> T) {
        try {
            block()
            fail("取消被吞掉了：本应上抛 CancellationException")
        } catch (e: CancellationException) {
            // 异常穿过 mockk / 测试调度器边界时可能带堆栈恢复副本；断言类型与消息即可。
            assertTrue("应上抛取消异常，实际：${e::class.simpleName}", e is CancellationException)
            assertEquals("应保留原取消原因", cancel.message, e.message)
        }
    }

    @Test
    fun `sessionsOn 本科读取被取消时不会继续读研究生分支`() = runTest {
        val cancel = CancellationException("本科读取被取消")
        coEvery { repo.currentSemester() } coAnswers { throw cancel }
        val grad = mockk<GradSchedulePort>(relaxed = true)

        assertCancellationThrown(cancel) {
            TodayTimetable.sessionsOn(repo, prefs, date, grad)
        }
    }

    @Test
    fun `sessionsOn 研究生周次读取被取消时不会返回本科部分结果`() = runTest {
        val cancel = CancellationException("研究生周次读取被取消")
        coEvery { repo.currentSemester() } returns null
        val grad = mockk<GradSchedulePort>(relaxed = true)
        coEvery { grad.weekAt(any(), any()) } coAnswers { throw cancel }

        assertCancellationThrown(cancel) {
            TodayTimetable.sessionsOn(repo, prefs, date, grad)
        }
    }

    @Test
    fun `currentWeekAt 被取消时不能退回研究生周次冒充成功`() = runTest {
        val cancel = CancellationException("当前学期读取被取消")
        coEvery { repo.currentSemester() } coAnswers { throw cancel }
        val grad = mockk<GradSchedulePort>(relaxed = true)
        coEvery { grad.weekAt(any(), any()) } returns 5

        assertCancellationThrown(cancel) {
            TodayTimetable.currentWeekAt(repo, prefs, date, grad)
        }
    }

    @Test
    fun `hasAnySchedule 被取消时不能靠研究生周次给出真值`() = runTest {
        val cancel = CancellationException("课表数据读取被取消")
        coEvery { repo.currentSemester() } coAnswers { throw cancel }
        val grad = mockk<GradSchedulePort>(relaxed = true)
        coEvery { grad.weekAt(any(), any()) } returns 5

        assertCancellationThrown(cancel) {
            TodayTimetable.hasAnySchedule(repo, prefs, grad)
        }
    }
}
