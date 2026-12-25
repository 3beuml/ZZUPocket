package com.zzupocket.app.domain

import com.zzupocket.app.core.WidgetStyleDefaults
import com.zzupocket.app.domain.NestedDisplayMode

/*
 * 界面偏好的**数据模型**（纯数据，无 Android 依赖）。
 *
 * 从 data/prefs/UiPrefsStore.kt 里搬出来：这些 enum/data class 是 ui 与 data 共享的
 * 配置契约，ui 要为它 import data.prefs 说明边界没划清。真正碰 DataStore 的
 * UiPrefsStore 仍留在 data 层。
 *
 * data 侧用 typealias 转发，既有调用点（含单测）零改动。
 */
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
 * 从首页功能宫格进入，所以 [NONE] 不会把任何功能藏死。
 */
enum class DockThirdSlot {
    FOCUS,
    NEWS,
    NONE,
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
    /**
     * 考试提醒：是否在考前推送通知（默认关，跟随「课程提醒」的做法）。
     *
     * 考试与课程**共用同一枚闹钟**（同一时刻只允许一个 PendingIntent），
     * 所以两者都没开时才撤销闹钟；只开考试提醒同样能工作。
     * 每场考试有两个提醒点：考前一天（默认 20:00）与考前提前量（默认 1 小时），均可自定义。
     */
    val examReminderEnabled: Boolean = false,
    /** 考试提醒提前多少分钟（默认 60，范围 1..180） */
    val examReminderLeadMinutes: Int = 60,
    /** 考前一天提醒的时刻（当天第几分钟，默认 20:00 = 1200） */
    val examReminderDayBeforeMinute: Int = 1200,
    /**
     * 起床闹钟：五档「最早一节课落在哪一档 → 该档设定的起床时刻」。每档独立开关，
     * 该档关着则不响；无课日/假期不排（由调度器按当天是否有课判断）。
     *
     * 注意：这是 App 自己的闹钟（响铃通知），**不会写进系统时钟 App 的闹钟列表**
     * —— Android 没有第三方静默写入系统闹钟的公开 API。
     */
    val wakeTierSettings: Map<WakeTier, WakeTierSetting> = defaultWakeTierSettings(),
    /** 考试日是否单独排起床闹钟（不套节次档，按考试开始时间 − 提前量） */
    val examWakeEnabled: Boolean = false,
    /** 考试日提前多少分钟起（默认 60） */
    val examWakeLeadMinutes: Int = 60,
    /**
     * 「明日第一节课」预告通知：每晚规划起床闹钟时顺带推一条（课前课名/时间/地点）。
     * 与起床闹钟解耦，可单独关。默认关 —— 与「课程提醒」一致，主动开启才推送、不打扰新用户。
     */
    val tomorrowPreviewEnabled: Boolean = false,
    /** 预告通知的固定时刻（当天第几分钟，默认 22:00 = 1320） */
    val tomorrowPreviewMinute: Int = 1320,
    /**
     * 上课自动免打扰：进入课程时段自动开勿扰、下课还原。
     * 需要系统的「勿扰访问权限」（ACCESS_NOTIFICATION_POLICY）。
     */
    val dndAutoEnabled: Boolean = false,
    /**
     * 上课自动静音：进入课程时段把铃声切到静音（不振动），下课还原。
     * 与 [dndAutoEnabled] 互相独立，各自记录归属；同样需要「勿扰访问权限」。
     */
    val muteAutoEnabled: Boolean = false,
    /**
     * 开发者模式：开启后「设置 → 应用」会出现「开发者工具」入口（接口自检、小组件几何、退出开发者模式）。
     *
     * 打开方式：在关于页或设置页页脚**连点版本号 7 次**（Android 惯例）。
     * 为什么用这个模式而不是编译期常量：release 包里自检工具原本全被隐藏，
     * 用户报障时只能塞 debug 包；有了开关，任何包都能临时开启，用完还能关掉。
     */
    val developerModeEnabled: Boolean = false,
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
     * 「2×2 下一节课」行样式偏好：WidgetStyleDefaults.ROW_MODE_*（auto / compact / mini）。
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
     * 4×2 今明课表行样式：WidgetStyleDefaults.ROW_MODE_*（auto / stacked / mini）。
     * auto = 「地点｜时间」同行（紧凑两行式）；stacked = 课名/地点/时间竖排三行；
     * mini = 课名 + 时间单行。4×2 列宽是 2×2 的一倍多，紧凑三行（小字号）与
     * auto 同形，不单设。
     */
    /**
     * 2×2 下一节的字号档：WidgetStyleDefaults.COMPACT_TIER_AUTO 或档位 label
     * （NEXT_CLASS_COMPACT_TIERS 里的 label：大字14/13/11 / 中字13/12/11 /
     * 标准13/11/11 / 矮盒12/10/10）。auto = 按组件高度从大字档逐级回退；
     * 手动指定 = 强制该档（贴边也给，与行样式强制同哲学）。
     */
    val widgetFontTier: String = WidgetStyleDefaults.COMPACT_TIER_AUTO,
    /** 2×2 表头样式：HEADER_CLASSIC（「今天 · 第 4 周」）或 HEADER_COMPACT（带右侧周几）。 */
    val widgetHeaderStyle: String = WidgetStyleDefaults.HEADER_CLASSIC,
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
    /** 检测更新通道：默认只看正式版；预发布通道同时接收正式版与 RC。 */
    val updateChannel: UpdateChannel = UpdateChannel.STABLE,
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
