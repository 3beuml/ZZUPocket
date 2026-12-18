package com.zzupocket.app.ui.news

import com.zzupocket.app.core.AppError
import com.zzupocket.app.core.FailureAction
import com.zzupocket.app.core.FailureKind
import com.zzupocket.app.domain.news.NewsRefreshFailure
import com.zzupocket.app.ui.components.failureActionCallback
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 资讯雷达类型化失败 → FailurePresentation 的映射：
 * 全失败（在线/离线、有无缓存）、没有读到资讯、部分栏目失败，以及重试动作的回调路由。
 */
class NewsFailureMappingTest {

    private val cachedAt = 1_766_000_000_000L
    private val sections = listOf("通知公告", "要闻速递", "教学科研", "基层动态", "学术预告")

    private fun networkCause() = AppError.Network("无法连接通知公告页面，请检查网络后重试", IOException("timeout"))

    @Test
    fun `全失败且无缓存在线 —— 资讯站不是校园网专属，用中性文案加重试而不是甩锅校内服务`() {
        val ui = newsFailureUi(
            failure = NewsRefreshFailure.AllFailed(sections, networkCause()),
            hasCache = false,
            dataAsOf = null,
            isOnline = true,
        )
        val p = ui.presentation
        assertEquals(FailureKind.UNKNOWN, p.kind)
        assertEquals("暂时访问不到学校资讯站点", p.title)
        assertTrue("原因要说清是资讯站点连不上", p.reason.contains("资讯站点") || p.reason.contains("资讯栏目"))
        assertFalse("资讯源公网可达，不能误诊成访问不到校内服务", p.title.contains("校内服务"))
        assertFalse("原因里不能说是校园网问题", p.reason.contains("校园网") || p.reason.contains("校内服务"))
        assertEquals("在线时主动作应是重试，而不是切 Wi-Fi", FailureAction.RETRY, p.action)
        assertEquals("重试", p.actionLabel)
        assertTrue("要建议检查网络或稍后再试", p.whatToDo.contains("重试") && p.whatToDo.contains("稍后"))
        assertNull("没有缓存时不能编造数据截至时间", p.dataAsOf)
        assertFalse("无缓存整页失败用醒目红底", ui.subtle)
        assertTrue("note 要列出没读到的栏目", p.note.orEmpty().contains("通知公告") && p.note.orEmpty().contains("学术预告"))
        assertTrue("展开说明齐全", p.why.isNotBlank() && p.whatToDo.isNotBlank())
    }

    @Test
    fun `全失败且无缓存离线 —— 归因为手机没网，动作打开网络设置`() {
        val online = newsFailureUi(NewsRefreshFailure.AllFailed(sections, networkCause()), false, null, true)
        val offline = newsFailureUi(NewsRefreshFailure.AllFailed(sections, networkCause()), false, null, false)

        assertEquals(FailureKind.OFFLINE, offline.presentation.kind)
        assertEquals("手机当前没有网络", offline.presentation.title)
        assertEquals(FailureAction.OPEN_NETWORK_SETTINGS, offline.presentation.action)
        assertEquals("打开网络设置", offline.presentation.actionLabel)
        assertNotEquals("离线与在线必须给出不同标题", online.presentation.title, offline.presentation.title)
        assertNotEquals("离线与在线必须给出不同原因", online.presentation.reason, offline.presentation.reason)
        assertEquals("在线时是重试，不跳网络设置", FailureAction.RETRY, online.presentation.action)
        assertEquals("离线时才引导打开网络设置", FailureAction.OPEN_NETWORK_SETTINGS, offline.presentation.action)
    }

    @Test
    fun `全失败但有缓存 —— 保留数据截至并改用灰底，服务端错误仍可重试`() {
        val ui = newsFailureUi(
            failure = NewsRefreshFailure.AllFailed(
                failedSections = sections,
                cause = AppError.Server(500, "通知公告页面加载失败（HTTP 500）"),
            ),
            hasCache = true,
            dataAsOf = cachedAt,
            isOnline = true,
        )
        val p = ui.presentation
        assertEquals(FailureKind.SERVER_ERROR, p.kind)
        assertEquals("学校服务暂时出错（HTTP 500）", p.title)
        assertTrue(p.reason.contains("不是你的网络或账号问题"))
        assertEquals(FailureAction.RETRY, p.action)
        assertEquals("稍后重试", p.actionLabel)
        assertEquals("有缓存时数据截至取 lastUpdated", cachedAt, p.dataAsOf)
        assertTrue("有旧资讯可看时用灰底提示，不吓人", ui.subtle)
        assertTrue("保留服务端原始说明在展开区", p.detail.orEmpty().contains("HTTP 500"))
    }

    @Test
    fun `全失败但原因是页面内容为空 —— 按没有读到资讯解释，不误报成断网`() {
        val ui = newsFailureUi(
            failure = NewsRefreshFailure.AllFailed(sections, AppError.Parse("通知公告页面内容为空")),
            hasCache = false,
            dataAsOf = null,
            isOnline = true,
        )
        val p = ui.presentation
        assertEquals(FailureKind.PARSE_ERROR, p.kind)
        assertEquals("没有读到资讯", p.title)
        assertTrue("原因说明不是网络问题", p.reason.contains("不是你的网络问题"))
        assertEquals(FailureAction.RETRY, p.action)
        assertEquals("重试", p.actionLabel)
        assertTrue("原始解析信息保留在展开区", p.detail.orEmpty().contains("页面内容为空"))
        assertTrue(p.note.orEmpty().contains("通知公告"))
    }

    @Test
    fun `栏目可访问但全为空 —— 解析类失败，可重试，保留缓存时间并说明哪些栏目为空`() {
        val ui = newsFailureUi(
            failure = NewsRefreshFailure.NoContent(
                failedSections = emptyList(),
                blankSections = listOf("通知公告", "要闻速递"),
            ),
            hasCache = true,
            dataAsOf = cachedAt,
            isOnline = true,
        )
        val p = ui.presentation
        assertEquals(FailureKind.PARSE_ERROR, p.kind)
        assertEquals("没有读到资讯", p.title)
        assertTrue("原因是没解析到内容", p.reason.contains("没有返回可阅读的内容"))
        assertEquals(FailureAction.RETRY, p.action)
        assertEquals("重试", p.actionLabel)
        assertEquals(cachedAt, p.dataAsOf)
        assertTrue("有旧缓存时用灰底", ui.subtle)
        assertTrue("note 说明为空栏目", p.note.orEmpty().contains("通知公告") && p.note.orEmpty().contains("要闻速递"))
        assertTrue(p.why.isNotBlank() && p.whatToDo.contains("重试"))
    }

    @Test
    fun `部分栏目失败 —— 灰底信息卡只列未更新栏目，动作可重试，数据截至取缓存时间`() {
        val ui = newsFailureUi(
            failure = NewsRefreshFailure.Partial(
                failedSections = listOf("教学科研", "基层动态"),
                cause = AppError.Server(503, "教学科研页面加载失败（HTTP 503）"),
            ),
            hasCache = true,
            dataAsOf = cachedAt,
            isOnline = true,
        )
        val p = ui.presentation
        assertEquals(FailureKind.PARTIAL_REFRESH, p.kind)
        assertEquals("部分栏目暂未更新", p.title)
        assertTrue(p.reason.contains("教学科研") && p.reason.contains("基层动态"))
        assertTrue("要说明其余栏目已更新", p.reason.contains("其余栏目已更新"))
        assertEquals(FailureAction.RETRY, p.action)
        assertEquals("重试", p.actionLabel)
        assertEquals(cachedAt, p.dataAsOf)
        assertTrue("部分失败不阻断阅读，用灰底", ui.subtle)
        assertTrue("展开区保留失败栏目原因", p.detail.orEmpty().contains("HTTP 503"))
        assertTrue(p.why.contains("多个") && p.whatToDo.contains("重试"))
    }

    @Test
    fun `部分栏目失败与全失败的标题原因不同，且部分失败永远不显示数据截至为空`() {
        val partial = newsFailureUi(
            NewsRefreshFailure.Partial(listOf("教学科研"), networkCause()),
            hasCache = true,
            dataAsOf = cachedAt,
            isOnline = true,
        ).presentation
        val full = newsFailureUi(
            NewsRefreshFailure.AllFailed(sections, networkCause()),
            hasCache = true,
            dataAsOf = cachedAt,
            isOnline = true,
        ).presentation

        assertNotEquals(partial.title, full.title)
        assertNotEquals(partial.reason, full.reason)
        assertNotEquals(partial.kind, full.kind)
        assertEquals(cachedAt, partial.dataAsOf)
        assertEquals(cachedAt, full.dataAsOf)
    }

    @Test
    fun `重试动作能找到刷新回调，系统级动作不由重试回调接管`() {
        val partial = newsFailureUi(
            NewsRefreshFailure.Partial(listOf("教学科研"), networkCause()),
            hasCache = true,
            dataAsOf = cachedAt,
            isOnline = true,
        ).presentation
        var retried = 0
        var relogin = 0
        var aiSettings = 0
        val callback = failureActionCallback(
            action = partial.action,
            onRetry = { retried++ },
            onRelogin = { relogin++ },
            onOpenAiSettings = { aiSettings++ },
        )
        assertTrue("RETRY 必须落到 onRetry 回调", callback != null)
        callback!!.invoke()
        assertEquals(1, retried)
        assertEquals(0, relogin)
        assertEquals(0, aiSettings)

        val offline = newsFailureUi(
            NewsRefreshFailure.AllFailed(sections, networkCause()),
            hasCache = false,
            dataAsOf = null,
            isOnline = false,
        ).presentation
        assertNull(
            "打开网络设置由 FailureCard 用 Context 落地，不能被误接到重试回调",
            failureActionCallback(offline.action, { retried++ }, { relogin++ }, null),
        )
        assertEquals(1, retried)
    }

    @Test
    fun `未知异常导致全失败时给出资讯加载失败，重试且保留原始信息`() {
        val ui = newsFailureUi(
            failure = NewsRefreshFailure.AllFailed(sections, IllegalStateException("parser boom")),
            hasCache = false,
            dataAsOf = null,
            isOnline = true,
        )
        val p = ui.presentation
        assertEquals(FailureKind.UNKNOWN, p.kind)
        assertEquals("资讯加载失败", p.title)
        assertEquals(FailureAction.RETRY, p.action)
        assertTrue(p.reason.contains("不是你的账号问题"))
        assertTrue("原始信息放进 detail 供反馈", p.detail.orEmpty().contains("parser boom"))
        assertTrue(p.note.orEmpty().contains("通知公告"))
    }
}
