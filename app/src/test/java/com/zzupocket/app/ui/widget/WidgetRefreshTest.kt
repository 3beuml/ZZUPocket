package com.zzupocket.app.ui.widget

import com.zzupocket.app.data.widget.WidgetSnapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * 刷新编排（防抖 + 逐 provider 间隔）的虚拟时间测试。
 *
 * 对应路线图②验收 2「连续改 2 个设置 → updateAppWidget 只调 1 次」：
 *  · [WidgetRefreshGate] 300ms 尾沿防抖：窗口内连续触发合并成一次 flush，最后一次触发不丢；
 *  · 一次 flush 内每个组件 provider 对它的每个 widget id 只调一次渲染（即一次 `updateAppWidget`）；
 *  · 真实 `AppWidgetManager.updateAppWidget` 在渲染函数里按 id 调用；单测用注入的假 sink
 *    （provider 里的 `updates += id`）在**同一调用边界**计数，不需要 Robolectric / Android。
 *  · [WidgetRefreshEngine] 相邻 provider 间隔 300ms，单个 provider 失败不阻断其余组件。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WidgetRefreshTest {

    private val snapshot: WidgetSnapshot = WidgetSnapshot(
        today = LocalDate.of(2026, 9, 29),
        tomorrow = LocalDate.of(2026, 9, 30),
    )

    @Test
    fun `连续修改两个设置_300ms内只触发一次updateAppWidget且取最后一次触发`() = runTest {
        var settingsChanged = 0
        var flushAt = -1L
        val updates = mutableListOf<Int>()
        val gate = WidgetRefreshGate(this, 300L) {
            flushAt = currentTime
            // 一次 flush：一个组件 provider 对其唯一 widget id 渲染一次 = 一次 updateAppWidget
            WidgetRefreshEngine(300L).render(
                snapshot,
                listOf(
                    WidgetRefreshEngine.Provider("NextClassWidget") { s ->
                        assertEquals(snapshot, s)
                        updates += 101
                    },
                ),
            )
        }

        val first = launch {
            settingsChanged += 1
            gate.request()
        }
        advanceTimeBy(100)
        val second = launch {
            settingsChanged += 1
            gate.request()
        }
        advanceUntilIdle()

        assertEquals(2, settingsChanged)
        assertEquals(listOf(101), updates)
        assertEquals(1, updates.size)
        // 最后一次触发在 100ms，尾沿再等 300ms → 400ms 才真正刷新
        assertEquals(400L, flushAt)
        assertTrue(first.isCompleted)
        assertTrue(second.isCompleted)
    }

    @Test
    fun `两次触发间隔超过300ms时各刷新一次updateAppWidget`() = runTest {
        val updates = mutableListOf<Int>()
        val flushTimes = mutableListOf<Long>()
        val gate = WidgetRefreshGate(this, 300L) {
            flushTimes += currentTime
            WidgetRefreshEngine(300L).render(
                snapshot,
                listOf(WidgetRefreshEngine.Provider("NextClassWidget") { updates += 101 }),
            )
        }

        val first = launch { gate.request() }
        advanceTimeBy(350)
        val second = launch { gate.request() }
        advanceUntilIdle()

        assertEquals(listOf(101, 101), updates)
        assertEquals(2, updates.size)
        // 第一次在 300ms 到点刷新；第二次在 350ms 触发 → 650ms 刷新
        assertEquals(listOf(300L, 650L), flushTimes)
        assertTrue(first.isCompleted)
        assertTrue(second.isCompleted)
    }

    @Test
    fun `连续三次触发只刷新一次且最后触发不丢`() = runTest {
        val updates = mutableListOf<Int>()
        val flushTimes = mutableListOf<Long>()
        val gate = WidgetRefreshGate(this, 300L) {
            flushTimes += currentTime
            WidgetRefreshEngine(300L).render(
                snapshot,
                listOf(WidgetRefreshEngine.Provider("TodayClassesWidget") { updates += 202 }),
            )
        }

        launch { gate.request() }
        advanceTimeBy(100)
        launch { gate.request() }
        advanceTimeBy(100)
        launch { gate.request() }
        advanceUntilIdle()

        assertEquals(listOf(202), updates)
        assertEquals(listOf(500L), flushTimes) // 0/100/200 三次触发 → 从 200 起算 300ms
    }

    @Test
    fun `逐provider渲染间隔为300ms且共用同一份快照`() = runTest {
        val times = mutableListOf<Long>()
        val seen = mutableListOf<WidgetSnapshot>()
        val engine = WidgetRefreshEngine()
        val providers = (1..4).map { index ->
            WidgetRefreshEngine.Provider("Widget$index") { s ->
                times += currentTime
                seen += s
            }
        }

        engine.render(snapshot, providers)

        // 第 1 个立即渲染，之后每个 provider 之前 delay(300ms)
        assertEquals(listOf(0L, 300L, 600L, 900L), times)
        assertEquals(4, seen.size)
        assertTrue(seen.all { it === snapshot })
    }

    @Test
    fun `一次防抖刷新内多组件共用快照并按300ms逐provider更新`() = runTest {
        var flushes = 0
        val providerTimes = mutableListOf<Long>()
        val updates = mutableListOf<String>()
        val gate = WidgetRefreshGate(this, 300L) {
            flushes += 1
            val engine = WidgetRefreshEngine(300L)
            val providers = listOf("NextClassWidget", "TodayClassesWidget", "EnergyCardWidget").map { name ->
                WidgetRefreshEngine.Provider(name) { _ ->
                    providerTimes += currentTime
                    updates += name
                }
            }
            engine.render(snapshot, providers)
        }

        launch { gate.request() }
        advanceTimeBy(100)
        launch { gate.request() }
        advanceUntilIdle()

        assertEquals(1, flushes)
        assertEquals(1, updates.count { it == "NextClassWidget" })
        assertEquals(3, updates.size)
        // 窗口 400ms 到点后：第 1 个组件立即，后续各隔 300ms
        assertEquals(listOf(400L, 700L, 1000L), providerTimes)
        assertEquals(listOf("NextClassWidget", "TodayClassesWidget", "EnergyCardWidget"), updates)
    }

    @Test
    fun `单个provider渲染失败不阻断其余provider且间隔继续`() = runTest {
        val errors = mutableListOf<String>()
        val times = mutableListOf<Long>()
        val engine = WidgetRefreshEngine(300L) { name, _ -> errors += name }
        val providers = listOf(
            WidgetRefreshEngine.Provider("EnergyCardWidget") { throw IllegalStateException("渲染失败") },
            WidgetRefreshEngine.Provider("WeekClassesWidget") { _ -> times += currentTime },
        )

        engine.render(snapshot, providers)

        assertEquals(listOf("EnergyCardWidget"), errors)
        assertEquals(listOf(300L), times)
    }

    @Test
    fun `调用方作用域在防抖窗口内被取消时最后一次触发仍会刷新`() = runTest {
        var flushes = 0
        var flushAt = -1L
        val gate = WidgetRefreshGate(this, 300L) {
            flushes += 1
            flushAt = currentTime
        }

        // 模拟 Activity/Compose 作用域在 300ms 窗口内被销毁：计时器挂在应用级作用域上，不受影响
        val caller = launch { gate.request() }
        advanceTimeBy(100)
        caller.cancel()
        advanceUntilIdle()

        assertEquals(1, flushes)
        assertEquals(300L, flushAt)
        assertTrue(caller.isCancelled)
    }

    @Test
    fun `flush进行中再次触发会排到下一轮且新调用方等自己那轮完成`() = runTest {
        val flushStarts = mutableListOf<Long>()
        var secondDone = false
        val gate = WidgetRefreshGate(this, 300L) {
            flushStarts += currentTime
            // 第一轮 flush 持续 200ms（300ms 开始 → 500ms 结束），期间会有新触发进来
            if (flushStarts.size == 1) kotlinx.coroutines.delay(200)
        }

        val first = launch { gate.request() }
        advanceTimeBy(320) // 第一轮 300ms 已开始、仍未结束；此刻再触发一次（320ms）
        val second = launch {
            gate.request()
            secondDone = true
        }
        advanceTimeBy(220) // 到 540ms：第一轮 500ms 已结束，但第二轮要到 620ms 才开始

        assertTrue("第一轮应已结束", first.isCompleted)
        assertFalse("第二轮还没刷，新调用方不能被上一轮提前唤醒", secondDone)

        advanceUntilIdle()

        assertEquals("两轮 flush 各自在 300ms / 620ms 开始", listOf(300L, 620L), flushStarts)
        assertTrue("新调用方应等到自己那一轮完成", second.isCompleted && secondDone)
    }
}
