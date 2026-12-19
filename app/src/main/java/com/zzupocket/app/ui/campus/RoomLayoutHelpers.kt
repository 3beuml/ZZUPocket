package com.zzupocket.app.ui.campus

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.ROOM_SNAPSHOT_COMPLETE_MIN_ROOMS
import com.zzupocket.app.domain.RoomSnapshotSummary
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal val ROOM_DATE_FMT = DateTimeFormatter.ofPattern("M月d日")

/**
 * 切日期 / 切校区时先清掉旧画面：旧表格、旧计数、旧「数据截至」、旧提示/失败/错误
 * 都不能留在新标题下面（空教室是"此刻哪间空着"的数据，**错日期比短暂空白危险**）。
 *
 * 只清"属于上一个查询目标"的画面字段；节次筛选、本地快照清单、保存进度等与目标无关的状态保留。
 * 有本地快照时，新请求随后会把新日期/新校区的快照填回来（缓存先行，毫秒级）。
 * 同一天点刷新（[RoomViewModel.refresh]）不走这里：保留旧表 + 转圈，避免闪空。
 */
internal fun RoomUiState.clearedForSwitch(): RoomUiState = copy(
    loading = true,
    loadingMore = false,
    error = null,
    failure = null,
    failureSubtle = false,
    errorNeedsRelogin = false,
    groups = emptyList(),
    loadedRooms = 0,
    page = 1,
    totalPages = 1,
    lastFetchedAt = null,
    fromCache = false,
    notice = null,
    hiddenVirtual = 0,
)

/** 切日期/校区后、新表格还没出来时的占位文案（纯函数，单测见 RoomLayoutHelpersTest）。 */
internal fun roomLoadingLabel(s: RoomUiState): String =
    "正在加载 ${s.campusName} ${s.date.format(ROOM_DATE_FMT)} 的空教室…"

/** 只显示房间号（101 这种），所以列很窄，省下的宽度留给格子 */
internal const val CODE_COL_WIDTH = 58

/** 两节连排分界分隔带的宽度，内嵌一道竖向虚线 */
internal val UNIT_PAIR_GAP = 6.dp

/** 上/下午/晚上分界分隔带的宽度，内嵌一道竖向实线（比连排虚线高一级） */
internal val UNIT_SESSION_GAP = 10.dp

/**
 * 节次分界的两种强度：PAIR = 两节连排（1-2 | 3-4 | …），SESSION = 上/下午/晚上。
 */
internal enum class UnitDivider { PAIR, SESSION }

/** "800 表示 08:00" 存的是 HHmm，先换算成分钟再算时间差 */
internal fun minutesOf(hhmm: Int) = hhmm / 100 * 60 + hhmm % 100

/**
 * 节次列分界从数据推导，不写死"上午 4 + 下午 4 + 晚上 2"：
 * dayPart（MORNING/AFTERNOON/EVENING，来自 /room/system/course-units）相邻变了
 * 就是会话分界；dayPart 缺失（接口没给）时兜底看时间差——课间撑死半小时，
 * 午休/晚饭 ≥ 1 小时。时段分界会重置两两配对的计数，保证 1-2 | 3-4 不会
 * 跨过时段边界（比如上午只有 3 节时，第 3 节独自贴着时段线，而不是被配进
 * 下午）。
 */
internal fun unitDividers(periods: List<Period>): List<UnitDivider?> {
    val marks = MutableList<UnitDivider?>(periods.size) { null }
    var sessionStart = 0
    for (i in 1 until periods.size) {
        val prev = periods[i - 1]
        val curr = periods[i]
        val newSession =
            (prev.dayPart.isNotBlank() && curr.dayPart.isNotBlank() && prev.dayPart != curr.dayPart) ||
                minutesOf(curr.startTime) - minutesOf(prev.endTime) >= 60
        if (newSession) {
            marks[i] = UnitDivider.SESSION
            sessionStart = i
        } else if ((i - sessionStart) % 2 == 0) {
            marks[i] = UnitDivider.PAIR
        }
    }
    return marks
}

/** 时段标签；dayPart 缺失时返回空串，标签行留空即可 */
internal fun dayPartLabel(dayPart: String) = when (dayPart) {
    "MORNING" -> "上午"
    "AFTERNOON" -> "下午"
    "EVENING" -> "晚上"
    else -> ""
}

/** 会话分组（标签, 列数）：相邻节次之间没有 SESSION 分界即归同组 */
internal fun sessionGroups(periods: List<Period>, marks: List<UnitDivider?>): List<Pair<String, Int>> {
    val groups = mutableListOf<Pair<String, Int>>()
    periods.forEachIndexed { index, period ->
        if (index == 0 || marks[index] == UnitDivider.SESSION) {
            groups += dayPartLabel(period.dayPart) to 1
        } else {
            val (label, count) = groups.last()
            groups[groups.lastIndex] = label to count + 1
        }
    }
    return groups
}

/**
 * 该日期的面板展示口径：多校区时取间数最多的一组（单校区场景即唯一一组）。
 * （纯函数，单测见 RoomSnapshotPlanTest。）
 */
internal fun snapshotSummaryFor(
    snapshots: List<RoomSnapshotSummary>,
    date: java.time.LocalDate,
): RoomSnapshotSummary? =
    snapshots.filter { runCatching { java.time.LocalDate.parse(it.date) }.getOrNull() == date }
        .maxByOrNull { it.rooms }

/** "已保存"行的状态文案（纯函数）：完整标抓取日期，残缺标间数，让"部分保存"自己说话 */
internal fun snapshotSavedLabel(rooms: Int, fetchedAt: Long): String {
    // fetchedAt<=0（无行/异常）不带日期，别显示 1970
    val day = if (fetchedAt > 0) {
        runCatching {
            java.time.Instant.ofEpochMilli(fetchedAt)
                .atZone(java.time.ZoneId.systemDefault()).toLocalDate()
                .format(java.time.format.DateTimeFormatter.ofPattern("M-d"))
        }.getOrDefault("")
    } else {
        ""
    }
    val atDay = if (day.isBlank()) "" else " · $day 抓"
    return if (rooms >= ROOM_SNAPSHOT_COMPLETE_MIN_ROOMS) {
        "已保存$atDay"
    } else {
        "已保存部分 · ${rooms}间$atDay"
    }
}

/** 滑到接近底部就请求下一页 */
internal fun derivedLoadMore(state: LazyListState) = derivedStateOf {
    val last = state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
    val total = state.layoutInfo.totalItemsCount
    total > 0 && last >= total - 3
}
