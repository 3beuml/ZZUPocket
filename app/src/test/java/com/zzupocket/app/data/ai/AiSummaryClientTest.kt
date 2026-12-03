package com.zzupocket.app.data.ai

import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import okio.Timeout
import org.junit.Assert.assertTrue
import org.junit.Test

/** 取消协程时必须同时取消底层 OkHttp Call，避免关闭弹层后请求仍在跑。 */
class AiSummaryClientTest {

    private val config = AiProviderConfig(apiKey = "test-key")

    @Test
    fun `取消协程会取消底层请求`() = runBlocking {
        val call = HangingCall()
        val client = AiSummaryClient(callFactory = Call.Factory { call })

        val job = launch {
            client.summarize(
                config = config,
                title = "标题",
                body = "正文",
                publisher = "发布者",
                publishedAt = "2026-12-01",
            )
        }
        withTimeout(5_000) { call.enqueued.await() }
        job.cancelAndJoin()

        assertTrue(call.canceled.get())
    }

    /** 只记录 enqueue，不产生响应；用于验证取消链路。 */
    private class HangingCall : Call {
        val enqueued = CompletableDeferred<Unit>()
        val canceled = AtomicBoolean(false)

        override fun request(): Request = Request.Builder()
            .url("https://api.deepseek.com/chat/completions")
            .build()

        override fun execute(): Response = throw UnsupportedOperationException("测试只用 enqueue")

        override fun enqueue(responseCallback: Callback) {
            enqueued.complete(Unit)
        }

        override fun cancel() {
            canceled.set(true)
        }

        override fun isCanceled(): Boolean = canceled.get()

        override fun isExecuted(): Boolean = false

        override fun timeout(): Timeout = Timeout.NONE

        override fun clone(): Call = this
    }
}
