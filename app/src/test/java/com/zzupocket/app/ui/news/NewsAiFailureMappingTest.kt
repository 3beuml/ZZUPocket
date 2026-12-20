package com.zzupocket.app.ui.news

import com.zzupocket.app.core.FailureAction
import com.zzupocket.app.core.FailureKind
import com.zzupocket.app.domain.ai.AiFailure
import com.zzupocket.app.domain.ai.AiFailureType
import com.zzupocket.app.ui.components.failureActionCallback
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AI 摘要真实调用失败 → FailureCard 呈现的映射与文案：
 * 配置问题去 AI 设置、限流/服务端/解析失败可重试、离线归因为没网，且不误归成学校服务/校园网。
 */
class NewsAiFailureMappingTest {

    private fun cause() = IOException("AI 请求失败")

    private fun map(
        failure: AiFailure?,
        isOnline: Boolean = true,
        throwable: Throwable = cause(),
    ) = aiFailurePresentation(cause = throwable, aiFailure = failure, isOnline = isOnline)

    @Test
    fun `HTTP 401 归因为配置问题，动作去检查 AI 配置而不是重试`() {
        val p = map(AiFailure(AiFailureType.CONFIG, httpCode = 401, message = "API Key 无效或已过期（HTTP 401）"))
        assertEquals(FailureKind.AI_SERVICE_ERROR, p.kind)
        assertEquals("AI 服务商认为 API Key 无效", p.title)
        assertTrue(p.reason.contains("API Key"))
        assertEquals(FailureAction.OPEN_AI_SETTINGS, p.action)
        assertEquals("去检查 AI 配置", p.actionLabel)
        assertTrue("配置类问题要指向 AI 提供商设置", p.whatToDo.contains(com.zzupocket.app.core.NavPaths.AI_PROVIDER))
        assertTrue("展开说明要解释重试通常没用", p.why.contains("重试通常没用"))
        assertTrue("原始说明保留在 detail", p.detail.orEmpty().contains("HTTP 401"))
        assertNull("AI 摘要不显示数据截至", p.dataAsOf)
    }

    @Test
    fun `其余配置类错误也去 AI 提供商并各有不同标题`() {
        val cases = listOf(
            402 to "AI 服务商账户余额不足",
            403 to "AI 服务商拒绝了这次访问",
            404 to "AI 接口地址不存在",
        )
        cases.forEach { (code, expectedTitle) ->
            val p = map(AiFailure(AiFailureType.CONFIG, httpCode = code, message = "HTTP $code"))
            assertEquals(expectedTitle, p.title)
            assertEquals(FailureAction.OPEN_AI_SETTINGS, p.action)
            assertEquals(FailureKind.AI_SERVICE_ERROR, p.kind)
            assertTrue(p.reason.isNotBlank() && p.why.isNotBlank() && p.whatToDo.isNotBlank())
        }
        val generic = map(AiFailure(AiFailureType.CONFIG, message = "还没有配置 API Key"))
        assertEquals("AI 提供商配置可能需要检查", generic.title)
        assertEquals(FailureAction.OPEN_AI_SETTINGS, generic.action)
    }

    @Test
    fun `HTTP 429 归因为请求过于频繁，可稍后重试`() {
        val p = map(AiFailure(AiFailureType.RATE_LIMIT, httpCode = 429, message = "请求过于频繁或额度已用尽（HTTP 429）"))
        assertEquals(FailureKind.AI_SERVICE_ERROR, p.kind)
        assertEquals("AI 服务商请求过于频繁", p.title)
        assertTrue(p.reason.contains("HTTP 429"))
        assertEquals(FailureAction.RETRY, p.action)
        assertEquals("稍后重试", p.actionLabel)
        assertTrue(p.whatToDo.contains("重试"))
    }

    @Test
    fun `HTTP 5xx 归因为 AI 服务商暂时不可用，不甩锅给用户网络或 Key`() {
        val p = map(AiFailure(AiFailureType.SERVER, httpCode = 503, message = "AI 服务商暂时不可用（HTTP 503）"))
        assertEquals(FailureKind.AI_SERVICE_ERROR, p.kind)
        assertEquals("AI 服务商暂时不可用（HTTP 503）", p.title)
        assertTrue("说明通常不是网络或 Key 问题", p.reason.contains("不是你的网络或 Key 的问题"))
        assertEquals(FailureAction.RETRY, p.action)
        assertEquals("稍后重试", p.actionLabel)
        assertTrue(p.detail.orEmpty().contains("HTTP 503"))
    }

    @Test
    fun `返回格式异常或空摘要归因为响应问题，可重试且保留原始信息`() {
        val p = map(
            AiFailure(AiFailureType.RESPONSE, message = "AI 返回格式无法解析"),
            throwable = IOException("AI 返回格式无法解析"),
        )
        assertEquals(FailureKind.AI_SERVICE_ERROR, p.kind)
        assertEquals("AI 返回的内容无法使用", p.title)
        assertTrue(p.reason.contains("格式异常或空"))
        assertEquals(FailureAction.RETRY, p.action)
        assertEquals("重试", p.actionLabel)
        assertTrue(p.detail.orEmpty().contains("无法解析"))
    }

    @Test
    fun `离线时网络失败归因为手机没网并打开网络设置，在线时归因为连不上 AI 服务商`() {
        val failure = AiFailure(AiFailureType.NETWORK, message = "无法连接 AI 服务商，请检查网络或 Base URL")
        val offline = map(failure, isOnline = false)
        val online = map(failure, isOnline = true)

        assertEquals(FailureKind.OFFLINE, offline.kind)
        assertEquals("手机当前没有网络", offline.title)
        assertTrue(offline.reason.contains("离线"))
        assertEquals(FailureAction.OPEN_NETWORK_SETTINGS, offline.action)
        assertEquals("打开网络设置", offline.actionLabel)

        assertEquals(FailureKind.AI_SERVICE_ERROR, online.kind)
        assertEquals("连不上 AI 服务商", online.title)
        assertTrue(online.reason.contains("Base URL"))
        assertEquals(FailureAction.RETRY, online.action)
        assertEquals("重试", online.actionLabel)

        assertNotEquals("离线与在线必须区分", offline.title, online.title)
        assertNotEquals(offline.kind, online.kind)
    }

    @Test
    fun `未知异常兜底为 AI 摘要生成失败，可重试并保留原始信息`() {
        val p = map(
            failure = null,
            throwable = IllegalStateException("boom"),
        )
        assertEquals(FailureKind.AI_SERVICE_ERROR, p.kind)
        assertEquals("AI 摘要生成失败", p.title)
        assertEquals(FailureAction.RETRY, p.action)
        assertEquals("重试", p.actionLabel)
        assertEquals("boom", p.detail)
        assertTrue(p.why.isNotBlank() && p.whatToDo.contains("重试"))
    }

    @Test
    fun `AI 调用失败不误归为学校服务端或校园网故障`() {
        val cases = listOf(
            map(AiFailure(AiFailureType.CONFIG, httpCode = 401, message = "HTTP 401")),
            map(AiFailure(AiFailureType.NETWORK, message = "无法连接 AI 服务商")),
            map(AiFailure(AiFailureType.RATE_LIMIT, httpCode = 429, message = "HTTP 429")),
            map(AiFailure(AiFailureType.SERVER, httpCode = 500, message = "HTTP 500")),
            map(AiFailure(AiFailureType.RESPONSE, message = "AI 返回格式无法解析")),
        )
        cases.forEach { p ->
            assertEquals(FailureKind.AI_SERVICE_ERROR, p.kind)
            assertFalse("不能归成学校服务端失败", p.title.contains("学校服务"))
            assertFalse("不能归成校园网问题", p.title.contains("校内服务"))
            assertFalse("原因里不能提校园网", p.reason.contains("校园网"))
            assertTrue("展开说明齐全", p.why.isNotBlank() && p.whatToDo.isNotBlank())
            assertNull(p.dataAsOf)
            assertFalse("AI 摘要不显示数据截至行", p.showDataAsOf)
        }
    }

    @Test
    fun `配置问题落到去 AI 设置回调，可重试问题落到重新生成回调，离线不接重试`() {
        var retried = 0
        var relogin = 0
        var settings = 0
        val config = map(AiFailure(AiFailureType.CONFIG, httpCode = 401, message = "HTTP 401"))
        val configCallback = failureActionCallback(config.action, { retried++ }, { relogin++ }, { settings++ })
        assertTrue(configCallback != null)
        configCallback!!.invoke()
        assertEquals(0, retried)
        assertEquals(0, relogin)
        assertEquals(1, settings)

        val rateLimited = map(AiFailure(AiFailureType.RATE_LIMIT, httpCode = 429, message = "HTTP 429"))
        val retryCallback = failureActionCallback(rateLimited.action, { retried++ }, { relogin++ }, { settings++ })
        assertTrue(retryCallback != null)
        retryCallback!!.invoke()
        assertEquals(1, retried)
        assertEquals(1, settings)

        val offline = map(AiFailure(AiFailureType.NETWORK, message = "无法连接"), isOnline = false)
        assertNull(
            "离线时由 FailureCard 打开网络设置，不应误触发重新生成",
            failureActionCallback(offline.action, { retried++ }, { relogin++ }, { settings++ }),
        )
        assertEquals(1, retried)
    }
}
