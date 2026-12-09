package com.zzupocket.app.data.calendar

import com.zzupocket.app.domain.Session
import com.zzupocket.app.domain.eventUid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 日历直写层里能在 JVM 上验证的纯逻辑：事件 URI 的认领边界。
 *
 * 真实的 ContentProvider 流程（建日历/写事件/删事件）留给真机验证；
 * 这里要拦住的是「认领规则写松了会误删用户日程」这类静默事故。
 */
class CalendarSyncRepositoryTest {

    @Test
    fun `学期前缀以斜杠结尾_学期19不会误匹配学期194`() {
        val prefix19 = CalendarSyncRepository.uriPrefix(19)
        val prefix194 = CalendarSyncRepository.uriPrefix(194)

        // 事件 URI 形如 zzupocket://schedule/semester/194/session/...，按 LIKE 'prefix%' 认领
        val eventOf194 = "zzupocket://schedule/semester/194/session/test"

        assertFalse("学期 19 的前缀不该匹配学期 194 的事件", eventOf194.startsWith(prefix19))
        assertTrue(eventOf194.startsWith(prefix194))
    }

    @Test
    fun `eventUid 与学期前缀同源_删除范围与写入范围一致`() {
        // domain.eventUid 生成的 URI 必须落在 uriPrefix 的认领范围内，
        // 否则「写入成功、更新/删除却找不到自己的事件」，日历里会越积越多重复事件。
        val uid = eventUid(
            Session(
                id = "194:Pabc123-3-2-1", semesterId = 194, source = "custom",
                courseCode = "Pabc123", courseName = "写物理作业", weekIndex = 3,
                weekday = 2, startUnit = 1, endUnit = 2, date = null,
                startTime = null, endTime = null, teacherName = null,
                roomText = null, campusText = null, color = null,
            ),
        )
        val prefix = CalendarSyncRepository.uriPrefix(194)
        assertTrue("eventUid($uid) 应以学期前缀开头", uid.startsWith(prefix))
    }

    @Test
    fun `研究生合成学期的前缀同样以斜杠收尾`() {
        // 研究生课表存在合成学期 id 下（如 -10001），负号同样不能破坏 LIKE 前缀语义
        val prefix = CalendarSyncRepository.uriPrefix(-10001)
        assertEquals("zzupocket://schedule/semester/-10001/", prefix)
    }
}
