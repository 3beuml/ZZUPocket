package com.zzupocket.app.ui.focus

import com.zzupocket.app.domain.Phase
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * B2 回归：标签 chip 的点击语义。
 *
 * 症状：计时中点 chip 不会换科目（静默无效），与「换科目」按钮语义相反。
 * 修法：计时中 chip 走 [FocusViewModel.changeSubject]；空闲仍只改预选值。
 */
class TagChipActionTest {

    @Test
    fun `计时中点别的科目是换科目`() {
        assertEquals(
            TagChipAction.CHANGE_SUBJECT,
            tagChipAction(idle = false, phase = Phase.FOCUS, currentTagName = "高数", tapped = "英语"),
        )
    }

    @Test
    fun `计时中点当前科目的 chip 不切段`() {
        // 同科目封口再开只会切出一堆碎片，什么也不做
        assertEquals(
            TagChipAction.IGNORED,
            tagChipAction(idle = false, phase = Phase.FOCUS, currentTagName = "高数", tapped = "高数"),
        )
    }

    @Test
    fun `休息中不换科目`() {
        // 引擎 changeSubject 对 break 直接 return；chip 也置灰，两边口径一致
        assertEquals(
            TagChipAction.IGNORED,
            tagChipAction(idle = false, phase = Phase.SHORT_BREAK, currentTagName = "高数", tapped = "英语"),
        )
        assertEquals(
            TagChipAction.IGNORED,
            tagChipAction(idle = false, phase = Phase.LONG_BREAK, currentTagName = "高数", tapped = "英语"),
        )
    }

    @Test
    fun `空闲态点 chip 只改下一段用的科目`() {
        assertEquals(
            TagChipAction.PICK_ONLY,
            tagChipAction(idle = true, phase = Phase.FOCUS, currentTagName = "", tapped = "高数"),
        )
    }

    @Test
    fun `空白标签名什么也不做`() {
        assertEquals(
            TagChipAction.IGNORED,
            tagChipAction(idle = false, phase = Phase.FOCUS, currentTagName = "高数", tapped = "  "),
        )
    }

    // ── 当前科目的显示来源 ────────────────────────────────────────────────

    @Test
    fun `计时中的专注段以快照科目为准`() {
        // 从课表直接开的段：预选值可能还是空的/旧的，界面必须显示真正在记的那个
        assertEquals(
            "高数",
            currentSubjectName(
                idle = false,
                phase = Phase.FOCUS,
                snapshotTagName = "高数",
                preselected = "",
            ),
        )
    }

    @Test
    fun `空闲与休息用预选值`() {
        assertEquals(
            "英语",
            currentSubjectName(idle = true, phase = Phase.FOCUS, snapshotTagName = "", preselected = "英语"),
        )
        assertEquals(
            "英语",
            currentSubjectName(idle = false, phase = Phase.SHORT_BREAK, snapshotTagName = "高数", preselected = "英语"),
        )
    }
}
