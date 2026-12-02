package com.zzupocket.app.core

/**
 * 图书馆 WebView 会话抓取的**站点常量**。
 *
 * 界面要在 WebView 里注入 JS 读 sessionStorage、再从 CookieManager 取 cookie，
 * 所以这些串必须与 `data.lib.LibClient` 用的是同一份；放在 core 让 ui 不必
 * import data（`LibClient` 保留同名转发，既有调用点零改动）。
 *
 * ⚠️ 校外只有 80 端口可用（443 被校园网边界拒绝），network_security_config 已放行明文。
 */
const val LIB_BASE_URL = "http://order.lib.zzu.edu.cn"

/** WebView 会话捕获后从 CookieManager 取 cookie 用的地址（站点根，PHPSESSID 落在根路径） */
const val LIB_COOKIE_URL = "$LIB_BASE_URL/"

/** WebView 里读取会话 token：登录成功后 SPA 把它放在 sessionStorage */
const val LIB_TOKEN_JS =
    "(function(){try{return String(sessionStorage.getItem('token')||'')}catch(e){return ''}})()"
