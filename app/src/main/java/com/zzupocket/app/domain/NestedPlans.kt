package com.zzupocket.app.domain

/**
 * 课内安排（issue #26）：把自习 / 写作业这类自己加的日程，安排在**已经在上课**的节次里。
 *
 * 现状问题：自定义日程和教务课程同表同权，[scheduleBlocks] 只看"这一节被几个东西占着"，
 * 于是「毛概 3-4 节」+「写物理作业 3-4 节」必然变成冲突占位，只能二选一显示。
 *
 * 这里的规则是**几何包含**：日程的节次范围完整落在**某一门非冲突课程**的范围里，
 * 它就不再算冲突，而是作为那块课程里的「课内安排」一起显示（课程名在上、安排在下）。
 * 部分越界（毛概 3-4 上写物理作业 4-5）仍然照旧按冲突处理 —— 绝不无声吞掉。
 *
 * 为什么用包含关系、而不是新增一张"课内任务"表：日程本来就存在 `course_sessions` 里，
 * 周次 / 星期 / 节次都在，包含关系是一个纯函数就能算出来的**显示事实**，零迁移。
 * 等将来要做"课内待办清单"（可勾选完成、一个块挂多条任务）时，换数据来源即可，
 * 渲染层与按周显示的保存逻辑可以复用。
 */
/**
 * 课内安排在格子里的显示方式。
 *
 * 2026-11-29 收敛为两档：格子内**不再渲染安排名**，只用左下角的小圆点提示
 * "这一节还排了别的事"（格子宽约 61dp，一行只放得下 5 个汉字，双层信息塞不下，
 * 硬塞会同时牺牲课名和地点）。所以 [PLANS]（课名缩到顶上、把格子让给安排）
 * 已经失去意义，随旧版一起删除。
 */
enum class NestedDisplayMode(val label: String) {
    /** 课程 + 左下角角标（默认） */
    BOTH("显示安排角标"),

    /** 只显示课程，角标也收起来 —— 眼不见为净，数据还在 */
    COURSE("不显示角标"),
    ;

    companion object {
        val DEFAULT = BOTH

        fun of(name: String?): NestedDisplayMode? = entries.firstOrNull { it.name == name }
    }
}

/** 某一周某节课里「课内安排」的显示选择；与冲突显示同一套本地覆盖表，按周保存。 */
data class NestedDisplayChoice(
    val semesterId: Int,
    val nestedKey: String,
    val weekIndex: Int,
    val mode: NestedDisplayMode,
)

/**
 * 自定义日程的来源标记。
 *
 * [com.zzupocket.app.data.repo.ScheduleRepository.SOURCE_CUSTOM] 直接引用它，
 * 避免 domain 与 data 两层各写一个 "custom" 字符串埋下漂移。
 */
const val SOURCE_PLAN = "custom"

/**
 * 能不能嵌进课程块里：只认自己加的「日程」。
 *
 * 手动补录的「课程」（code 前缀 C）是**另一门课**，不是课内安排，仍然按冲突处理。
 */
fun Session.isNestablePlan(): Boolean =
    source == SOURCE_PLAN && PlanKind.ofCode(courseCode) == PlanKind.EVENT
