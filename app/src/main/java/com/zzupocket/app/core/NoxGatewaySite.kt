package com.zzupocket.app.core

/**
 * 学校统一身份验证网关（零信任网关，nox）的**站点常量**。
 *
 * 与 `data.auth.NoxGatewayClient` 共用同一份：自动认证、诊断探测与
 * 「用浏览器完成校园网认证」的一键入口必须指向同一个门户地址——各写一份迟早改一处漏一处。
 * 放在 core 是因为 ui（[com.zzupocket.app.ui.components.FailureCard]）与 data.auth 都要用，
 * 而 ui 不应 import `data.auth`。
 */
object NoxGatewaySite {

    /** 网关门户主机名（`NoxGatewayClient` 判断 302 是否指向它时也用它） */
    const val HOST = "nox.zzu.edu.cn"

    /**
     * 认证门户入口（含 app_uuid 与回跳地址，2026-11-12 实测稳定；手动「立即认证」的兜底）。
     *
     * ⚠️ 一键浏览器认证必须打开**这个门户**，而不是 `https://jwxt.zzu.edu.cn/` 根地址：
     * 2026-12-18 真机实测教务根路径在浏览器里直接 404、不会跳到认证页（网关拦截发生在
     * 业务接口上，不是站点根路径）。真机验证暴露后已改到这里。
     */
    const val PORTAL_URL =
        "https://$HOST/portal.php?app_uuid=6e1c257b-1bf8-40ca-b66a-6c7e9fea0acf" +
            "&qaxtrustsso=true&redirect_url=https%3A%2F%2Fjwxt.zzu.edu.cn%2F"
}
