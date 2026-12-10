package com.zzupocket.app.data.exam

import com.zzupocket.app.data.eas.EasClient
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **真实报文端到端反序列化测试**。
 *
 * 这份报文是 2026-12-10 从真机抓下来的原文（`/exam/student/exam` 的 data 数组元素，
 * 只删掉了与本测试无关的字段）。它锁住的是 [ExamMappingTest] 那类「直接构造 DTO」的
 * 测试**覆盖不到**的东西：
 *
 *  - `@SerialName("examDate")` / `@SerialName("weekDay")` 是否真的映射到上游字段名；
 *  - `startTime: JsonElement` 是否能接住 JSON **数字** `1600`（声明成 `String?` 时
 *    这里会抛异常或被当作 null，而真实数据全是数字形态）；
 *  - 未知字段（`studentCode`、`bizTypeAssocs`、`transient` 等）是否会因为
 *    `ignoreUnknownKeys` 配置不当而炸掉。
 *
 * 教训：早先从 libzzu 的 Rust 结构「推」字段名，猜成 `date`/`weekday`/`String`，
 * 界面上表现为「有时间却显示时间待定」，而强类型错误是静默的、不报错的。
 * 只对着真实报文测才能拦住这类问题。
 */
class ExamRealPayloadTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /** 抓包原文（2026-12-10，已考完的一场期末考试）；学号等个人字段已替换为假值。 */
    private val realPayload = """
        {"result":0,"message":null,"data":[
          {"id":10335039,"studentCode":"202400000001",
           "courseNameZh":"示例课程 A",
           "courseNameEn":"Principles of Microcomputer and Interface Technology",
           "courseCode":"154014",
           "examType":{"nameZh":"期末考试","nameEn":"final exam","id":1,"code":"01","enabled":true,
                       "bizTypeAssocs":[2,4],"bizTypeIds":[4,2],"transient":false,"name":"期末考试"},
           "examDate":"2026-12-03","startTime":1600,"endTime":1800,"weekDay":4,
           "place":"主校区 北1 北1_106",
           "cultivateType":{"nameZh":"主修","nameEn":"Major","id":1,"code":"01","enabled":true,
                            "bizTypeAssocs":[2],"bizTypeIds":[2],"transient":false,"name":"主修"},
           "placeEn":"null null null"}
        ]}
    """.trimIndent()

    private fun decodeData(payload: String): List<EasClient.ExamDto> {
        // 与生产代码同一个 Envelope 形状（result/message/data）
        val root = json.parseToJsonElement(payload)
        val data = root.asObject()["data"] ?: error("缺少 data")
        return json.decodeFromJsonElement(
            kotlinx.serialization.builtins.ListSerializer(EasClient.ExamDto.serializer()),
            data,
        )
    }

    private fun kotlinx.serialization.json.JsonElement.asObject() =
        this as kotlinx.serialization.json.JsonObject

    @Test
    fun `真实报文的日期与时刻能被完整解析`() {
        val dtos = decodeData(realPayload)
        assertEquals(1, dtos.size)

        val dto = dtos.first()
        // 这两条是修复的核心：字段名是 examDate/weekDay，时刻是数字
        assertEquals("2026-12-03", dto.examDate)
        assertEquals(4, dto.weekDay)
        assertNotNull("startTime 必须能接住 JSON 数字 1600", dto.startTime)
        assertNotNull(dto.endTime)

        val exam = dto.toDomain()
        assertEquals(LocalDate.parse("2026-12-03"), exam.date)
        assertEquals(LocalTime.parse("16:00"), exam.startTime)
        assertEquals(LocalTime.parse("18:00"), exam.endTime)
        assertTrue("有完整时刻就该算已排定", exam.isScheduled)
    }

    @Test
    fun `真实报文的其余字段解析正确`() {
        val exam = decodeData(realPayload).first().toDomain()

        assertEquals("示例课程 A", exam.courseName)
        assertEquals("期末考试", exam.examType)
        assertEquals("主校区 北1 北1_106", exam.place)
        // placeEn 是字面量的 "null null null"，不该被当成考场
        assertEquals("主校区 北1 北1_106", exam.placeAndSeat)
        // 上游没给座位号 → 为空
        assertNull(exam.seatNumber)
    }

    @Test
    fun `这张已考完的考试会被判为已结束`() {
        // 这正是「界面显示暂无考试安排」的原因：12-03 的考试已过，
        // 解析成正确日期后就能被 isFinished 过滤掉；解析失败（date=null）反而会
        // 一直留在列表里显示「时间待定」。所以「暂无考试安排」是修复生效的证据。
        val exam = decodeData(realPayload).first().toDomain()
        assertTrue(exam.isFinished(java.time.LocalDateTime.parse("2026-12-10T23:00")))
    }

    @Test
    fun `响应里的未知字段不会导致解析失败`() {
        // studentCode / enabled / bizTypeAssocs / transient 等我们没声明的字段
        // 在 ignoreUnknownKeys 下应被忽略，而不是抛异常。
        val dtos = decodeData(realPayload)
        assertEquals(1, dtos.size)
        assertEquals("202400000001", dtos.first().studentCode)
    }

    @Test
    fun `空 data 数组解析成空列表`() {
        val empty = """{"result":0,"message":null,"data":[]}"""
        assertEquals(0, decodeData(empty).size)
    }
}
