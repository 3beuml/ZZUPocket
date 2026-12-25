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
import com.zzupocket.app.domain.BlockBorder
import com.zzupocket.app.domain.CourseColorMode
import com.zzupocket.app.domain.CourseTextMode
import com.zzupocket.app.domain.DarkContrast
import com.zzupocket.app.domain.DarkMode
import com.zzupocket.app.domain.GridDensity
import com.zzupocket.app.domain.ThemePreset
import com.zzupocket.app.domain.UpdateChannel
import com.zzupocket.app.domain.UiPrefs
import com.zzupocket.app.domain.WakeTier
import com.zzupocket.app.domain.WakeTierSetting
import com.zzupocket.app.domain.defaultWakeTierSettings
import com.zzupocket.app.core.WidgetStyleDefaults
import com.zzupocket.app.core.WeekSource
import com.zzupocket.app.core.WeekStartDay
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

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
            dockThirdSlot = resolveDockThirdSlot(
                stored = p[KEY_DOCK_THIRD_SLOT],
                legacyShowFocusInDock = p[KEY_SHOW_FOCUS_IN_DOCK],
            ),
            classReminderEnabled = p[KEY_CLASS_REMINDER_ENABLED] ?: false,
            classReminderLeadMinutes = p[KEY_CLASS_REMINDER_LEAD]?.takeIf { it in 1..60 } ?: 15,
            classReminderLateMinutes = p[KEY_CLASS_REMINDER_LATE]?.takeIf { it in 0..60 } ?: 5,
        examReminderEnabled = p[KEY_EXAM_REMINDER_ENABLED] ?: false,
        examReminderLeadMinutes = p[KEY_EXAM_REMINDER_LEAD]?.takeIf { it in 1..180 } ?: 60,
        examReminderDayBeforeMinute = p[KEY_EXAM_REMINDER_DAY_BEFORE]?.takeIf { it in 0..1439 } ?: 1200,
        wakeTierSettings = readWakeTiers(p),
        examWakeEnabled = p[KEY_EXAM_WAKE_ENABLED] ?: false,
        examWakeLeadMinutes = p[KEY_EXAM_WAKE_LEAD]?.takeIf { it in 0..180 } ?: 60,
        tomorrowPreviewEnabled = p[KEY_PREVIEW_ENABLED] ?: false,
        tomorrowPreviewMinute = p[KEY_PREVIEW_MINUTE]?.takeIf { it in 0..1439 } ?: 1320,
        dndAutoEnabled = p[KEY_DND_ENABLED] ?: false,
        muteAutoEnabled = p[KEY_MUTE_ENABLED] ?: false,
        developerModeEnabled = p[KEY_DEVELOPER_MODE] ?: false,
            widgetTimeAsPeriod = p[KEY_WIDGET_TIME_AS_PERIOD] ?: false,
            widgetRowMode = p[KEY_WIDGET_ROW_MODE]?.takeIf { it.isNotBlank() } ?: "auto",
            widgetShowPlace = p[KEY_WIDGET_SHOW_PLACE] ?: true,
            widgetShowTime = p[KEY_WIDGET_SHOW_TIME] ?: true,
            widgetWeekShowPlace = p[KEY_WIDGET_WEEK_SHOW_PLACE] ?: true,
            widgetWeekShowTime = p[KEY_WIDGET_WEEK_SHOW_TIME] ?: true,
            widgetWeekendStrip = p[KEY_WIDGET_WEEKEND_STRIP] ?: true,
            widgetFontTier = p[KEY_WIDGET_FONT_TIER]?.takeIf { it.isNotBlank() } ?: WidgetStyleDefaults.COMPACT_TIER_AUTO,
            widgetHeaderStyle = p[KEY_WIDGET_HEADER_STYLE]?.takeIf { it.isNotBlank() } ?: WidgetStyleDefaults.HEADER_CLASSIC,
            widgetTwoDayStyle = p[KEY_WIDGET_TWO_DAY_STYLE]?.takeIf { it.isNotBlank() } ?: "auto",
            lightRoomLabel = p[KEY_LIGHT_ROOM_LABEL]?.takeIf { it.isNotBlank() },
            acRoomLabel = p[KEY_AC_ROOM_LABEL]?.takeIf { it.isNotBlank() },
            updateMutedVersion = p[KEY_UPDATE_MUTED]?.takeIf { it.isNotBlank() },
            updateChannel = p[KEY_UPDATE_CHANNEL]
                ?.let { runCatching { UpdateChannel.valueOf(it) }.getOrNull() }
                ?: UpdateChannel.STABLE,
            todayModuleOrder = p[KEY_TODAY_MODULE_ORDER]?.split(',')?.filter { it.isNotBlank() } ?: emptyList(),
            todayModulesHidden = p[KEY_TODAY_MODULES_HIDDEN]?.split(',')?.filter { it.isNotBlank() }?.toSet()
                ?: emptySet(),
        )
    }

    /** 「不再提醒」该版本的红点；传 null 清掉全部屏蔽（给设置里未来可能的"重新开启提醒"用） */
    suspend fun setUpdateMutedVersion(v: String?) =
        store.edit { p -> p[KEY_UPDATE_MUTED] = v.orEmpty() }

    suspend fun setUpdateChannel(v: UpdateChannel) =
        store.edit { p -> p[KEY_UPDATE_CHANNEL] = v.name }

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

    /** 「2×2 下一节课」行样式偏好（WidgetStyleDefaults.ROW_MODE_*）；写入后由调用方触发 Widgets.refreshAll */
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

    /** 「设置 → 显示与界面 → 显示描述」；写入后 AppNav 根部的 CompositionLocal 立刻全树重组 */
    suspend fun setShowDescriptions(v: Boolean) = store.edit { p -> p[KEY_SHOW_DESCRIPTIONS] = v }

    suspend fun setDockThirdSlot(v: DockThirdSlot) = store.edit { p -> p[KEY_DOCK_THIRD_SLOT] = v.name }

    suspend fun setClassReminderEnabled(v: Boolean) = store.edit { p -> p[KEY_CLASS_REMINDER_ENABLED] = v }

    suspend fun setExamReminderEnabled(v: Boolean) = store.edit { p -> p[KEY_EXAM_REMINDER_ENABLED] = v }
    suspend fun setExamReminderLeadMinutes(v: Int) = store.edit { p ->
        p[KEY_EXAM_REMINDER_LEAD] = v.coerceIn(1, 180)
    }
    suspend fun setExamReminderDayBeforeMinute(v: Int) = store.edit { p ->
        p[KEY_EXAM_REMINDER_DAY_BEFORE] = v.coerceIn(0, 1439)
    }

    // ── 起床闹钟 / 免打扰（automation）─────────────────────────────────
    suspend fun setWakeTierEnabled(tier: WakeTier, v: Boolean) = store.edit { p ->
        p[wakeTierEnabledKey(tier)] = v
    }

    /** 设该档的起床时刻（当天第几分钟）。传 null = 恢复「按课前 30 分钟自动算」。 */
    suspend fun setWakeTierMinute(tier: WakeTier, minuteOfDay: Int?) = store.edit { p ->
        if (minuteOfDay == null) {
            p.remove(wakeTierMinuteKey(tier))
        } else {
            p[wakeTierMinuteKey(tier)] = minuteOfDay.coerceIn(0, 1439)
        }
    }

    suspend fun setExamWakeEnabled(v: Boolean) = store.edit { p -> p[KEY_EXAM_WAKE_ENABLED] = v }
    suspend fun setExamWakeLeadMinutes(v: Int) = store.edit { p ->
        p[KEY_EXAM_WAKE_LEAD] = v.coerceIn(0, 180)
    }

    suspend fun setTomorrowPreviewEnabled(v: Boolean) = store.edit { p -> p[KEY_PREVIEW_ENABLED] = v }
    suspend fun setTomorrowPreviewMinute(v: Int) = store.edit { p ->
        p[KEY_PREVIEW_MINUTE] = v.coerceIn(0, 1439)
    }

    suspend fun setDndAutoEnabled(v: Boolean) = store.edit { p -> p[KEY_DND_ENABLED] = v }

    suspend fun setMuteAutoEnabled(v: Boolean) = store.edit { p -> p[KEY_MUTE_ENABLED] = v }

    /** 铃声是否由本 App 切到静音（决定下课时要不要还原） */
    suspend fun muteOwned(): Boolean = store.data.first()[KEY_MUTE_OWNED] ?: false
    suspend fun setMuteOwned(v: Boolean) = store.edit { p -> p[KEY_MUTE_OWNED] = v }

    /** 静音前用户原本的铃声模式（RINGER_MODE_*），课后据此还原 */
    suspend fun mutePrevMode(): Int = store.data.first()[KEY_MUTE_PREV_MODE]
        ?: android.media.AudioManager.RINGER_MODE_NORMAL
    suspend fun setMutePrevMode(v: Int) = store.edit { p -> p[KEY_MUTE_PREV_MODE] = v }

    /** 免打扰「用户本窗口已被接管」的标记：窗口边界触发时据此决定要不要还原 */
    suspend fun dndUserTakeoverKey(): String? = store.data.first()[KEY_DND_TAKEOVER]
    suspend fun setDndUserTakeoverKey(v: String?) = store.edit { p ->
        if (v.isNullOrBlank()) p.remove(KEY_DND_TAKEOVER) else p[KEY_DND_TAKEOVER] = v
    }

    /** 勿扰是否由本 App 打开（决定下课时要不要还原） */
    suspend fun dndOwned(): Boolean = store.data.first()[KEY_DND_OWNED] ?: false
    suspend fun setDndOwned(v: Boolean) = store.edit { p -> p[KEY_DND_OWNED] = v }

    /** 开勿扰前用户原本的过滤级别，课后据此还原 */
    suspend fun dndPrevFilter(): Int = store.data.first()[KEY_DND_PREV_FILTER]
        ?: android.app.NotificationManager.INTERRUPTION_FILTER_ALL
    suspend fun setDndPrevFilter(v: Int) = store.edit { p -> p[KEY_DND_PREV_FILTER] = v }

    /** 每晚预告的「已发」日期（epochDay），避免同一晚重排时重复推 */
    suspend fun previewLastDate(): Long? = store.data.first()[KEY_PREVIEW_LAST]
    suspend fun setPreviewLastDate(epochDay: Long) = store.edit { p -> p[KEY_PREVIEW_LAST] = epochDay }

    /** 开发者模式：开启后「设置 → 应用」出现「开发者工具」入口（连点版本号 7 次触发） */
    suspend fun setDeveloperModeEnabled(v: Boolean) = store.edit { p -> p[KEY_DEVELOPER_MODE] = v }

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
        val KEY_EXAM_REMINDER_ENABLED = booleanPreferencesKey("exam_reminder_enabled")
        val KEY_EXAM_REMINDER_LEAD = intPreferencesKey("exam_reminder_lead_minutes")
        val KEY_EXAM_REMINDER_DAY_BEFORE = intPreferencesKey("exam_reminder_day_before_minute")
        val KEY_DEVELOPER_MODE = booleanPreferencesKey("developer_mode_enabled")

        // 起床闹钟 / 免打扰（每个档位各自一对键）
        val KEY_EXAM_WAKE_ENABLED = booleanPreferencesKey("exam_wake_enabled")
        val KEY_EXAM_WAKE_LEAD = intPreferencesKey("exam_wake_lead_minutes")
        val KEY_PREVIEW_ENABLED = booleanPreferencesKey("tomorrow_preview_enabled")
        val KEY_PREVIEW_MINUTE = intPreferencesKey("tomorrow_preview_minute")
        val KEY_PREVIEW_LAST = androidx.datastore.preferences.core.longPreferencesKey("preview_last_epoch_day")
        val KEY_DND_ENABLED = booleanPreferencesKey("dnd_auto_enabled")
        val KEY_DND_TAKEOVER = stringPreferencesKey("dnd_user_takeover_key")
        val KEY_DND_OWNED = booleanPreferencesKey("dnd_owned")
        val KEY_DND_PREV_FILTER = intPreferencesKey("dnd_prev_filter")
        val KEY_MUTE_ENABLED = booleanPreferencesKey("mute_auto_enabled")
        val KEY_MUTE_OWNED = booleanPreferencesKey("mute_owned")
        val KEY_MUTE_PREV_MODE = intPreferencesKey("mute_prev_ringer_mode")
        fun wakeTierEnabledKey(tier: WakeTier) = booleanPreferencesKey("wake_tier_${tier.name}_enabled")
        fun wakeTierMinuteKey(tier: WakeTier) = intPreferencesKey("wake_tier_${tier.name}_minute")

        /** 旧的单槽位房间名（历史遗留）：已不再读写，留着只是没去动老用户的存储 */
        val KEY_LIGHT_ROOM_LABEL = stringPreferencesKey("light_room_label")
        val KEY_AC_ROOM_LABEL = stringPreferencesKey("ac_room_label")
        val KEY_UPDATE_MUTED = stringPreferencesKey("update_muted_version")
        val KEY_UPDATE_CHANNEL = stringPreferencesKey("update_channel")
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
 * 从 DataStore 读出五档起床设置：每档「开没开 + 几点」各自独立存，
 * 缺键时退回 [defaultWakeTierSettings] 的默认时间（开关默认关）。
 */
internal fun readWakeTiers(p: Preferences): Map<WakeTier, WakeTierSetting> {
    val defaults = defaultWakeTierSettings()
    return WakeTier.entries.associateWith { tier ->
        val def = defaults.getValue(tier)
        WakeTierSetting(
            enabled = p[booleanPreferencesKey("wake_tier_${tier.name}_enabled")] ?: def.enabled,
            // 存过就用自己的时刻；没存过留 null，由 WakePlanner 按「课前 30 分钟」推导
            minuteOfDay = p[intPreferencesKey("wake_tier_${tier.name}_minute")]
                ?.takeIf { it in 0..1439 },
        )
    }
}

// ── 模型转发（本体在 domain/UiPrefs.kt）────────────────────────────────
// 这些 enum/data class 是 ui 与 data 共享的配置契约，已移到 domain。
// data 侧保留**同名** typealias，既有调用点与单测零改动；
// 新增代码应直接 import com.zzupocket.app.domain.*。
typealias UiPrefs = com.zzupocket.app.domain.UiPrefs
typealias DockThirdSlot = com.zzupocket.app.domain.DockThirdSlot
typealias CourseTextMode = com.zzupocket.app.domain.CourseTextMode
typealias GridDensity = com.zzupocket.app.domain.GridDensity
typealias CourseColorMode = com.zzupocket.app.domain.CourseColorMode
typealias BlockBorder = com.zzupocket.app.domain.BlockBorder
typealias DarkMode = com.zzupocket.app.domain.DarkMode
typealias DarkContrast = com.zzupocket.app.domain.DarkContrast
typealias ThemePreset = com.zzupocket.app.domain.ThemePreset
