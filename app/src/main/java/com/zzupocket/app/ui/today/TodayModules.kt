package com.zzupocket.app.ui.today

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.EditCalendar
import androidx.compose.material3.Card
import com.zzupocket.app.ui.components.GlassCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * 首页模块的定义与解析（issue #19：模块可隐藏、可调序）。
 *
 * 模块分三类：
 *  - **固定第一**（[FIXED_TOP]）：**今天的时间轴**恒显示、钉在页面最前，不参与调序；
 *  - **不可隐藏但可调序**（[ALWAYS_VISIBLE]）：**功能宫格**是全 App 功能入口的总入口
 *    （「设置」页只放账号与设置），藏掉就没地方进那些功能了，所以**不可隐藏**；
 *    但它可以在编辑器里上下移动（想先看电量/校园卡的人可以把它排到后面）；
 *  - 其余模块（今天的日程、宿舍电量、校园卡）既能隐藏，也能调序 —— 有同学根本用不到校园卡。
 */
object TodayModules {

    const val TODAY_MODULE_TIMELINE = "timeline"

    /** 功能宫格：教室占用 / 图书馆 / 考试安排 / 学习记录 / 资讯雷达 / 充电桩 / 电费 / 校园卡 */
    const val TODAY_MODULE_GRID = "grid"

    const val TODAY_MODULE_SCHEDULE = "customSchedule"
    const val TODAY_MODULE_ELECTRICITY = "electricity"
    const val TODAY_MODULE_CARD = "card"

    /**
     * 旧版本首页的三行快速入口（图书馆 / 空教室 / 充电桩）。2026-12-20 并入功能宫格后不再单独存在；
     * 留着这三个 id 只为了认出用户旧设置里的它们并丢掉 —— 老用户当初隐藏过哪一行，
     * 不该决定今天宫格里的入口还在不在。
     */
    val RETIRED_IDS = setOf("library", "rooms", "charge")

    /** 默认顺序：时间轴 → 功能宫格 → 日程 → 电量 → 校园卡 */
    val DEFAULT_ORDER = listOf(
        TODAY_MODULE_TIMELINE,
        TODAY_MODULE_GRID,
        TODAY_MODULE_SCHEDULE,
        TODAY_MODULE_ELECTRICITY,
        TODAY_MODULE_CARD,
    )

    /** 展示名（自定义编辑器里用）。固定第一的时间轴不出现在编辑器里，所以没有名字 */
    val LABELS = mapOf(
        TODAY_MODULE_GRID to "功能宫格（不可隐藏，可调序）",
        TODAY_MODULE_SCHEDULE to "今天的日程（空时自动隐藏）",
        TODAY_MODULE_ELECTRICITY to "宿舍电量",
        TODAY_MODULE_CARD to "校园卡",
    )

    /** 固定第一：恒显示、不可调序，钉在页面最前 */
    val FIXED_TOP = listOf(TODAY_MODULE_TIMELINE)

    /** 不可隐藏但可调序的模块：功能宫格是功能入口的总入口，藏掉就没地方进那些功能了 */
    val ALWAYS_VISIBLE = setOf(TODAY_MODULE_GRID)

    /** 旧名保留：历史上「固定模块」= 不可调序 + 不可隐藏；现在只有时间轴两者都占，宫格只占不可隐藏 */
    val PINNED = FIXED_TOP

    /**
     * 把用户的自定义（顺序 CSV + 隐藏集合）解析成实际渲染顺序。
     * 规则：① 固定第一的模块（[FIXED_TOP]）钉在最前，且不可隐藏；② 用户顺序里的未知 id
     * （包括已下线的旧模块）丢弃；③ 将来新版本新增的模块（不在用户顺序里）**追加到末尾**
     * —— 升级不能把新功能藏没，也不能把用户已经调好的版式重排。
     * ④ [ALWAYS_VISIBLE] 里的模块（功能宫格）无论用户隐藏集合怎么写都保持可见，
     * 但顺序尊重用户表（缺省时按 [DEFAULT_ORDER] 补到末尾）。
     */
    fun resolved(userOrder: List<String>, hidden: Set<String>): List<Pair<String, Boolean>> {
        val known = DEFAULT_ORDER.toSet()
        val ordered = (userOrder.filter { it in known } + DEFAULT_ORDER.filter { it !in userOrder })
            .distinct()
            .toMutableList()
        // 倒着插到最前，插完后顺序才和 FIXED_TOP 一致
        FIXED_TOP.reversed().forEach { pin ->
            ordered.remove(pin)
            ordered.add(0, pin)
        }
        return ordered.map { id -> id to (id in FIXED_TOP || id in ALWAYS_VISIBLE || id !in hidden) }
    }
}

/**
 * 「今天的日程」——只列**自己在课表里加的日程**（自定义日程），
 * 不和教务课程混在一起：教务课是学校排的，自定义日程是自己安排的，看的时候心理预期不一样。
 *
 * 点击跳到课表（在那里可以改时间或删掉）。
 */
@Composable
fun TodayCustomScheduleCard(
    entries: List<TimelineEntry>,
    onOpenSchedule: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (entries.isEmpty()) return
    GlassCard(modifier = modifier.fillMaxWidth().clickable(onClick = onOpenSchedule)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.EditCalendar,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text("今天的日程", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.size(18.dp),
                )
            }
            entries.forEach { entry ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Text(
                        text = TodayTimeline.clock(entry.startMin),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(46.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = entry.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val detail = listOfNotNull(
                            TodayTimeline.clock(entry.endMin).let { "至 $it" },
                            entry.subtitle.takeIf { it.isNotBlank() },
                        ).joinToString(" · ")
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Text(
                text = "这些是你自己在课表里加的日程，点进去可以改时间或删掉。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
