package com.zzupocket.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * 课内安排（issue #26）：在已经上课的节次里排自己的事。
 *
 * 核心诉求：毛概 3–4 节里排「写物理作业」，**不再**判成课程冲突、不再只能二选一。
 */
class NestedPlansTest {
    private fun course(
        code: String,
        start: Int,
        end: Int,
        name: String = "课程$code",
        week: Int = 7,
        day: Int = 2,
        source: String = "eas",
    ) = Session(
        id = "$source-$code-$week-$day-$start-$end", semesterId = 194, source = source,
        courseCode = code, courseName = name, weekIndex = week, weekday = day,
        startUnit = start, endUnit = end, date = null, startTime = null, endTime = null,
        teacherName = null, roomText = null, campusText = null, color = null,
    )

    /** 自己加的日程（code 前缀 P = PlanKind.EVENT） */
    private fun plan(
        code: String,
        start: Int,
        end: Int,
        name: String = "安排$code",
        week: Int = 7,
        day: Int = 2,
    ) = course(code, start, end, name = name, week = week, day = day, source = SOURCE_PLAN)

    @Test fun `毛概里排写物理作业不再算冲突 且挂到课程块上`() {
        val mao = course("mao", 3, 4, name = "毛概")
        val homework = plan("P1", 3, 4, name = "写物理作业")
        val block = scheduleBlocks(listOf(mao, homework)).single()
        assertFalse("课内安排不应该再触发冲突", block.isConflict)
        assertFalse(block.showPlaceholder)
        assertEquals("毛概", block.displaySession.courseName)
        assertEquals(listOf("写物理作业"), block.nested.map { it.courseName })
        assertEquals(3..4, block.startUnit..block.endUnit)
    }

    @Test fun `安排落在更长的课程里也嵌套 例如四节课里的后两节`() {
        val course = course("A", 1, 4)
        val homework = plan("P1", 3, 4)
        val block = scheduleBlocks(listOf(course, homework)).single()
        assertFalse(block.isConflict)
        assertEquals(1..4, block.startUnit..block.endUnit)
        assertEquals(1, block.nested.size)
    }

    @Test fun `部分越界的安排照旧算冲突 不会被无声吞掉`() {
        val course = course("A", 3, 4)
        val homework = plan("P1", 4, 5)
        val blocks = scheduleBlocks(listOf(course, homework))
        assertEquals(listOf(3..3, 4..4, 5..5), blocks.map { it.startUnit..it.endUnit })
        assertTrue("越界不能嵌套", blocks.none { it.hasNested })
        val overlap = blocks.first { it.startUnit == 4 }
        assertTrue("重叠那节仍是冲突", overlap.showPlaceholder)
        assertEquals(setOf("A", "P1"), overlap.sessions.map { it.courseCode }.toSet())
    }

    @Test fun `手动补录的课程不参与嵌套 仍然按冲突处理`() {
        val real = course("A", 3, 4)
        // code 前缀 C = PlanKind.COURSE，是"另一门课"，不是课内安排
        val manual = course("C1", 3, 4, source = SOURCE_PLAN)
        assertFalse(manual.isNestablePlan())
        val block = scheduleBlocks(listOf(real, manual)).single()
        assertTrue(block.isConflict)
        assertTrue(block.showPlaceholder)
        assertTrue("补录课程不该被当成课内安排", block.nested.isEmpty())
    }

    @Test fun `两条日程排在同一节课上 不互相吞并`() {
        val course = course("A", 1, 4)
        val homework = plan("P1", 1, 2, name = "写作业")
        val reading = plan("P2", 3, 4, name = "看论文")
        val block = scheduleBlocks(listOf(course, homework, reading)).single()
        assertFalse(block.isConflict)
        assertEquals(listOf("写作业", "看论文"), block.nested.map { it.courseName })
        assertEquals(4, block.endUnit)
    }

    @Test fun `课程本身就是冲突时不往里塞安排`() {
        val a = course("A", 1, 4)
        val b = course("B", 3, 4)
        val homework = plan("P1", 3, 4)
        val blocks = scheduleBlocks(listOf(a, b, homework))
        // 1-2 只有 A，3-4 是 A/B 冲突 + 越界进来的 P1
        assertTrue("冲突段不应嵌套", blocks.none { it.hasNested })
        val conflictBlock = blocks.first { it.isConflict }
        assertEquals(setOf("A", "B", "P1"), conflictBlock.sessions.map { it.courseCode }.toSet())
    }

    @Test fun `部分重叠的课程里 落在各自独占段的安排分别嵌套`() {
        // 甲 1-2 / 冲突 3-4 / 乙 5-6：两侧独占段里的安排各自嵌进对应课程
        val a = course("A", 1, 4)
        val b = course("B", 3, 6)
        val earlyHomework = plan("P1", 1, 2, name = "早起背单词")
        val lateHomework = plan("P2", 5, 6, name = "写总结")
        val blocks = scheduleBlocks(listOf(a, b, earlyHomework, lateHomework))
        val nestedPlans = blocks.flatMap { block -> block.nested.map { it.courseName } }
        assertEquals(setOf("早起背单词", "写总结"), nestedPlans.toSet())
        assertTrue("冲突段仍然是冲突", blocks.any { it.isConflict })
        assertTrue("嵌套块本身不是冲突", blocks.filter { it.hasNested }.none { it.isConflict })
        // 越界落到冲突段的安排留在原处，不丢
        val stray = plan("P3", 3, 4, name = "夹在冲突里")
        val withStray = scheduleBlocks(listOf(a, b, stray))
        assertTrue(withStray.none { it.hasNested })
        assertTrue(withStray.flatMap { it.sessions }.any { it.courseName == "夹在冲突里" })
    }

    @Test fun `逐周独立 有安排的周嵌套 没安排的周仍是普通课程`() {
        val week7 = course("A", 3, 4, week = 7)
        val week8 = course("A", 3, 4, week = 8)
        val blocks = scheduleBlocks(listOf(week7, week8, plan("P1", 3, 4, week = 7)))
        val byWeek = blocks.associateBy { it.weekIndex }
        assertTrue(byWeek.getValue(7).hasNested)
        assertFalse(byWeek.getValue(8).hasNested)
        assertFalse(byWeek.getValue(8).isConflict)
        assertEquals(3..4, byWeek.getValue(8).startUnit..byWeek.getValue(8).endUnit)
    }

    @Test fun `显示方式按周保存 只看课程时安排收起但数据还在`() {
        val course = course("A", 3, 4)
        val homework = plan("P1", 3, 4)
        val base = scheduleBlocks(listOf(course, homework)).single()
        assertEquals(NestedDisplayMode.DEFAULT, base.effectiveNestedMode)
        assertEquals(1, base.visibleNested.size)

        val hidePlans = NestedDisplayChoice(194, base.nestedKey, 7, NestedDisplayMode.COURSE)
        val courseOnly = scheduleBlocks(listOf(course, homework), nestedChoices = listOf(hidePlans)).single()
        assertTrue("收起后不该显示安排", courseOnly.visibleNested.isEmpty())
        assertEquals("数据必须保留，切回来还在", listOf("安排P1"), courseOnly.nested.map { it.courseName })
        assertTrue(courseOnly.showCourseTitle)

        val onlyPlans = NestedDisplayChoice(194, base.nestedKey, 7, NestedDisplayMode.PLANS)
        val plansOnly = scheduleBlocks(listOf(course, homework), nestedChoices = listOf(onlyPlans)).single()
        assertEquals(1, plansOnly.visibleNested.size)
    }

    @Test fun `显示方式只作用于选中的那一周`() {
        val week7 = course("A", 3, 4, week = 7)
        val week8 = course("A", 3, 4, week = 8)
        val plans = listOf(plan("P1", 3, 4, week = 7), plan("P1", 3, 4, week = 8))
        val base = scheduleBlocks(listOf(week7, week8) + plans).associateBy { it.weekIndex }
        val choice = NestedDisplayChoice(194, base.getValue(7).nestedKey, 7, NestedDisplayMode.COURSE)
        val out = scheduleBlocks(listOf(week7, week8) + plans, nestedChoices = listOf(choice)).associateBy { it.weekIndex }
        assertTrue(out.getValue(7).visibleNested.isEmpty())
        assertEquals("第 8 周不受第 7 周的选择影响", 1, out.getValue(8).visibleNested.size)
    }

    @Test fun `改名和重新同步不会让已选的显示方式失效`() {
        val block = scheduleBlocks(listOf(course("A", 3, 4), plan("P1", 3, 4))).single()
        val choice = NestedDisplayChoice(194, block.nestedKey, 7, NestedDisplayMode.COURSE)
        val renamed = scheduleBlocks(
            listOf(
                course("A", 3, 4, name = "毛概（新）").copy(id = "新id1"),
                plan("P1", 3, 4, name = "写物理作业（改）").copy(id = "新id2", color = "RED"),
            ),
            nestedChoices = listOf(choice),
        ).single()
        assertEquals(NestedDisplayMode.COURSE, renamed.effectiveNestedMode)
        assertTrue(renamed.visibleNested.isEmpty())
    }

    @Test fun `安排被移到不再重叠的时段后 回到独立显示`() {
        val course = course("A", 3, 4)
        val before = scheduleBlocks(listOf(course, plan("P1", 3, 4))).single()
        assertTrue(before.hasNested)
        val after = scheduleBlocks(listOf(course, plan("P1", 7, 8)))
        assertEquals(2, after.size)
        assertTrue(after.none { it.hasNested })
        assertEquals(7..8, after.last().startUnit..after.last().endUnit)
    }

    @Test fun `nestedKey 与 conflictKey 互不相同 且不含显示文本`() {
        val block = scheduleBlocks(listOf(course("A", 3, 4), plan("P1", 3, 4))).single()
        assertNotEquals(block.nestedKey, block.conflictKey)
        // 只改课名：两个键都不该变
        val renamedBlock = scheduleBlocks(listOf(course("A", 3, 4, name = "改名了"), plan("P1", 3, 4, name = "也改名了"))).single()
        assertEquals(block.nestedKey, renamedBlock.nestedKey)
        assertEquals(block.conflictKey, renamedBlock.conflictKey)
    }

    @Test fun `课程长度变了 安排不再被包含时退回冲突态`() {
        val plan = plan("P1", 3, 4)
        val wide = scheduleBlocks(listOf(course("A", 3, 5), plan)).single()
        assertTrue(wide.hasNested)
        // 教务重同步后这门课变成 3 节：安排 4-5 越界 → 不能再嵌
        val narrow = scheduleBlocks(listOf(course("A", 3, 3), plan))
        assertTrue(narrow.none { it.hasNested })
        assertTrue(narrow.size > 1)
    }

    @Test fun `全局默认生效 但单格保存的选择优先于它`() {
        val course = course("A", 3, 4)
        val homework = plan("P1", 3, 4)
        // 全局默认「只看课程」
        val global = scheduleBlocks(
            listOf(course, homework),
            nestedDefault = NestedDisplayMode.COURSE,
        ).single()
        assertEquals(NestedDisplayMode.COURSE, global.effectiveNestedMode)
        assertTrue(global.visibleNested.isEmpty())

        // 这一格单独选了「只看安排」→ 覆盖全局
        val choice = NestedDisplayChoice(194, global.nestedKey, 7, NestedDisplayMode.PLANS)
        val overridden = scheduleBlocks(
            listOf(course, homework),
            nestedChoices = listOf(choice),
            nestedDefault = NestedDisplayMode.COURSE,
        ).single()
        assertEquals(NestedDisplayMode.PLANS, overridden.effectiveNestedMode)
        assertEquals(1, overridden.visibleNested.size)
    }

    @Test fun `没有全局默认时用内置默认`() {
        val block = scheduleBlocks(listOf(course("A", 3, 4), plan("P1", 3, 4))).single()
        assertEquals(NestedDisplayMode.DEFAULT, block.effectiveNestedMode)
        assertEquals(NestedDisplayMode.BOTH, block.effectiveNestedMode)
        assertEquals(1, block.visibleNested.size)
    }

    @Test fun `全局默认不影响没有安排的普通课程`() {
        val blocks = scheduleBlocks(
            listOf(course("A", 3, 4)),
            nestedDefault = NestedDisplayMode.PLANS,
        ).single()
        assertFalse(blocks.hasNested)
        assertEquals(null, blocks.nestedMode)
        assertTrue(blocks.showCourseTitle)
    }

    @Test fun `随机时段下 嵌套与独立显示都不会丢安排`() {
        val random = Random(26)
        repeat(400) {
            val day = 1 + random.nextInt(7)
            val week = 1 + random.nextInt(18)
            val start = 1 + random.nextInt(10)
            val end = start + random.nextInt(11 - start)
            val course = course("A", start, end, week = week, day = day)
            val pStart = 1 + random.nextInt(10)
            val pEnd = pStart + random.nextInt(11 - pStart)
            val homework = plan("P1", pStart, pEnd, week = week, day = day)
            val contained = pStart >= start && pEnd <= end
            val blocks = scheduleBlocks(listOf(course, homework))
            val detail = "course=$start-$end plan=$pStart-$pEnd :: " + blocks.joinToString(" | ") {
                "${it.startUnit}-${it.endUnit} s=[${it.sessions.joinToString { s -> s.courseCode + "@" + s.startUnit + "-" + s.endUnit }}]" +
                    " n=[${it.nested.joinToString { s -> s.courseCode }}]"
            }
            // 记录**跨段出现多次是正常的**（一条 1-6 的课被切成 1-2/3-4 就是两条块都带着它），
            // 所以核对的是"每一节的占用都对得上"，而不是"整条记录出现次数"。
            // 嵌套后的安排是**整块**的属性（挂在 1-7 的课程块上），不再逐节计入占用，
            // 因此逐节核对只对没嵌套的情况有意义。
            fun occupiedAt(unit: Int): Set<String> {
                val block = blocks.firstOrNull { unit in it.startUnit..it.endUnit }
                    ?: org.junit.Assert.fail("第 $unit 节没有落点：$detail").let { return emptySet() }
                return buildSet {
                    if (block.sessions.any { it.id == course.id }) add("C")
                    if (!contained && block.sessions.any { it.id == homework.id }) add("P")
                    // 嵌套后安排不再算进 sessions —— 这正是本期要的"不冲突"
                }
            }
            for (unit in 1..10) {
                val expected = buildSet {
                    if (unit in start..end) add("C")
                    if (!contained && unit in pStart..pEnd) add("P")
                }
                if (expected.isEmpty()) continue // 两边都没占的节次本来就没有块
                val actual = occupiedAt(unit)
                if (actual != expected) {
                    org.junit.Assert.fail("第 $unit 节占用不对：期望 $expected 实际 $actual · $detail")
                }
            }
            assertEquals("包含关系决定是否嵌套", contained, blocks.any { it.hasNested })
            if (contained) {
                assertEquals("嵌套时这段不该再出冲突", 1, blocks.size)
                assertFalse(blocks.single().isConflict)
                assertEquals("课程块覆盖整段课程", start..end, blocks.single().startUnit..blocks.single().endUnit)
                assertEquals("安排整体挂在这一块上", 1, blocks.single().nested.size)
            }
            assertTrue(blocks.isNotEmpty())
        }
    }
}
