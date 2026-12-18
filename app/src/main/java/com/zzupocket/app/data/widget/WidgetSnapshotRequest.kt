package com.zzupocket.app.data.widget

import com.zzupocket.app.data.widget.WidgetSnapshot.Domain

/**
 * 按需取数的**域选择**：把「需不需要日课表 / 周课表 / 电量校园卡」映射成要读取的数据域集合。
 *
 * 生产上由 `AppGraph.loadWidgetSnapshot(needSchedule, needWeek, needEnergy)` 接收 ui 层的
 * 三个布尔量后调用这里（ui 只依赖布尔参数，不必 import `data.widget` 的 [Domain] 等实现类型）；
 * 单测可以直接用它验证「挂载的组件 → 要读哪些域」。
 *
 * 对应关系（口径与各 Renderer 实际消费的快照字段一致）：
 *  - `needSchedule` → [Domain.SCHEDULE] + [Domain.EXAMS]：今明课表会把考试并入（`WidgetExamMerge`），
 *    两者必须一起读，否则「下一节 / 今日课表」会漏掉考试；
 *  - `needWeek` → [Domain.WEEK]：周课表组件独立读取本周每天；
 *  - `needEnergy` → [Domain.ENERGY] + [Domain.BALANCE]：电量与校园卡是同一个组件的左右两半。
 *
 * 偏好（`UiPrefs`）不属于数据域，由 builder 总是读取（外观 / 显示开关）。
 * 三个参数默认都为 true → 返回全部五个域，与旧行为（每轮构建全量快照）完全等价。
 */
fun widgetDomainsFor(
    needSchedule: Boolean = true,
    needWeek: Boolean = true,
    needEnergy: Boolean = true,
): Set<Domain> = buildSet {
    if (needSchedule) {
        add(Domain.SCHEDULE)
        add(Domain.EXAMS)
    }
    if (needWeek) add(Domain.WEEK)
    if (needEnergy) {
        add(Domain.ENERGY)
        add(Domain.BALANCE)
    }
}
