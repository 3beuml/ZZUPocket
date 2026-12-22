package com.zzupocket.app.ui.today

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 首页模块自定义的解析规则（issue #19）；2026-12-20 起功能宫格是固定模块 */
class TodayModulesTest {

    private fun visible(layout: List<Pair<String, Boolean>>, id: String): Boolean =
        layout.first { it.first == id }.second

    @Test
    fun `无自定义时按默认顺序全可见`() {
        val layout = TodayModules.resolved(emptyList(), emptySet())
        assertEquals(TodayModules.DEFAULT_ORDER, layout.map { it.first })
        assertTrue(layout.all { it.second })
    }

    @Test
    fun `时间轴和功能宫格钉在最前 用户调不动也藏不掉`() {
        // 用户想把它们挪到后面，并尝试隐藏
        val layout = TodayModules.resolved(
            listOf(
                TodayModules.TODAY_MODULE_GRID,
                TodayModules.TODAY_MODULE_CARD,
                TodayModules.TODAY_MODULE_TIMELINE,
            ),
            setOf(TodayModules.TODAY_MODULE_TIMELINE, TodayModules.TODAY_MODULE_GRID),
        )
        // 用户表里没有日程和电量：按规则补到末尾
        assertEquals(
            listOf(
                TodayModules.TODAY_MODULE_TIMELINE,
                TodayModules.TODAY_MODULE_GRID,
                TodayModules.TODAY_MODULE_CARD,
                TodayModules.TODAY_MODULE_SCHEDULE,
                TodayModules.TODAY_MODULE_ELECTRICITY,
            ),
            layout.map { it.first },
        )
        assertTrue("时间轴依旧可见", layout.first().second)
        assertTrue(
            "功能宫格是功能入口的总入口，藏掉就没地方进那些功能了",
            visible(layout, TodayModules.TODAY_MODULE_GRID),
        )
    }

    @Test
    fun `隐藏的模块不再渲染`() {
        val layout = TodayModules.resolved(
            emptyList(),
            setOf(TodayModules.TODAY_MODULE_CARD, TodayModules.TODAY_MODULE_SCHEDULE),
        )
        assertFalse(visible(layout, TodayModules.TODAY_MODULE_CARD))
        assertFalse(visible(layout, TodayModules.TODAY_MODULE_SCHEDULE))
        // 其余模块不受影响
        assertTrue(visible(layout, TodayModules.TODAY_MODULE_ELECTRICITY))
    }

    @Test
    fun `未知 id 被丢弃、缺省模块按默认顺序补到末尾`() {
        // 用户表里混进一个不存在的 id；且时间轴 / 宫格 / 日程不在用户表里
        //（模拟用户表是旧版本存下的、新版本加了新模块的场景）：
        // 规则 = 用户顺序原样保留 + 缺省模块按默认顺序**追加到末尾** + 固定模块钉最前。
        // 不能因为升级就把用户已经调好的版式重排。
        val layout = TodayModules.resolved(
            listOf("ghost", TodayModules.TODAY_MODULE_CARD, TodayModules.TODAY_MODULE_ELECTRICITY),
            emptySet(),
        )
        assertEquals(
            listOf(
                TodayModules.TODAY_MODULE_TIMELINE,
                TodayModules.TODAY_MODULE_GRID,
                TodayModules.TODAY_MODULE_CARD,
                TodayModules.TODAY_MODULE_ELECTRICITY,
                TodayModules.TODAY_MODULE_SCHEDULE,
            ),
            layout.map { it.first },
        )
    }

    @Test
    fun `旧版本的三行快速入口并入功能宫格 当初隐藏过哪一行都不影响宫格`() {
        // 老用户的顺序表和隐藏集合里还有「图书馆 / 空教室 / 充电桩」三行（已下线）
        val layout = TodayModules.resolved(
            listOf(
                TodayModules.TODAY_MODULE_TIMELINE,
                TodayModules.TODAY_MODULE_SCHEDULE,
                "library",
                "rooms",
                "charge",
                TodayModules.TODAY_MODULE_ELECTRICITY,
                TodayModules.TODAY_MODULE_CARD,
            ),
            setOf("library", "rooms", "charge"),
        )
        assertEquals(
            listOf(
                TodayModules.TODAY_MODULE_TIMELINE,
                TodayModules.TODAY_MODULE_GRID,
                TodayModules.TODAY_MODULE_SCHEDULE,
                TodayModules.TODAY_MODULE_ELECTRICITY,
                TodayModules.TODAY_MODULE_CARD,
            ),
            layout.map { it.first },
        )
        assertTrue(visible(layout, TodayModules.TODAY_MODULE_GRID))
        assertTrue("用户只隐藏过那三行，其余照旧可见", visible(layout, TodayModules.TODAY_MODULE_CARD))
    }

    @Test
    fun `重复 id 去重`() {
        val layout = TodayModules.resolved(
            listOf(TodayModules.TODAY_MODULE_CARD, TodayModules.TODAY_MODULE_CARD),
            emptySet(),
        )
        assertEquals(
            layout.map { it.first }.count { it == TodayModules.TODAY_MODULE_CARD },
            1,
        )
    }

    @Test
    fun `编辑器里能改的模块都有名字 固定模块不在其中`() {
        val editable = TodayModules.DEFAULT_ORDER.filter { it !in TodayModules.PINNED }
        assertEquals(TodayModules.LABELS.keys, editable.toSet())
    }
}
