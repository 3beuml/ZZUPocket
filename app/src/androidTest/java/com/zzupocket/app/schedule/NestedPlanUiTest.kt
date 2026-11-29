package com.zzupocket.app.schedule

import android.graphics.Bitmap
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zzupocket.app.data.prefs.BlockBorder
import com.zzupocket.app.data.prefs.CourseColorMode
import com.zzupocket.app.data.prefs.DarkMode
import com.zzupocket.app.data.prefs.GridDensity
import com.zzupocket.app.data.prefs.ThemePreset
import com.zzupocket.app.data.prefs.UiPrefs
import com.zzupocket.app.domain.ConflictDisplayChoice
import com.zzupocket.app.domain.Course
import com.zzupocket.app.domain.NestedDisplayChoice
import com.zzupocket.app.domain.NestedDisplayMode
import com.zzupocket.app.domain.ScheduleBlock
import com.zzupocket.app.domain.Session
import com.zzupocket.app.domain.scheduleBlocks
import com.zzupocket.app.ui.schedule.CourseDetailSheet
import com.zzupocket.app.ui.schedule.ScheduleGrid
import com.zzupocket.app.ui.theme.ZZUPocketTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate

/**
 * 课内安排（issue #26）的界面验收：毛概 3–4 节里排「写物理作业」时，
 * 同一个格子里同时显示课名与安排，而**不再**出现「课程冲突」占位。
 */
@RunWith(AndroidJUnit4::class)
class NestedPlanUiTest {
    @get:Rule val compose = createComposeRule()

    private fun course(
        code: String,
        name: String,
        day: Int = 2,
        start: Int = 3,
        end: Int = 4,
        week: Int = 7,
        source: String = "eas",
    ) = Session(
        id = "$source-$code-$day-$start-$week", semesterId = 194, source = source, courseCode = code,
        courseName = name, weekIndex = week, weekday = day, startUnit = start, endUnit = end,
        date = null, startTime = null, endTime = null, teacherName = null,
        roomText = "南2 206", campusText = null, color = null,
    )

    private val mao = course("mao", "毛概")
    private val homework = course("P1", "写物理作业", source = "custom").copy(color = "RED")
    private val rows = listOf(mao, homework)

    @Test fun nestedPlanSharesTheCourseCellWithoutConflictPlaceholder() {
        var prefs by mutableStateOf(UiPrefs(liveOutlineEnabled = false, darkMode = DarkMode.LIGHT))
        var clickedBlock: ScheduleBlock? = null
        var clickedPlan: Session? = null
        compose.setContent {
            ZZUPocketTheme(darkMode = DarkMode.LIGHT, preset = ThemePreset.AMBER) {
                Surface {
                    ScheduleGrid(
                        sessions = rows,
                        periods = emptyList(),
                        prefs = prefs,
                        weekMonday = LocalDate.of(2026, 10, 19),
                        conflictChoices = emptyList(),
                        nestedChoices = emptyList(),
                        onBlockClick = { clickedBlock = it },
                        onNestedPlanClick = { clickedPlan = it },
                    )
                }
            }
        }

        // 冲突占位必须消失；格子里**不**出现安排名（那会挤掉课名和地点）
        compose.onAllNodes(hasText("课程冲突") or hasText("课程\n冲突"), useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithText("毛概").assertIsDisplayed()
        compose.onAllNodes(hasText("写物理作业"), useUnmergedTree = true).assertCountEquals(0)

        // 无障碍描述告诉读屏用户"这一节还有安排"，具体名字在详情里
        compose.onNodeWithContentDescription("毛概，另有 1 条课内安排").assertIsDisplayed()
        // 点课名 → 进课程详情（安排在那里看）
        compose.onNodeWithText("毛概").performClick()
        compose.runOnIdle { assertFalse(clickedBlock!!.isConflict) }

        GridDensity.entries.forEach { density ->
            compose.runOnIdle { prefs = prefs.copy(density = density) }
            // 各档密度下课程信息都必须完整（这是这一版的核心回归目标）
            compose.onNodeWithText("毛概").assertIsDisplayed()
            compose.onAllNodes(hasText("写物理作业"), useUnmergedTree = true).assertCountEquals(0)
            screenshot("nested-grid-${density.name.lowercase()}")
        }
    }

    @Test fun chooseWhatThisLessonShowsPerWeek() {
        val base = scheduleBlocks(rows).single()
        var choices by mutableStateOf(emptyList<NestedDisplayChoice>())
        compose.setContent {
            ZZUPocketTheme(darkMode = DarkMode.LIGHT, preset = ThemePreset.AMBER) {
                Surface {
                    ScheduleGrid(
                        sessions = rows,
                        periods = emptyList(),
                        prefs = UiPrefs(liveOutlineEnabled = false, darkMode = DarkMode.LIGHT),
                        weekMonday = LocalDate.of(2026, 10, 19),
                        conflictChoices = emptyList(),
                        nestedChoices = choices,
                        onBlockClick = {},
                    )
                }
            }
        }
        compose.onAllNodes(hasText("写物理作业"), useUnmergedTree = true).assertCountEquals(0)
        screenshot("nested-badge-on")

        // 关掉角标：格子里什么都不变，只是不再有那个圆点
        compose.runOnIdle {
            choices = listOf(NestedDisplayChoice(194, base.nestedKey, 7, NestedDisplayMode.COURSE))
        }
        compose.onAllNodes(hasText("写物理作业"), useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithText("毛概").assertIsDisplayed()
        screenshot("nested-badge-off")

        // 其它周不受影响
        val otherWeek = rows.map { it.copy(weekIndex = 8) }
        val otherBlock = scheduleBlocks(otherWeek, nestedChoices = choices).single()
        assertTrue("第 8 周不该跟着第 7 周的设置被关掉角标", otherBlock.visibleNested.isNotEmpty())
    }

    @Test fun courseDetailOffersAddingANestedPlan() {
        var added: Course? = null
        compose.setContent {
            ZZUPocketTheme(darkMode = DarkMode.LIGHT, preset = ThemePreset.AMBER) {
                CourseDetailSheet(
                    course = Course("194:mao", 194, "mao", "毛概", 0.0, null, emptyList(), listOf(mao)),
                    onDismiss = {},
                    nestedPlans = listOf(homework),
                    onAddNestedPlan = { added = it },
                    onNestedPlanClick = {},
                )
            }
        }
        compose.onNodeWithText("这节课的安排").assertIsDisplayed()
        compose.onNodeWithText("写物理作业").assertIsDisplayed()
        compose.onNodeWithText("添加课内安排").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("mao", added?.code) }
        screenshot("nested-detail")
    }

    private fun screenshot(name: String) {
        compose.waitForIdle()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.getExternalFilesDir(null), "nested-plan-screenshots").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { output ->
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, output)
        }
    }
}
