package com.zzupocket.app.ui.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent

import android.widget.RemoteViews
import com.zzupocket.app.AppGraph
import com.zzupocket.app.core.log.AppLog
import com.zzupocket.app.MainActivity
import com.zzupocket.app.R
import com.zzupocket.app.domain.UiPrefs
import com.zzupocket.app.ui.nav.AppRoutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 两个课表小组件共用的东西：统一刷新入口、尺寸换算、点击打开 App、以及"该变的时候变一次"的闹钟。
 */
object Widgets {

    private const val TAG = "Widgets"

    /** 我们自己定的"刷新组件"广播（由下面的闹钟发出），不是系统的 APPWIDGET_UPDATE */
    const val ACTION_REFRESH = "com.zzupocket.app.action.REFRESH_WIDGETS"

    private const val REQUEST_REFRESH = 4200

    /** 调用方最近一次传进来的 applicationContext（防抖计时器跑在 AppGraph.applicationScope 上，不持有 Activity） */
    @Volatile
    private var refreshContext: Context? = null

    /**
     * 300ms 尾沿防抖的刷新闸门：计时器挂在进程级 [AppGraph.applicationScope] 上，
     * 调用方（设置页 / 开屏 / 补录保存 / 边界闹钟 / 系统 onUpdate）只等待结果。
     * 连续触发在窗口内合并为一次刷新，最后一次触发不会因调用方协程被取消而丢失。
     */
    private val refreshGate: WidgetRefreshGate by lazy {
        WidgetRefreshGate(AppGraph.applicationScope, WIDGET_REFRESH_DEBOUNCE_MS) {
            // 刷新是桌面增强能力：任何失败都只记日志，绝不让异常逃出长期作用域
            runCatching { refreshNow() }.onFailure { AppLog.w(TAG, "刷新组件失败", it) }
        }
    }

    /**
     * 请求把桌面上所有组件重画一遍（300ms 防抖，窗口内多次触发只真正刷一次）。
     *
     * 触发时机：
     *  · **打开 App 时**（`MainActivity`）—— 用户刚同步完课表、刚改完配色、刚查完余额，
     *    桌面应该立刻是新的；
     *  · **课程边界闹钟**（见 [scheduleNextBoundary]）—— 上课/下课的那一刻，
     *    让「下一节」正好在该变的时候变；
     *  · **设置页连续改开关 / 保存补录 / 课表变化** —— 快速连续触发会被合并成一次；
     *  · 各 `AppWidgetProvider.onUpdate / onAppWidgetOptionsChanged`。
     *
     * 一次刷新只构建一份 [com.zzupocket.app.data.widget.WidgetSnapshot]，所有组件共用；
     * 各域独立超时（2.5s），某域读不到只影响该域（显示「—」），其余组件照常更新。
     * 按需取数：只读桌面上实际挂载的组件所需的域（见 [widgetSnapshotNeeds]），
     * 没挂的组件对应域不读库、不占超时。
     * 一个组件都没加时直接返回，不做任何多余的事。
     */
    suspend fun refreshAll(context: Context) {
        refreshContext = context.applicationContext
        refreshGate.request()
    }

    /**
     * 真正的一轮刷新：构建快照 → 逐 provider 渲染（相邻组件间隔 300ms）→ 定下一个课程边界闹钟。
     *
     * 只在 [AppGraph.applicationScope] 上由 [refreshGate] 触发；组件只读快照，不再各自查库。
     */
    private suspend fun refreshNow() {
        val appContext = refreshContext ?: AppGraph.appContextOrNull() ?: return
        val mgr = AppWidgetManager.getInstance(appContext) ?: return
        val nextIds = idsOf(appContext, mgr, NextClassWidget::class.java)
        val todayIds = idsOf(appContext, mgr, TodayClassesWidget::class.java)
        val weekIds = idsOf(appContext, mgr, WeekClassesWidget::class.java)
        val balanceIds = idsOf(appContext, mgr, EnergyCardWidget::class.java)
        val providers = buildList {
            if (nextIds.isNotEmpty()) {
                add(WidgetRefreshEngine.Provider("NextClassWidget") { snapshot ->
                    NextClassWidget.render(appContext, mgr, nextIds, snapshot)
                })
            }
            if (todayIds.isNotEmpty()) {
                add(WidgetRefreshEngine.Provider("TodayClassesWidget") { snapshot ->
                    TodayClassesWidget.render(appContext, mgr, todayIds, snapshot)
                })
            }
            if (weekIds.isNotEmpty()) {
                add(WidgetRefreshEngine.Provider("WeekClassesWidget") { snapshot ->
                    WeekClassesWidget.render(appContext, mgr, weekIds, snapshot)
                })
            }
            if (balanceIds.isNotEmpty()) {
                add(WidgetRefreshEngine.Provider("EnergyCardWidget") { snapshot ->
                    EnergyCardWidget.render(appContext, mgr, balanceIds, snapshot)
                })
            }
        }
        if (providers.isEmpty()) return

        // 按桌面上实际挂载的组件（各 provider 的 widget id 是否非空）决定本轮读哪些域：
        // 没挂的组件对应域不读库、不占超时。纯计算见 [widgetSnapshotNeedsFor]（JVM 单测覆盖 16 种组合）。
        val needs = widgetSnapshotNeedsFor(
            nextClassIds = nextIds,
            todayClassesIds = todayIds,
            weekClassesIds = weekIds,
            energyCardIds = balanceIds,
        )
        // 一次刷新只加载一份快照：口径一致，也让每个被请求的域只受一次超时保护
        val snapshot = AppGraph.loadWidgetSnapshot(
            needSchedule = needs.schedule,
            needWeek = needs.week,
            needEnergy = needs.energy,
        )
        WidgetRefreshEngine(
            providerSpacingMs = WIDGET_PROVIDER_SPACING_MS,
            onProviderError = { name, t -> AppLog.w(TAG, "组件 $name 渲染失败，其余组件继续", t) },
        ).render(snapshot, providers)

        // 课表域没读到时不改闹钟（保留上一轮的有效边界，避免把已定闹钟误撤掉）
        if ((nextIds.isNotEmpty() || todayIds.isNotEmpty()) && snapshot.isScheduleAvailable) {
            scheduleNextBoundary(appContext, snapshot.toScheduleBundle().nextBoundaryMillis)
        }
    }

    /** 某个组件当前在桌面上有几个实例（返回的是 dp 无关的 id 列表） */
    fun idsOf(context: Context, mgr: AppWidgetManager, provider: Class<*>): IntArray =
        runCatching { mgr.getAppWidgetIds(ComponentName(context, provider)) }
            .getOrNull()
            ?: IntArray(0)

    /** dp → px（撑行高、缩字号时要用） */
    fun dpToPx(context: Context, dp: Int): Int =
        (dp * context.resources.displayMetrics.density).toInt()

    /**
     * 一行文字的真实行高（dp，向上取整）。
     *
     * RemoteViews 量不了文本（gotcha/widget-font-tiering），但渲染发生在**本进程**：
     * 用 Paint 按当前设备的系统字体（HyperOS = MiSans、Meizu = 它的默认字体）量
     * fontMetrics，比魔数账本准 —— 2026-11-05 #13 第四轮实证：账本按 Meizu/Roboto
     * 标定（44 基准 / 竖排行 15），HyperOS 的 MiSans 垂直度量更大，显式行高
     * （setViewLayoutHeight）小于真实内容高 → 时间段被裁掉半截字。
     *
     * 字号口径与 setTextViewTextSize(COMPLEX_UNIT_DIP) 一致：**不受系统字体缩放影响**。
     * 布局里全部 includeFontPadding=false，TextView 实高就是 descent−ascent，口径吻合。
     */
    fun textLineHeightDp(context: Context, sizeDp: Int, bold: Boolean = false): Int {
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textSize = dpToPx(context, sizeDp).toFloat()
            typeface = if (bold) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
        }
        val fm = paint.fontMetrics
        return kotlin.math.ceil((fm.descent - fm.ascent) / context.resources.displayMetrics.density)
            .toInt().coerceAtLeast(1)
    }

    /**
     * 文字在给定宽度里的换行数（Android 侧实测宽度，比 CJK 1em/ASCII 0.55em 的
     * 字符分类估得准；总宽除法对 CJK 逐字换行是精确的，对带空格的 ASCII 偏保守
     * —— 往多变一行只会让行高更宽裕，方向安全）。
     */
    fun textLineCount(context: Context, text: String, sizeDp: Int, bold: Boolean, widthDp: Int): Int {
        if (widthDp <= 0 || text.isBlank()) return 1
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textSize = dpToPx(context, sizeDp).toFloat()
            typeface = if (bold) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
        }
        val usable = dpToPx(context, widthDp).toFloat()
        if (usable <= 0f) return 1
        return kotlin.math.ceil(paint.measureText(text) / usable).toInt().coerceIn(1, 4)
    }

    /** 文字在指定字号下的实测宽度（dp），给 WidgetSchedule.fitPlaceText 用 */
    fun measureTextWidthDp(context: Context, text: String, sizeDp: Int): Float {
        if (text.isEmpty()) return 0f
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textSize = dpToPx(context, sizeDp).toFloat()
            typeface = android.graphics.Typeface.DEFAULT
        }
        return paint.measureText(text) / context.resources.displayMetrics.density
    }

    /** 紧凑三行档的附加配置：地点可用宽度与最小字号；非空即启用 widget_course_row_triple.xml */
    data class CourseRowTriple(val usableWidthDp: Int, val minSizeDp: Int)

    /**
     * 画一行课程（4×2 与 2×2 共用同一套行，两个组件的观感才一致）。
     *
     * 一行 = 左侧课程色条 + 课名（大）+ 地点 / 时间段小字。
     * **不显示老师**（用户要求）。色条按课程代码取色（与 App 课表格子同一套算法）。
     * 四套布局的 view id 完全一致，这里只按档位选 XML、不分支渲染逻辑：
     *   · 默认 = 紧凑两行（地点｜时间段同行，4×2 专用）；
     *   · stacked = 满档竖排三行（拉高的 2×3）；
     *   · mini = 单行一行式（最低档，不画地点）；
     *   · triple = 紧凑三行（2×2 标准档，课名 / 地点 / 时间各一行，地点恒单行）。
     *
     * @param rowHeightDp 这一行应该占的高度（dp，按实测画布与**实际行数**算）；
     *   行内容只有约 50dp 高，而 4×2 的实测画布有 195dp —— 不撑的话两行只占 100dp，
     *   下面近百 dp 全空（用户报的"下部分很空"）。
     * @param naturalHeightDp 这一行**不撑时**的自然高 —— 两行课名的行比单行的高 16dp
     *   （换行感知账本，见 [WidgetSchedule.rowNaturalHeightDp]）；传错就会把内容裁掉。
     * @param triple 非空时启用紧凑三行并做地点自适应；4×2 不传
     */
    fun courseRow(
        context: Context,
        row: WidgetCourseRow,
        colors: WidgetColors,
        dark: Boolean,
        detail: WidgetSchedule.RowDetail,
        rowHeightDp: Int,
        nameSizeDp: Int,
        subSizeDp: Int,
        naturalHeightDp: Int = NATURAL_COURSE_ROW_HEIGHT_DP,
        stacked: Boolean = false,
        mini: Boolean = false,
        nameMaxLines: Int = 2,
        triple: CourseRowTriple? = null,
        /**
         * 地点独立字号（PR #18 八轮）：紧凑三行档里地点不再与时间段共用字号——
         * 地点先缩到下限再裁左，时间段保持自己的字号，"地点 ≥ 时间"的层级不被打破。
         * null = 沿用 [subSizeDp]（4×2 等旧行为不变）。
         */
        placeSizeDp: Int? = null,
        /** 时间段独立字号；null = 沿用 [subSizeDp]。地点缩字号时时间**不跟着缩** */
        timeSizeDp: Int? = null,
    ): RemoteViews {
        // 紧凑三行档：地点先缩字号（下限 11dp）、仍放不下裁左边；
        // 时间段保持自己的字号——地点缩小时"地点 ≥ 时间"的层级不被打破
        val placeFit = triple?.let {
            WidgetSchedule.fitPlaceText(
                place = row.place,
                usableWidthDp = it.usableWidthDp,
                maxSizeDp = placeSizeDp ?: subSizeDp,
                minSizeDp = it.minSizeDp,
            ) { text, size -> measureTextWidthDp(context, text, size) }
        }
        val shownPlaceDp = placeFit?.sizeDp ?: (placeSizeDp ?: subSizeDp)
        val shownTimeDp = timeSizeDp ?: subSizeDp
        val rv = RemoteViews(
            context.packageName,
            when {
                mini -> R.layout.widget_course_row_mini
                triple != null -> R.layout.widget_course_row_triple
                stacked -> R.layout.widget_course_row_stacked
                else -> R.layout.widget_course_row
            },
        )
        rv.setTextViewText(R.id.row_name, row.course.name)
        rv.setTextViewText(R.id.row_place, placeFit?.text ?: row.place)
        rv.setTextViewText(R.id.row_time, row.timeRange)
        // 字号按画布分档动态设（XML 里是标准档基线；矮盒子用紧凑档防裁字）
        rv.setTextViewTextSize(R.id.row_name, android.util.TypedValue.COMPLEX_UNIT_DIP, nameSizeDp.toFloat())
        rv.setTextViewTextSize(R.id.row_place, android.util.TypedValue.COMPLEX_UNIT_DIP, shownPlaceDp.toFloat())
        rv.setTextViewTextSize(R.id.row_time, android.util.TypedValue.COMPLEX_UNIT_DIP, shownTimeDp.toFloat())
        // 2×2 紧凑档把课名收到单行省略：长课名换两行的话单行高度装不下，
        // 显式行高会把时间段裁没（#13 四轮）。setMaxLines 带 @RemotableViewMethod，可反射调。
        if (nameMaxLines != 2) {
            rv.setInt(R.id.row_name, "setMaxLines", nameMaxLines)
        }

        rv.setTextColor(R.id.row_name, colors.text)
        rv.setTextColor(R.id.row_place, colors.hint)
        rv.setTextColor(R.id.row_time, colors.dim)
        rv.setViewVisibility(
            R.id.row_place,
            if (detail == WidgetSchedule.RowDetail.FULL && row.place.isNotBlank()) {
                android.view.View.VISIBLE
            } else {
                android.view.View.GONE
            },
        )

        WidgetStyle.tint(rv, R.id.row_bar, WidgetStyle.courseColor(row.course.code, colors, dark))
        val rowPadDp = if (triple != null) WidgetSchedule.NEXT_CLASS_TRIPLE_PAD_DP else COURSE_ROW_PAD_DP
        stretch(
            rv = rv,
            viewId = R.id.row_root,
            context = context,
            targetHeightDp = rowHeightDp,
            naturalHeightDp = naturalHeightDp,
            basePadTopDp = rowPadDp,
            basePadBottomDp = rowPadDp,
        )
        return rv
    }

    /** widget_course_row.xml 里原本的上下内边距（撑高时要把它加回去，别把它覆盖没了）。2026-11-01 6→5：给两行课名腾高度 */
    private const val COURSE_ROW_PAD_DP = 5


    /**
     * 把一块内容"撑"到指定高度：靠**加内边距**，不是靠 minHeight。
     *
     * ⚠️ 这里踩过一个坑，写下来免得再踩：
     * `setInt(viewId, "setMinimumHeight", px)` 是**反射调用**，而 Android 只允许反射调用
     * 带 `@RemotableViewMethod` 注解的方法（`View.setMinimumHeight` 没有这个注解），
     * 于是调用被静默丢掉 —— 实测块和行都没被撑开，底部照样空 30dp。
     * 而 `setBackgroundTintList`（着色用的）有注解，所以着色一直是好的。
     *
     * `RemoteViews.setViewPadding` 是 API 31 起的**正经 API**（不走反射），所以可靠；
     * 它一次设置四个边，所以左边右边要按布局原值传进去。
     *
     * @param naturalHeightDp 不撑时这块内容自然有多高（内容 + 布局里原有的上下内边距）
     */
    fun stretch(
        rv: RemoteViews,
        viewId: Int,
        context: Context,
        targetHeightDp: Int,
        naturalHeightDp: Int,
        basePadTopDp: Int = 0,
        basePadBottomDp: Int = 0,
        basePadHorizontalDp: Int = 0,
    ) {
        if (targetHeightDp <= 0) return
        val extra = (targetHeightDp - naturalHeightDp) / 2
        if (extra <= 0) return
        rv.setViewPadding(
            viewId,
            dpToPx(context, basePadHorizontalDp),
            dpToPx(context, basePadTopDp + extra),
            dpToPx(context, basePadHorizontalDp),
            dpToPx(context, basePadBottomDp + extra),
        )
    }

    /** 课程行不撑时的自然高度：内容 ~33.5dp + 布局里的上下内边距 5+5dp（见 widget_course_row.xml）。
     *  2026-11-01 从 46 收到 44（行内边距 6→5）：4×2 修正后画布 165dp 装两行课时，
     *  其中一节课名换成两行，需要把固定开销省出来给内容（配合卡片内边距 14→10）。 */
    const val NATURAL_COURSE_ROW_HEIGHT_DP = 44

    /** 数据块不撑时的自然高度：块名行 16 + 间距 2 + 数字行 33 ≈ 51dp（见 widget_energy_card.xml） */
    const val NATURAL_BLOCK_HEIGHT_DP = 51

    /**
     * 组件现在的实际尺寸（dp）。
     *
     * ## ⚠️ 实测：`AppWidgetManager` 报的高度**比真实画布大 ~30dp**
     * 把桌面的 view tree 逐层挖出来对比过（4×2，MEIZU 21 Note / Android 16）：
     *
     * ```
     * AppWidgetHostView               211.7dp   ← 启动器给的外框
     *   FrameLayout                    201.8dp
     *     我们的根容器（LinearLayout）   164.6dp   ← **真正能用的画布**
     * ```
     * 而 `OPTION_APPWIDGET_MIN_WIDTH / MAX_HEIGHT` 报的是 **342×195**。
     * 也就是说高度多报了 30dp（宽度也差 5dp 左右）—— 按 195 排版面、再加内边距去"撑满"，
     * 多出来的部分会被父容器直接截掉，表现就是"怎么调都不动"。
     *
     * 所以这里返回**修正过的真实高度**（减掉 [HEIGHT_OVERREPORT_DP]）。宁可算小一点：
     * 算小了只是底部留几 dp 余量，算大了会裁字。
     *
     * 宽度用 `MIN_WIDTH`（竖屏下它就是真实宽度），高度用 `MAX_HEIGHT` 再修正。
     * 组件被拉大拉小时系统会回调 `onAppWidgetOptionsChanged`，据此重新算行数与字号。
     *
     * 这行日志把原始值和修正值都写进 logcat（一次刷新每个组件一行，开销可忽略），
     * 以后遇到"声明值 ≠ 真实值"这类问题不用再靠反推。
     */
    fun sizeDp(mgr: AppWidgetManager, appWidgetId: Int): Pair<Int, Int> {
        val o = runCatching { mgr.getAppWidgetOptions(appWidgetId) }.getOrNull()
        // ① Android 12+ 的 SIZES 通道：**注意它在 Meizu 上被证伪**——上报值与 MIN/MAX
        //    一样虚高 30dp（2026-11-06 用户真机实测：SIZES 163x195，真实画布 163x165，
        //    uiautomator 视图树核对）。所以 SIZES 只当"另一个来源"，**同样过 −30 修正**，
        //    不再"优先拿真值"；它仍有价值（部分启动器 MIN/MAX 粒度粗、SIZES 精细）。
        @Suppress("DEPRECATION")
        val sizes = runCatching {
            o?.getParcelableArrayList<android.util.SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
        }.getOrNull()
        if (!sizes.isNullOrEmpty()) {
            val s = sizes[0]
            val w = s.width.toInt()
            val h = (s.height.toInt() - HEIGHT_OVERREPORT_DP).coerceAtLeast(1)
            if (w > 0 && h > 0) {
                AppLog.i(
                    TAG,
                    "组件 id=$appWidgetId 画布(SIZES−$HEIGHT_OVERREPORT_DP) ${w}x${h}dp（SIZES 原值 ${s.width}x${s.height}，共 ${sizes.size} 项）",
                )
                return w to h
            }
        }
        // ② 兜底：MIN/MAX − Meizu 标定的高报修正
        val w = o?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) ?: 0
        val rawH = o?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT) ?: 0
        val h = if (rawH > 0) (rawH - HEIGHT_OVERREPORT_DP).coerceAtLeast(1) else 0
        AppLog.i(
            TAG,
            "组件 id=$appWidgetId 画布(MIN/MAX−$HEIGHT_OVERREPORT_DP) ${w}x${h}dp（options 报的是 ${w}x$rawH；SIZES 未提供）",
        )
        return w to h
    }

    /** `AppWidgetManager` 报的高度比真实画布多出来的部分（实测值，见 [sizeDp]）——诊断页与日志共用 */
    const val HEIGHT_OVERREPORT_DP = 30

    /**
     * 点组件打开 App，并落到指定页面。
     *
     * ## ⚠️ 不同目标的 requestCode 必须不同
     * Android 判断两个 PendingIntent 是不是"同一个"，只看**组件、action、data、category**，
     * **不看 extras**。三个目标如果都用同一个 requestCode，系统会认为是同一个 PendingIntent，
     * 于是**后建的那个的 extras 会覆盖先建的** —— 表现就是"点哪个都跳同一个页面"，
     * 而且这种 bug 在代码里完全看不出来，只在真机上现形。
     * 所以这里按路由分配固定的 requestCode。
     *
     * @param route 目标路由（[AppRoutes]）；null / [AppRoutes.TODAY] 就是今天页
     */
    fun openApp(context: Context, route: String? = null): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (route != null && route != AppRoutes.TODAY) {
                putExtra(AppRoutes.EXTRA_ROUTE, route)
            }
        }
        return PendingIntent.getActivity(
            context,
            requestCodeOf(route),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /** 路由 → PendingIntent 的 requestCode（见 [openApp] 的注释：必须互不相同） */
    private fun requestCodeOf(route: String?): Int = when (route) {
        null -> 0
        AppRoutes.TODAY -> 0
        AppRoutes.SCHEDULE -> 1
        AppRoutes.ELECTRICITY -> 2
        AppRoutes.CARD -> 3
        else -> 9
    }

    /**
     * 在下一个上下课时间点定一个闹钟，让组件"正好该变的时候"变一次。
     *
     * 为什么不能用 `updatePeriodMillis` 顶替：它的下限是 30 分钟，上课之后桌面会挂着
     * 半小时的「下一节 10:00」——显示错的比不显示更糟（这条口径从上一版组件沿用下来）。
     *
     * 用 `setAndAllowWhileIdle` 而不是 `setExactAndAllowWhileIdle`：后者要
     * SCHEDULE_EXACT_ALARM 权限（Android 12+ 还得用户去系统设置里点同意），
     * 而组件刷新差几分钟完全无所谓，不值得为它多要一个权限。
     *
     * @param atMillis 目标时刻；null 表示今天没有课了，撤销闹钟（交给系统的定时刷新）
     */
    fun scheduleNextBoundary(context: Context, atMillis: Long?) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = refreshIntent(context)
        runCatching { am.cancel(pi) }
        if (atMillis == null) return
        val triggerAt = atMillis + 1_000L
        if (triggerAt <= System.currentTimeMillis() + 5_000L) return
        runCatching {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }.onFailure { AppLog.w(TAG, "定课程边界闹钟失败", it) }
    }

    private fun cancelBoundary(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        runCatching { am.cancel(refreshIntent(context)) }
    }

    private fun refreshIntent(context: Context): PendingIntent {
        val intent = Intent(context, WidgetRefreshReceiver::class.java).setAction(ACTION_REFRESH)
        return PendingIntent.getBroadcast(
            context,
            REQUEST_REFRESH,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /**
     * 某个组件被删光了。
     *
     * 只有课表那两个组件会定"上下课边界闹钟"，所以**只有在另一个课表组件也没了的时候**
     * 才撤销 —— 否则用户删掉"今日课表"会连带把"下一节课"的自动刷新一起关掉。
     * （电量组件不用这个闹钟：它显示的是余额，什么时候刷新都一样。）
     */
    fun onProviderDisabled(context: Context, provider: Class<*>) {
        val appContext = context.applicationContext
        val mgr = AppWidgetManager.getInstance(appContext) ?: return
        val others = listOf(NextClassWidget::class.java, TodayClassesWidget::class.java)
            .filter { it != provider }
        val anyLeft = others.any { idsOf(appContext, mgr, it).isNotEmpty() }
        if (!anyLeft) cancelBoundary(appContext)
    }
}

/**
 * [Widgets.ACTION_REFRESH] 的接收者：课程边界闹钟到点了，重画一遍组件。
 *
 * 用 `goAsync()` 是因为 `onReceive` 一返回，进程随时可能被回收，
 * 而重画组件要读一次 Room；`goAsync` 相当于向系统声明"我还没干完"。
 */
class WidgetRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Widgets.ACTION_REFRESH) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                Widgets.refreshAll(context)
            } catch (t: Throwable) {
                AppLog.w("WidgetRefreshReceiver", "闹钟刷新组件失败", t)
            } finally {
                pending.finish()
            }
        }
    }
}
