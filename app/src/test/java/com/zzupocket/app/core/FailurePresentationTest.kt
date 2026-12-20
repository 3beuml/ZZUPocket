package com.zzupocket.app.core

import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「失败可解释」核心契约的文案测试。
 *
 * 验收口径（调研报告 04 §①）：断网 / 令牌过期 / 未连校园网 / 网关拦截 / 后端 500
 * 五种情况，用户看到的标题与原因必须**两两不同**，并且每种都给出可执行动作
 * （点得动的那种：重试 / 去登录 / 浏览器认证 / 网络设置）。
 */
class FailurePresentationTest {

    private val cachedAt = 1_766_000_000_000L

    // ── 五种验收场景 ────────────────────────────────────────────────

    @Test
    fun `断网 —— 标题原因动作都指向恢复网络`() {
        val p = AppError.Network("无法连接教务系统，请检查网络")
            .toFailurePresentation(dataAsOf = cachedAt, isOnline = false)

        assertEquals(FailureKind.OFFLINE, p.kind)
        assertEquals("手机当前没有网络", p.title)
        assertTrue("原因要说清是离线", p.reason.contains("离线"))
        assertEquals(FailureAction.OPEN_NETWORK_SETTINGS, p.action)
        assertEquals("打开网络设置", p.actionLabel)
        assertEquals(cachedAt, p.dataAsOf)
        assertTrue(p.why.isNotBlank())
        assertTrue("下一步要能指导打开网络后重试", p.whatToDo.contains("刷新") || p.whatToDo.contains("重试"))
    }

    @Test
    fun `未连校园网 —— 有网但连不上校内服务`() {
        val p = AppError.Network("无法连接教务系统，请检查网络")
            .toFailurePresentation(dataAsOf = cachedAt, isOnline = true)

        assertEquals(FailureKind.CAMPUS_NETWORK_REQUIRED, p.kind)
        assertEquals("当前网络访问不到校内服务", p.title)
        assertTrue("原因要提到校园网", p.reason.contains("校园网"))
        assertEquals(FailureAction.OPEN_WIFI_SETTINGS, p.action)
        assertEquals("打开 Wi-Fi 设置", p.actionLabel)
        assertTrue("下一步要能指导切到校园网/VPN 后重试", p.whatToDo.contains("校园网") && p.whatToDo.contains("重试"))
    }

    @Test
    fun `令牌过期 —— 动作是重新登录`() {
        val p = AppError.ReLoginRequired().toFailurePresentation(dataAsOf = cachedAt)

        assertEquals(FailureKind.RELOGIN_REQUIRED, p.kind)
        assertEquals("登录已过期，需要重新登录", p.title)
        assertTrue(p.reason.contains("登录"))
        assertEquals(FailureAction.RELOGIN, p.action)
        assertEquals("重新登录", p.actionLabel)
        assertTrue(p.whatToDo.contains("登录"))
    }

    @Test
    fun `未登录与登录过期文案不同 —— 未登录说还没有登录、动作是去登录`() {
        val expired = AppError.ReLoginRequired().toFailurePresentation(dataAsOf = cachedAt)
        val notLoggedIn = AppError.ReLoginRequired("还没登录，请先登录", notLoggedIn = true)
            .toFailurePresentation(dataAsOf = cachedAt)

        assertEquals(FailureKind.RELOGIN_REQUIRED, notLoggedIn.kind)
        assertEquals("还没有登录", notLoggedIn.title)
        assertTrue("原因要说明从未登录，而不是令牌过期", notLoggedIn.reason.contains("还没有登录"))
        assertEquals(FailureAction.RELOGIN, notLoggedIn.action)
        assertEquals("去登录", notLoggedIn.actionLabel)
        assertEquals(cachedAt, notLoggedIn.dataAsOf)
        assertTrue("下一步应引导去登录而不是重新登录", notLoggedIn.whatToDo.contains("去登录"))
        assertTrue("要有展开解释", notLoggedIn.why.isNotBlank())

        assertNotEquals("标题必须和「登录过期」不同", expired.title, notLoggedIn.title)
        assertNotEquals("原因必须和「登录过期」不同", expired.reason, notLoggedIn.reason)
        assertNotEquals("动作文案必须和「登录过期」不同", expired.actionLabel, notLoggedIn.actionLabel)
        assertEquals("动作类型都是去登录页", expired.action, notLoggedIn.action)
    }

    @Test
    fun `未登录但上下文明确（研究生系统）时保留上下文原因`() {
        val p = AppError.ReLoginRequired("研究生教务未登录，请先完成账号登录", notLoggedIn = true)
            .toFailurePresentation()
        assertEquals("还没有登录", p.title)
        assertEquals("去登录", p.actionLabel)
        assertEquals("研究生教务未登录，请先完成账号登录", p.reason)
    }

    @Test
    fun `默认的重新登录仍按登录过期处理`() {
        assertFalse("不显式标记即为登录过期", AppError.ReLoginRequired().notLoggedIn)
    }

    @Test
    fun `网关拦截 —— 一键入口用系统浏览器完成校园网认证`() {
        val p = AppError.ZeroTrustAuthRequired("拦截").toFailurePresentation(dataAsOf = cachedAt)

        assertEquals(FailureKind.GATEWAY_AUTH_REQUIRED, p.kind)
        assertEquals("校园网安全网关要求重新认证", p.title)
        assertEquals(FailureAction.OPEN_GATEWAY_AUTH, p.action)
        assertEquals("用浏览器完成校园网认证", p.actionLabel)
        assertTrue("原因要说明教务令牌没失效、重登教务没用", p.reason.contains("教务"))
        assertTrue("下一步要说清浏览器完成后回来刷新", p.whatToDo.contains("浏览器"))
        assertTrue("下一步要说明打开的是统一身份验证页面", p.whatToDo.contains("统一身份验证"))
        assertFalse("不能再让用户去打开会 404 的教务根地址", p.whatToDo.contains("打开教务系统"))
        assertTrue(
            "门户打不开时要给 App 内认证网页的兜底路径",
            p.whatToDo.contains("网关认证") && p.whatToDo.contains("在 app 内打开认证网页"),
        )
    }

    @Test
    fun `后端 500 —— 学校服务暂时出错，动作是稍后重试`() {
        val p = AppError.Server(500, "教务返回 HTTP 500（课表）").toFailurePresentation(dataAsOf = cachedAt)

        assertEquals(FailureKind.SERVER_ERROR, p.kind)
        assertEquals("学校服务暂时出错（HTTP 500）", p.title)
        assertTrue("原因要说不是用户的网络或账号问题", p.reason.contains("不是你的网络或账号问题"))
        assertEquals(FailureAction.RETRY, p.action)
        assertEquals("稍后重试", p.actionLabel)
        assertTrue(p.whatToDo.contains("重试"))
    }

    @Test
    fun `五种验收场景的标题与原因两两不同`() {
        val five = listOf(
            AppError.Network("n").toFailurePresentation(isOnline = false),
            AppError.ReLoginRequired().toFailurePresentation(),
            AppError.Network("n").toFailurePresentation(isOnline = true),
            AppError.ZeroTrustAuthRequired("z").toFailurePresentation(),
            AppError.Server(500, "boom").toFailurePresentation(),
        )
        assertEquals("五种场景必须是五个不同大类", 5, five.map { it.kind }.distinct().size)
        assertEquals("标题必须两两不同", 5, five.map { it.title }.distinct().size)
        assertEquals("原因必须两两不同", 5, five.map { it.reason }.distinct().size)
        five.forEach { p ->
            assertTrue("${p.kind} 必须给出可执行动作", p.action != FailureAction.NONE && p.actionLabel.isNotBlank())
            assertTrue("${p.kind} 必须有展开解释", p.why.isNotBlank() && p.whatToDo.isNotBlank())
        }
    }

    // ── 网络类失败的细分 ─────────────────────────────────────────────

    @Test
    fun `协程超时按网络类失败处理`() {
        val timeout = runCatching {
            kotlinx.coroutines.runBlocking {
                kotlinx.coroutines.withTimeout(1L) { kotlinx.coroutines.delay(50L) }
            }
        }.exceptionOrNull()
        assertTrue(timeout is kotlinx.coroutines.TimeoutCancellationException)

        val offline = timeout!!.toFailurePresentation(isOnline = false)
        assertEquals(FailureKind.OFFLINE, offline.kind)
        val online = timeout.toFailurePresentation(isOnline = true)
        assertEquals(FailureKind.CAMPUS_NETWORK_REQUIRED, online.kind)
    }

    @Test
    fun `未包装的 IO 异常也按网络类失败处理`() {
        val p = IOException("connect timed out").toFailurePresentation(isOnline = true)
        assertEquals(FailureKind.CAMPUS_NETWORK_REQUIRED, p.kind)
        assertNotEquals("不能被归成未知错误", FailureKind.UNKNOWN, p.kind)
    }

    @Test
    fun `普通运行时异常归为未知，并保留原始信息供反馈`() {
        val p = IllegalStateException("boom").toFailurePresentation(dataAsOf = cachedAt)
        assertEquals(FailureKind.UNKNOWN, p.kind)
        assertEquals(FailureAction.RETRY, p.action)
        assertEquals("boom", p.detail)
        assertEquals(cachedAt, p.dataAsOf)
    }

    // ── 其它类型 ────────────────────────────────────────────────────

    @Test
    fun `重新登录的上下文文案保留 —— 例如图书馆要打开图书馆页`() {
        val msg = "图书馆会话已失效：打开图书馆页（会自动登录一次）后再回来查记录"
        val p = AppError.ReLoginRequired(msg).toFailurePresentation()
        assertEquals(FailureKind.RELOGIN_REQUIRED, p.kind)
        assertEquals(msg, p.reason)
    }

    @Test
    fun `网关已有凭据时动作是浏览器认证，没存过凭据时先引导重新登录`() {
        val withCreds = AppError.ZeroTrustAuthRequired("x", needsAppLogin = false).toFailurePresentation()
        val noCreds = AppError.ZeroTrustAuthRequired("x", needsAppLogin = true).toFailurePresentation()

        // 有凭据但自动认证失败（验证码/设备绑定等）→ 一键用浏览器认证
        assertEquals(FailureAction.OPEN_GATEWAY_AUTH, withCreds.action)
        assertEquals("用浏览器完成校园网认证", withCreds.actionLabel)
        assertTrue(withCreds.whatToDo.contains("浏览器"))

        // 没存过凭据 → 先在 App 里重新登录一次，App 记住凭据后能自动续期
        assertEquals(FailureKind.GATEWAY_AUTH_REQUIRED, noCreds.kind)
        assertEquals(FailureAction.RELOGIN, noCreds.action)
        assertTrue(noCreds.actionLabel.contains("重新登录"))
        assertTrue(noCreds.whatToDo.contains("登录"))
        assertFalse(
            "该分支只有「重新登录」按钮，文案不能引导用户去找不存在的浏览器入口",
            noCreds.whatToDo.contains("浏览器") || noCreds.whatToDo.contains("在 app 内打开认证网页"),
        )
        assertNotEquals(withCreds.reason, noCreds.reason)
    }

    @Test
    fun `4xx 拒绝保留具体原因，不伪装成服务端崩溃`() {
        val msg = "你的账号在本科教务里没有课表权限（课表 · HTTP 403）"
        val p = AppError.Server(403, msg).toFailurePresentation()
        assertEquals(FailureKind.SERVER_ERROR, p.kind)
        assertEquals("学校服务拒绝了这次请求（HTTP 403）", p.title)
        assertEquals(msg, p.reason)
        assertTrue("权限类拒绝要说明重登教务通常没用", p.whatToDo.contains("重新登录本科教务通常没用"))
    }

    @Test
    fun `4xx 的技术性原始信息不直接当一句话原因，只放技术细节`() {
        val raw = "一卡通换取令牌失败（HTTP 400，路径 /server/auth/getToken）"
        val p = AppError.Server(400, raw).toFailurePresentation(dataAsOf = cachedAt)
        assertEquals(FailureKind.SERVER_ERROR, p.kind)
        assertEquals("学校服务拒绝了这次请求（HTTP 400）", p.title)
        assertFalse("原因不能带内部路径/技术句式", p.reason.contains("路径") || p.reason.contains("/server/"))
        assertTrue("原因要是人话", p.reason.contains("账号权限或接口调整"))
        assertEquals("原始信息保留在技术细节供反馈", raw, p.detail)
        assertEquals(FailureAction.RETRY, p.action)
    }

    @Test
    fun `业务码错误保留服务端说明`() {
        val p = AppError.Server(1001, "教务课表失败：学期不存在").toFailurePresentation()
        assertEquals(FailureKind.SERVER_ERROR, p.kind)
        assertEquals("学校服务返回了错误（代码 1001）", p.title)
        assertEquals("教务课表失败：学期不存在", p.reason)
        assertEquals(FailureAction.RETRY, p.action)
    }

    @Test
    fun `解析失败保留原始信息在 detail 里，原因说人话`() {
        val p = AppError.Parse("教室查询响应缺少 data").toFailurePresentation(dataAsOf = cachedAt)
        assertEquals(FailureKind.PARSE_ERROR, p.kind)
        assertEquals("学校接口返回了看不懂的数据", p.title)
        assertEquals("教室查询响应缺少 data", p.detail)
        assertFalse("原因里不直接糊技术字段", p.reason.contains("缺少 data"))
        assertEquals("重试", p.actionLabel)
    }

    @Test
    fun `学校按业务规则拒绝时 原样转述学校给的原因`() {
        // 真实场景：电量接口回 success=false（没绑定房间、房间号不存在…）。
        // 以前被当成「看不懂的数据」，用户以为是 App 坏了，其实学校已经把原因写清楚了
        val e = AppError.Business("学校没有返回电量：该房间未绑定")
        val p = e.toFailurePresentation(dataAsOf = cachedAt)
        assertEquals(FailureKind.SERVER_ERROR, p.kind)
        assertEquals("学校系统没有完成这次查询", p.title)
        assertEquals("学校没有返回电量：该房间未绑定", p.reason)
        assertEquals("重试和重新登录都不该被说成解决办法", false, p.action == FailureAction.RELOGIN)
        assertFalse("不能说成接口改版", p.title.contains("看不懂"))
        assertFalse("不能说成学校出错", p.title.contains("出错"))
        assertEquals("学校没有返回电量：该房间未绑定", e.toUserMessage())

        val blank = AppError.Business("").toFailurePresentation()
        assertEquals("学校没有说明原因。", blank.reason)
    }

    @Test
    fun `账号密码错误与短信验证不提供独立按钮，动作就在登录表单里`() {
        val bad = AppError.BadCredentials().toFailurePresentation()
        assertEquals(FailureKind.BAD_CREDENTIALS, bad.kind)
        assertEquals(FailureAction.NONE, bad.action)
        assertTrue(bad.whatToDo.contains("重新输入"))

        val mfa = AppError.MfaRequired("s", "g", "u").toFailurePresentation()
        assertEquals(FailureKind.MFA_REQUIRED, mfa.kind)
        assertEquals(FailureAction.NONE, mfa.action)
        assertTrue(mfa.whatToDo.contains("验证码"))
    }

    // ── 数据截至时间 ─────────────────────────────────────────────────

    @Test
    fun `数据截至时间 —— 没有缓存时如实说明`() {
        assertEquals("当前没有缓存数据", dataAsOfLabel(null))
    }

    @Test
    fun `数据截至时间 —— 当天只给时分`() {
        val zone = ZoneId.of("Asia/Shanghai")
        val now = LocalDateTime.of(2026, 12, 18, 16, 30).atZone(zone).toInstant().toEpochMilli()
        val at = LocalDateTime.of(2026, 12, 18, 9, 5).atZone(zone).toInstant().toEpochMilli()
        assertEquals("数据截至 09:05", dataAsOfLabel(at, now, zone))
    }

    @Test
    fun `数据截至时间 —— 昨天与更早日期带上日期`() {
        val zone = ZoneId.of("Asia/Shanghai")
        val now = LocalDateTime.of(2026, 12, 18, 16, 30).atZone(zone).toInstant().toEpochMilli()
        val yesterday = LocalDateTime.of(2026, 12, 17, 22, 10).atZone(zone).toInstant().toEpochMilli()
        val earlier = LocalDateTime.of(2026, 12, 15, 8, 0).atZone(zone).toInstant().toEpochMilli()
        val lastYear = LocalDateTime.of(2025, 12, 31, 23, 59).atZone(zone).toInstant().toEpochMilli()

        assertEquals("数据截至 昨天 22:10", dataAsOfLabel(yesterday, now, zone))
        assertEquals("数据截至 12月15日 08:00", dataAsOfLabel(earlier, now, zone))
        assertEquals("数据截至 2025年12月31日 23:59", dataAsOfLabel(lastYear, now, zone))
    }

    @Test
    fun `数据截至时间随调用方传入，不被文案生成覆盖`() {
        val p = AppError.ZeroTrustAuthRequired("x").toFailurePresentation(dataAsOf = null)
        assertNull(p.dataAsOf)
        assertEquals("当前没有缓存数据", dataAsOfLabel(p.dataAsOf))
    }
}
