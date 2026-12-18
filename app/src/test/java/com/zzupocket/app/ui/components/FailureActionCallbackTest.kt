package com.zzupocket.app.ui.components

import com.zzupocket.app.core.FailureAction
import com.zzupocket.app.core.FailureKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** FailureCard 的应用内动作路由：呈现里的动作 → 页面传入的回调。 */
class FailureActionCallbackTest {

    @Test
    fun `重试、重新登录、去 AI 设置分别路由到对应回调`() {
        var retried = 0
        var relogin = 0
        var aiSettings = 0
        val onRetry: () -> Unit = { retried++ }
        val onRelogin: () -> Unit = { relogin++ }
        val onOpenAiSettings: () -> Unit = { aiSettings++ }

        failureActionCallback(FailureAction.RETRY, onRetry, onRelogin, onOpenAiSettings)!!.invoke()
        failureActionCallback(FailureAction.RELOGIN, onRetry, onRelogin, onOpenAiSettings)!!.invoke()
        failureActionCallback(FailureAction.OPEN_AI_SETTINGS, onRetry, onRelogin, onOpenAiSettings)!!.invoke()

        assertEquals(1, retried)
        assertEquals(1, relogin)
        assertEquals(1, aiSettings)
    }

    @Test
    fun `未提供 AI 设置回调时去 AI 设置动作不显示按钮`() {
        val callback = failureActionCallback(
            action = FailureAction.OPEN_AI_SETTINGS,
            onRetry = {},
            onRelogin = {},
            onOpenAiSettings = null,
        )
        assertNull(callback)
    }

    @Test
    fun `系统级动作与 NONE 不绑定到应用内回调`() {
        val systemActions = listOf(
            FailureAction.OPEN_GATEWAY_AUTH,
            FailureAction.OPEN_WIFI_SETTINGS,
            FailureAction.OPEN_NETWORK_SETTINGS,
            FailureAction.NONE,
        )
        var retried = 0
        systemActions.forEach { action ->
            assertNull(
                "$action 由 FailureCard 用 Context 落地或没有按钮",
                failureActionCallback(action, { retried++ }, {}, null),
            )
        }
        assertEquals(0, retried)
        // 同一个 onRetry 引用原样返回（不额外包一层导致遗漏调用）。
        val onRetry: () -> Unit = {}
        assertSame(
            onRetry,
            failureActionCallback(FailureAction.RETRY, onRetry, {}, null),
        )
    }

    @Test
    fun `所有 FailureAction 都在路由测试覆盖范围内`() {
        val covered = setOf(
            FailureAction.RETRY,
            FailureAction.RELOGIN,
            FailureAction.OPEN_GATEWAY_AUTH,
            FailureAction.OPEN_WIFI_SETTINGS,
            FailureAction.OPEN_NETWORK_SETTINGS,
            FailureAction.OPEN_AI_SETTINGS,
            FailureAction.NONE,
        )
        assertEquals("新增 FailureAction 必须补路由与测试", FailureAction.entries.toSet(), covered)
    }

    @Test
    fun `每一种 FailureKind 都有图标，新增类别不会漏画`() {
        FailureKind.entries.forEach { kind ->
            assertNotNull("$kind 缺少图标映射", iconOf(kind))
        }
    }
}
