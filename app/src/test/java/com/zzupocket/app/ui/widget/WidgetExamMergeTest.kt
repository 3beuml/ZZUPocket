package com.zzupocket.app.ui.widget

import com.zzupocket.app.domain.Exam
import com.zzupocket.app.ui.widget.WidgetExamMerge.isExam
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

/**
 * [WidgetExamMerge] 的测试。
 *
 * 小组件渲染在 RemoteViews 里，改完只能等真机看效果，所以**数据合并这一层必须
 * 用单测钉死**：考试有没有进来、有没有盖住同一时段的课、排序对不对。
 * 这样即使暂时没法装机，也能确认逻辑正确。
 */
class WidgetExamMergeTest {

    private val today = LocalDate.of(2026, 12, 15)
    private val tomorrow = today.plusDays(1)

    private fun exam(
        name: String = "示例课程 A",
        date: LocalDate? = today,
        start: LocalTime? = LocalTime.of(9, 0),
        end: LocalTime? = LocalTime.of(11, 0),
        place: String = "示例楼 A-101",
    ) = Exam(
        key = "exam-$name",
        courseName = name,
        examType = "期末考试",
        date = date,
        startTime = start,
        endTime = end,
        place = place,
        seatNumber = "12",
    )

    private fun course(
        name: String = "示例实验课",
        startMin: Int = 8 * 60,
        endMin: Int = 9 * 60 + 40,
    ) = WidgetCourse(
        code = "C1",
        name = name,
        place = "示例楼 B-202",
        startMin = startMin,
        endMin = endMin,
    )

    // ── 单场转换 ──────────────────────────────────────────────────

    @Test
    fun `考试转成课程条目时带上考字与真实时刻`() {
        val c = WidgetExamMerge.toCourse(exam())!!
        assertEquals("考·示例课程 A", c.name)
        assertEquals(9 * 60, c.startMin)
        assertEquals(11 * 60, c.endMin)
        assertEquals("示例楼 A-101", c.place)
    }

    @Test
    fun `考试条目的 code 带前缀，便于界面区分配色`() {
        val c = WidgetExamMerge.toCourse(exam())!!
        assertTrue(c.code.startsWith(WidgetExamMerge.CODE_PREFIX))
        assertTrue(c.isExam())
    }

    @Test
    fun `普通课程不会被误判成考试`() {
        assertFalse(course().isExam())
    }

    @Test
    fun `未排定时刻的考试不转换`() {
        assertNull(WidgetExamMerge.toCourse(exam(start = null)))
        assertNull(WidgetExamMerge.toCourse(exam(end = null)))
    }

    @Test
    fun `考试一律显示真实时刻，即使全局开着按节次显示`() {
        // 考试不知道自己是第几节；而且用户需要知道几点开考
        val c = WidgetExamMerge.toCourse(exam(), timeAsPeriod = true)!!
        assertFalse("考试不该按节次显示", c.timeAsPeriod)
    }

    @Test
    fun `结束早于开始的异常数据给一个合理时长`() {
        val c = WidgetExamMerge.toCourse(
            exam(start = LocalTime.of(11, 0), end = LocalTime.of(9, 0)),
        )!!
        assertTrue("应兜底出正时长", c.endMin > c.startMin)
    }

    // ── 日期过滤 ──────────────────────────────────────────────────

    @Test
    fun `只取今天的考试，明天的不算`() {
        val list = listOf(exam("今天的"), exam("明天的", date = tomorrow))
        val got = WidgetExamMerge.examsToday(list, today)
        assertEquals(1, got.size)
        assertEquals("考·今天的", got.first().name)
    }

    @Test
    fun `未排定日期的考试被跳过`() {
        val got = WidgetExamMerge.examsToday(listOf(exam(date = null)), today)
        assertTrue(got.isEmpty())
    }

    // ── 合并与优先级 ──────────────────────────────────────────────

    @Test
    fun `没有考试时原样返回课程`() {
        val courses = listOf(course())
        val merged = WidgetExamMerge.combine(courses, emptyList())
        assertEquals(courses, merged)
    }

    @Test
    fun `考试与课程时段不重叠时两者共存`() {
        val courses = listOf(course(startMin = 8 * 60, endMin = 9 * 60))
        val exams = listOf(WidgetExamMerge.toCourse(exam(start = LocalTime.of(14, 30), end = LocalTime.of(16, 30)))!!)
        val merged = WidgetExamMerge.combine(courses, exams)
        assertEquals(2, merged.size)
    }

    /**
     * 核心规则：考试与课程重叠时，**只留考试**。
     *
     * 理由：迟到/走错考场比缺一节课严重；而且一行里同时冒出「示例实验课」和
     * 「考·示例课程 A」会让人不知道该按哪个走。
     */
    @Test
    fun `考试盖住同时段的课，只留考试`() {
        val courses = listOf(course(name = "同段课", startMin = 9 * 60, endMin = 10 * 60))
        val exams = listOf(WidgetExamMerge.toCourse(exam(start = LocalTime.of(9, 0), end = LocalTime.of(11, 0)))!!)
        val merged = WidgetExamMerge.combine(courses, exams)
        assertEquals("应只剩考试", 1, merged.size)
        assertTrue(merged.first().isExam())
    }

    @Test
    fun `考试横跨两节课时两节都不显示`() {
        // 考试 09:00-11:00，分别与第 2 节尾、第 3 节重叠
        val courses = listOf(
            course(name = "早课", startMin = 8 * 60, endMin = 9 * 60 + 40),
            course(name = "第二节", startMin = 10 * 60, endMin = 10 * 60 + 45),
            course(name = "不相关", startMin = 15 * 60, endMin = 16 * 60),
        )
        val exams = listOf(
            WidgetExamMerge.toCourse(exam(start = LocalTime.of(9, 0), end = LocalTime.of(11, 0)))!!,
        )
        val merged = WidgetExamMerge.combine(courses, exams)
        assertEquals("应剩考试 + 不相关那节", 2, merged.size)
        assertTrue(merged.any { it.isExam() })
        assertTrue(merged.any { it.name == "不相关" })
    }

    @Test
    fun `合并结果按开始时间排序`() {
        val courses = listOf(
            course(name = "下午课", startMin = 14 * 60, endMin = 15 * 60),
            course(name = "早课", startMin = 8 * 60, endMin = 9 * 60),
        )
        val exams = listOf(
            WidgetExamMerge.toCourse(exam(start = LocalTime.of(11, 0), end = LocalTime.of(13, 0)))!!,
        )
        val merged = WidgetExamMerge.combine(courses, exams)
        val starts = merged.map { it.startMin }
        assertEquals("应按时间升序", starts.sorted(), starts)
    }

    @Test
    fun `多场考试与多节课混合时优先级正确`() {
        val courses = listOf(
            course(name = "课A", startMin = 8 * 60, endMin = 9 * 60),
            course(name = "课B", startMin = 14 * 60, endMin = 15 * 60),
        )
        val exams = listOf(
            WidgetExamMerge.toCourse(exam("考试A", start = LocalTime.of(8, 30), end = LocalTime.of(10, 0)))!!,
            WidgetExamMerge.toCourse(exam("考试B", start = LocalTime.of(14, 30), end = LocalTime.of(16, 0)))!!,
        )
        val merged = WidgetExamMerge.combine(courses, exams)
        assertEquals("两节都被考试盖住，只剩两场考试", 2, merged.size)
        assertTrue(merged.all { it.isExam() })
    }

    @Test
    fun `上午考试不影响下午的课`() {
        val courses = listOf(course(name = "下午课", startMin = 14 * 60, endMin = 15 * 60))
        val exams = listOf(WidgetExamMerge.toCourse(exam(start = LocalTime.of(9, 0), end = LocalTime.of(11, 0)))!!)
        val merged = WidgetExamMerge.mergeToday(courses, listOf(exam()), today)
        assertEquals(2, merged.size)
        assertTrue(merged.any { it.name == "下午课" })
    }
}
