package com.zzupocket.app.data.auth

import com.zzupocket.app.core.AppError

/**
 * 用令牌发一次请求；被拒就作废缓存、换一张新的**只重试一次**。
 *
 * 和存储、网络解耦（全是传入的函数），所以能在纯 JVM 单测里钉住行为。
 *
 * @param token 取一张可用的令牌（先查缓存，没有再换新的）
 * @param invalidate 作废缓存。被拒的那张按本地计时可能还没"到期"，不作废的话下一次还是它
 * @param isRejected 学校说"这张令牌不行"的判定（一卡通是 HTTP 401 / 403）
 * @param onExhausted 换了新令牌还是被拒时抛出的错误 —— 这才是真的需要重新登录
 */
internal suspend fun <T> withTokenRetry(
    token: suspend () -> String,
    invalidate: () -> Unit,
    isRejected: (AppError.Server) -> Boolean,
    onExhausted: () -> AppError,
    request: suspend (String) -> T,
): T {
    try {
        return request(token())
    } catch (e: AppError.Server) {
        if (!isRejected(e)) throw e
    }
    invalidate()
    return try {
        request(token())
    } catch (e: AppError.Server) {
        throw if (isRejected(e)) onExhausted() else e
    }
}
