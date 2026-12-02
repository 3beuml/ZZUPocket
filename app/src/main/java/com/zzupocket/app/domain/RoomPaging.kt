package com.zzupocket.app.domain

/**
 * 空教室分页与快照判定的**纯常量**。
 *
 * 这些数字决定界面"一次拉多少间"和"这份本地快照够不够完整"，属于**规则**而不是
 * data 层实现细节；ui 之前为了读它们被迫 import `data.repo.RoomRepository` /
 * `ScheduleRepository`。`RoomRepository` 保留同名常量转发，既有调用点零改动。
 */

/** 未筛选楼栋时的每页教室数（校园全量很大，分页拉） */
const val ROOM_PAGE_SIZE = 30

/**
 * 已选定楼栋时的每页教室数。
 *
 * 一栋楼通常 15–60 间，一次基本就够，免得筛完节次还要手动划好几页。
 */
const val ROOM_PAGE_SIZE_LARGE = 100

/**
 * 快照"完整"的最少教室数：全量校园远超此数；少于它视为残缺。
 *
 * 2026-11-16/24 实测：UI 分页只落第一页 30 间。纯启发式——只用于面板标注与
 * 补全跳过判定；分批管线落库的都是"完整才落库"的结果。
 */
const val ROOM_SNAPSHOT_COMPLETE_MIN_ROOMS = 100
