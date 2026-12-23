package com.zzupocket.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusBackupTest {

    private val sample = FocusBackup.FocusBackupData(
        exportedAt = 1_766_000_000_000L,
        appVersion = "0.42.0",
        zoneId = "Asia/Shanghai",
        tags = listOf(
            FocusBackup.TagBackup(id = 1, name = "数学", colorArgb = 0xFF5B7CFA.toInt(), sortOrder = 1, createdAt = 100L),
            FocusBackup.TagBackup(id = 2, name = "408", archived = true, sortOrder = 2, createdAt = 200L),
        ),
        records = listOf(
            FocusBackup.RecordBackup(
                id = 10, tagId = 1, tagName = "数学", phase = "FOCUS",
                startedAt = 1_766_000_000_000L, endedAt = 1_766_003_600_000L,
                plannedSeconds = 3600, actualSeconds = 3600, completed = true,
                sequenceInDay = 1, note = "含,逗号\"和换行\n测试", contextRef = "course:1",
                placeKind = "图书馆", placeDetail = "三楼", pausedTotalMs = 0,
            ),
            FocusBackup.RecordBackup(
                id = 11, tagId = null, tagName = "背单词", phase = "FOCUS",
                startedAt = 1_766_010_000_000L, endedAt = 0, plannedSeconds = 0,
                actualSeconds = 0, isBackfilled = true, pausedTotalMs = 5000,
            ),
        ),
    )

    @Test
    fun `编码再解码往返一致`() {
        val text = FocusBackup.encode(sample)
        val decoded = FocusBackup.decode(text)
        assertNotNull(decoded)
        assertEquals(sample, decoded)
    }

    @Test
    fun `备份包含全部字段`() {
        val decoded = FocusBackup.decode(FocusBackup.encode(sample))!!
        val r = decoded.records[0]
        assertEquals("数学", r.tagName)
        assertEquals(1L, r.tagId)
        assertEquals("FOCUS", r.phase)
        assertEquals(3600, r.actualSeconds)
        assertEquals(1, r.sequenceInDay)
        assertEquals("含,逗号\"和换行\n测试", r.note)
        assertEquals("course:1", r.contextRef)
        assertEquals("图书馆", r.placeKind)
        assertEquals("三楼", r.placeDetail)
        assertTrue(r.completed)
        val r2 = decoded.records[1]
        assertNull(r2.tagId)
        assertEquals(0L, r2.endedAt)
        assertTrue(r2.isBackfilled)
        assertEquals(5000L, r2.pausedTotalMs)
        assertEquals("Asia/Shanghai", decoded.zoneId)
        assertEquals("0.42.0", decoded.appVersion)
        assertTrue(decoded.tags[1].archived)
        assertEquals(0xFF5B7CFA.toInt(), decoded.tags[0].colorArgb)
    }

    @Test
    fun `损坏的JSON返回null`() {
        assertNull(FocusBackup.decode("not json"))
        assertNull(FocusBackup.decode(""))
        assertNull(FocusBackup.decode("{\"schemaVersion\":1}"))
    }

    @Test
    fun `未知字段被忽略`() {
        val text = FocusBackup.encode(sample).replace("\"schemaVersion\": 1", "\"schemaVersion\": 1, \"futureField\": true")
        val decoded = FocusBackup.decode(text)
        assertNotNull(decoded)
        assertEquals(sample.records.size, decoded!!.records.size)
    }

    @Test
    fun `版本高于当前支持则拒绝`() {
        val text = FocusBackup.encode(sample).replace("\"schemaVersion\": 1", "\"schemaVersion\": 99")
        assertNull(FocusBackup.decode(text))
    }

    @Test
    fun `校验拒绝重复id与非法phase`() {
        assertTrue(FocusBackup.validate(sample))
        val dup = sample.copy(records = sample.records + sample.records[0])
        assertFalse(FocusBackup.validate(dup))
        val badPhase = sample.copy(records = listOf(sample.records[0].copy(phase = "UNKNOWN")))
        assertFalse(FocusBackup.validate(badPhase))
        val neg = sample.copy(records = listOf(sample.records[0].copy(actualSeconds = -1)))
        assertFalse(FocusBackup.validate(neg))
    }

    @Test
    fun `空备份合法`() {
        val empty = FocusBackup.FocusBackupData(exportedAt = 1L, appVersion = "x", zoneId = "UTC")
        assertTrue(FocusBackup.validate(empty))
        assertEquals(empty, FocusBackup.decode(FocusBackup.encode(empty)))
    }

    @Test
    fun `特殊字符和emoji正常往返`() {
        val special = sample.copy(
            records = listOf(sample.records[0].copy(note = "数学 📚 \"引号\" \\ 反斜杠\t制表")),
        )
        assertEquals(special, FocusBackup.decode(FocusBackup.encode(special)))
    }
}
