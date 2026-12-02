package com.zzupocket.app.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 教务「教室占用」接口的传输对象（DTO）。
 *
 * 这些原本嵌套在 `data/eas/EasClient` 里，导致 ui / repo 要用一个校区、楼栋或教室列表
 * 都得 `import EasClient`。提升到 domain 后：
 *  - ui 层引用这些类型不再依赖具体 Client（SDK 内核收敛的关键一步）；
 *  - 它们是纯 `@Serializable` 数据类，与 domain 的 [Semester] / [Session] 同层，
 *    可直接被 repo 缓存、ui 展示复用。
 */

/** 校区（`/room/place/campus`） */
@Serializable
data class Campus(
    val id: Long = 0,
    val nameZh: String = "",
    val code: String = "",
)

/** 楼栋（`/room/place/building`）；[campusAssoc] 是所属校区 id */
@Serializable
data class Building(
    val id: Long = 0,
    val nameZh: String = "",
    val code: String = "",
    val campusAssoc: Long = 0,
)

/** 教室类型（`/room/place/roomTypes`） */
@Serializable
data class RoomType(
    val id: Long = 0,
    val nameZh: String = "",
    val code: String = "",
)

/** 一间教室某天的占用记录（接口原始形态；精简后的展示形态见 [RoomOccupation]） */
@Serializable
data class ClassroomOccupancy(
    val id: Long = 0,
    val activityId: Long = 0,
    val roomName: String = "",
    val date: String? = null,
    /** HHmm 整数，和节次表同一套格式（800 = 08:00） */
    val startTime: Int = 0,
    val endTime: Int = 0,
    val startTimeString: String? = null,
    val endTimeString: String? = null,
    /** Lesson / RoomBorrow / Exam / RoomOccupy … */
    val activityType: String? = null,
    /** 例："课程：流行病学(523057-001, 公共卫生学院)" —— 默认不显示 */
    val activityName: String? = null,
    val teacherName: String? = null,
)

/** 一间教室（含当天占用） */
@Serializable
data class Classroom(
    val id: Long = 0,
    val nameZh: String = "",
    val code: String = "",
    val buildingId: Long = 0,
    val campusNameZh: String? = null,
    /** ⚠️ 实测不可靠（北1_101 给的是 0），所以排序按教室号，不用它 */
    val floor: Int = 0,
    val virtual: Boolean = false,
    val enabled: Boolean = true,
    val seatsForLesson: Int = 0,
    val roomOccupationInfoVms: List<ClassroomOccupancy> = emptyList(),
)

/** 分页信息（服务端 `_page_` 字段） */
@Serializable
data class PageInfo(
    val currentPage: Int = 1,
    val rowsInPage: Int = 0,
    val rowsPerPage: Int = 30,
    val totalRows: Int = 0,
    val totalPages: Int = 1,
)

/** 一页教室（`/room/place/rooms` 的 data） */
@Serializable
data class ClassroomPage(
    val data: List<Classroom> = emptyList(),
    @SerialName("_page_") val page: PageInfo? = null,
)

/** 查教室列表的请求体 */
@Serializable
data class RoomQueryBody(
    val currentPage: Int,
    val pageSize: Int,
    val buildingIds: List<Long>,
    val roomTypeIds: List<Long> = emptyList(),
    val floors: List<Int> = emptyList(),
    val minSeat: String = "",
    val maxSeat: String = "",
    val date: String,
)
