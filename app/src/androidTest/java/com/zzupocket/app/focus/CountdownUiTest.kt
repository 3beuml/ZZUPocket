package com.zzupocket.app.focus

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.zzupocket.app.AppGraph
import com.zzupocket.app.data.prefs.DarkMode
import com.zzupocket.app.data.prefs.ThemePreset
import com.zzupocket.app.domain.Countdown
import com.zzupocket.app.ui.focus.FocusScreen
import com.zzupocket.app.ui.focus.FocusViewModel
import com.zzupocket.app.ui.theme.ZZUPocketTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class CountdownUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val prefs get() = AppGraph.focusPrefsStore
    private lateinit var originalCountdowns: List<Countdown>
    private var originalEnabled = true
    private lateinit var vm: FocusViewModel

    @Before
    fun savePreferences() {
        runBlocking {
            originalCountdowns = prefs.countdownsFlow.first()
            originalEnabled = prefs.countdownsEnabledFlow.first()
        }
    }

    @After
    fun restorePreferences() {
        runBlocking {
            prefs.saveCountdowns(originalCountdowns)
            prefs.setCountdownsEnabled(originalEnabled)
        }
    }

    @Test
    fun emptyListCanOpenManagerAndReachAddControls() {
        showScreen(emptyList())

        openManager()
        compose.onNodeWithText("还没有倒计时。加一个期末、考研或四六级的日子吧。").assertIsDisplayed()
        compose.onNodeWithText("名称（如 期末考试）").assertIsDisplayed()
        compose.onNodeWithText("选择日期").assertIsDisplayed()
        compose.onNodeWithText("添加").assertIsNotEnabled()
    }

    @Test
    fun disabledCountdownCanBeEnabledAgain() {
        showScreen(listOf(countdown("期末考试", 7)), enabled = false)
        compose.onNodeWithText("距「期末考试」").assertDoesNotExist()

        openManager()
        compose.onNode(isToggleable() and hasAnyAncestor(isDialog()))
            .assertIsOff().performClick()
        compose.waitUntil(5_000) { vm.countdownsEnabled.value }
        compose.onNodeWithText("完成").performClick()
        compose.onNodeWithText("距「期末考试」").assertIsDisplayed()

        openManager()
        compose.onNode(isToggleable() and hasAnyAncestor(isDialog())).assertIsOn()
    }

    @Test
    fun expiredCountdownCanBeRemovedAndEmptyManagerReopened() {
        showScreen(listOf(countdown("已过考试", -1)))
        compose.onNodeWithText("距「已过考试」").assertDoesNotExist()

        openManager()
        compose.onNodeWithText("已过考试").assertIsDisplayed()
        compose.onNodeWithText("删除").performClick()
        compose.waitUntil(5_000) { vm.countdowns.value.isEmpty() }
        compose.onNodeWithText("完成").performClick()

        openManager()
        compose.onNodeWithText("还没有倒计时。加一个期末、考研或四六级的日子吧。").assertIsDisplayed()
    }

    private fun showScreen(countdowns: List<Countdown>, enabled: Boolean = true) {
        runBlocking {
            prefs.saveCountdowns(countdowns)
            prefs.setCountdownsEnabled(enabled)
        }
        compose.runOnUiThread {
            vm = ViewModelProvider(compose.activity)[FocusViewModel::class.java]
        }
        compose.setContent {
            ZZUPocketTheme(darkMode = DarkMode.LIGHT, preset = ThemePreset.AMBER) {
                FocusScreen(vm = vm)
            }
        }
        compose.waitUntil(5_000) {
            vm.countdowns.value == countdowns && vm.countdownsEnabled.value == enabled
        }
    }

    private fun openManager() {
        compose.onNodeWithContentDescription("倒计时管理").assertIsDisplayed().performClick()
        compose.onNodeWithText("倒计时").assertIsDisplayed()
        compose.onNodeWithText("显示倒计时").assertIsDisplayed()
    }

    private fun countdown(title: String, daysFromToday: Long) = Countdown(
        id = 1L,
        title = title,
        targetEpochMs = LocalDate.now().plusDays(daysFromToday)
            .atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(),
    )
}
