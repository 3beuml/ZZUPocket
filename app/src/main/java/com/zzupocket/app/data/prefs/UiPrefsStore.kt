package com.zzupocket.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.zzupocket.app.core.WeekSettings
import com.zzupocket.app.ui.widget.WidgetSchedule
import com.zzupocket.app.core.WeekSource
import com.zzupocket.app.core.WeekStartDay
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** 课程格里显示哪些内容（老师不在这里显示：点开课程详情能看到，格子太小放不下） */
enum class CourseTextMode {
    NAME,
    NAME_ROOM,

    /** 已废弃：早期版本允许在格子里显示老师，现在统一按「课名+地点」处理（读偏好时会自动降级） */
    @Deprecated("课表格子不再显示老师")
    NAME_TEACHER_ROOM,
}

/** 格子密度：影响行高与字号（9sp 太小，标准档提到 11sp） */
enum class GridDensity { COMPACT, STANDARD, COMFORTABLE }

/** 课程配色：多彩（按课程代码取色）/ 单色（统一用主题色） */
enum class CourseColorMode { COLORFUL, SINGLE }

/**
 * 课程块描边。
 *
 * 虚线用于把相邻、颜色接近的课程块分开，避免"连成一片"看不出边界。
 * 这里刻意把原来的「显示网格线」开关合并进来 —— 它本质就是同一种东西的实线形式。
 */
enum class BlockBorder { NONE, SOLID, DASHED }

/** 深浅色：跟随系统 / 始终浅色 / 始终深色 */
enum class DarkMode { SYSTEM, LIGHT, DARK }

/**
 * 深色对比度：标准 / 中 / 高。
 *
 * 对 Material 3 `contrastLevel` 三档的封装（对标 Android 系统设置里的「对比度」）：
 * 同一套深色 scheme 在 0.0 / 0.5 / 1.0 下重算各角色值——高档把文字、容器、边线
 * 整体推亮，专治「深色下整体发灰、糊在一块」。只在深色下生效，浅色不受影响。
 */
enum class DarkContrast { STANDARD, MEDIUM, HIGH }

/**
 * 底栏第三格放什么。
 *
 * 记录与资讯雷达都是完整功能，但不必都占底栏：默认保留记录（和 0.36.x 一致），
 * 想看资讯的可以换成资讯雷达，或者都不要（底栏收成三格）。两者不被选中时仍然能
 * 从「更多」进入，所以 [NONE] 不会把任何功能藏死。
 */
enum class DockThirdSlot {
    FOCUS,
    NEWS,
    NONE,
}

/**
 * 底栏第三格的偏好解析（纯函数，单测直接覆盖）。
 *
 * 旧版本只有一个布尔键 `show_focus_in_dock`：
 * - `false` → 用户明确关掉了记录格 → 映射为 [DockThirdSlot.NONE]；
 * - `true` 或键不存在 → 老用户的默认形态 → 映射为 [DockThirdSlot.FOCUS]。
 *
 * 只在新键缺失时读旧键，从不主动删除或改写它：用户装回旧版本时行为不变。
 */
internal fun resolveDockThirdSlot(stored: String?, legacyShowFocusInDock: Boolean?): DockThirdSlot {
    stored?.let { raw ->
        runCatching { DockThirdSlot.valueOf(raw) }.getOrNull()?.let { return it }
    }
    return if (legacyShowFocusInDock == false) DockThirdSlot.NONE else DockThirdSlot.FOCUS
}

/**
 * 全应用配色预设。
 *
 * [DYNAMIC] = 跟随系统壁纸的动态取色（最接近原生 Android 的默认观感）；
 * 其余每一项都是**一个种子色**，由 Material 3 算法（HCT）算出整套浅/深配色，
 * 所以颜色之间的关系是"原生那套"，而不是随手挑的色。
 */
enum class ThemePreset(val seedArgb: Int?) {
    DYNAMIC(null),
    PURPLE(0xFF6750A4.toInt()),
    BLUE(0xFF1A73E8.toInt()),
    TEAL(0xFF00838F.toInt()),
    GREEN(0xFF2E7D32.toInt()),
    AMBER(0xFFE8710A.toInt()),
    PINK(0xFFD81B60.toInt()),
    GRAPHITE(0xFF546E7A.toInt()),
}

data class UiPrefs(
    /** 是否显示周六周日（关掉就是只显示工作日 5 列，列宽更宽、字更大） */
    val showWeekend: Boolean = true,
    val blockBorder: BlockBorder = BlockBorder.DASHED,
    val courseTextMode: CourseTextMode = CourseTextMode.NAME_ROOM,
    val density: GridDensity = GridDensity.STANDARD,
    /** "正在上的课"描边高亮 —— 借鉴 Sked 的 liveCourseOutline */
    val liveOutlineEnabled: Boolean = true,
    val liveOutlineWidth: Int = 2,
    val colorMode: CourseColorMode = CourseColorMode.COLORFUL,
    /** 手动指定入学年；为空则不过滤（早期版本会从学号推断，已经改掉了） */
    val enrollmentYearOverride: Int? = null,
    /** 自定义课表背景图的文件路径；null = 用默认背景 */
    val backgroundPath: String? = null,
    /** 壁纸浓淡：图片自身的不透明度 */
    val backgroundOpacity: Float = 0.7f,
    /** 壁纸模糊半径（dp），0 = 完全清晰 */
    val backgroundBlur: Float = 6f,
    /**
     * 底色浓度：图片上那层主题底色的强度，越大字越清楚。
     * 和 [backgroundOpacity] 是乘法关系 —— 70% × 40% 大约让照片保留四成强度，
     * 壁纸看得出来、正文也读得清。
     */
    val backgroundScrim: Float = 0.4f,
    /** 课表页的底部导航栏也一起透明（只有课表 tab 生效） */
    val wallpaperNavBar: Boolean = true,
    /**
     * 电价（元/度）。服务端的配置里虽然有个 "Electricity rate" 字段，
     * 但实测值是空的（show=false, value=null），所以只能手填。
     * 默认 0.568 是河南居民合表电价，和学校宿舍电费口径一致。
     */
    val energyPricePerKwh: Float = 0.568f,
    /** 每次换图 +1，用来让内存里的位图缓存失效 */
    val backgroundVersion: Int = 0,
    /** 全应用配色预设（默认跟随系统壁纸动态取色） */
    val themePreset: ThemePreset = ThemePreset.DYNAMIC,
    /** 深浅色（默认跟随系统） */
    val darkMode: DarkMode = DarkMode.SYSTEM,
    /** 深色对比度（只在深色下生效，默认标准 = 系统原生观感） */
    val darkContrast: DarkContrast = DarkContrast.STANDARD,
    /**
     * 深色保留颜色（Material 3 Expressive 的 2025 spec）：深色表面带主色色相、
     * 明度整体上抬，不再走近灰的默认深色底。只在深色下生效。
     */
    val darkTinted: Boolean = false,
    /**
     * 「显示描述」（默认开）。关掉后界面只留一行短提示，隐藏原理、例外、错误原因
     * 这类补充信息。空态、错误、数值、状态不属于描述，任何情况下都不受它影响。
     */
    val showDescriptions: Boolean = true,
    /** 底栏第三格：记录 / 资讯雷达 / 不显示（见 [DockThirdSlot]） */
    val dockThirdSlot: DockThirdSlot = DockThirdSlot.FOCUS,
    /**
     * 课程提醒：是否在上课前推送通知（默认关 —— 主动开启时才申请通知权限，不打扰新用户）。
     * 只弹普通通知，不响铃/不振屏之外的额外打扰；走系统闹钟做按需唤醒，无常驻服务。
     */
    val classReminderEnabled: Boolean = false,
    /** 课程提醒提前分钟数（默认 15） */
    val classReminderLeadMinutes: Int = 15,
    /** 迟到超过这个分钟数才丢弃（默认 5，0..60）；0 = 课一开始就丢 */
    val classReminderLateMinutes: Int = 5,
    /** 小组件时间显示为节次（「第3-4节」）；false（默认）= 时刻（10:10-11:50） */
    val widgetTimeAsPeriod: Boolean = false,
    /**
     * 课内安排（issue #26）的**全局默认**显示方式。
     *
     * 设置页统一改这里，所有格子默认按它显示；某一格想单独改，长按那块即可
     * （单格选择存在 `display_overrides` 里，优先级高于本项）。null = 用
     * [com.zzupocket.app.domain.NestedDisplayMode.DEFAULT]（课程 + 安排）。
     */
    val nestedDisplayModeDefault: com.zzupocket.app.domain.NestedDisplayMode? = null,
    /**
     * 「2×2 下一节课」行样式偏好：WidgetSchedule.ROW_MODE_*（auto / compact / mini）。
     * auto = 按画布高度走「永不蒸发阶梯」；compact = 强制紧凑三行（放不下自动回退阶梯）；
     * mini = 强制单行。
     */
    val widgetRowMode: String = "auto",
    /** 小组件行内显示地点（2×2 / 4×2 / 周课表通用）；默认开 */
    val widgetShowPlace: Boolean = true,
    /** 小组件行内显示时间段；默认开。关掉后只看得到课名（+地点） */
    val widgetShowTime: Boolean = true,
    /** 周课表（4×5）格子内显示地点；默认开。关掉只影响周课表 */
    val widgetWeekShowPlace: Boolean = true,
    /** 周课表格子内显示开始时刻；默认开 */
    val widgetWeekShowTime: Boolean = true,
    /** 周课表底部的周末明细条（周六/日有课时出现）；默认开 */
    val widgetWeekendStrip: Boolean = true,
    /**
     * 4×2 今明课表行样式：WidgetSchedule.ROW_MODE_*（auto / stacked / mini）。
     * auto = 「地点｜时间」同行（紧凑两行式）；stacked = 课名/地点/时间竖排三行；
     * mini = 课名 + 时间单行。4×2 列宽是 2×2 的一倍多，紧凑三行（小字号）与
     * auto 同形，不单设。
     */
    /**
     * 2×2 下一节的字号档：WidgetSchedule.COMPACT_TIER_AUTO 或档位 label
     * （NEXT_CLASS_COMPACT_TIERS 里的 label：大字14/13/11 / 中字13/12/11 /
     * 标准13/11/11 / 矮盒12/10/10）。auto = 按组件高度从大字档逐级回退；
     * 手动指定 = 强制该档（贴边也给，与行样式强制同哲学）。
     */
    val widgetFontTier: String = WidgetSchedule.COMPACT_TIER_AUTO,
    /** 2×2 表头样式：HEADER_CLASSIC（「今天 · 第 4 周」）或 HEADER_COMPACT（带右侧周几）。 */
    val widgetHeaderStyle: String = WidgetSchedule.HEADER_CLASSIC,
    val widgetTwoDayStyle: String = "auto",
    /**
     * 两个槽位**各自**的房间可读名（如"柳园20号楼 101"）。
     *
     * ⚠️ 为什么要分开存：照明与空调是两套独立表计，**可以是两个不同的房间** ——
     * 换校区试查、或者学校只回了"绑定房间"那一路时就会这样。
     * 以前只有一个 `roomLabel` 给两张卡共用，谁最后保存就覆盖谁：
     * 点一次「从学校账户读取」（只填照明那一路）就会把空调卡下面的房间名也写成照明那间，
     * 看起来像"怎么查都显示我自己寝室"。
     *
     * 留空表示没有可读名，界面会退回用内置房间表按房间 ID 反查，再退回直接显示 ID。
     */
    val lightRoomLabel: String? = null,
    val acRoomLabel: String? = null,
    /** 检测更新里被用户「不再提醒」的版本号（如 "0.33.0"）；null = 没屏蔽过任何版本 */
    val updateMutedVersion: String? = null,
    /**
     * 首页模块的**显示顺序**（模块 id CSV，见 [com.zzupocket.app.ui.today.TodayModules]）。
     * 空 = 默认顺序（用户没自定义过）。用户保存过自定义后写入全量顺序；
     * 将来新增的模块不在表里 → 追加到末尾（默认可见，见 [com.zzupocket.app.ui.today.TodayModules.resolved]）。
     */
    val todayModuleOrder: List<String> = emptyList(),
    /**
     * 首页被**隐藏**的模块 id 集合（issue #19：有同学用不到校园卡）。
     * 时间轴是首页的核心，不在可隐藏之列。
     */
    val todayModulesHidden: Set<String> = emptySet(),
) {
    val dayCount: Int get() = if (showWeekend) 7 else 5

    val cellHeightDp: Int
        get() = when (density) {
            GridDensity.COMPACT -> 48
            GridDensity.STANDARD -> 54
            GridDensity.COMFORTABLE -> 64
        }

    val courseFontSp: Float
        get() = when (density) {
            GridDensity.COMPACT -> 9.5f
            GridDensity.STANDARD -> 11f
            GridDensity.COMFORTABLE -> 12.5f
        }

    val roomFontSp: Float
        get() = when (density) {
            GridDensity.COMPACT -> 8f
            GridDensity.STANDARD -> 9f
            GridDensity.COMFORTABLE -> 10f
        }
}

private val Context.uiPrefsStore: DataStore<Preferences> by preferencesDataStore(name = "ui_prefs")

class UiPrefsStore(context: Context) {

    private val store = context.applicationContext.uiPrefsStore

    val flow: Flow<UiPrefs> = store.data.map { p ->
        UiPrefs(
            showWeekend = p[KEY_SHOW_WEEKEND] ?: true,
            blockBorder = p[KEY_BLOCK_BORDER]?.let { runCatching { BlockBorder.valueOf(it) }.getOrNull() }
                ?: BlockBorder.DASHED,
            courseTextMode = p[KEY_TEXT_MODE]
                ?.let { runCatching { CourseTextMode.valueOf(it) }.getOrNull() }
                ?.takeIf { it != CourseTextMode.NAME_TEACHER_ROOM }   // 老设置自动降级
                ?: CourseTextMode.NAME_ROOM,
            density = p[KEY_DENSITY]?.let { runCatching { GridDensity.valueOf(it) }.getOrNull() }
                ?: GridDensity.STANDARD,
            liveOutlineEnabled = p[KEY_LIVE_OUTLINE] ?: true,
            liveOutlineWidth = p[KEY_LIVE_OUTLINE_WIDTH] ?: 2,
            colorMode = p[KEY_COLOR_MODE]?.let { runCatching { CourseColorMode.valueOf(it) }.getOrNull() }
                ?: CourseColorMode.COLORFUL,
            nestedDisplayModeDefault = p[KEY_NESTED_MODE]?.let {
                runCatching { com.zzupocket.app.domain.NestedDisplayMode.valueOf(it) }.getOrNull()
            },
            enrollmentYearOverride = p[KEY_ENROLL_YEAR]?.takeIf { it > 0 },
            backgroundPath = p[KEY_BG_PATH],
            backgroundOpacity = p[KEY_BG_OPACITY] ?: 0.7f,
            backgroundBlur = p[KEY_BG_BLUR] ?: 6f,
            backgroundScrim = p[KEY_BG_SCRIM] ?: 0.4f,
            wallpaperNavBar = p[KEY_BG_NAVBAR] ?: true,
            energyPricePerKwh = p[KEY_ENERGY_PRICE] ?: 0.568f,
            backgroundVersion = p[KEY_BG_VERSION] ?: 0,
            themePreset = p[KEY_THEME_PRESET]?.let { runCatching { ThemePreset.valueOf(it) }.getOrNull() }
                ?: ThemePreset.DYNAMIC,
            darkMode = p[KEY_DARK_MODE]?.let { runCatching { DarkMode.valueOf(it) }.getOrNull() }
                ?: DarkMode.SYSTEM,
            darkContrast = p[KEY_DARK_CONTRAST]?.let { runCatching { DarkContrast.valueOf(it) }.getOrNull() }
                ?: DarkContrast.STANDARD,
            darkTinted = p[KEY_DARK_TINTED] ?: false,
            // 老用户的 DataStore 里没有这个键 → 默认 true，不需要迁移
            showDescriptions = p[KEY_SHOW_DESCRIPTIONS] ?: true,
            // 三态偏好；没有新键时只读兼容旧的 show_focus_in_dock（不清旧键）
            dockThirdSlot = resolveDockThirdSlot(
                stored = p[KEY_DOCK_THIRD_SLOT],
                legacyShowFocusInDock = p[KEY_SHOW_FOCUS_IN_DOCK],
            ),
            classReminderEnabled = p[KEY_CLASS_REMINDER_ENABLED] ?: false,
            classReminderLeadMinutes = p[KEY_CLASS_REMINDER_LEAD]?.takeIf { it in 1..60 } ?: 15,
            classReminderLateMinutes = p[KEY_CLASS_REMINDER_LATE]?.takeIf { it in 0..60 } ?: 5,
            widgetTimeAsPeriod = p[KEY_WIDGET_TIME_AS_PERIOD] ?: false,
            widgetRowMode = p[KEY_WIDGET_ROW_MODE]?.takeIf { it.isNotBlank() } ?: "auto",
            widgetShowPlace = p[KEY_WIDGET_SHOW_PLACE] ?: true,
            widgetShowTime = p[KEY_WIDGET_SHOW_TIME] ?: true,
            widgetWeekShowPlace = p[KEY_WIDGET_WEEK_SHOW_PLACE] ?: true,
            widgetWeekShowTime = p[KEY_WIDGET_WEEK_SHOW_TIME] ?: true,
            widgetWeekendStrip = p[KEY_WIDGET_WEEKEND_STRIP] ?: true,
            widgetFontTier = p[KEY_WIDGET_FONT_TIER]?.takeIf { it.isNotBlank() } ?: WidgetSchedule.COMPACT_TIER_AUTO,
            widgetHeaderStyle = p[KEY_WIDGET_HEADER_STYLE]?.takeIf { it.isNotBlank() } ?: WidgetSchedule.HEADER_CLASSIC,
            widgetTwoDayStyle = p[KEY_WIDGET_TWO_DAY_STYLE]?.takeIf { it.isNotBlank() } ?: "auto",
            lightRoomLabel = p[KEY_LIGHT_ROOM_LABEL]?.takeIf { it.isNotBlank() },
            acRoomLabel = p[KEY_AC_ROOM_LABEL]?.takeIf { it.isNotBlank() },
            updateMutedVersion = p[KEY_UPDATE_MUTED]?.takeIf { it.isNotBlank() },
            todayModuleOrder = p[KEY_TODAY_MODULE_ORDER]?.split(',')?.filter { it.isNotBlank() } ?: emptyList(),
            todayModulesHidden = p[KEY_TODAY_MODULES_HIDDEN]?.split(',')?.filter { it.isNotBlank() }?.toSet()
                ?: emptySet(),
        )
    }

    /** 「不再提醒」该版本的红点；传 null 清掉全部屏蔽（给设置里未来可能的"重新开启提醒"用） */
    suspend fun setUpdateMutedVersion(v: String?) =
        store.edit { p -> p[KEY_UPDATE_MUTED] = v.orEmpty() }

    suspend fun setShowWeekend(v: Boolean) = store.edit { it[KEY_SHOW_WEEKEND] = v }
    suspend fun setBlockBorder(v: BlockBorder) = store.edit { it[KEY_BLOCK_BORDER] = v.name }
    suspend fun setCourseTextMode(v: CourseTextMode) = store.edit { it[KEY_TEXT_MODE] = v.name }
    suspend fun setDensity(v: GridDensity) = store.edit { it[KEY_DENSITY] = v.name }

    /** 课内安排的全局默认显示方式；null = 恢复默认（课程 + 安排） */
    suspend fun setNestedDisplayModeDefault(v: com.zzupocket.app.domain.NestedDisplayMode?) = store.edit {
        if (v == null) it.remove(KEY_NESTED_MODE) else it[KEY_NESTED_MODE] = v.name
    }
    suspend fun setLiveOutline(v: Boolean) = store.edit { it[KEY_LIVE_OUTLINE] = v }
    suspend fun setLiveOutlineWidth(v: Int) = store.edit { it[KEY_LIVE_OUTLINE_WIDTH] = v }
    suspend fun setColorMode(v: CourseColorMode) = store.edit { it[KEY_COLOR_MODE] = v.name }
    suspend fun setEnrollmentYear(v: Int?) = store.edit {
        if (v == null) it.remove(KEY_ENROLL_YEAR) else it[KEY_ENROLL_YEAR] = v
    }

    /** 换背景图：路径 + 版本号一起写 */
    suspend fun setBackground(path: String) = store.edit { p ->
        p[KEY_BG_PATH] = path
        p[KEY_BG_VERSION] = (p[KEY_BG_VERSION] ?: 0) + 1
    }

    suspend fun setBackgroundOpacity(v: Float) = store.edit { p ->
        p[KEY_BG_OPACITY] = v.coerceIn(0.15f, 0.95f)
    }

    suspend fun setBackgroundBlur(v: Float) = store.edit { p ->
        p[KEY_BG_BLUR] = v.coerceIn(0f, 20f)
    }

    suspend fun setBackgroundScrim(v: Float) = store.edit { p ->
        p[KEY_BG_SCRIM] = v.coerceIn(0f, 0.9f)
    }

    suspend fun setWallpaperNavBar(v: Boolean) = store.edit { p -> p[KEY_BG_NAVBAR] = v }

    suspend fun setThemePreset(v: ThemePreset) = store.edit { p -> p[KEY_THEME_PRESET] = v.name }

    suspend fun setDarkMode(v: DarkMode) = store.edit { p -> p[KEY_DARK_MODE] = v.name }

    suspend fun setDarkContrast(v: DarkContrast) = store.edit { p -> p[KEY_DARK_CONTRAST] = v.name }

    suspend fun setDarkTinted(v: Boolean) = store.edit { p -> p[KEY_DARK_TINTED] = v }

    /** 小组件时间显示为节次；写入后由调用方触发 Widgets.refreshAll */
    suspend fun setWidgetTimeAsPeriod(v: Boolean) = store.edit { p -> p[KEY_WIDGET_TIME_AS_PERIOD] = v }

    /** 「2×2 下一节课」行样式偏好（WidgetSchedule.ROW_MODE_*）；写入后由调用方触发 Widgets.refreshAll */
    suspend fun setWidgetRowMode(v: String) = store.edit { p -> p[KEY_WIDGET_ROW_MODE] = v }

    /** 小组件行内显示地点；写入后由调用方触发 Widgets.refreshAll */
    suspend fun setWidgetShowPlace(v: Boolean) = store.edit { p -> p[KEY_WIDGET_SHOW_PLACE] = v }

    /** 小组件行内显示时间段；写入后由调用方触发 Widgets.refreshAll */
    suspend fun setWidgetShowTime(v: Boolean) = store.edit { p -> p[KEY_WIDGET_SHOW_TIME] = v }

    /** 周课表格子内显示地点；写入后由调用方触发 Widgets.refreshAll */
    suspend fun setWidgetWeekShowPlace(v: Boolean) = store.edit { p -> p[KEY_WIDGET_WEEK_SHOW_PLACE] = v }

    /** 周课表格子内显示开始时刻；写入后由调用方触发 Widgets.refreshAll */
    suspend fun setWidgetWeekShowTime(v: Boolean) = store.edit { p -> p[KEY_WIDGET_WEEK_SHOW_TIME] = v }

    /** 周课表周末明细条；写入后由调用方触发 Widgets.refreshAll */
    suspend fun setWidgetWeekendStrip(v: Boolean) = store.edit { p -> p[KEY_WIDGET_WEEKEND_STRIP] = v }

    /** 4×2 今明课表行样式；写入后由调用方触发 Widgets.refreshAll */
    suspend fun setWidgetTwoDayStyle(v: String) = store.edit { p -> p[KEY_WIDGET_TWO_DAY_STYLE] = v }

    /** 2×2 字号档；写入后由调用方触发 Widgets.refreshAll */
    suspend fun setWidgetFontTier(v: String) = store.edit { p -> p[KEY_WIDGET_FONT_TIER] = v }

    /** 2×2 表头样式；写入后由调用方触发 Widgets.refreshAll */
    suspend fun setWidgetHeaderStyle(v: String) = store.edit { p -> p[KEY_WIDGET_HEADER_STYLE] = v }

    /** 「更多 → 界面 → 显示描述」；写入后 AppNav 根部的 CompositionLocal 立刻全树重组 */
    suspend fun setShowDescriptions(v: Boolean) = store.edit { p -> p[KEY_SHOW_DESCRIPTIONS] = v }

    /** 「更多 → 界面 → 底栏第三格」；写入后底栏立刻增/减一格 */
    suspend fun setDockThirdSlot(v: DockThirdSlot) = store.edit { p -> p[KEY_DOCK_THIRD_SLOT] = v.name }

    suspend fun setClassReminderEnabled(v: Boolean) = store.edit { p -> p[KEY_CLASS_REMINDER_ENABLED] = v }

    suspend fun setClassReminderLeadMinutes(v: Int) = store.edit { p ->
        p[KEY_CLASS_REMINDER_LEAD] = v.coerceIn(1, 60)
    }

    suspend fun setClassReminderLateMinutes(v: Int) = store.edit { p ->
        p[KEY_CLASS_REMINDER_LATE] = v.coerceIn(0, 60)
    }

    /**
     * 课程提醒的「已提醒去重键」（课程唯一键 + 开始时间戳）。
     *
     * 不进 [UiPrefs]：它每次触发都会变，进 data class 会让全 App 无谓重组。
     * 闹钟触发后写一次，重排程时跳过已提醒过的那一节，避免同一节课被反复弹。
     */
    suspend fun classReminderLastKey(): String? = store.data.first()[KEY_CLASS_REMINDER_LAST_KEY]

    suspend fun setClassReminderLastKey(v: String) = store.edit { p ->
        p[KEY_CLASS_REMINDER_LAST_KEY] = v
    }

    /** 首页模块自定义（issue #19）：显示顺序 + 隐藏集合一起写 */
    suspend fun setTodayModules(order: List<String>, hidden: Set<String>) = store.edit { p ->
        p[KEY_TODAY_MODULE_ORDER] = order.joinToString(",")
        p[KEY_TODAY_MODULES_HIDDEN] = hidden.joinToString(",")
    }

    /**
     * 写**其中一路**的房间可读名。
     *
     * 只传要改的那一路 —— 另一路的房间名必须原样留着：
     * 两路可以是不同房间（见 [UiPrefs.lightRoomLabel] 的说明），
     * 一起覆盖就是"查了别的房间却显示自己的寝室名"那个 bug。
     * [light]/[ac] 传空串表示清掉（界面会退回按房间 ID 反查）。
     */
    suspend fun setRoomLabels(light: String? = null, ac: String? = null) = store.edit { p ->
        if (light != null) {
            if (light.isBlank()) p.remove(KEY_LIGHT_ROOM_LABEL) else p[KEY_LIGHT_ROOM_LABEL] = light
        }
        if (ac != null) {
            if (ac.isBlank()) p.remove(KEY_AC_ROOM_LABEL) else p[KEY_AC_ROOM_LABEL] = ac
        }
    }

    suspend fun setEnergyPricePerKwh(v: Float) = store.edit { p ->
        p[KEY_ENERGY_PRICE] = v.coerceIn(0.1f, 5f)
    }

    // ── 教学周参数（按学期分开存）──────────────────────────────────────

    /**
     * 读某个学期的周次参数。
     *
     * 为什么按学期存：不同学期开学日期不同；而且用户"手改过"这件事必须跟着学期走，
     * 否则新学期会被上学期的旧值粘住。
     */
    suspend fun weekSettings(semesterId: Int): WeekSettings {
        val p = store.data.first()
        return WeekSettings(
            weekOneStart = p[weekOneKey(semesterId)]?.let { LocalDate.ofEpochDay(it) },
            startDay = p[weekStartDayKey(semesterId)]
                ?.let { v -> runCatching { WeekStartDay.valueOf(v) }.getOrNull() }
                ?: WeekStartDay.MONDAY,
            totalWeeks = p[weekTotalKey(semesterId)]?.takeIf { it in 1..30 },
            confirmed = p[weekConfirmedKey(semesterId)] ?: false,
            source = p[weekSourceKey(semesterId)]
                ?.let { v -> runCatching { WeekSource.valueOf(v) }.getOrNull() }
                ?: WeekSource.INFERRED,
        )
    }

    suspend fun saveWeekSettings(semesterId: Int, s: WeekSettings) = store.edit { p ->
        if (s.weekOneStart != null) {
            p[weekOneKey(semesterId)] = s.weekOneStart.toEpochDay()
        } else {
            p.remove(weekOneKey(semesterId))
        }
        p[weekStartDayKey(semesterId)] = s.startDay.name
        if (s.totalWeeks != null) {
            p[weekTotalKey(semesterId)] = s.totalWeeks
        } else {
            p.remove(weekTotalKey(semesterId))
        }
        p[weekConfirmedKey(semesterId)] = s.confirmed
        p[weekSourceKey(semesterId)] = s.source.name
    }

    /**
     * 一次性清理 0.31.6 及以前那枚"自动推断"的研究生锚点。
     *
     * 那枚锚点是用课表内容反推出来的，实测存在 +1 周的错误（第 7 周被算成第 8 周）；
     * 如果不清理，它会被新逻辑当成"用户已确认"，错误就永远留着。
     */
    suspend fun migrateLegacyWeekAnchor() {
        val p = store.data.first()
        if (p[KEY_WEEK_SETTINGS_MIGRATED] == true) return
        store.edit { e ->
            e.remove(KEY_GMS_WEEK_ONE)
            e.remove(KEY_GMS_ANCHOR_TERM)
            e[KEY_WEEK_SETTINGS_MIGRATED] = true
        }
    }

    /** 清掉某学期的周次参数（「重置为自动值」用）：下次进入按「教务校历 → 推断」重填 */
    suspend fun clearWeekSettings(semesterId: Int) = store.edit { p ->
        p.remove(weekOneKey(semesterId))
        p.remove(weekStartDayKey(semesterId))
        p.remove(weekTotalKey(semesterId))
        p.remove(weekConfirmedKey(semesterId))
        p.remove(weekSourceKey(semesterId))
    }

    /** 恢复默认壁纸：清掉图片和所有调节项，版本号照旧 +1（缓存一样要失效） */
    suspend fun clearBackground() = store.edit { p ->
        p.remove(KEY_BG_PATH)
        p.remove(KEY_BG_OPACITY)
        p.remove(KEY_BG_BLUR)
        p.remove(KEY_BG_SCRIM)
        p[KEY_BG_VERSION] = (p[KEY_BG_VERSION] ?: 0) + 1
    }

    private companion object {
        val KEY_SHOW_WEEKEND = booleanPreferencesKey("show_weekend")
        val KEY_BLOCK_BORDER = stringPreferencesKey("block_border")
        val KEY_TEXT_MODE = stringPreferencesKey("course_text_mode")
        val KEY_DENSITY = stringPreferencesKey("grid_density")
        /** 课内安排的全局默认显示方式（单格覆盖存在 display_overrides，优先级更高） */
        val KEY_NESTED_MODE = stringPreferencesKey("nested_display_mode_default")
        val KEY_LIVE_OUTLINE = booleanPreferencesKey("live_outline")
        val KEY_LIVE_OUTLINE_WIDTH = intPreferencesKey("live_outline_width")
        val KEY_COLOR_MODE = stringPreferencesKey("color_mode")
        val KEY_ENROLL_YEAR = intPreferencesKey("enrollment_year")
        val KEY_BG_PATH = stringPreferencesKey("grid_bg_path")
        val KEY_BG_OPACITY = floatPreferencesKey("grid_bg_opacity")
        val KEY_BG_BLUR = floatPreferencesKey("grid_bg_blur")
        val KEY_BG_SCRIM = floatPreferencesKey("grid_bg_scrim")
        val KEY_BG_NAVBAR = booleanPreferencesKey("grid_bg_navbar")
        val KEY_ENERGY_PRICE = floatPreferencesKey("energy_price_per_kwh")
        val KEY_BG_VERSION = intPreferencesKey("grid_bg_version")
        val KEY_THEME_PRESET = stringPreferencesKey("theme_preset")
        val KEY_DARK_MODE = stringPreferencesKey("dark_mode")
        val KEY_DARK_CONTRAST = stringPreferencesKey("dark_contrast")
        val KEY_DARK_TINTED = booleanPreferencesKey("dark_tinted")
        val KEY_WIDGET_TIME_AS_PERIOD = booleanPreferencesKey("widget_time_as_period")
        val KEY_WIDGET_ROW_MODE = stringPreferencesKey("widget_row_mode")
        val KEY_WIDGET_SHOW_PLACE = booleanPreferencesKey("widget_show_place")
        val KEY_WIDGET_SHOW_TIME = booleanPreferencesKey("widget_show_time")
        val KEY_WIDGET_WEEK_SHOW_PLACE = booleanPreferencesKey("widget_week_show_place")
        val KEY_WIDGET_WEEK_SHOW_TIME = booleanPreferencesKey("widget_week_show_time")
        val KEY_WIDGET_WEEKEND_STRIP = booleanPreferencesKey("widget_weekend_strip")
        val KEY_WIDGET_TWO_DAY_STYLE = stringPreferencesKey("widget_two_day_style")
        val KEY_WIDGET_FONT_TIER = stringPreferencesKey("widget_font_tier")
        val KEY_WIDGET_HEADER_STYLE = stringPreferencesKey("widget_header_style")
        val KEY_SHOW_DESCRIPTIONS = booleanPreferencesKey("show_descriptions")

        /** 底栏第三格三态（DockThirdSlot.name） */
        val KEY_DOCK_THIRD_SLOT = stringPreferencesKey("dock_third_slot")

        /**
         * 0.36.x 的旧布尔键：**只读**，用于映射到 [DockThirdSlot]。
         * 不清除、不写回 —— 用户退回旧版本时偏好仍然有效。
         */
        val KEY_SHOW_FOCUS_IN_DOCK = booleanPreferencesKey("show_focus_in_dock")
        val KEY_CLASS_REMINDER_ENABLED = booleanPreferencesKey("class_reminder_enabled")
        val KEY_CLASS_REMINDER_LEAD = intPreferencesKey("class_reminder_lead_minutes")
        val KEY_CLASS_REMINDER_LATE = intPreferencesKey("class_reminder_late_minutes")
        val KEY_CLASS_REMINDER_LAST_KEY = stringPreferencesKey("class_reminder_last_key")

        /** 旧的单槽位房间名（历史遗留）：已不再读写，留着只是没去动老用户的存储 */
        val KEY_LIGHT_ROOM_LABEL = stringPreferencesKey("light_room_label")
        val KEY_AC_ROOM_LABEL = stringPreferencesKey("ac_room_label")
        val KEY_UPDATE_MUTED = stringPreferencesKey("update_muted_version")
        val KEY_TODAY_MODULE_ORDER = stringPreferencesKey("today_module_order")
        val KEY_TODAY_MODULES_HIDDEN = stringPreferencesKey("today_modules_hidden")

        /** 旧版（0.31.6 及以前）研究生周次锚点：只保留键名用于一次性清理 */
        val KEY_GMS_WEEK_ONE = androidx.datastore.preferences.core.longPreferencesKey("gms_week_one_epoch_day")
        val KEY_GMS_ANCHOR_TERM = stringPreferencesKey("gms_anchor_term")

        /** 一次性迁移标记：老锚点已清理（见 [UiPrefsStore.migrateLegacyWeekAnchor]） */
        val KEY_WEEK_SETTINGS_MIGRATED = booleanPreferencesKey("week_settings_migrated_v1")

        // 教学周参数按学期分开存：键名里带学期 id
        fun weekOneKey(semesterId: Int) = androidx.datastore.preferences.core.longPreferencesKey("week_one_$semesterId")
        fun weekStartDayKey(semesterId: Int) = stringPreferencesKey("week_start_day_$semesterId")
        fun weekTotalKey(semesterId: Int) = intPreferencesKey("week_total_$semesterId")
        fun weekConfirmedKey(semesterId: Int) = booleanPreferencesKey("week_confirmed_$semesterId")
        fun weekSourceKey(semesterId: Int) = stringPreferencesKey("week_source_$semesterId")
    }
}
