package com.zzupocket.app.ui.news

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 「AI 提炼」配置引导是否显示：未配置只弹一次，配置后恢复显示。 */
class NewsAiGuidePolicyTest {

    @Test
    fun `未配置且没展示过时显示引导`() {
        assertTrue(shouldShowAiGuide(configured = false, guideShown = false))
    }

    @Test
    fun `未配置且已展示过时不再显示`() {
        assertFalse(shouldShowAiGuide(configured = false, guideShown = true))
    }

    @Test
    fun `已配置时始终显示 AI 卡`() {
        assertTrue(shouldShowAiGuide(configured = true, guideShown = false))
        assertTrue(shouldShowAiGuide(configured = true, guideShown = true))
    }
}
