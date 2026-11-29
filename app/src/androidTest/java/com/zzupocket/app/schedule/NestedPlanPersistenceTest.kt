package com.zzupocket.app.schedule

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zzupocket.app.core.AppGraph
import com.zzupocket.app.data.db.AppDatabase
import com.zzupocket.app.data.repo.ScheduleRepository
import com.zzupocket.app.domain.Course
import com.zzupocket.app.domain.NestedDisplayMode
import com.zzupocket.app.domain.PlanSpec
import com.zzupocket.app.domain.Session
import com.zzupocket.app.domain.scheduleBlocks
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * 课内安排（issue #26）走真实 Room 的持久化验收：
 * 保存显示方式 → 重新同步 → 关闭重开数据库，选择仍在；撞课检查对课内安排不报警。
 *
 * 用独立测试库，不碰用户课表，也没有任何真实课程/账号数据。
 */
@RunWith(AndroidJUnit4::class)
class NestedPlanPersistenceTest {
    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repo: ScheduleRepository
    private val databaseName = "nested-plan-test-${UUID.randomUUID()}.db"

    @Before fun open() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        reopen()
    }

    private fun reopen() {
        db = Room.databaseBuilder(context, AppDatabase::class.java, databaseName).build()
        repo = ScheduleRepository(db, AppGraph.easClient, AppGraph.authRepository)
    }

    @After fun close() {
        db.close()
        context.deleteDatabase(databaseName)
    }

    private fun course(week: Int = 7) = Session(
        id = "eas-mao-$week", semesterId = 194, source = "eas", courseCode = "mao",
        courseName = "毛概", weekIndex = week, weekday = 2, startUnit = 3, endUnit = 4,
        date = null, startTime = null, endTime = null, teacherName = null,
        roomText = "南2 206", campusText = null, color = null,
    )

    private suspend fun sync(rows: List<Session>) {
        val courses = rows.groupBy { it.courseCode }.map { (code, list) ->
            Course("194:$code", 194, code, list.first().courseName, 0.0, null, emptyList(), list)
        }
        repo.saveTimetable("eas", 194, rows, courses)
    }

    private fun planSpec(start: Int = 3, end: Int = 4, weeks: List<Int> = listOf(7, 8)) = PlanSpec(
        semesterId = 194, name = "写物理作业", weekday = 2, startUnit = start, endUnit = end,
        weeks = weeks,
    )

    @Test fun nestedPlanSurvivesSyncAndDatabaseReopen() = runBlocking {
        sync(listOf(course(7), course(8)))
        val code = repo.savePlan(planSpec())
        var blocks = scheduleBlocks(repo.sessionsOfSemester(194), nestedChoices = repo.nestedDisplayChoices(194))
        // 第 7、8 周各一条块（同一门课、不同教学周，本来就不合并）
        assertEquals(2, blocks.size)
        blocks.forEach { block ->
            assertFalse("课内安排不该算冲突", block.isConflict)
            assertEquals(listOf("写物理作业"), block.nested.map { it.courseName })
        }

        // 选「只看课程」→ 只作用于第 7 周
        repo.saveNestedDisplay(blocks.first { it.weekIndex == 7 }, setOf(7), NestedDisplayMode.COURSE)

        // 模拟重新同步（记录 id、课名都变）+ 关闭重开数据库
        sync(listOf(course(7).copy(id = "new-7", courseName = "毛概（新）"), course(8).copy(id = "new-8")))
        db.close()
        reopen()

        val reopened = scheduleBlocks(repo.sessionsOfSemester(194), nestedChoices = repo.nestedDisplayChoices(194))
        assertEquals("一门课两周一共有两条块", 2, reopened.size)
        val byWeek = reopened.associateBy { it.weekIndex }
        assertEquals("第 7 周按选择收起", NestedDisplayMode.COURSE, byWeek.getValue(7).effectiveNestedMode)
        assertTrue(byWeek.getValue(7).visibleNested.isEmpty())
        assertEquals("第 8 周不受影响", NestedDisplayMode.DEFAULT, byWeek.getValue(8).effectiveNestedMode)
        assertEquals(1, byWeek.getValue(8).visibleNested.size)
        assertFalse(reopened.any { it.isConflict })
        assertEquals("安排本身还在库里", listOf(code), repo.customPlans(194).map { it.code })
    }

    @Test fun completeNestedPlanDoesNotWarnButPartialOverlapDoes() = runBlocking {
        sync(listOf(course(7), course(8)))
        // 完整落在毛概 3-4 里 → 不提醒
        assertTrue("课内安排不该弹撞课", repo.planConflicts(194, planSpec(3, 4)).isEmpty())
        // 越界到 5 节 → 提醒
        assertTrue("越界仍要提醒", repo.planConflicts(194, planSpec(4, 5)).isNotEmpty())
        // 完全不重叠 → 不提醒
        assertTrue(repo.planConflicts(194, planSpec(7, 8)).isEmpty())
    }

    @Test fun deletingThePlanRestoresPlainCourseCell() = runBlocking {
        sync(listOf(course(7)))
        val code = repo.savePlan(planSpec(weeks = listOf(7)))
        assertTrue(scheduleBlocks(repo.sessionsOfSemester(194)).single().hasNested)
        repo.deletePlan(194, code)
        val after = scheduleBlocks(repo.sessionsOfSemester(194)).single()
        assertFalse(after.hasNested)
        assertFalse(after.isConflict)
        assertEquals("毛概", after.displaySession.courseName)
    }
}
