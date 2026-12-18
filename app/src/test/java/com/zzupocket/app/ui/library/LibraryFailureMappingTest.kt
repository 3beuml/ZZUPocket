package com.zzupocket.app.ui.library

import com.zzupocket.app.core.FailureAction
import com.zzupocket.app.core.FailureKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 图书馆 WebView 失败映射：reachable=false/true/null × 设备在线/离线，
 * 归因必须保留预检结果与离线状态，不能一律怪「校外」；lastUrl 信息保留。
 */
class LibraryFailureMappingTest {

    // 展示用的 lastUrl 只保留 scheme+host+path（fragment/query 由 mapping 脱敏，见下方专项用例）。
    private val lastUrl = "http://order.lib.zzu.edu.cn/h5/"
    private val rawMessage = "打不开图书馆系统：net::ERR_CONNECTION_TIMED_OUT"

    private fun map(reachable: Boolean?, isOnline: Boolean = true) = libraryFailurePresentation(
        message = rawMessage,
        lastUrl = lastUrl,
        reachable = reachable,
        isOnline = isOnline,
    )

    @Test
    fun `在线且预检不可达 —— 归因网络但说明不限校园网，动作重试，保留地址`() {
        val p = map(reachable = false)
        assertEquals(FailureKind.CAMPUS_NETWORK_REQUIRED, p.kind)
        assertEquals("看起来连不上图书馆服务器", p.title)
        assertTrue("不能只说校外，要说明可能只是网络波动", p.reason.contains("不限于校园网"))
        assertTrue(p.reason.contains("网络波动") || p.reason.contains("校外访问受限"))
        assertEquals(FailureAction.RETRY, p.action)
        assertEquals("重试", p.actionLabel)
        assertNull("WebView 错误页没有数据快照概念", p.dataAsOf)
        assertFalse("显式关闭数据截至行，不显示「当前没有缓存数据」", p.showDataAsOf)
        assertEquals("刚尝试的地址：$lastUrl", p.note)
        assertEquals(rawMessage, p.detail)
        assertTrue(p.why.isNotBlank() && p.whatToDo.contains("重试"))
    }

    @Test
    fun `在线且预检可达 —— 归因学校系统临时故障，不甩锅给网络`() {
        val p = map(reachable = true)
        assertEquals(FailureKind.SERVER_ERROR, p.kind)
        assertEquals("能连上图书馆服务器，但页面没有加载完成", p.title)
        assertTrue(p.reason.contains("学校图书馆系统"))
        assertTrue("明确说通常不是网络问题", p.reason.contains("不是你的网络问题"))
        assertEquals(FailureAction.RETRY, p.action)
        assertEquals("重试", p.actionLabel)
        assertEquals("刚尝试的地址：$lastUrl", p.note)
        assertTrue(p.why.contains("可达性探测成功"))
        assertTrue(p.whatToDo.contains("重试"))
    }

    @Test
    fun `在线但预检还没出结果 —— 如实说暂时无法判断，可直接重试`() {
        val p = map(reachable = null)
        assertEquals(FailureKind.UNKNOWN, p.kind)
        assertEquals("页面没有加载完成", p.title)
        assertTrue(p.reason.contains("网络检查还没出结果"))
        assertEquals(FailureAction.RETRY, p.action)
        assertEquals("重试", p.actionLabel)
        assertEquals("刚尝试的地址：$lastUrl", p.note)
        assertTrue(p.why.contains("暂时无法判断"))
    }

    @Test
    fun `设备离线时无论预检结果都先归因为手机没网，并引导恢复网络后重试`() {
        listOf(false, true, null).forEach { reachable ->
            val p = map(reachable = reachable, isOnline = false)
            assertEquals("reachable=$reachable 离线时应归因为 OFFLINE", FailureKind.OFFLINE, p.kind)
            assertEquals("手机当前没有网络", p.title)
            assertTrue(p.reason.contains("离线"))
            assertTrue("离线时仍用重试作为唯一动作，但说明要先恢复网络", p.whatToDo.contains("重试"))
            assertTrue(p.whatToDo.contains("Wi-Fi") || p.whatToDo.contains("移动数据"))
            assertEquals(FailureAction.RETRY, p.action)
            assertEquals("刚尝试的地址：$lastUrl", p.note)
        }
    }

    @Test
    fun `三种在线归因的标题原因两两不同，且都不把他因说成唯一原因`() {
        val offline = map(reachable = true, isOnline = false)
        val unreachable = map(reachable = false, isOnline = true)
        val serverDown = map(reachable = true, isOnline = true)
        val unknown = map(reachable = null, isOnline = true)
        val online = listOf(unreachable, serverDown, unknown)

        assertEquals("三种在线归因必须是三个不同大类", 3, online.map { it.kind }.distinct().size)
        assertEquals("三种在线标题必须两两不同", 3, online.map { it.title }.distinct().size)
        assertEquals("三种在线原因必须两两不同", 3, online.map { it.reason }.distinct().size)
        assertEquals("四种情况标题两两不同", 4, (online + offline).map { it.title }.distinct().size)
        assertNotEquals(offline.reason, serverDown.reason)
        online.forEach { p ->
            assertEquals(FailureAction.RETRY, p.action)
            assertEquals("重试", p.actionLabel)
            assertTrue(p.why.isNotBlank() && p.whatToDo.isNotBlank())
        }
    }

    @Test
    fun `没有 lastUrl 或原始说明时不显示空 note 和空 detail`() {
        val p = libraryFailurePresentation(
            message = " ",
            lastUrl = null,
            reachable = null,
            isOnline = true,
        )
        assertNull(p.note)
        assertNull(p.detail)
        assertEquals("页面没有加载完成", p.title)
    }

    @Test
    fun `lastUrl 里的 CAS ticket 与 fragment 展示前会被脱敏`() {
        val raw = "http://order.lib.zzu.edu.cn/h5/?ticket=ST-20261218-secret&service=https%3A%2F%2Forder.lib.zzu.edu.cn%2Fh5%2F#/cas/login"
        val p = libraryFailurePresentation(
            message = rawMessage,
            lastUrl = raw,
            reachable = false,
            isOnline = true,
        )
        assertEquals("刚尝试的地址：http://order.lib.zzu.edu.cn/h5/", p.note)
        assertFalse("note 不能泄露 ticket", p.note.orEmpty().contains("ticket"))
        assertFalse("note 不能带 query", p.note.orEmpty().contains("?"))
        assertFalse("note 不能带 fragment", p.note.orEmpty().contains("#"))
        assertFalse("note 不能带 service 参数", p.note.orEmpty().contains("service"))
    }

    @Test
    fun `URL 脱敏只保留 scheme host path，无 path 或非标准地址也有兜底`() {
        assertEquals(
            "https://www.zzu.edu.cn/info/1/a.htm",
            sanitizeLibraryUrl("https://user:pass@www.zzu.edu.cn/info/1/a.htm?x=1#y"),
        )
        assertEquals(
            "http://order.lib.zzu.edu.cn",
            sanitizeLibraryUrl("http://order.lib.zzu.edu.cn?ticket=ST-1"),
        )
        assertEquals("about:blank", sanitizeLibraryUrl("about:blank"))
        assertNull(sanitizeLibraryUrl(null))
        assertNull(sanitizeLibraryUrl("  "))
        assertEquals(
            "http://order.lib.zzu.edu.cn/h5/",
            sanitizeLibraryUrl("http://order.lib.zzu.edu.cn/h5/?ticket=ST-1"),
        )
    }

    @Test
    fun `重试动作映射到页面 restart 回调`() {
        var restarted = 0
        val p = map(reachable = true)
        val callback = failureActionCallbackForTest(p.action, onRetry = { restarted++ })
        assertTrue(callback != null)
        callback!!.invoke()
        assertEquals(1, restarted)
    }

    /** 图书馆页所有归因的唯一动作都是 RETRY；这里用与 FailureCard 相同的纯路由锁定。 */
    private fun failureActionCallbackForTest(action: FailureAction, onRetry: () -> Unit): (() -> Unit)? =
        com.zzupocket.app.ui.components.failureActionCallback(
            action = action,
            onRetry = onRetry,
            onRelogin = {},
            onOpenAiSettings = null,
        )
}
