package com.zzupocket.app.ui.widget

/**
 * 桌面小组件按需取数的**纯计算**：由实际挂载的 provider 决定本轮快照需要哪些数据域。
 *
 * 口径（与各 Renderer 真正读取的快照字段一致）：
 *  - [NextClassWidget] / [TodayClassesWidget] → 日课表（今明两天的课）+ 考试（今明课表会并入考试）；
 *  - [WeekClassesWidget] → 周课表（本周每天）；
 *  - [EnergyCardWidget] → 宿舍电量 + 校园卡余额/消费；
 *  - 偏好（`UiPrefs`：外观、显示开关）不是数据域，无论挂了什么都读取。
 *
 * 未挂载组件对应的域不请求、不读库、不占 2.5s 超时；没有挂载任何组件时提前返回，不加载快照。
 * 返回值直接对应 `AppGraph.loadWidgetSnapshot(needSchedule=, needWeek=, needEnergy=)`，
 * 所以 ui 层不必 import `data.widget` 的 `Domain` / builder 等实现类型。
 *
 * 纯数据 + 纯函数（不碰 Android / `AppWidgetManager`），可在 JVM 单测覆盖全部挂载组合。
 */
data class WidgetSnapshotNeeds(
    /** 需要日课表域 + 考试域（下一节 / 今日课表组件） */
    val schedule: Boolean = false,
    /** 需要周课表域（一周课表组件） */
    val week: Boolean = false,
    /** 需要电量域 + 校园卡域（电量与校园卡组件） */
    val energy: Boolean = false,
) {
    /** 是否至少有一类组件需要数据；false 时 refreshNow 会在加载快照前提前返回 */
    val any: Boolean get() = schedule || week || energy
}

/**
 * 由桌面上四类小组件「是否挂载了至少一个实例」计算本轮需要读取的数据域。
 *
 * @param nextClassMounted 桌面上有「下一节课」组件
 * @param todayClassesMounted 桌面上有「今日课表」组件
 * @param weekClassesMounted 桌面上有「一周课表」组件
 * @param energyCardMounted 桌面上有「电量与校园卡」组件
 */
fun widgetSnapshotNeeds(
    nextClassMounted: Boolean = false,
    todayClassesMounted: Boolean = false,
    weekClassesMounted: Boolean = false,
    energyCardMounted: Boolean = false,
): WidgetSnapshotNeeds = WidgetSnapshotNeeds(
    schedule = nextClassMounted || todayClassesMounted,
    week = weekClassesMounted,
    energy = energyCardMounted,
)

/**
 * 直接从各 provider 的 widget id 数组计算所需数据域（`Widgets.refreshNow` 的实际接线）：
 * id 数组非空 = 该组件在桌面上至少挂了一个实例；空数组 = 未挂载，对应域为 false。
 *
 * 抽成纯函数是为了让 `refreshNow` 里「ids → needs」这一步不依赖 `AppWidgetManager`、
 * 可在 JVM 单测里对 16 种挂载组合逐一验证。
 */
fun widgetSnapshotNeedsFor(
    nextClassIds: IntArray,
    todayClassesIds: IntArray,
    weekClassesIds: IntArray,
    energyCardIds: IntArray,
): WidgetSnapshotNeeds = widgetSnapshotNeeds(
    nextClassMounted = nextClassIds.isNotEmpty(),
    todayClassesMounted = todayClassesIds.isNotEmpty(),
    weekClassesMounted = weekClassesIds.isNotEmpty(),
    energyCardMounted = energyCardIds.isNotEmpty(),
)
