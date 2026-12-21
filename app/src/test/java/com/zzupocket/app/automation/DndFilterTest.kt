package com.zzupocket.app.automation

import android.app.NotificationManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DndFilterTest {

    @Test
    fun `ALL 和 UNKNOWN 都不算免打扰`() {
        assertFalse(isAnyDndFilter(NotificationManager.INTERRUPTION_FILTER_ALL))
        assertFalse(isAnyDndFilter(NotificationManager.INTERRUPTION_FILTER_UNKNOWN))
    }

    @Test
    fun `优先 完全静音 仅闹钟都算免打扰`() {
        assertTrue(isAnyDndFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY))
        assertTrue(isAnyDndFilter(NotificationManager.INTERRUPTION_FILTER_NONE))
        assertTrue(isAnyDndFilter(NotificationManager.INTERRUPTION_FILTER_ALARMS))
    }
}
