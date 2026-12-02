package com.zzupocket.app.data.prefs

import org.junit.Assert.assertEquals
import org.junit.Test

/** 底栏第三格：新键优先，旧布尔键只在缺新键时做兼容映射，且永远不被改写。 */
class DockThirdSlotTest {

    @Test
    fun `没有新键时旧开关关掉映射隐藏`() {
        assertEquals(
            DockThirdSlot.NONE,
            resolveDockThirdSlot(stored = null, legacyShowFocusInDock = false),
        )
    }

    @Test
    fun `没有新键时旧开关打开或未设置映射专注`() {
        assertEquals(DockThirdSlot.FOCUS, resolveDockThirdSlot(null, true))
        assertEquals(DockThirdSlot.FOCUS, resolveDockThirdSlot(null, null))
    }

    @Test
    fun `新键优先于旧开关`() {
        assertEquals(DockThirdSlot.NEWS, resolveDockThirdSlot("NEWS", false))
        assertEquals(DockThirdSlot.FOCUS, resolveDockThirdSlot("FOCUS", false))
        assertEquals(DockThirdSlot.NONE, resolveDockThirdSlot("NONE", true))
    }

    @Test
    fun `损坏或为空的新键回退到旧开关映射`() {
        assertEquals(DockThirdSlot.NONE, resolveDockThirdSlot("nonsense", false))
        assertEquals(DockThirdSlot.FOCUS, resolveDockThirdSlot("", null))
    }
}
