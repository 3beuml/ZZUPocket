package com.zzupocket.app.ui.nav

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Today
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.zzupocket.app.AppGraph
import com.zzupocket.app.core.AppVersion
import com.zzupocket.app.domain.DockThirdSlot
import com.zzupocket.app.domain.UiPrefs
import com.zzupocket.app.domain.news.NewsArticle
import com.zzupocket.app.ui.news.NewsAiDetailSheet
import com.zzupocket.app.ui.news.NewsDetailScreen
import com.zzupocket.app.ui.news.NewsScreen
import com.zzupocket.app.ui.news.NewsViewModel
import com.zzupocket.app.ui.news.canOpenAiDetail
import com.zzupocket.app.ui.about.AboutScreen
import com.zzupocket.app.ui.settings.AiProviderScreen
import com.zzupocket.app.ui.settings.ClassReminderSettingsScreen
import com.zzupocket.app.ui.settings.WidgetSettingsScreen
import com.zzupocket.app.ui.theme.rememberEffectiveDark
import com.zzupocket.app.ui.components.LocalShowDescriptions
import com.zzupocket.app.ui.campus.CampusScreen
import com.zzupocket.app.ui.campus.CardScreen
import com.zzupocket.app.ui.campus.ElectricityScreen
import com.zzupocket.app.ui.campus.RoomScreen
import com.zzupocket.app.ui.library.LibRecordsScreen
import com.zzupocket.app.ui.library.LibraryScreen
import com.zzupocket.app.ui.diag.DiagnosticsScreen
import com.zzupocket.app.ui.focus.FocusScreen
import com.zzupocket.app.ui.focus.FocusStatsScreen
import com.zzupocket.app.ui.login.LoginScreen
import com.zzupocket.app.ui.schedule.BackgroundCropScreen
import com.zzupocket.app.ui.schedule.CourseOverviewScreen
import com.zzupocket.app.ui.schedule.DisplaySettingsScreen
import com.zzupocket.app.ui.schedule.ScheduleScreen
import com.zzupocket.app.ui.settings.AppearanceScreen
import com.zzupocket.app.ui.schedule.WallpaperLayers
import com.zzupocket.app.ui.schedule.rememberScheduleBackground
import com.zzupocket.app.ui.today.TodayScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

enum class Destination(
    val route: String,
    val label: String,
    val icon: ImageVector,
    /** 未选中态用线性版本（M3 惯例：outlined ↔ filled 区分选中），悬浮胶囊 dock 用 */
    val outlinedIcon: ImageVector,
) {
    TODAY(AppRoutes.TODAY, "首页", Icons.Filled.Today, Icons.Outlined.Today),
    SCHEDULE(AppRoutes.SCHEDULE, "课表", Icons.Filled.CalendarMonth, Icons.Outlined.CalendarMonth),
    // 模块名已从「专注」改成「学习记录」：番茄钟那套配置删掉之后，这一格记的是
    // "什么时候、在哪儿、学了多久"，叫"专注"会让人以为还是番茄钟。底栏只有两个字的位置，
    // 用「记录」。
    /** 底栏第三格的两个候选；具体显示哪一个由 [UiPrefs.dockThirdSlot] 决定 */
    FOCUS(AppRoutes.FOCUS, "记录", Icons.Filled.Timer, Icons.Outlined.Timer),
    NEWS(AppRoutes.NEWS, "资讯雷达", Icons.Filled.Radar, Icons.Outlined.Radar),
    CAMPUS(AppRoutes.CAMPUS, "更多", Icons.Filled.Apps, Icons.Outlined.Apps),
}

/** 非 tab 的全屏页面：这些路由下不显示底部导航栏 */
private const val ROUTE_LOGIN = "login"
private const val ROUTE_DIAGNOSTICS = "diagnostics"
private const val ROUTE_DEV_TOOLS = "developer_tools"
/** 只显示自检工具的诊断页（从开发者工具进入） */
private const val ROUTE_PROBES = "developer_probes"
private const val ROUTE_OVERVIEW = "course_overview"
private const val ROUTE_DISPLAY = "display_settings"
private const val ROUTE_FOCUS_STATS = "focus_stats"
private const val ROUTE_BG_CROP = "background_crop"
private const val ROUTE_ROOMS = "room_occupancy"

/** 更多 → 网关认证（学校统一身份验证的管理页） */
private const val ROUTE_GATEWAY = "gateway_auth"

// 这两个路由同时被桌面小组件用到（点电量去电费页、点余额去校园卡页），
// 所以统一从 AppRoutes 取，避免两边各写一份字面量、改名时静默失效。
private const val ROUTE_ELECTRICITY = AppRoutes.ELECTRICITY
private const val ROUTE_CARD = AppRoutes.CARD
private const val ROUTE_LIBRARY = "library_web"
private const val ROUTE_LIB_RECORDS = "library_records"
private const val ROUTE_ABOUT = "about"
private const val ROUTE_APPEARANCE = "appearance"
private const val ROUTE_WIDGET_SETTINGS = "widget_settings"
private const val ROUTE_AI_PROVIDER = "ai_provider"
private const val ROUTE_CLASS_REMINDER = "class_reminder"
private const val ROUTE_AUTOMATION = "automation"
private const val ROUTE_EXAMS = "exams"

/** "重新裁剪"时用这个占位值代替相册 URI */
private const val CROP_SOURCE_SAVED = "saved"

/**
 * 资讯详情退场：跟随返回手势缩到 75%、压暗 30%、圆角 26dp、投影 24dp。
 *
 * 缩放锚点偏左、位移仍按整屏宽算，卡片会先"脱离"右边缘再整张抽走；
 * 实机若觉得 75% 太小，先只调 [DETAIL_EXIT_SCALE]。
 */
private const val DETAIL_EXIT_SCALE = 0.75f
private const val DETAIL_EXIT_DIM = 0.30f
private val DETAIL_EXIT_RADIUS = 26.dp
private val DETAIL_EXIT_SHADOW = 24.dp

@Composable
fun AppNav(initialRoute: String? = null, routeToken: Int = 0) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val context = LocalContext.current
    val prefs by AppGraph.uiPrefsStore.flow.collectAsStateWithLifecycle(initialValue = UiPrefs())
    // 底栏第三格三态：记录（默认，和 0.36.x 一致）/ 资讯雷达 / 隐藏。
    // 隐藏时收成三格，三格均匀排布；选中哪一格由下面的 currentRoute 判定。
    val dockDestinations = when (prefs.dockThirdSlot) {
        DockThirdSlot.FOCUS -> listOf(
            Destination.TODAY,
            Destination.SCHEDULE,
            Destination.FOCUS,
            Destination.CAMPUS,
        )

        DockThirdSlot.NEWS -> listOf(
            Destination.TODAY,
            Destination.SCHEDULE,
            Destination.NEWS,
            Destination.CAMPUS,
        )

        DockThirdSlot.NONE -> listOf(
            Destination.TODAY,
            Destination.SCHEDULE,
            Destination.CAMPUS,
        )
    }
    // 资讯雷达是 tab，但文章详情是全屏页：详情打开时隐藏 dock，否则会压在正文上。
    // 状态放在 NavHost 外面，才能参与 showBottomBar 的计算。
    var newsDetailArticle by remember { mutableStateOf<NewsArticle?>(null) }
    val showBottomBar = dockDestinations.any { it.route == currentRoute } &&
        (currentRoute != Destination.NEWS.route || newsDetailArticle == null)

    /**
     * 切到某个 tab。
     *
     * ⚠️ **所有"进 tab"的路径都必须走这里**，包括桌面小组件带进来的路由。
     *
     * 曾经小组件是用裸 `navController.navigate("schedule")` 把课表压栈的，
     * 绕过了下面这套 saveState/restoreState 记账；结果"今天"那一格保存的回退栈里
     * 夹着一个课表条目，之后每次点「今天」都会被 `restoreState` 原样恢复成课表 ——
     * 表现出来就是"从组件进来以后点今天没反应"（真机复现：课表页点今天仍在课表页，
     * 从专注页点今天又被弹回课表页）。对照组：正常从今天页点课表再点回来，一切正常。
     */
    fun switchTab(route: String) {
        // 从雷达详情切走再回来，应该回到列表，而不是残留上一篇的详情。
        newsDetailArticle = null
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    // 桌面小组件点进来时带的路由（点课表 → 课表页、点电量 → 电费页、点余额 → 校园卡页）。
    //
    // 刻意**不把它当成 NavHost 的 startDestination**：那样返回栈里就只剩目标页一个，
    // 按返回键会直接退出 App。这里是先落到今天页（startDestination），再把目标页压上去 ——
    // 和用户从「更多 → 电费」点进去的手感一致，返回键回到今天页。
    //
    // routeToken 每收到一次组件点击就 +1：同一个路由连点两次也得能再跳一次
    // （只拿路由字符串当 key 的话值没变、effect 不重跑，看起来就是"点组件没反应"）。
    LaunchedEffect(initialRoute, routeToken) {
        if (initialRoute == null || initialRoute == Destination.TODAY.route) return@LaunchedEffect
        if (Destination.entries.any { it.route == initialRoute }) {
            // tab 路由：必须和点底栏走同一条路径，否则会污染 tab 的 save/restore 状态（见 switchTab）
            switchTab(initialRoute)
        } else {
            // 非 tab 的整页（电费/校园卡）：就是普通压栈，和 App 内点进去一样
            navController.navigate(initialRoute)
        }
    }

    // 壁纸只认「课表」这一页；切到别的 tab 就不画
    val wallpaperActive = currentRoute == Destination.SCHEDULE.route &&
        prefs.backgroundPath != null
    val wallpaper = rememberScheduleBackground(
        context = context,
        path = prefs.backgroundPath.takeIf { wallpaperActive },
        version = prefs.backgroundVersion,
    )
    val transparentBar = wallpaperActive && wallpaper != null && prefs.wallpaperNavBar
    // dock 胶囊的透明度：壁纸模式尊重"透明导航栏"偏好（更透），其余页面 0.5 ——
    // 半透明 + 细描边 + 无阴影，是所有页面同一套配方：胶囊融进页面底色，
    // 不再出现"一圈不是背景色的色带"（surfaceContainerHighest 实底 + 渐变衬底的教训）。
    val dockAlpha = if (transparentBar) 0.35f else 0.5f
    // dock 同样跟「生效深浅」同口径：深色非壁纸档直接用页面的 surface（保留颜色/
    // 对比度染色后也一致），无手工混合。rc6 又拆掉两处深色暗源：
    // ① 6dp 投影在深底上是一圈"更黑的晕"，深色非壁纸档降到 1dp tonal 微浮起；
    // ② 壁纸透明档是刻意浮在照片上的，保留 6dp 自由浮起。
    val dockDark = rememberEffectiveDark(prefs.darkMode)
    val dockColor = when {
        transparentBar -> MaterialTheme.colorScheme.surface.copy(alpha = dockAlpha)
        dockDark -> MaterialTheme.colorScheme.surface
        else -> MaterialTheme.colorScheme.surface.copy(alpha = dockAlpha)
    }
    val dockElevation = when {
        transparentBar -> 6.dp
        dockDark -> 1.dp
        else -> 6.dp
    }

    // 「更多」图标的更新红点：开屏静默查一次（MainActivity），更多页手动查也共享同一份状态。
    // 判定口径在 core.AppVersion.shouldShowDot：屏蔽只认具体版本，之后出的新版仍会提醒。
    val currentVersion = remember { AppGraph.localVersionName() }
    val remoteRelease by AppGraph.updateCenter.release.collectAsState(initial = null)
    val mutedVersion by AppGraph.updateCenter.mutedVersion.collectAsState(initial = null)
    val hasUpdate = AppVersion.shouldShowDot(currentVersion, remoteRelease?.version, mutedVersion)

    // 「显示描述」下发到整棵 Compose 树（含各页面自己的 AlertDialog）：
    // 开关一拨 → prefs 发新值 → 这里重组 → 所有 DescriptionText 立刻随之出现/消失。
    CompositionLocalProvider(LocalShowDescriptions provides prefs.showDescriptions) {
    Box(
        Modifier
            .fillMaxSize()
            // 悬浮胶囊四周露出的 window 底色默认纯白，和动态取色后的页面 surface
            // （带主题色调）对不上——尤其 dock 脚下那条，看着像"另一块白色"。
            // 浅色壁纸模式下这层被壁纸盖住，无感；普通页面统一成主题 surface。
            .background(MaterialTheme.colorScheme.surface),
    ) {
        // ①～③ 壁纸图层：铺满整屏，包括顶部栏和底部导航栏的下面
        if (wallpaperActive && wallpaper != null) {
            WallpaperLayers(image = wallpaper, prefs = prefs)
        }

        // ④ 页面内容。外壳透明；**不再挂 Scaffold.bottomBar** —— 那会把内容区
        // 扣掉 dock 高度，滚动到底就能看出底部"被占用了一块"（用户 10-26 反馈）。
        // dock 改为下面的覆盖层：内容全高铺满，滚动时从胶囊底下穿过，才是真悬浮。
        Scaffold(
            // ⚠️ 把外层内边距全量清零：顶部内边距由各页面自己的 TopAppBar 处理，
            // 底部由覆盖层自己的 navigationBarsPadding 处理。
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) { innerPadding ->
            Box(Modifier.fillMaxSize().padding(innerPadding)) {
                NavHost(
                    navController = navController,
                    startDestination = Destination.TODAY.route,
                ) {
                composable(Destination.TODAY.route) {
                    TodayScreen(
                        onOpenLogin = { navController.navigate(ROUTE_LOGIN) },
                        onOpenDiagnostics = { navController.navigate(ROUTE_DIAGNOSTICS) },
                        onOpenSchedule = { switchTab(Destination.SCHEDULE.route) },
                        onOpenElectricity = { navController.navigate(ROUTE_ELECTRICITY) },
                        onOpenCard = { navController.navigate(ROUTE_CARD) },
                        onOpenLibrary = { navController.navigate(ROUTE_LIBRARY) },
                        onOpenRooms = { navController.navigate(ROUTE_ROOMS) },
                        onOpenCharge = { openInBrowser(context, com.zzupocket.app.core.ExternalLinks.CHARGE_PILE) },
                    )
                }
                composable(Destination.SCHEDULE.route) {
                    ScheduleScreen(
                        onOpenLogin = { navController.navigate(ROUTE_LOGIN) },
                        onOpenOverview = { semesterId ->
                            navController.navigate("$ROUTE_OVERVIEW/$semesterId")
                        },
                        onOpenDisplaySettings = { navController.navigate(ROUTE_DISPLAY) },
                    )
                }
                composable(AppRoutes.FOCUS) {
                    // 底栏 tab（第三格选「记录」时）与「更多 → 学习记录」共用同一页。
                    // FocusScreen 保持上游原样：没有返回箭头，尾部保留 dock 的滚动余量。
                    FocusScreen(onOpenStats = { navController.navigate(ROUTE_FOCUS_STATS) })
                }
                composable(AppRoutes.FOCUS_FROM_MORE) {
                    FocusScreen(onOpenStats = { navController.navigate(ROUTE_FOCUS_STATS) })
                }
                composable(Destination.CAMPUS.route) {
                    CampusScreen(
                        onOpenLogin = { navController.navigate(ROUTE_LOGIN) },
                        onOpenDiagnostics = { navController.navigate(ROUTE_DIAGNOSTICS) },
                        onOpenGateway = { navController.navigate(ROUTE_GATEWAY) },
                        onOpenElectricity = { navController.navigate(ROUTE_ELECTRICITY) },
                        onOpenCard = { navController.navigate(ROUTE_CARD) },
                        onOpenRooms = { navController.navigate(ROUTE_ROOMS) },
                        onOpenLibrary = { navController.navigate(ROUTE_LIBRARY) },
                        onOpenExams = { navController.navigate(ROUTE_EXAMS) },
                        onOpenCharge = { openInBrowser(context, com.zzupocket.app.core.ExternalLinks.CHARGE_PILE) },
                        onOpenNews = { navController.navigate(AppRoutes.NEWS_FROM_MORE) },
                        onOpenFocus = { navController.navigate(AppRoutes.FOCUS_FROM_MORE) },
                        onOpenClassReminder = { navController.navigate(ROUTE_CLASS_REMINDER) },
                        onOpenAutomation = { navController.navigate(ROUTE_AUTOMATION) },
                        onOpenAiProvider = { navController.navigate(ROUTE_AI_PROVIDER) },
                        onOpenAbout = { navController.navigate(ROUTE_ABOUT) },
                        onOpenAppearance = { navController.navigate(ROUTE_APPEARANCE) },
                        onOpenWidgetSettings = { navController.navigate(ROUTE_WIDGET_SETTINGS) },
                        // 开发者模式下「更多」页才显示这个入口；路由本身始终注册
                        onOpenDeveloperTools = { navController.navigate(ROUTE_DEV_TOOLS) },
                    )
                }
                composable(ROUTE_GATEWAY) {
                    com.zzupocket.app.ui.login.GatewayAuthScreen(
                        onBack = { navController.popBackStack() },
                        onOpenLogin = { navController.navigate(ROUTE_LOGIN) },
                    )
                }
                composable(ROUTE_APPEARANCE) {
                    AppearanceScreen(onBack = { navController.popBackStack() })
                }
                composable(ROUTE_WIDGET_SETTINGS) {
                    WidgetSettingsScreen(onBack = { navController.popBackStack() })
                }
                composable(ROUTE_CLASS_REMINDER) {
                    ClassReminderSettingsScreen(onBack = { navController.popBackStack() })
                }
                composable(ROUTE_AUTOMATION) {
                    com.zzupocket.app.ui.settings.AutomationSettingsScreen(
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(ROUTE_EXAMS) {
                    com.zzupocket.app.ui.exam.ExamListScreen(
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(ROUTE_ABOUT) {
                    AboutScreen(
                        onBack = { navController.popBackStack() },
                        // 开发者模式开启时才用得上（AboutScreen 内部也判了 prefs）
                        onOpenDeveloperTools = { navController.navigate(ROUTE_DEV_TOOLS) },
                    )
                }
                composable(ROUTE_DEV_TOOLS) {
                    com.zzupocket.app.ui.diag.DeveloperToolsScreen(
                        onBack = { navController.popBackStack() },
                        onOpenProbes = { navController.navigate(ROUTE_PROBES) },
                        onOpenDiagnostics = { navController.navigate(ROUTE_DIAGNOSTICS) },
                    )
                }
                composable(ROUTE_PROBES) {
                    DiagnosticsScreen(
                        onBack = { navController.popBackStack() },
                        onLoggedOut = { navController.popBackStack() },
                        probeOnly = true,
                    )
                }
                composable(ROUTE_AI_PROVIDER) {
                    AiProviderScreen(onBack = { navController.popBackStack() })
                }
                composable(
                    route = "$ROUTE_OVERVIEW/{semesterId}",
                    arguments = listOf(navArgument("semesterId") { type = NavType.IntType }),
                ) { entry ->
                    val semesterId = entry.arguments?.getInt("semesterId") ?: return@composable
                    CourseOverviewScreen(
                        semesterId = semesterId,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(ROUTE_DISPLAY) {
                    DisplaySettingsScreen(
                        onBack = { navController.popBackStack() },
                        onOpenCrop = { uri ->
                            navController.navigate("$ROUTE_BG_CROP/${Uri.encode(uri.toString())}")
                        },
                        onRecrop = {
                            navController.navigate("$ROUTE_BG_CROP/$CROP_SOURCE_SAVED")
                        },
                        // 「课程总览」从顶栏移到设置页里（顶栏只留一个设置入口）
                        onOpenOverview = { semesterId ->
                            navController.navigate("$ROUTE_OVERVIEW/$semesterId")
                        },
                    )
                }
                composable(
                    route = "$ROUTE_BG_CROP/{source}",
                    arguments = listOf(navArgument("source") { type = NavType.StringType }),
                ) { entry ->
                    val raw = entry.arguments?.getString("source") ?: return@composable
                    BackgroundCropScreen(
                        sourceUri = if (raw == CROP_SOURCE_SAVED) {
                            null
                        } else {
                            Uri.parse(Uri.decode(raw))
                        },
                        useSavedSource = raw == CROP_SOURCE_SAVED,
                        // 裁剪完回设置页，能立刻看到缩略图和三个滑块的效果
                        onSaved = { navController.popBackStack() },
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(ROUTE_FOCUS_STATS) {
                    FocusStatsScreen(onBack = { navController.popBackStack() })
                }
                composable(ROUTE_ELECTRICITY) {
                    ElectricityScreen(onBack = { navController.popBackStack() })
                }
                composable(ROUTE_CARD) {
                    CardScreen(onBack = { navController.popBackStack() })
                }
                composable(ROUTE_ROOMS) {
                    RoomScreen(
                        onBack = { navController.popBackStack() },
                        // 网关认证提示 → 补录密码入口（老用户已登录且无登出功能，这是唯一能到登录表单的路）
                        onOpenLogin = { navController.navigate(ROUTE_LOGIN) },
                    )
                }
                composable(ROUTE_LIBRARY) {
                    LibraryScreen(
                        onBack = { navController.popBackStack() },
                        onOpenRecords = { navController.navigate(ROUTE_LIB_RECORDS) },
                    )
                }
                composable(ROUTE_LIB_RECORDS) {
                    LibRecordsScreen(
                        onBack = { navController.popBackStack() },
                        onOpenLibrary = {
                            navController.navigate(ROUTE_LIBRARY) { launchSingleTop = true }
                        },
                    )
                }
                // 底栏 tab（第三格选「资讯雷达」时）
                composable(Destination.NEWS.route) {
                    NewsRadarHost(
                        isTab = true,
                        onBack = null,
                        detailArticle = newsDetailArticle,
                        onDetailArticleChange = { newsDetailArticle = it },
                        onOpenAiProvider = { navController.navigate(ROUTE_AI_PROVIDER) },
                    )
                }
                // 「更多 → 资讯雷达」：普通子页；顶栏返回与系统返回都回到「更多」，
                // 不点亮底栏第三格，也不改变「更多」的选中态。
                composable(AppRoutes.NEWS_FROM_MORE) {
                    NewsRadarHost(
                        isTab = false,
                        onBack = { navController.popBackStack() },
                        detailArticle = newsDetailArticle,
                        onDetailArticleChange = { newsDetailArticle = it },
                        onOpenAiProvider = { navController.navigate(ROUTE_AI_PROVIDER) },
                    )
                }
                composable(ROUTE_LOGIN) {
                    LoginScreen(
                        onDone = { navController.popBackStack() },
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(ROUTE_DIAGNOSTICS) {
                    DiagnosticsScreen(
                        onBack = { navController.popBackStack() },
                        onLoggedOut = { navController.popBackStack() },
                    )
                }
                }

                // ⑤ 悬浮胶囊 dock —— 覆盖层（对齐内容 Box 的底部）：
                // 所有页面同一配方：半透明面板 + 玻璃边 + 窄软落地影。
                // 之前的深度线索教训仍有效（阴影=tonal 大面积泛光的错，不是阴影本身的错；
                // 窄软方向影 + 上缘受光的 bevel 才是"物体浮在纸上"的读法）。
                // 现在它不再吃掉内容区，滚动内容从胶囊底下穿过 —— 真正的悬浮。
                if (showBottomBar) {
                    // dock 覆盖层化（0.33.0）后内容从胶囊底下穿过：胶囊以外的带子
                    // （左右 20dp、上下 8dp、四个圆角切角）既不绘制也不吃事件，
                    // 点击会穿透到底下的内容（issue #12：更多页滚到底，点胶囊上缘
                    // 留白会把「检测更新」弹窗拉起来）。给外层 Box 吸一层只吞 tap
                    // 的手势——不用 clickable，那会进语义树、被 TalkBack 读成
                    // 一个可点控件；detectTapGestures 也不消费 move，带子上起手
                    // 滑列表仍交给父级 scrollable。fillMaxWidth 是保险带：bounds
                    // 若随内部 Surface 改动缩水，吞 tap 也不漏。
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .pointerInput(Unit) {
                                detectTapGestures { /* 消费掉 tap，不下传 */ }
                            },
                    ) {
                        Surface(
                            shape = RoundedCornerShape(28.dp),
                            color = dockColor,
                            tonalElevation = dockElevation,
                            shadowElevation = 0.dp,
                            border = BorderStroke(
                                0.5.dp,
                                Brush.verticalGradient(
                                    listOf(
                                        Color.White.copy(alpha = 0.25f),
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                                    ),
                                ),
                            ),
                            modifier = Modifier
                                .navigationBarsPadding()
                                .padding(horizontal = 20.dp, vertical = 8.dp)
                                .fillMaxWidth()
                                .height(56.dp)
                                .shadow(
                                    elevation = dockElevation,
                                    shape = RoundedCornerShape(28.dp),
                                    clip = false,
                                ),
                        ) {
                            Row(
                                Modifier.fillMaxSize(),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                            ) {
                                dockDestinations.forEach { destination ->
                                    val selected = currentRoute == destination.route
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .clickable { switchTab(destination.route) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(40.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    when {
                                                        !selected -> Color.Transparent
                                                        // 深色下选中泡用 primaryContainer：比默认的
                                                        // secondaryContainer（深色调 30）亮一档，且与
                                                        // 「保留颜色」主色底是同一色相家族，更协调；
                                                        // 浅色维持 secondaryContainer 原配方
                                                        dockDark -> MaterialTheme.colorScheme.primaryContainer
                                                        else -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f)
                                                    },
                                                ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                if (selected) destination.icon else destination.outlinedIcon,
                                                contentDescription = destination.label,
                                                tint = when {
                                                    !selected -> MaterialTheme.colorScheme.onSurfaceVariant
                                                    dockDark -> MaterialTheme.colorScheme.onPrimaryContainer
                                                    else -> MaterialTheme.colorScheme.primary
                                                },
                                                modifier = Modifier.size(23.dp),
                                            )
                                            // 「检测更新」红点只挂在「更多」图标上：
                                            // 有新 release 时用户不点进更多页也能看到，
                                            // 点了就走 switchTab —— 比弹窗打扰温和得多。
                                            if (destination == Destination.CAMPUS && hasUpdate) {
                                                Box(
                                                    Modifier
                                                        .align(Alignment.TopEnd)
                                                        .offset(x = 1.dp, y = (-1).dp)
                                                        .size(9.dp)
                                                        .clip(CircleShape)
                                                        .background(MaterialTheme.colorScheme.error),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    } // CompositionLocalProvider
}

/**
 * 悬浮 dock 为「滚动内容」预留下的底部余量：胶囊 56 + 上下边距 16 = 72，再加 16 呼吸。
 * dock 是覆盖层后内容全高滚动（从胶囊底下穿过），达各滚动容器把这个值挂到
 * contentPadding 上，**最后一条内容才能完整滚出胶囊、不再永远压在 dock 底下**。
 */
val DOCK_CLEARANCE = 88.dp


/**
 * 资讯雷达的页面主体：底栏 tab 与「更多 → 资讯雷达」共用。
 *
 * 两者只有 [isTab]/[onBack] 不同：tab 不显示顶栏返回、列表底部留 dock 余量；
 * 从「更多」进入时顶栏带返回箭头、底部只留普通呼吸。文章详情仍是覆盖层，
 * 系统返回先关详情再退出页面。
 */
@Composable
private fun NewsRadarHost(
    isTab: Boolean,
    onBack: (() -> Unit)?,
    detailArticle: NewsArticle?,
    onDetailArticleChange: (NewsArticle?) -> Unit,
    onOpenAiProvider: () -> Unit,
) {
    val vm: NewsViewModel = viewModel()
    val context = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()
    val aiConfigured by vm.aiConfigured.collectAsStateWithLifecycle()
    val aiDetails by vm.aiDetails.collectAsStateWithLifecycle()
    val aiOverview by vm.aiOverview.collectAsStateWithLifecycle()
    val aiOverviewOpen by vm.aiOverviewOpen.collectAsStateWithLifecycle()
    val aiOverviewFilterKey by vm.aiOverviewFilterKey.collectAsStateWithLifecycle()
    var detailLoading by remember { mutableStateOf(false) }
    var detailError by remember { mutableStateOf<String?>(null) }
    var detailReloadKey by remember { mutableStateOf(0) }
    // 详情页的 AI 提炼弹层；关闭只收起弹层，缓存留在 VM/DataStore。
    var detailAiSheetOpen by remember { mutableStateOf(false) }
    // 详情返回手势进度：0 完全盖住列表，1 完全移出屏幕。
    val detailBackProgress = remember { Animatable(0f) }
    val backScope = rememberCoroutineScope()
    // 换文章或关掉详情时把进度归零，避免下一次打开带着上一张卡片的位移。
    LaunchedEffect(detailArticle?.id) { detailBackProgress.snapTo(0f) }
    val openOriginal: (String) -> Unit = { url -> openInBrowser(context, url) }
    // 列表的匹配分/分类变化也同步到详情；正文只在切换文章时请求一次。
    // 首屏预取可能比用户点开更快地补上正文/要点；这里合并最新快照，
    // 避免详情页重复请求，也避免"列表已有摘要、详情却是空的"。
    val displayedArticle = detailArticle?.let { article ->
        state.articles.firstOrNull { it.id == article.id }?.let { matched ->
            article.copy(
                matchScore = matched.matchScore,
                matchReasons = matched.matchReasons,
                category = matched.category,
                body = matched.body.ifBlank { article.body },
                excerpt = matched.excerpt.ifBlank { article.excerpt },
                keyPoints = matched.keyPoints.ifEmpty { article.keyPoints },
                eventDate = matched.eventDate ?: article.eventDate,
                eventPlace = matched.eventPlace ?: article.eventPlace,
            )
        } ?: article
    }
    Box(Modifier.fillMaxSize()) {
        // 列表始终留在组合中：打开详情只覆盖，不销毁 LazyColumn/滚动位置。
        NewsScreen(
            state = state,
            onToggleTopic = vm::toggleTopic,
            onOnlyFollowedChange = vm::setOnlyFollowed,
            onSortModeChange = vm::setSortMode,
            onRefresh = vm::refresh,
            onApplyPending = vm::applyPendingNews,
            onResetFilters = vm::resetFilters,
            onClearFilters = vm::clearFilters,
            onOpenArticle = { article ->
                detailError = null
                detailAiSheetOpen = false
                // 首帧就进入加载态，避免"空正文渲染一帧再显示加载中"。
                detailLoading = article.body.isBlank()
                detailReloadKey = 0
                onDetailArticleChange(article)
            },
            onOpenOriginal = { openOriginal(it.url) },
            onBack = onBack,
            isTab = isTab,
            aiOverview = aiOverview,
            aiOverviewOpen = aiOverviewOpen,
            aiOverviewFilterKey = aiOverviewFilterKey,
            aiConfigured = aiConfigured,
            onAiOverview = { vm.openAiOverview() },
            onRegenerateAiOverview = { vm.generateAiOverview() },
            onOpenAiSettings = {
                // 先收起速览并取消请求；配置成功返回后再打开时状态是干净的。
                vm.dismissAiOverview()
                onOpenAiProvider()
            },
            onDismissAiOverview = vm::dismissAiOverview,
            modifier = if (detailArticle != null) {
                Modifier.clearAndSetSemantics { }
            } else {
                Modifier
            },
        )
        AnimatedVisibility(
            visible = detailArticle != null,
            enter = fadeIn(tween(180)) +
                slideInVertically(
                    animationSpec = tween(180),
                    initialOffsetY = { it / 12 },
                ),
            // 返回立即露出仍在组合中的列表，避免退场过程与底部导航栏抢帧。
            exit = ExitTransition.None,
            modifier = Modifier.fillMaxSize(),
        ) {
            val article = displayedArticle ?: return@AnimatedVisibility
            val ai = aiDetails[article.id]
            Box(
                Modifier
                    .fillMaxSize()
                    // 返回手势进度驱动整张详情右移、缩小并压暗，像卡片被抽走。
                    .graphicsLayer {
                        val p = detailBackProgress.value
                        val scale = 1f - (1f - DETAIL_EXIT_SCALE) * p
                        transformOrigin = TransformOrigin(0.42f, 0.48f)
                        translationX = size.width * p
                        scaleX = scale
                        scaleY = scale
                        shape = RoundedCornerShape(DETAIL_EXIT_RADIUS * p)
                        clip = true
                        shadowElevation = DETAIL_EXIT_SHADOW.toPx() * p
                    }
                    // 压暗在绘制阶段读进度，避免每帧重组。
                    .drawWithContent {
                        drawContent()
                        drawRect(
                            Color.Black,
                            alpha = DETAIL_EXIT_DIM * detailBackProgress.value,
                        )
                    }
                    .background(MaterialTheme.colorScheme.surface),
            ) {
                // 详情完全盖住列表，空白区域的点按/滑动也不能漏给后面的列表。
                Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) { detectTapGestures { } },
                )
                NewsDetailScreen(
                    article = article,
                    loading = detailLoading,
                    error = detailError,
                    aiLoading = ai?.loading == true,
                    onOpenAi = {
                        // 正文仍为空且正在加载时，按钮是禁用的；这里再兜一层，
                        // 避免状态竞态下 VM 用列表导语生成残稿。
                        if (canOpenAiDetail(detailLoading, article.body)) {
                            detailAiSheetOpen = true
                            // 有缓存且 sourceKey 未变时 VM 会直接复用；正文/模型变了才重新请求。
                            if (aiConfigured) vm.generateAiDetail(article)
                        }
                    },
                    onRetryDetail = { detailReloadKey++ },
                    onBack = {
                        detailAiSheetOpen = false
                        backScope.launch {
                            detailBackProgress.animateTo(1f, tween(160))
                            onDetailArticleChange(null)
                        }
                    },
                    onOpenOriginal = openOriginal,
                )
            }
            LaunchedEffect(article.id, detailReloadKey) {
                if (article.body.isNotBlank()) {
                    detailLoading = false
                    return@LaunchedEffect
                }
                detailLoading = true
                detailError = null
                try {
                    val loaded = vm.detail(article)
                    // 用户在请求期间已经返回时，不能把详情重新打开。
                    if (detailArticle?.id == article.id) {
                        onDetailArticleChange(loaded)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (detailArticle?.id == article.id) {
                        detailError = e.message ?: "正文加载失败"
                    }
                } finally {
                    if (detailArticle?.id == article.id) {
                        detailLoading = false
                    }
                }
            }
        }
        if (detailAiSheetOpen && displayedArticle != null) {
            val sheetAi = aiDetails[displayedArticle.id]
            NewsAiDetailSheet(
                summary = sheetAi?.text,
                loading = sheetAi?.loading == true,
                error = sheetAi?.error,
                model = sheetAi?.model.orEmpty(),
                at = sheetAi?.at ?: 0,
                configured = aiConfigured,
                onGenerate = { vm.generateAiDetail(displayedArticle, force = true) },
                onOpenSettings = {
                    detailAiSheetOpen = false
                    onOpenAiProvider()
                },
                onOpenOriginal = { openOriginal(displayedArticle.url) },
                onDismiss = { detailAiSheetOpen = false },
            )
        }
    }
    // 系统返回键/手势与页面返回按钮一致：先退回资讯列表，而不是直接退出雷达。
    // 手势进度驱动详情右移缩小；松手完成关闭，取消则弹回。
    PredictiveBackHandler(enabled = detailArticle != null && !detailAiSheetOpen) { events ->
        try {
            events.collect { detailBackProgress.snapTo(it.progress) }
            detailBackProgress.animateTo(1f, tween(120))
            onDetailArticleChange(null)
        } catch (e: CancellationException) {
            backScope.launch {
                detailBackProgress.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(dampingRatio = 0.85f, stiffness = 420f),
                )
            }
            throw e
        }
    }
}

/**
 * 用**系统默认浏览器**打开一个外部网址。
 *
 * 为什么不内嵌 WebView：外部站点（如第三方充电桩站）随时可能改版、失效或要求登录，
 * 内嵌就得跟着适配，而且用户看不到地址栏、难以判断"这是不是官方站"。交给浏览器最稳，
 * App 只负责带路。
 *
 * 打不开时给一句 Toast：设备上没有浏览器（极少见但确实存在，如精简 ROM）时
 * `startActivity` 会抛 ActivityNotFoundException，静默失败用户只会以为"点了没反应"。
 */
internal fun openInBrowser(context: android.content.Context, url: String) {
    val intent = android.content.Intent(
        android.content.Intent.ACTION_VIEW,
        android.net.Uri.parse(url),
    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }.onFailure {
        android.widget.Toast.makeText(context, "没有找到可用的浏览器", android.widget.Toast.LENGTH_SHORT).show()
    }
}
