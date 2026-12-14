package com.zzupocket.app

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.zzupocket.app.data.prefs.DarkMode
import com.zzupocket.app.data.prefs.UiPrefs
import com.zzupocket.app.reminder.ClassReminderScheduler
import com.zzupocket.app.ui.nav.AppNav
import com.zzupocket.app.ui.nav.AppRoutes
import com.zzupocket.app.ui.theme.ZZUPocketTheme
import com.zzupocket.app.ui.widget.Widgets
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    /**
     * 桌面小组件带进来的目标路由（点课表 → 课表页、点电量 → 电费页、点余额 → 校园卡页）。
     *
     * [routeToken] 每收到一次组件点击就 +1。**必须有个会变的 key**：同一个路由连点两次时
     * 只看路由字符串是看不出区别的，`LaunchedEffect` 不会重跑，用户会觉得"点组件没反应"。
     *
     * 路由本身**不置空**：转屏、切深浅色这类 Activity 重建时不该再跳一次 ——
     * effect 的 key 是 (路由, token)，重建后两者都没变，自然不会重跑。
     */
    private var widgetRoute by mutableStateOf<String?>(null)
    private var routeToken by mutableStateOf(0)

    /** 回前台重排提醒的限流时间戳：60 秒内多次 onResume 只排一次，省掉重复的全量扫描 */
    private var lastReminderResumeUptime = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // 系统栏图标外观跟「生效深浅」走：enableEdgeToEdge 只在进 App 时按系统档
        // 定一次，外观页强制深/浅后界面立刻换色，但状态栏/手势区图标还停在系统档
        // —— 深色界面配深色图标（时间/电量看不见）。持续同步到 prefs 变化。
        lifecycleScope.launch {
            AppGraph.uiPrefsStore.flow.collect { prefs ->
                val systemDark = resources.configuration.uiMode and
                    Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
                val effectiveDark = when (prefs.darkMode) {
                    DarkMode.SYSTEM -> systemDark
                    DarkMode.LIGHT -> false
                    DarkMode.DARK -> true
                }
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !effectiveDark
                    isAppearanceLightNavigationBars = !effectiveDark
                }
            }
        }

        consumeWidgetRoute(intent)

        setContent {
            // 配色与深浅色是全局设置，直接在这里喂给主题（改完立刻全应用生效）
            val prefs by AppGraph.uiPrefsStore.flow
                .collectAsStateWithLifecycle(initialValue = UiPrefs())
            ZZUPocketTheme(
                darkMode = prefs.darkMode,
                preset = prefs.themePreset,
                darkContrast = prefs.darkContrast,
                darkTinted = prefs.darkTinted,
            ) {
                AppNav(initialRoute = widgetRoute, routeToken = routeToken)
            }
        }

        // 打开 App 就顺手把桌面组件刷一遍。
        //
        // 为什么必须在这里做：组件自己不能随时刷新（系统的定时刷新下限是 30 分钟），
        // 所以"用户刚同步完课表 / 刚查完余额 / 刚改完配色"这些时刻，
        // 只有 App 醒着的时候才能把桌面推到最新。
        // 顺带一个好处：从组件点进来必然会走到这里，于是"点组件"同时完成了刷新和导航。
        // 失败也无所谓（组件保持上一次的内容），所以整个调用包在 runCatching 里 ——
        // 桌面组件的问题绝不该影响 App 本身。
        lifecycleScope.launch {
            runCatching { Widgets.refreshAll(this@MainActivity) }
        }
        // 开屏顺便问一次 GitHub 有没有新 release（更多页「检测更新」与 dock 角标用）。
        // 失败无声：红点不误报、不弹打扰；详见 data.update.UpdateCenter。失败也无所谓。
        runCatching { com.zzupocket.app.data.update.UpdateCenter.checkSilently() }

        // 后台预热图书馆 WebView：实测点进到内容就绪约 2.1 秒，其中 1.26 秒是学校 SPA
        // 自己的加载，只能靠提前加载来省。延迟 3 秒再动手，不跟冷启动抢资源；
        // 且仅在已登录时预热（没登录换不到票，打开还是要登，预热没意义）。
        lifecycleScope.launch {
            kotlinx.coroutines.delay(3_000)
            runCatching {
                if (AppGraph.authRepository.isLoggedIn()) {
                    com.zzupocket.app.ui.library.prewarmLibrary(this@MainActivity)
                }
            }
        }
    }

    /**
     * 组件点击是 `PendingIntent.getActivity`，两种到达方式都要接：
     *  · App 没在运行时 → `onCreate`；
     *  · App 已经在运行时 → `onNewIntent`（组件的 Intent 带 CLEAR_TOP，系统会重建本 Activity）。
     * 只处理 `onCreate` 的话，第二种情况会被静默丢掉。
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeWidgetRoute(intent)
    }

    override fun onResume() {
        super.onResume()
        // App 回到前台时重排一次课程提醒：闹钟可能被 ROM 回收、课表可能在后台更新，
        // 这也是国产省电策略下最廉价的一道补偿（无常驻服务）。
        // 60 秒限流：切 tab / 锁屏解锁会频繁触发 onResume，不必每次都重排。
        val uptime = SystemClock.elapsedRealtime()
        if (uptime - lastReminderResumeUptime >= 60_000L) {
            lastReminderResumeUptime = uptime
            ClassReminderScheduler.rescheduleAsync(this)
            com.zzupocket.app.automation.AutomationScheduler.rescheduleAsync(this)
        }
    }

    private fun consumeWidgetRoute(intent: Intent?) {
        val route = intent?.getStringExtra(AppRoutes.EXTRA_ROUTE) ?: return
        // 读完就把 extra 从 Intent 里删掉：这条 Intent 会被系统留着，
        // 重建时不该再取到它（否则每次重建都要跳一次）
        intent.removeExtra(AppRoutes.EXTRA_ROUTE)
        widgetRoute = route
        routeToken++
    }
}
