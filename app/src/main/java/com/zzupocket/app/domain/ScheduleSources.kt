package com.zzupocket.app.domain

/**
 * 课表条目的**来源标记**与**合成学期 ID**（纯约定，无实现）。
 *
 * 这些字符串会落库（`course_sessions.source`）、并决定界面怎么配色、怎么标注来源，
 * 所以它们属于领域约定而不是 data 层的实现细节：ui 判断"这是不是自己加的日程"时
 * 不该被迫 import `data.repo.ScheduleRepository`。
 *
 * data 层的 `ScheduleRepository` / `GmsScheduleSource` 保留同名常量转发，既有调用点零改动。
 */

/** 本科教务（EAS）下发的课 */
const val SOURCE_EAS = "eas"

/** 研究生教务（gmsstu）下发的课 */
const val SOURCE_GMS = "gms"

/**
 * 研究生课表的合成学期 ID：负值，避免与数据库里的本科教务学期冲突。
 *
 * 首页/组件的"这一周有没有课"必须同时认它，所以放领域层。
 */
const val GRAD_SEMESTER_ID = -10_001

/**
 * 显示覆盖（`display_override` 表）的三种类型。
 *
 * 名称覆盖作用于整门课；教室覆盖作用于单个时段；冲突覆盖记录用户对冲突格选了哪门课。
 */
const val KIND_NAME = "name"
const val KIND_ROOM = "room"
const val KIND_CONFLICT = "conflict"

/**
 * 一门课的稳定键：`学期ID:课程代码`。
 *
 * 今日页要拿它拼 `contextRef`（`course:<key>`），与专注记录关联；课表仓储落库时
 * 也用同一个格式，两边必须一致才认得同一门课，所以它是领域约定。
 */
fun courseKeyOf(semesterId: Int, courseCode: String): String = "$semesterId:$courseCode"
