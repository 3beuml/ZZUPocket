package com.zzupocket.app.data.repo

import com.zzupocket.app.data.db.FocusSessionEntity
import com.zzupocket.app.data.db.FocusTagEntity
import com.zzupocket.app.domain.FocusRecord
import com.zzupocket.app.domain.FocusTag
import com.zzupocket.app.domain.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 实体 ↔ 领域模型映射的护栏（阶段 3 ①）。
 *
 * ui 不再接触 Room 实体，所有跨层数据都经过这里，所以「字段漏拷」会成为静默丢数据：
 * 撤销恢复、CSV 导出、统计口径都会悄悄走偏。用全字段往返钉住它。
 */
class FocusMapperTest {

    private fun record() = FocusRecord(
        id = 42L,
        tagId = 7L,
        tagName = "高数",
        phase = Phase.FOCUS,
        startedAt = 1_700_000_000_000L,
        endedAt = 1_700_001_800_000L,
        actualSeconds = 1800,
        completed = true,
        contextRef = "course:abc",
        note = "第三章",
        isBackfilled = true,
        placeKind = "图书馆",
        placeDetail = "北1 101",
        plannedSeconds = 2400,
        pausedTotalMs = 30_000L,
        sequenceInDay = 3,
    )

    @Test
    fun `实体往返不丢字段`() {
        val back = record().toEntity().toRecord()
        assertEquals(record(), back)
    }

    @Test
    fun `撤销恢复需要 sequenceInDay 也能原样写回`() {
        val entity: FocusSessionEntity = record().toEntity()
        assertEquals(3, entity.sequenceInDay)
        assertEquals("FOCUS", entity.phase)
    }

    @Test
    fun `标签实体映射保留界面需要的字段`() {
        val entity = FocusTagEntity(
            id = 5L,
            name = "自习",
            colorArgb = 0xFF00FF00.toInt(),
            archived = true,
            sortOrder = 9,
            createdAt = 123L,
        )
        val tag: FocusTag = entity.toTag()
        assertEquals(5L, tag.id)
        assertEquals("自习", tag.name)
        assertEquals(0xFF00FF00.toInt(), tag.colorArgb)
        assertTrue(tag.archived)
    }

    @Test
    fun `默认标签映射不把归档态弄反`() {
        val tag = FocusTagEntity(id = 1L, name = "听课", archived = false).toTag()
        assertFalse(tag.archived)
        assertEquals(0, tag.colorArgb)
    }
}
