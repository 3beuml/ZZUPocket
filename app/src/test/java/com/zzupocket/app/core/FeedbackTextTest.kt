package com.zzupocket.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedbackTextTest {

    @Test
    fun `环境信息_预发布版本带标记`() {
        assertEquals(
            "ZZUPocket 1.0.0-rc1 (137) · 预发布 · MEIZU 21 Note · Android 16 (API 36)",
            FeedbackText.environmentInfo("1.0.0-rc1", 137, "MEIZU 21 Note", "16", 36),
        )
    }

    @Test
    fun `环境信息_正式版不带预发布标记`() {
        val text = FeedbackText.environmentInfo("1.0.0", 139, "Pixel 8", "15", 35)
        assertEquals("ZZUPocket 1.0.0 (139) · Pixel 8 · Android 15 (API 35)", text)
        assertFalse(text.contains("预发布"))
    }

    @Test
    fun `环境信息_空字段用unknown兜底且不含个人信息`() {
        val text = FeedbackText.environmentInfo(" ", 0, "", "", 0)
        assertEquals("ZZUPocket unknown (0) · unknown · Android unknown (API 0)", text)
        assertTrue(FeedbackText.ISSUE_URL.endsWith("template=rc_feedback.yml"))
    }
}
