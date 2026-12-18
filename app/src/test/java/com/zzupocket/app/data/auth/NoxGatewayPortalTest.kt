package com.zzupocket.app.data.auth

import com.zzupocket.app.core.NoxGatewaySite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「用浏览器完成校园网认证」的落地地址回归测试。
 *
 * 2026-12-18 真机验证发现：一键入口曾指向 `https://jwxt.zzu.edu.cn/` 根地址，
 * 真机浏览器打开直接 404、不会跳认证门户（网关拦截发生在业务接口上）。
 * 正确入口是网关门户；它必须与自动认证/内嵌认证网页用的是**同一个**地址。
 */
class NoxGatewayPortalTest {

    @Test
    fun `一键浏览器认证与网关自动认证共用同一个门户地址`() {
        assertEquals("一键入口与自动认证必须同源", NoxGatewaySite.PORTAL_URL, NoxGatewayClient.DEFAULT_PORTAL_URL)
        assertEquals(NoxGatewaySite.HOST, NoxGatewayClient.HOST)
    }

    @Test
    fun `一键入口是网关门户而不是教务根地址`() {
        val portal = NoxGatewayClient.DEFAULT_PORTAL_URL
        assertTrue(
            "应是 nox 门户的 portal.php，实际：$portal",
            portal.startsWith("https://${NoxGatewaySite.HOST}/portal.php?"),
        )
        assertTrue("门户地址要带 app_uuid", portal.contains("app_uuid="))
        assertTrue("门户地址要带回跳地址", portal.contains("redirect_url="))
        assertTrue(
            "不能是教务根地址（真机实测 404）",
            !portal.startsWith("https://jwxt.zzu.edu.cn/"),
        )
    }
}
