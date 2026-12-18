package com.zzupocket.app.core

/**
 * 去掉 URL 里的 query / fragment / userinfo，只保留 `scheme://host/path`。
 *
 * 图书馆页会先向 CAS 换服务票据再 loadUrl，重定向地址的 query 里带着 ticket / service 等
 * 一次性敏感参数。这类地址既不该原样出现在失败卡里，也不该写进诊断日志——失败卡和日志
 * 共用本函数，避免两边口径不一致。拿不到 scheme/host 时退回「删掉 `?` / `#` 之后的部分」。
 */
fun sanitizeUrlForDisplay(raw: String?): String? {
    val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return runCatching {
        val uri = java.net.URI(value)
        val scheme = uri.scheme
        val host = uri.host
        if (scheme != null && host != null) {
            buildString {
                append(scheme).append("://").append(host)
                uri.rawPath?.let { append(it) }
            }
        } else {
            stripQueryAndFragment(value)
        }
    }.getOrElse { stripQueryAndFragment(value) }
}

private fun stripQueryAndFragment(value: String): String =
    value.substringBefore('#').substringBefore('?')
