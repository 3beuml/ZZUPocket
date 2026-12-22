package com.zzupocket.app.data.auth

import com.zzupocket.app.core.AppError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * 一卡通令牌「被拒就换一张重试一次」的行为。
 *
 * 钉住四件事：被拒（401/403）才重试、只重试一次、换了还被拒才要求重新登录、
 * 其它错误和取消都不多管闲事。
 */
class TokenRetryTest {

    private val rejected = AppError.Server(401, "电量查询失败（HTTP 401）")
    private val forbidden = AppError.Server(403, "电量查询失败（HTTP 403）")
    private val relogin = AppError.ReLoginRequired("一卡通会话已过期，请重新登录")

    private val isRejected = { e: AppError.Server -> e.code == 401 || e.code == 403 }

    /** 一次调用用到的令牌（按先后） */
    private val used = mutableListOf<String>()
    private var invalidated = 0

    private val tokens = ArrayDeque(listOf("stale", "fresh", "unused"))

    private suspend fun run(failFor: Set<String>): String = withTokenRetry(
        token = { tokens.removeFirst() },
        invalidate = { invalidated++ },
        isRejected = isRejected,
        onExhausted = { relogin },
        request = { token ->
            used += token
            if (token in failFor) throw rejected
            "ok"
        },
    )

    @Test
    fun `令牌被拒就作废缓存 换一张重试一次`() = runTest {
        assertEquals("ok", run(failFor = setOf("stale")))

        assertEquals(listOf("stale", "fresh"), used)
        assertEquals("被拒的那张必须作废，否则下一次取出来的还是它", 1, invalidated)
    }

    @Test
    fun `403 和 401 一样算被拒`() = runTest {
        val result = withTokenRetry(
            token = { tokens.removeFirst() },
            invalidate = { invalidated++ },
            isRejected = isRejected,
            onExhausted = { relogin },
            request = { token ->
                used += token
                if (token == "stale") throw forbidden
                "ok"
            },
        )
        assertEquals("ok", result)
        assertEquals(1, invalidated)
    }

    @Test
    fun `只重试一次 换了新令牌还被拒就要求重新登录`() = runTest {
        try {
            run(failFor = setOf("stale", "fresh"))
            fail("应当抛出需要重新登录")
        } catch (e: AppError.ReLoginRequired) {
            assertEquals("一卡通会话已过期，请重新登录", e.message)
        }
        assertEquals(listOf("stale", "fresh"), used)
        assertEquals("不能无限换令牌", 1, invalidated)
    }

    @Test
    fun `不是令牌被拒的错误原样抛出 不重试也不作废`() = runTest {
        try {
            withTokenRetry(
                token = { tokens.removeFirst() },
                invalidate = { invalidated++ },
                isRejected = isRejected,
                onExhausted = { relogin },
                request = { token ->
                    used += token
                    throw AppError.Server(500, "电量查询失败（HTTP 500）")
                },
            )
            fail("应当原样抛出 500")
        } catch (e: AppError.Server) {
            assertEquals(500, e.code)
        }
        assertEquals(listOf("stale"), used)
        assertEquals(0, invalidated)
    }

    @Test
    fun `重试那次遇到的其它错误也原样抛出`() = runTest {
        try {
            withTokenRetry(
                token = { tokens.removeFirst() },
                invalidate = { invalidated++ },
                isRejected = isRejected,
                onExhausted = { relogin },
                request = { token ->
                    used += token
                    throw if (token == "stale") rejected else AppError.Server(500, "HTTP 500")
                },
            )
            fail("应当抛出 500")
        } catch (e: AppError.Server) {
            assertEquals(500, e.code)
        }
    }

    @Test
    fun `取消不会被当成令牌被拒`() = runTest {
        try {
            withTokenRetry<String>(
                token = { tokens.removeFirst() },
                invalidate = { invalidated++ },
                isRejected = isRejected,
                onExhausted = { relogin },
                request = { token ->
                    used += token
                    throw CancellationException("页面已离开")
                },
            )
            fail("取消应当原样上抛")
        } catch (e: CancellationException) {
            assertEquals("页面已离开", e.message)
        }
        assertEquals(listOf("stale"), used)
        assertEquals(0, invalidated)
    }
}
