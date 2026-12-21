package com.zzupocket.app.ui.schedule

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ListAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import com.zzupocket.app.ui.components.GlassCard
import com.zzupocket.app.ui.theme.rememberEffectiveDark
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zzupocket.app.AppGraph
import com.zzupocket.app.core.ScheduleText
import com.zzupocket.app.core.WeekMath
import com.zzupocket.app.domain.BlockBorder
import com.zzupocket.app.domain.CourseColorMode
import com.zzupocket.app.domain.CourseTextMode
import com.zzupocket.app.domain.GridDensity
import com.zzupocket.app.domain.UiPrefs
import com.zzupocket.app.domain.Course
import com.zzupocket.app.domain.ConflictDisplayChoice
import com.zzupocket.app.domain.CourseChange
import com.zzupocket.app.domain.SOURCE_GMS
import com.zzupocket.app.domain.SOURCE_PLAN
import com.zzupocket.app.domain.NestedDisplayMode
import com.zzupocket.app.domain.ScheduleBlock
import com.zzupocket.app.domain.scheduleBlocks
import com.zzupocket.app.domain.FocusRecord
import com.zzupocket.app.domain.FocusStats
import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.Phase
import com.zzupocket.app.domain.Semester
import com.zzupocket.app.domain.Session
import com.zzupocket.app.domain.inWeek
import com.zzupocket.app.domain.toSlotLines
import java.time.LocalDate
import java.time.LocalTime

// 课表网格：周视图、日列、课程块与占位计算
// 由 ScheduleScreen.kt 拆分而来；本文件只放 UI，逻辑仍在 ScheduleViewModel。

@Composable
internal fun ScheduleGrid(
    sessions: List<Session>,
    periods: List<Period>,
    prefs: UiPrefs,
    /** 这一周周一的日期；null = 算不出来（没选学期/没同步），表头就只显示周几 */
    weekMonday: java.time.LocalDate?,
    conflictChoices: List<ConflictDisplayChoice>,
    /** 课内安排的全局开关（设置页那项） */
    nestedMode: NestedDisplayMode? = null,
    scopeKey: String? = null,
    onBlockClick: (ScheduleBlock) -> Unit,
    /** 点格子上的课内安排章 → 看这节课的全部安排 */
    onNestedBadgeClick: (ScheduleBlock) -> Unit = {},
    /** 点考试块 → 打开考试详情（考试块按真实时刻绝对定位，见 DayColumn） */
    onClickExam: (Session) -> Unit = {},
    /** 要闪烁高亮的考试 key（从考试列表点某一项后回到课表） */
    flashExamKey: String? = null,
    /** 每次触发递增，同一个考试连点也能重新闪 */
    flashToken: Int = 0,
) {
    val days = 1..prefs.dayCount
    val cellH = prefs.cellHeightDp.dp
    val gap = if (prefs.blockBorder == BlockBorder.NONE) 0.75.dp else 1.dp
    // 课程块明度必须跟「生效深浅」同口径（外观页可以强制深/浅，与系统分叉）；
    // 用系统档会把块底和块上文字带成两套配色，互相不可读。
    val dark = rememberEffectiveDark(prefs.darkMode)
    val todayIso = LocalDate.now().toString()
    val today = LocalDate.now()
    val now = LocalTime.now()
    // 有壁纸时，星期表头和节次时间这些直接压在照片上的小字加一层轻投影
    val labelShadow = wallpaperShadow(
        prefs.backgroundPath != null,
        MaterialTheme.colorScheme.surface,
    )
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    // 「今天那一列」的轻底色：两个场景下不能画。
    // ① 有自定义背景时课表页是透明的（壁纸画在外壳层 WallpaperLayers），
    //    这一列底色会变成压在照片上的一块色块；
    // ② 单色模式下课程块本身就是 secondaryContainer，再叠一层 primaryContainer
    //    会把格子糊成一片，反而看不出今天在哪（表头那一格仍保留强调，位置信息不丢）。
    val todayTint: Color? = when {
        prefs.backgroundPath != null -> null
        prefs.colorMode == CourseColorMode.SINGLE -> null
        else -> MaterialTheme.colorScheme.primaryContainer
    }

    // ⚠️ 表头**不放在可滚动区里**：往下翻课表时"周几 + 日期"要一直看得见
    // （用户要求固定住；它只是一行普通 Row，不吃横向拖动，所以左右翻周的手感不受影响）。
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(WEEKDAY_HEADER_HEIGHT)) {
            Spacer(Modifier.width(UNIT_COL_WIDTH))
            for (d in days) {
                val date = weekMonday?.plusDays((d - 1).toLong())
                val isToday = date != null && date == today
                Column(
                    modifier = Modifier.weight(1f).then(
                        // 今天那一列加一层轻底色；上缘圆角、下缘接住课表网格，
                        // 与网格部分的淡底色连成一根"立柱"标出"今天在哪"
                        if (isToday && todayTint != null) {
                            Modifier.background(
                                todayTint.copy(alpha = 0.30f),
                                RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp),
                            )
                        } else {
                            Modifier
                        },
                    ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = ScheduleText.weekdayName(d).removePrefix("周"),
                        style = MaterialTheme.typography.labelMedium.copy(shadow = labelShadow),
                        color = labelColor,
                    )
                    // 日期：10-01 这种写法（带月份、补零）。今天那一列用主色 + 加粗标出来
                    if (date != null) {
                        Text(
                            text = ScheduleText.dayLabel(date),
                            fontSize = 9.sp,
                            lineHeight = 11.sp,
                            fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                            color = if (isToday) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                labelColor
                            },
                            style = LocalTextStyle.current.copy(shadow = labelShadow),
                        )
                    }
                }
            }
        }

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            val gridLine = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            Row(
                modifier = Modifier.fillMaxWidth().drawBehind {
                    val unitW = UNIT_COL_WIDTH.toPx()
                    val rowH = cellH.toPx()
                    val gapPx = gap.toPx()
                    val stroke = 0.7.dp.toPx()
                    val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
                    // 横向虚线：每节课的上边界 + 最后一节的下边界
                    for (i in 0 until 10) {
                        val y = (rowH + gapPx) * i
                        drawLine(gridLine, Offset(0f, y), Offset(size.width, y), stroke, pathEffect = dash)
                    }
                    drawLine(
                        gridLine,
                        Offset(0f, size.height),
                        Offset(size.width, size.height),
                        stroke,
                        pathEffect = dash,
                    )
                    // 纵向虚线：时间列与各天之间
                    val dayCount = days.count()
                    val dayW = (size.width - unitW) / dayCount
                    for (i in 0..dayCount) {
                        val x = unitW + dayW * i
                        drawLine(gridLine, Offset(x, 0f), Offset(x, size.height), stroke, pathEffect = dash)
                    }
                },
            ) {
                // 左侧节次列：固定 10 格，与右侧各天严格对齐
                Column(
                    modifier = Modifier.width(UNIT_COL_WIDTH),
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    for (unit in 1..10) {
                        Column(
                            modifier = Modifier.fillMaxWidth().height(cellH),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = "$unit",
                                style = MaterialTheme.typography.labelMedium.copy(shadow = labelShadow),
                            )
                            periods.firstOrNull { it.indexNo == unit }?.let {
                                // 起止放在同一行，避免行高不够时和时间数字叠在一起
                                Text(
                                    text = "${it.startText}-${it.endText}",
                                    fontSize = 7.sp,
                                    lineHeight = 9.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    color = labelColor,
                                    style = LocalTextStyle.current.copy(shadow = labelShadow),
                                )
                            }
                        }
                    }
                }

                // 每天一列 —— 只有按列排布才可能把跨节次的课画成一个连续的整块
                for (day in days) {
                    val isTodayColumn = weekMonday?.plusDays((day - 1).toLong()) == today
                    DayColumn(
                        modifier = Modifier.weight(1f).then(
                            // 今天整列铺一层淡底色，和表头的强调连成一根"立柱"；
                            // 网格部分比表头更淡，不抢课程块本身的颜色
                            if (isTodayColumn && todayTint != null) {
                                Modifier.background(todayTint.copy(alpha = 0.15f))
                            } else {
                                Modifier
                            },
                        ),
                        day = day,
                        sessions = sessions,
                        periods = periods,
                        prefs = prefs,
                        cellH = cellH,
                        gap = gap,
                        dark = dark,
                        todayIso = todayIso,
                        now = now,
                        conflictChoices = conflictChoices,
                        nestedMode = nestedMode,
                        scopeKey = scopeKey,
                        onBlockClick = onBlockClick,
                        onNestedBadgeClick = onNestedBadgeClick,
                        onClickExam = onClickExam,
                        flashExamKey = flashExamKey,
                        flashToken = flashToken,
                    )
                }
            }
        Spacer(Modifier.height(16.dp))
        } // 关闭可滚动区（表头在上面，不跟着滚）
    } // 关闭外层 Column
} // 关闭 ScheduleGrid
/**
 * 一天的列。
 *
 * 按实际占用集合切段；普通课程仍合并成整块，重叠部分显示冲突占位或本地选择。
 * 块高仍为节数 × 行高 + 内部间隙，各天与左侧节次列严格对齐。
 */
@Composable
private fun DayColumn(
    modifier: Modifier,
    day: Int,
    sessions: List<Session>,
    periods: List<Period>,
    prefs: UiPrefs,
    cellH: Dp,
    gap: Dp,
    dark: Boolean,
    todayIso: String,
    now: LocalTime,
    conflictChoices: List<ConflictDisplayChoice>,
    /** 课内安排的全局开关（设置页那项） */
    nestedMode: NestedDisplayMode? = null,
    scopeKey: String? = null,
    onBlockClick: (ScheduleBlock) -> Unit,
    /** 点格子上的课内安排章 → 看这节课的全部安排 */
    onNestedBadgeClick: (ScheduleBlock) -> Unit = {},
    /** 点考试块 → 打开考试详情（与课程详情不同的弹层） */
    onClickExam: (Session) -> Unit = {},
    flashExamKey: String? = null,
    flashToken: Int = 0,
) {
    val corner = RoundedCornerShape(6.dp)

    // 考试与课程分开处理：
    //  - 课程是「按节次」的，占整格；
    //  - 考试是「按真实时刻」的（14:30–16:30），吸附到节次会失真 ——
    //    实测会把 2 小时的考试显示成占 5-7 三整节，让人以为考到 16:45。
    //
    // 所以这里把考试抽出来，在 Box 叠层里按时间轴绝对定位（见 GridTimeAxis），
    // 节次退化成背景刻度。课程块的渲染逻辑一行没动。
    val daySessions = remember(sessions, day) { sessions.filter { it.weekday == day } }
    val examSessions = remember(daySessions) {
        daySessions.filter { it.source == com.zzupocket.app.domain.ExamToSession.SOURCE_EXAM }
    }
    val courseSessions = remember(daySessions) {
        daySessions.filter { it.source != com.zzupocket.app.domain.ExamToSession.SOURCE_EXAM }
    }
    val blocks = remember(courseSessions, conflictChoices, nestedMode, scopeKey) {
        scheduleBlocks(
            courseSessions,
            conflictChoices,
            scopeKey = scopeKey,
            nestedMode = nestedMode,
        ).associateBy { it.startUnit }
    }
    val gridMetrics = GridTimeAxis.Metrics(
        cellPx = with(LocalDensity.current) { cellH.toPx() },
        gapPx = with(LocalDensity.current) { gap.toPx() },
    )

    Box(modifier = modifier) {
        // 第一层：课程（按节次，原有逻辑）
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            var unit = 1
            while (unit <= 10) {
                val block = blocks[unit]
                if (block == null) {
                    Box(Modifier.fillMaxWidth().height(cellH))
                    unit += 1
                    continue
                }
                val session = block.displaySession
                val span = block.endUnit - block.startUnit + 1
                CourseBlock(
                    session = session,
                    span = span,
                    height = cellH * span + gap * (span - 1),
                    prefs = prefs,
                    corner = corner,
                    periods = periods,
                    dark = dark,
                    live = prefs.liveOutlineEnabled &&
                        (if (block.showPlaceholder) block.sessions else listOf(session)).any {
                            isLiveNow(it.copy(startUnit = block.startUnit, endUnit = block.endUnit), periods, todayIso, now)
                        },
                    conflict = block.takeIf { it.isConflict },
                    nestedBlock = block.takeIf { it.hasNested },
                    onClick = { onBlockClick(block) },
                    onNestedBadgeClick = { onNestedBadgeClick(block) },
                )
                unit += span
            }
        }

        // 第二层：考试（按真实时间绝对定位，浮在课程之上）
        // 起止时刻默认放在色块**外面**（上方 / 下方），只有上下没有足够空隙
        // （例如两场考试紧挨着、或贴着网格边界）时才缩回框内。
        val density = LocalDensity.current
        val labelLine = with(density) { (prefs.roomFontSp + 1.5f).sp.toDp() } + 1.dp
        val labelPx = with(density) { labelLine.toPx() }
        val gridBottomPx = gridMetrics.cellPx * 10 + gridMetrics.gapPx * 9
        val examSlots = examSessions.mapNotNull { exam ->
            val start = parseHhmm(exam.startTime) ?: return@mapNotNull null
            val end = parseHhmm(exam.endTime) ?: return@mapNotNull null
            val topPx = GridTimeAxis.yFor(start, periods, gridMetrics)
            val heightPx = GridTimeAxis.heightFor(start, end, periods, gridMetrics)
            Triple(exam, topPx, heightPx)
        }.sortedBy { it.second }
        examSlots.forEachIndexed { index, (exam, topPx, heightPx) ->
            val prevBottom = if (index > 0) {
                val (_, pTop, pHeight) = examSlots[index - 1]
                pTop + pHeight
            } else {
                0f
            }
            val nextTop = if (index < examSlots.lastIndex) examSlots[index + 1].second else gridBottomPx
            val aboveFree = topPx - prevBottom
            val belowFree = nextTop - (topPx + heightPx)
            val external = aboveFree >= labelPx && belowFree >= labelPx &&
                topPx - labelPx >= -0.5f && topPx + heightPx + labelPx <= gridBottomPx + 0.5f
            ExamBlock(
                session = exam,
                top = with(density) { topPx.toDp() },
                height = with(density) { heightPx.toDp() },
                corner = corner,
                prefs = prefs,
                externalTime = external,
                labelLine = labelLine,
                flashing = flashExamKey != null && exam.courseCode == flashExamKey,
                flashToken = flashToken,
                onClick = { onClickExam(exam) },
            )
        }
    }
}

/**
 * 考试块：按真实时间摆放，视觉上与课程块同构（同圆角、同配色、同字号口径）。
 *
 * 起止时刻默认在色块外（上方起始、下方结束）；[externalTime] 为 false 时缩回框内。
 * 地点不再限制单行：按课程块的逻辑先缩写、可折 1–3 行（取决于剩余高度）。
 * 单行放不下时先缩字号，仍放不下从左侧截断保留尾部（与小组件同口径）。
 */
/**
 * 考试块配色：浅色沿用 tertiaryContainer；深色把 tertiaryContainer 压到与课程块同档的暗度，
 * 否则动态取色下考试块会比周围课程块明显更亮、更抢视线。色相仍取主题 tertiary，保留辨识度。
 */
@Composable
private fun examBlockColors(dark: Boolean): Pair<Color, Color> {
    val scheme = MaterialTheme.colorScheme
    return if (dark) {
        // 往黑里压 32%：保留 tertiary 色相，同时把块底降到与课程块相近的暗度；
        // 压暗后 onTertiaryContainer 对比度不够，文字固定用白色
        lerp(scheme.tertiaryContainer, Color.Black, 0.32f) to Color.White
    } else {
        scheme.tertiaryContainer to scheme.onTertiaryContainer
    }
}

@Composable
private fun ExamBlock(
    session: Session,
    top: Dp,
    height: Dp,
    corner: Shape,
    prefs: UiPrefs,
    externalTime: Boolean,
    labelLine: Dp,
    flashing: Boolean = false,
    flashToken: Int = 0,
    onClick: () -> Unit,
) {
    val dark = rememberEffectiveDark(prefs.darkMode)
    val (bg, fg) = examBlockColors(dark)
    // 从考试列表点回来后「闪一下」：脉冲式加粗主色描边 + 底色提亮
    val flash = remember { Animatable(0f) }
    LaunchedEffect(flashing, flashToken) {
        if (flashing) {
            repeat(4) {
                flash.animateTo(1f, tween(170))
                flash.animateTo(0f, tween(170))
            }
        } else {
            flash.snapTo(0f)
        }
    }
    val borderColor = lerp(MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.primary, flash.value)
    val borderWidth = 1.dp + 2.dp * flash.value
    val blockBg = lerp(bg, MaterialTheme.colorScheme.primaryContainer, flash.value * 0.5f)
    val density = LocalDensity.current
    val smallBase = prefs.roomFontSp
    val smallLine = with(density) { (smallBase + 1.5f).sp.toDp() }
    val startTime = session.startTime.orEmpty()
    val endTime = session.endTime.orEmpty()

    if (externalTime) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset(y = top - labelLine)
                .height(height + labelLine * 2),
        ) {
            ExamOuterTime(startTime, smallBase, labelLine, MaterialTheme.colorScheme.tertiary,
                Modifier.align(Alignment.TopCenter))
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .padding(horizontal = 1.dp)
                    .height(height)
                    .clip(corner)
                    .background(blockBg)
                    .border(borderWidth, borderColor, corner)
                    .clickable(onClick = onClick)
                    .padding(horizontal = 3.dp, vertical = 2.dp),
            ) {
                ExamBody(session, prefs, timeInside = false, fg = fg, smallBase = smallBase, smallLine = smallLine)
            }
            ExamOuterTime(endTime, smallBase, labelLine, MaterialTheme.colorScheme.tertiary,
                Modifier.align(Alignment.BottomCenter))
        }
    } else {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 1.dp)
                .offset(y = top)
                .height(height)
                .clip(corner)
                .background(blockBg)
                .border(borderWidth, borderColor, corner)
                .clickable(onClick = onClick)
                .padding(horizontal = 3.dp, vertical = 2.dp),
        ) {
            ExamBody(session, prefs, timeInside = true, fg = fg, smallBase = smallBase, smallLine = smallLine)
        }
    }
}

/** 框外时刻：单行居中，放不下同样先缩字号再左截断。 */
@Composable
private fun ExamOuterTime(
    text: String,
    smallBase: Float,
    labelLine: Dp,
    color: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    if (text.isBlank()) return
    BoxWithConstraints(modifier = modifier.fillMaxWidth().height(labelLine), contentAlignment = Alignment.Center) {
        val fontScale = LocalDensity.current.fontScale
        val widthSp = if (fontScale > 0f) maxWidth.value / fontScale else maxWidth.value
        val fit = ExamTextFit.fit(text, widthSp, smallBase, (smallBase - 1.5f).coerceAtLeast(6.5f))
        Text(
            text = fit.text,
            fontSize = fit.fontSp.sp,
            lineHeight = (fit.fontSp + 1.5f).sp,
            color = color,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center,
        )
    }
}

/** 考试块内部：角标 + 课名 + 地点（可选框内上下时刻）。调用方已设好内边距。 */
@Composable
private fun BoxScope.ExamBody(
    session: Session,
    prefs: UiPrefs,
    timeInside: Boolean,
    fg: androidx.compose.ui.graphics.Color,
    smallBase: Float,
    smallLine: Dp,
) {
    Text(
        text = "考",
        fontSize = 7.sp,
        lineHeight = 8.sp,
        color = MaterialTheme.colorScheme.onTertiary,
        modifier = Modifier
            .align(Alignment.TopEnd)
            .background(MaterialTheme.colorScheme.tertiary, RoundedCornerShape(3.dp))
            .padding(horizontal = 2.dp),
    )
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val fontScale = density.fontScale
        val widthSp = if (fontScale > 0f) maxWidth.value / fontScale else maxWidth.value
        val contentW = maxWidth
        // 字号与 CourseBlock / 普通课地点同一口径
        val nameBase = (prefs.courseFontSp + ScheduleText.fontAdjust(session.courseName))
            .coerceAtLeast(prefs.courseFontSp - 2)
        val nameLine = with(density) { (nameBase + 2f).sp.toDp() }
        val startTime = session.startTime.orEmpty()
        val endTime = session.endTime.orEmpty()
        val placeRaw = session.roomText?.takeIf { it.isNotBlank() }
            ?.let { ScheduleText.tidyPlace(it).orEmpty() }
            .orEmpty()

        if (!timeInside) {
            // 右上角有「考」角标：内容区顶部让出角标高度，避免居中的课名与角标重叠
            val badgeInset = 11.dp
            val available = (maxHeight - badgeInset).coerceAtLeast(0.dp)
            Box(Modifier.fillMaxSize().padding(top = badgeInset)) {
                ExamCenter(
                    session = session,
                    placeRaw = placeRaw,
                    fg = fg,
                    contentWidth = contentW,
                    nameBase = nameBase,
                    smallBase = smallBase,
                    nameLine = nameLine,
                    smallLine = smallLine,
                    availableHeight = available,
                    modifier = Modifier.align(Alignment.Center).fillMaxWidth(),
                )
            }
        } else {
            val compact = maxHeight < smallLine * 2 + nameLine + 2.dp
            if (compact) {
                // 框内且高度不够上下分置：课名 + 合并时间段各一行
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.align(Alignment.Center).fillMaxWidth(),
                ) {
                    val nameFit = ExamTextFit.fit(
                        session.courseName, widthSp,
                        (nameBase - 1f).coerceAtLeast(7f), (nameBase - 2f).coerceAtLeast(6f),
                    )
                    Text(
                        text = nameFit.text,
                        fontSize = nameFit.fontSp.sp,
                        lineHeight = (nameFit.fontSp + 1f).sp,
                        color = fg,
                        maxLines = 1,
                        softWrap = false,
                        textAlign = TextAlign.Center,
                        fontWeight = FontWeight.Medium,
                    )
                    val timeText = listOf(startTime, endTime).filter { it.isNotBlank() }.joinToString("-")
                    if (timeText.isNotEmpty()) {
                        val timeFit = ExamTextFit.fit(
                            timeText, widthSp,
                            (smallBase - 1f).coerceAtLeast(6.5f), (smallBase - 2f).coerceAtLeast(6f),
                        )
                        Text(
                            text = timeFit.text,
                            fontSize = timeFit.fontSp.sp,
                            lineHeight = (timeFit.fontSp + 1f).sp,
                            color = fg.copy(alpha = 0.85f),
                            maxLines = 1,
                            softWrap = false,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                val timeMax = smallBase
                val timeMin = (smallBase - 1.5f).coerceAtLeast(6.5f)
                if (startTime.isNotBlank()) {
                    val fit = ExamTextFit.fit(startTime, widthSp, timeMax, timeMin)
                    Text(
                        text = fit.text,
                        fontSize = fit.fontSp.sp,
                        lineHeight = (fit.fontSp + 1.5f).sp,
                        color = fg.copy(alpha = 0.85f),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                }
                if (endTime.isNotBlank()) {
                    val fit = ExamTextFit.fit(endTime, widthSp, timeMax, timeMin)
                    Text(
                        text = fit.text,
                        fontSize = fit.fontSp.sp,
                        lineHeight = (fit.fontSp + 1.5f).sp,
                        color = fg.copy(alpha = 0.85f),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
                ExamCenter(
                    session = session,
                    placeRaw = placeRaw,
                    fg = fg,
                    contentWidth = contentW,
                    nameBase = nameBase,
                    smallBase = smallBase,
                    nameLine = nameLine,
                    smallLine = smallLine,
                    availableHeight = (maxHeight - smallLine * 2 - 2.dp).coerceAtLeast(0.dp),
                    modifier = Modifier.align(Alignment.Center).padding(top = smallLine, bottom = smallLine),
                )
            }
        }
    }
}

/**
 * 课名 + 地点。超出边界时的退让顺序：
 * 1. 先各缩小一级课名字号、地点字号；
 * 2. 仍放不下 → 折叠课名最后一行（保留前缀）；
 * 3. 再放不下 → 地点从左侧折叠（保留尾部）；
 * 4. 仍不够 → 继续折叠课名，直到整体放得下。
 *
 * 高度不再用「行数 × 理论行高」估算，而是用 TextMeasurer 测出与 Text 完全同款
 * TextStyle 的真实排版高度（含字体上下 padding / 字距），并传入已扣除顶部角标
 * 预留空白后的可用高度，避免最后一行被底部裁掉。
 */
@Composable
private fun ExamCenter(
    session: Session,
    placeRaw: String,
    fg: androidx.compose.ui.graphics.Color,
    contentWidth: Dp,
    nameBase: Float,
    smallBase: Float,
    nameLine: Dp,
    smallLine: Dp,
    availableHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val widthPx = with(density) { contentWidth.roundToPx() }.coerceAtLeast(1)
    val constraints = Constraints(maxWidth = widthPx)
    fun styleFor(fontSp: Float, bold: Boolean, nameStyle: Boolean) = TextStyle(
        fontSize = fontSp.sp,
        lineHeight = (fontSp + if (nameStyle) 2f else 1.5f).sp,
        fontWeight = if (bold) FontWeight.Medium else FontWeight.Normal,
        letterSpacing = 0.sp,
    )
    fun measureOf(text: String, style: TextStyle, maxLines: Int = Int.MAX_VALUE) =
        measurer.measure(
            text = AnnotatedString(text),
            style = style,
            overflow = TextOverflow.Clip,
            softWrap = true,
            maxLines = maxLines,
            constraints = constraints,
        )
    fun linesOf(text: String, style: TextStyle): Int = measureOf(text, style).lineCount
    fun heightOf(text: String, style: TextStyle, maxLines: Int = Int.MAX_VALUE): Dp =
        with(density) { measureOf(text, style, maxLines).size.height.toDp() }
    fun fitTailMeasured(text: String, style: TextStyle, maxLines: Int): String {
        if (maxLines <= 0) return ""
        if (linesOf(text, style) <= maxLines) return text
        for (start in 1 until text.length) {
            val candidate = "…" + text.substring(start)
            if (linesOf(candidate, style) <= maxLines) return candidate
        }
        return "…"
    }

    val hasPlace = placeRaw.isNotBlank()
    val placeFontBase = if (hasPlace) {
        (smallBase + ScheduleText.fontAdjust(placeRaw)).coerceAtLeast(smallBase - 1)
    } else {
        smallBase
    }
    val nameShrunk = (nameBase - 1f).coerceAtLeast(6f)
    val placeShrunk = (placeFontBase - 1f).coerceAtLeast(6f)

    // 第 1 步：原字号 → 课名小一级 → 地点再小一级，任一档完整放下就停止退让
    var nameFont = nameShrunk
    var placeFont = placeShrunk
    var fullFits = false
    val candidates = listOf(
        nameBase to placeFontBase,
        nameShrunk to placeFontBase,
        nameShrunk to placeShrunk,
    )
    for ((nf, pf) in candidates) {
        val nStyle = styleFor(nf, bold = true, nameStyle = true)
        val pStyle = styleFor(pf, bold = false, nameStyle = false)
        val nameH = heightOf(session.courseName, nStyle)
        val placeH = if (hasPlace) heightOf(placeRaw, pStyle) else 0.dp
        if (nameH + placeH <= availableHeight) {
            nameFont = nf
            placeFont = pf
            fullFits = true
            break
        }
    }

    val nameStyle = styleFor(nameFont, bold = true, nameStyle = true)
    val placeStyle = styleFor(placeFont, bold = false, nameStyle = false)
    var nameLines: Int
    var nameFolded = false
    var placeText = ""
    var placeLines = 0

    if (fullFits) {
        nameLines = linesOf(session.courseName, nameStyle)
        if (hasPlace) {
            placeText = placeRaw
            placeLines = linesOf(placeRaw, placeStyle)
        }
    } else {
        // 第 2 步：折叠课名最后一行
        val fullNameLines = linesOf(session.courseName, nameStyle)
        val placeOneLineH = if (hasPlace) heightOf(placeRaw, placeStyle, maxLines = 1) else 0.dp
        var allowedName = (fullNameLines - 1).coerceAtLeast(1)
        // 第 4 步：若剩余高度连一行地点都不够，继续折叠课名
        while (allowedName > 1) {
            val nameH = heightOf(session.courseName, nameStyle, maxLines = allowedName)
            if (availableHeight - nameH >= placeOneLineH) break
            allowedName--
        }
        nameLines = allowedName
        nameFolded = fullNameLines > allowedName
        // 第 3 步：地点放进课名用剩的高度；放不下就左侧折叠保留尾部
        if (hasPlace && placeOneLineH > 0.dp) {
            val nameH = heightOf(session.courseName, nameStyle, maxLines = allowedName)
            val remain = (availableHeight - nameH).coerceAtLeast(0.dp)
            val placeRows = (remain / placeOneLineH).toInt().coerceAtLeast(0)
            if (placeRows >= 1) {
                placeText = fitTailMeasured(placeRaw, placeStyle, placeRows)
                placeLines = linesOf(placeText, placeStyle).coerceIn(1, placeRows)
            }
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier.fillMaxWidth(),
    ) {
        Text(
            text = session.courseName,
            style = nameStyle,
            color = fg,
            maxLines = nameLines,
            overflow = if (nameFolded) TextOverflow.Ellipsis else TextOverflow.Clip,
            textAlign = TextAlign.Center,
        )
        if (placeLines >= 1 && placeText.isNotBlank()) {
            Text(
                text = placeText,
                style = placeStyle,
                color = fg.copy(alpha = 0.85f),
                maxLines = placeLines,
                overflow = TextOverflow.Clip,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** "14:30" → LocalTime；解析不出来返回 null（未排定的考试已在数据层过滤，这里兜底）。 */
/** 时刻解析统一走 [com.zzupocket.app.domain.TimeParsing.toLocalTime]（含范围校验）。 */
private fun parseHhmm(text: String?): LocalTime? =
    com.zzupocket.app.domain.TimeParsing.toLocalTime(text)

@Composable
private fun CourseBlock(
    session: Session,
    span: Int,
    height: Dp,
    prefs: UiPrefs,
    corner: Shape,
    periods: List<Period>,
    dark: Boolean,
    live: Boolean,
    conflict: ScheduleBlock? = null,
    /** 非空 = 这节课里排了课内安排（issue #26），右下角画同色系计数章 */
    nestedBlock: ScheduleBlock? = null,
    onClick: (Session) -> Unit,
    /** 点课内安排章 → 打开「这节课的 N 条安排」浮层 */
    onNestedBadgeClick: () -> Unit = {},
) {
    val placeholder = conflict?.showPlaceholder == true
    // 考试块：与课程块同一套渲染，只换配色 + 打一个「考」角标。
    // 为什么不用红色系：红色在本项目里已被「冲突」占用（errorContainer），
    // 两者同时出现会分不清「撞课」还是「考试」。这里用 tertiary 系，
    // 与课程色、冲突色都能区分。
    val isExam = session.source == com.zzupocket.app.domain.ExamToSession.SOURCE_EXAM
    val bg = when {
        // 冲突是状态，独立于课程代码与单色偏好；只在未选择显示课程时突出。
        placeholder -> MaterialTheme.colorScheme.errorContainer
        // 考试优先于课程配色：它不是「一门课」，不该跟着课程色走，
        // 也不该被单色模式吃掉——否则在单色模式下考试和普通课长得一样。
        isExam -> examBlockColors(dark).first
        // 普通自定义日程用用户自己挑的颜色，不受"课程配色"设置影响 ——
        // 挑完就得一直是他挑的那个色，不能被"单色模式"改掉
        session.source == SOURCE_PLAN ->
            planBlockColor(session.color, dark)
        prefs.colorMode == CourseColorMode.SINGLE -> MaterialTheme.colorScheme.secondaryContainer
        else -> courseColor(session.courseCode, dark)
    }
    // 「正在上的课」描边（借鉴 Sked 的 liveCourseOutline）；否则按设置画实线/虚线/不画
    val decoration = when {
        placeholder -> Modifier.border(
            (if (live) maxOf(2, prefs.liveOutlineWidth) else 2).dp,
            MaterialTheme.colorScheme.error,
            corner,
        )
        live -> Modifier.border(prefs.liveOutlineWidth.dp, MaterialTheme.colorScheme.primary, corner)
        prefs.blockBorder == BlockBorder.SOLID ->
            Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, corner)
        prefs.blockBorder == BlockBorder.DASHED ->
            Modifier.dashedBorder(MaterialTheme.colorScheme.outline)
        else -> Modifier
    }
    val visibleNested = nestedBlock?.visibleNested.orEmpty()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .background(bg, corner)
            // 裁剪到圆角：块内子元素（右上角「实·冲」角标、右下角课内安排章）都贴着边，
            // 不裁会在圆角处露出方角
            .clip(corner)
            .then(decoration)
            .then(if (conflict != null) Modifier.semantics(mergeDescendants = true) {
                contentDescription = "课程冲突：" + conflict.sessions.joinToString("、") { it.courseName } +
                    if (placeholder) "，点击查看冲突详情" else "，当前显示${session.courseName}，点击更改显示"
            } else if (nestedBlock != null) Modifier.semantics(mergeDescendants = true) {
                contentDescription = session.courseName + "，另有 " + visibleNested.size + " 条课内安排"
            } else Modifier)
            .clickable { onClick(session) },
    ) {
        // 角标：实验/见习（实）、冲突（冲）、考试（考）。以前用文字后缀会把课名挤到截断
        // （issue #6 的「微机原理及接口技术（实…」），角标不占文字区。
        // 考试放最优先：它是最需要一眼识别的那类块。
        if (!placeholder || isExam) {
            val badge = when {
                isExam -> "考"
                session.experiment && conflict != null -> "实·冲"
                session.experiment -> "实"
                conflict != null -> "冲"
                else -> null
            }
            if (badge != null) {
                Text(
                    text = badge,
                    fontSize = 7.sp,
                    lineHeight = 8.sp,
                    color = if (isExam) {
                        MaterialTheme.colorScheme.onTertiary
                    } else {
                        MaterialTheme.colorScheme.onPrimary
                    },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 1.dp, end = 1.dp)
                        .background(
                            if (isExam) MaterialTheme.colorScheme.tertiary
                            else MaterialTheme.colorScheme.primary,
                            RoundedCornerShape(3.dp),
                        )
                        .padding(horizontal = 2.dp),
                )
            }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 2.dp).align(Alignment.Center),
        ) {
                // 长课名（研究生常是班级名）自动小一号：行数不变、每行装得更多，
                // 比"放开行数撑爆格子"稳（issue #6）
                val nameFont = (prefs.courseFontSp + ScheduleText.fontAdjust(session.courseName))
                    .coerceAtLeast(prefs.courseFontSp - 2)
                if (placeholder) {
                    ConflictPlaceholderTitle(prefs)
                    ConflictCourseNames(conflict!!.sessions, prefs, span)
                } else Text(
                    text = session.courseName,
                    fontSize = nameFont.sp,
                    lineHeight = (nameFont + 2).sp,
                    // 合并后的块更高可以多放几行；单节块 3 行也放得下
                    // （紧凑 34.5dp + 副行 ≈ 44dp < 48dp；标准 39 + 10.5 < 54）
                    maxLines = if (span >= 2) 4 else 3,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    fontWeight = FontWeight.Medium,
                )
                val secondary = buildList {
                    // 本科格子按作者的设计只放地点（教师名长、格子小，详情页能看到）。
                    // 研究生课表用户要求看到主讲老师；单节课的块太矮，只在跨节次（span >= 2）时加，
                    // 避免把课名挤掉。
                    if (session.source == SOURCE_GMS && span >= 2) {
                        session.teacherName?.takeIf { it.isNotBlank() }
                            ?.let { add(SlotText.Kind.TEACHER to it) }
                    }
                    if (prefs.courseTextMode != CourseTextMode.NAME) {
                        add(SlotText.Kind.ROOM to ScheduleText.tidyPlace(session.roomText))
                    }
                }
                if (!placeholder) secondary.forEachIndexed { index, (kind, line) ->
                    if (line == null) return@forEachIndexed
                    // 地点自适应（issue #6）：超长先缩一号、再「保头保尾」缩写（楼名…房号），
                    // 行数按块高给（跨节 3 行、单节 1 行）；教师名维持单行。
                    val text = if (kind == SlotText.Kind.ROOM) {
                        ScheduleText.abbreviatePlace(
                            line,
                            maxWeighted = if (span >= 2) 26 else 12,
                        ) ?: line
                    } else {
                        line
                    }
                    val roomFont = if (kind == SlotText.Kind.ROOM) {
                        (prefs.roomFontSp + ScheduleText.fontAdjust(text))
                            .coerceAtLeast(prefs.roomFontSp - 1)
                    } else {
                        prefs.roomFontSp
                    }
                    val maxLines = when {
                        kind != SlotText.Kind.ROOM -> 1
                        span >= 2 -> 3
                        else -> 1
                    }
                    Text(
                        text = text,
                        fontSize = roomFont.sp,
                        lineHeight = (roomFont + 1.5f).sp,
                        maxLines = maxLines,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            // 课内安排标记（issue #26 第 7 版）：右下角「同色系章」，点开看这节课的全部安排。
            if (!placeholder) {
                NestedPlanBadge(
                    plans = visibleNested,
                    courseCode = session.courseCode,
                    dark = dark,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 2.dp, bottom = 4.dp),
                    onClick = onNestedBadgeClick,
                )
            }
        }
    }

    /**
     * 课内安排在格子右下角的**可点标记**（issue #26，第 7 版「同色系章」）。
     *
     * 形态：`N == 1` 是一枚 9dp 实心圆点（不写数字，一个点比 "1" 更省地方、
     * 也更能被扫到）；`N >= 2` 是 12dp 高的小章，写条数（`>= 10` 记作 `9+`）。
     * 点击打开 [NestedPlansSheet] 列全，逐条可编辑。
     *
     * 为什么去掉 `+`：这是**计数**（这节排了几条），不是 Google Calendar 那种
     * "还有 N 条没显示、点开看更多"的溢出提示；写了 `+` 会让人以为格子里
     * 藏了别的课没画出来。
     *
     * 位置放**右下角**：左下角贴节次列、右上角被「实·冲」角标占着。
     *
     * 配色（第 7 版）：取**这门课自己的色相**压深/提亮（见 [nestedBadgeColors]），
     * 不再用中性的 `onSurface`。第 6 版用 `onSurface α0.88` 做"反色章"——对比度
     * 确实拉满了（~9–13:1），但浅色主题下 `onSurface` 接近纯黑，在一格浅粉彩
     * 的课块上就是一块突兀的死黑，用户反馈"颜色不好看"。改成同色系之后，
     * 章与课块同族、看起来是"这门课的一部分"，不同课不同色，还能顺带区分是哪节课。
     */
    @Composable
    private fun NestedPlanBadge(
        plans: List<Session>,
        /** 宿主课程代码：徽标取它的色相，才和所在课块同族 */
        courseCode: String,
        /** 与宿主课块同一个深浅口径（CourseBlock 已经算好），避免章与块一深一浅 */
        dark: Boolean,
        modifier: Modifier = Modifier,
        onClick: () -> Unit,
    ) {
        if (plans.isEmpty()) return
        val count = plans.size
        val description = "查看这节的 $count 条课内安排"
        val (badgeColor, textColor) = nestedBadgeColors(courseCode, dark)
        val badge = Modifier
            .clip(if (count == 1) CircleShape else RoundedCornerShape(4.dp))
            .background(badgeColor)
            .clickable(onClick = onClick)
            .semantics {
                contentDescription = description
                role = Role.Button
            }
        if (count == 1) {
            // 一个点：9dp 实心圆，不写数字（"1" 在 43dp 的格里几乎读不出来）
            Box(modifier.then(badge).size(9.dp))
        } else {
            Box(
                modifier = modifier.then(badge).height(12.dp).padding(horizontal = 3.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (count > 9) "9+" else "$count",
                    fontSize = 9.sp,
                    lineHeight = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = textColor,
                    softWrap = false,
                )
            }
        }
    }

    /**
     * 课内安排徽标的取色：**跟着这门课的色相走**，只压深/提亮，不换色相。
     *
     * 课块本身是 `courseColor()` 算的 `hsl(hue, 0.55, 0.88)`（浅色主题，极浅粉彩）
     * 或 `hsl(hue, 0.35, 0.26)`（深色主题）。徽标取同一个 `hue`：
     * - 浅色主题：`hsl(hue, 0.45, 0.30)` —— 同色相的深色版，压在浅粉彩块上既清楚
     *   又不突兀，像"这门课的深色小标签"；
     * - 深色主题：`hsl(hue, 0.40, 0.74)` —— 同色相的浅色版，在深彩块上提亮。
     *
     * 明度是**算出来的，不是拍的**：浅色档取 0.30 而不是更大的值，是因为黄色系
     * (hue≈60) 在浅色主题下最难拉对比——`L=0.34` 时块/章只有 3.73（低于 WCAG AA
     * 的 4.5），压到 0.30 后全色相最差 4.59、章/字最差 5.03。深色档最差 4.87 / 7.64。
     *
     * 字色不取 `surface`/`onSurface`，是刻意的：章的颜色只由**课程色相 + 深浅主题**
     * 决定，不能因为用户切了单色模式或强制深浅就变成另一套色，否则章和块会一深一浅。
     */
    private fun nestedBadgeColors(courseCode: String, dark: Boolean): Pair<Color, Color> {
        val hue = (((courseCode.hashCode() % 360) + 360) % 360).toFloat()
        return if (dark) {
            Color.hsl(hue, 0.40f, 0.74f) to Color.hsl(hue, 0.45f, 0.12f)
        } else {
            Color.hsl(hue, 0.45f, 0.30f) to Color.hsl(hue, 0.30f, 0.97f)
        }
    }


/** 副行的种类：教师 / 地点（地点才享受换行与缩写待遇） */
private object SlotText {
    enum class Kind { TEACHER, ROOM }
}

/**
 * 编辑框里的一个教室字段：同一时段里**教室相同**的教学周合成一组；
 * 单双周换教室（单周 302、双周 405）会拆成多组、各自带周次，
 * 覆盖键随之带上周次，互不串扰。[wholeSlot] = 该时段只有一种教室 → 一条覆盖管全部周。
 */
internal data class RoomEditSlot(
    val weekday: Int,
    val startUnit: Int,
    val endUnit: Int,
    val room: String?,
    val weeks: List<Int>,
    val wholeSlot: Boolean,
) {
    /** 与 [DisplayOverridesView.rooms] / [ScheduleViewModel.applyDisplayEdits] 约定的键 */
    val editKey: String
        get() = "$weekday|$startUnit" +
            (if (wholeSlot) "" else "|" + weeks.joinToString(","))

    /** 初始值：精确周的覆盖 → 全部周的覆盖 → 教务原值 */
    fun initialValue(rooms: Map<String, String>): String =
        rooms[editKey] ?: rooms["$weekday|$startUnit"] ?: room.orEmpty()
}

/** 按「时段 → 教室」两级归并出可编辑字段（与详情页分时段明细同一套思路） */
internal fun roomEditSlots(sessions: List<Session>): List<RoomEditSlot> =
    sessions.groupBy { it.weekday to it.startUnit }
        .flatMap { (slot, sameSlot) ->
            val byRoom = sameSlot.groupBy { it.roomText ?: "" }
            val groups = (if (byRoom.size == 1) listOf(sameSlot) else byRoom.values.toList())
                .map { g ->
                    val head = g.first()
                    RoomEditSlot(
                        weekday = slot.first,
                        startUnit = slot.second,
                        endUnit = head.endUnit,
                        room = head.roomText,
                        weeks = g.map { it.weekIndex }.distinct().sorted(),
                        wholeSlot = byRoom.size == 1,
                    )
                }
            groups
        }
        .sortedWith(compareBy({ it.weekday }, { it.startUnit }, { it.weeks.firstOrNull() ?: 0 }))

/** 这节课此刻正在上 —— 供「正在上的课」描边使用。按真实日期判断，调休也正确。 */
private fun isLiveNow(
    s: Session,
    periods: List<Period>,
    todayIso: String,
    now: LocalTime,
): Boolean {
    if (s.date != todayIso) return false
    val startText = periods.firstOrNull { it.indexNo == s.startUnit }?.startText ?: s.startTime ?: return false
    val endText = periods.firstOrNull { it.indexNo == s.endUnit }?.endText ?: s.endTime ?: return false
    val start = runCatching { LocalTime.parse(startText) }.getOrNull() ?: return false
    val end = runCatching { LocalTime.parse(endText) }.getOrNull() ?: return false
    return !now.isBefore(start) && !now.isAfter(end)
}

/** 按课程代码取色：色相由哈希决定，明度按深浅色模式调整，保证文字始终可读 */
private fun courseColor(code: String, dark: Boolean): Color {
    val hue = (((code.hashCode() % 360) + 360) % 360).toFloat()
    return if (dark) {
        Color.hsl(hue, 0.35f, 0.26f)
    } else {
        Color.hsl(hue, 0.55f, 0.88f)
    }
}
/**
 * 圆角虚线描边。
 *
 * Compose 没有内置虚线组件，用 drawBehind + dashPathEffect 自己画。
 * 虚线用来把相邻、颜色接近的课程块分开，避免连成一片看不出边界。
 */
private fun Modifier.dashedBorder(
    color: Color,
    dash: Dp = 4.dp,
    gap: Dp = 3.dp,
    strokeWidth: Dp = 1.dp,
    radius: Dp = 6.dp,
): Modifier = drawBehind {
    drawRoundRect(
        color = color,
        cornerRadius = CornerRadius(radius.toPx(), radius.toPx()),
        style = Stroke(
            width = strokeWidth.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash.toPx(), gap.toPx())),
        ),
    )
}

