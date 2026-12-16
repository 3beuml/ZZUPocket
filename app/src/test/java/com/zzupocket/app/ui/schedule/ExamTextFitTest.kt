package com.zzupocket.app.ui.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExamTextFitTest {

    @Test
    fun `放得下时保持最大字号原文`() {
        val fit = ExamTextFit.fit("09:00", maxWidthSp = 200f, maxSp = 10f, minSp = 8f)
        assertEquals("09:00", fit.text)
        assertEquals(10f, fit.fontSp, 0.001f)
    }

    @Test
    fun `放不下时先缩字号`() {
        val fit = ExamTextFit.fit("09:00", maxWidthSp = 25f, maxSp = 10f, minSp = 8f)
        assertEquals("09:00", fit.text)
        assertTrue(fit.fontSp < 10f)
        assertTrue(fit.fontSp >= 8f)
    }

    @Test
    fun `缩到最小仍放不下则从左侧截断保留尾部`() {
        val fit = ExamTextFit.fit("南2教学楼206", maxWidthSp = 45f, maxSp = 10f, minSp = 8f)
        assertTrue(fit.text.startsWith("…"))
        assertTrue(fit.text.endsWith("206"))
        assertEquals(8f, fit.fontSp, 0.001f)
    }

    @Test
    fun `空白或零宽不裁切`() {
        val fit = ExamTextFit.fit("   ", maxWidthSp = 0f, maxSp = 10f, minSp = 8f)
        assertEquals("   ", fit.text)
        assertEquals(10f, fit.fontSp, 0.001f)
    }
}
