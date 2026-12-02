package com.zzupocket.app.domain

/**
 * 宿舍电费的两个表计类型（同一接口，只是 room 不同）。
 *
 * 它会进数据库（`energy_readings.accountType`）并出现在界面/组件读取路径里，
 * 属于领域约定；ui 之前为了读它被迫 import `data.repo.ElectricityRepository`。
 * `ElectricityRepository` 保留同名常量转发，既有调用点零改动。
 */

/** 照明 / 寝室电费 */
const val ACCOUNT_TYPE_LIGHT = "light"

/** 空调电费 */
const val ACCOUNT_TYPE_AC = "ac"
