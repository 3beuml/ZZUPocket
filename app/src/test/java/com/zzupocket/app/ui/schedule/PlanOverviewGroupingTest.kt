package com.zzupocket.app.ui.schedule

import com.zzupocket.app.domain.Plan
import com.zzupocket.app.domain.PlanKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 「我的日程」列表的分组排序（issue #26 的配套列表页）。 */
class PlanOverviewGroupingTest {
    private fun plan(
        code: String,
        name: String,
        weekday: Int = 1,
        start: Int = 1,
        end: Int = 2,
        weeks: List<Int> = listOf(7),
    ) = Plan(
        code = code, semesterId = 194, name = name, weekday = weekday,
        startUnit = start, endUnit = end, weeks = weeks, roomText = null, colorKey = null,
    )

    @Test fun `按星期升序分组 组内按节次再按名称`() {
        val plans = listOf(
            plan("P3", "周三的", weekday = 3, start = 1),
            plan("P1", "周一晚", weekday = 1, start = 5),
            plan("P2", "周一早", weekday = 1, start = 1),
            plan("P4", "同节次B", weekday = 1, start = 1),
            plan("P5", "同节次A", weekday = 1, start = 1),
        )
        val groups = groupPlansByWeekday(plans)
        assertEquals(listOf(1, 3), groups.map { it.weekday })
        assertEquals(
            listOf("同节次A", "同节次B", "周一早", "周一晚"),
            groups.first().plans.map { it.name },
        )
        assertEquals(listOf("周三的"), groups.last().plans.map { it.name })
    }

    @Test fun `只收自己加的日程 手动补录的课程不重复出现在这里`() {
        val event = plan("P1", "写作业")
        // code 前缀 C = PlanKind.COURSE：它已经在课程总览的课程区里了
        val manual = plan("C1", "手动补录的课")
        val groups = groupPlansByWeekday(listOf(event, manual))
        assertEquals(1, groups.size)
        assertEquals(listOf("写作业"), groups.single().plans.map { it.name })
        assertEquals(PlanKind.COURSE, manual.kind)
    }

    @Test fun `没有日程的星期不产出空分组`() {
        val groups = groupPlansByWeekday(listOf(plan("P1", "只有周一", weekday = 1)))
        assertEquals(listOf(1), groups.map { it.weekday })
    }

    @Test fun `空列表返回空 不会崩`() {
        assertTrue(groupPlansByWeekday(emptyList()).isEmpty())
    }

    @Test fun `同一天同节次同名的两条也保持稳定顺序`() {
        val a = plan("PA", "同一个名字", weekday = 2, start = 3)
        val b = plan("PB", "同一个名字", weekday = 2, start = 3)
        val first = groupPlansByWeekday(listOf(b, a)).single().plans.map { it.code }
        val second = groupPlansByWeekday(listOf(a, b)).single().plans.map { it.code }
        assertEquals("输入顺序不该影响结果", first, second)
        assertEquals(listOf("PA", "PB"), first)
    }

    @Test fun `多条日程跨多天时每天的条数正确`() {
        val plans = listOf(
            plan("P1", "周一1", weekday = 1, start = 1),
            plan("P2", "周一2", weekday = 1, start = 3),
            plan("P3", "周二1", weekday = 2, start = 2),
        )
        val groups = groupPlansByWeekday(plans)
        assertEquals(listOf(2, 1), groups.map { it.plans.size })
    }
}
