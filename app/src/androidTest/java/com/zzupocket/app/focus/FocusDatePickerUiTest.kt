package com.zzupocket.app.focus

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.zzupocket.app.data.prefs.DarkMode
import com.zzupocket.app.data.prefs.ThemePreset
import com.zzupocket.app.ui.focus.CountdownManageDialog
import com.zzupocket.app.ui.focus.ManualRecordDialog
import com.zzupocket.app.ui.theme.ZZUPocketTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.TimeZone

@RunWith(AndroidJUnit4::class)
class FocusDatePickerUiTest {
    @get:Rule val compose = createComposeRule()

    private val originalTimeZone = TimeZone.getDefault()

    @After
    fun restoreTimeZone() {
        TimeZone.setDefault(originalTimeZone)
    }

    @Test fun countdownKeepsDateWestOfUtc() = checkCountdown("America/Los_Angeles")
    @Test fun countdownKeepsDateInUtc() = checkCountdown("UTC")
    @Test fun countdownKeepsDateEastOfUtc() = checkCountdown("Asia/Shanghai")

    @Test fun manualRecordKeepsDateWestOfUtc() = checkManualRecord("America/Los_Angeles")
    @Test fun manualRecordKeepsDateInUtc() = checkManualRecord("UTC")
    @Test fun manualRecordKeepsDateEastOfUtc() = checkManualRecord("Asia/Shanghai")

    private fun checkCountdown(zoneName: String) {
        TimeZone.setDefault(TimeZone.getTimeZone(zoneName))
        val zone = ZoneId.of(zoneName)
        var added: Pair<String, Long>? = null
        compose.setContent {
            ZZUPocketTheme(darkMode = DarkMode.LIGHT, preset = ThemePreset.AMBER) {
                CountdownManageDialog(
                    countdowns = emptyList(),
                    enabled = true,
                    onDismiss = {},
                    onAdd = { title, timestamp -> added = title to timestamp },
                    onRemove = {},
                    onToggleAll = {},
                )
            }
        }

        val expectedDate = LocalDate.now(zone)
        compose.onNodeWithText("选择日期").performScrollTo().performClick()
        compose.onNodeWithText("确定").performClick()
        compose.onNodeWithText(expectedDate.toString()).assertIsDisplayed()

        // 已选日期重开后也不能逐次漂移。
        compose.onNodeWithText(expectedDate.toString()).performClick()
        compose.onNodeWithText("确定").performClick()
        compose.onNodeWithText(expectedDate.toString()).assertIsDisplayed()

        compose.onNodeWithText("名称（如 期末考试）").performTextInput("期末考试")
        compose.onNodeWithText("添加").performScrollTo().performClick()
        compose.runOnIdle {
            assertNotNull(added)
            assertEquals("期末考试", added!!.first)
            assertEquals(
                expectedDate.atStartOfDay(zone).toInstant().toEpochMilli(),
                added!!.second,
            )
        }
    }

    private fun checkManualRecord(zoneName: String) {
        TimeZone.setDefault(TimeZone.getTimeZone(zoneName))
        val zone = ZoneId.of(zoneName)
        var added: Pair<Long, Long>? = null
        compose.setContent {
            ZZUPocketTheme(darkMode = DarkMode.LIGHT, preset = ThemePreset.AMBER) {
                ManualRecordDialog(
                    onDismiss = {},
                    onConfirm = { start, end -> added = start to end },
                )
            }
        }

        compose.onNodeWithText("昨天").performClick()
        val expectedDate = LocalDate.now(zone).minusDays(1)
        val label = expectedDate.format(DateTimeFormatter.ofPattern("M月d日"))
        compose.onNodeWithText("更早的日子（自选日期）").performClick()
        compose.onNodeWithText("确定").performClick()
        compose.onNodeWithText(label).assertIsDisplayed()

        compose.onNodeWithText(label).performClick()
        compose.onNodeWithText("确定").performClick()
        compose.onNodeWithText(label).assertIsDisplayed()

        compose.onNodeWithText("补录").performClick()
        compose.runOnIdle {
            assertNotNull(added)
            assertEquals(expectedDate.atTime(20, 0).atZone(zone).toInstant().toEpochMilli(), added!!.first)
            assertEquals(expectedDate.atTime(21, 0).atZone(zone).toInstant().toEpochMilli(), added!!.second)
        }
    }
}
