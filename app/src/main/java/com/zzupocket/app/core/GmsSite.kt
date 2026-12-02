package com.zzupocket.app.core

/**
 * 研究生教务（gmsstu）的**站点常量**。
 *
 * 界面要在 WebView 里登录研究生系统、之后从 CookieManager 按站点取会话 Cookie，
 * 所以主机名与取 Cookie 的地址必须与 `data.gms.GmsScheduleSource` 用的是同一份。
 * 放在 core 让 ui 不必 import data（`GmsScheduleSource` 保留同名转发，
 * 既有调用点零改动）。与 `LibSite.kt` 同一思路。
 */

/** 研究生系统主机名 */
const val GMS_HOST = "gmsstu.zzu.edu.cn"

/**
 * WebView 登录后从 CookieManager 取会话的 URL。
 *
 * 会话 Cookie `cn_com_southsoft_gmis_stu` 的 `Path=/stu`，用根路径
 * `https://gmsstu.zzu.edu.cn` 取不到（2026-10-18 实测）。
 */
const val GMS_COOKIE_URL = "https://$GMS_HOST/stu/"
