package com.zzupocket.app.data.ai

import com.zzupocket.app.domain.ai.AiFailureType
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Timeout
import org.junit.Assert.assertEquals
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

    @Test
    fun `成功响应解析内容并关闭响应体`() = runBlocking {
        val body = TrackingResponseBody(
            """{"choices":[{"message":{"role":"assistant","content":"摘要内容"}}]}""",
        )
        val client = AiSummaryClient(
            callFactory = ImmediateCallFactory(code = 200, body = body),
        )

        val result = client.summarize(
            config = config,
            title = "标题",
            body = "正文",
            publisher = "发布者",
            publishedAt = "2026-12-01",
        )

        assertEquals("摘要内容", result)
        assertTrue(body.closed.get())
    }

    @Test
    fun `非 2xx 响应映射错误并关闭响应体`() = runBlocking {
        val body = TrackingResponseBody("""{"error":{"message":"slow down"}}""")
        val client = AiSummaryClient(
            callFactory = ImmediateCallFactory(code = 429, body = body),
        )

        val error = runCatching {
            client.summarize(
                config = config,
                title = "标题",
                body = "正文",
                publisher = "发布者",
                publishedAt = "2026-12-01",
            )
        }.exceptionOrNull()

        assertTrue(error is AiException)
        assertTrue(error.orEmptyMessage().contains("请求过于频繁"))
        assertTrue(error.orEmptyMessage().contains("slow down"))
        assertTrue(body.closed.get())
    }

    @Test
    fun `429 响应标记为限流失败并带上 HTTP 状态码`() = runBlocking {
        val body = TrackingResponseBody("""{"error":{"message":"slow down"}}""")
        val client = AiSummaryClient(
            callFactory = ImmediateCallFactory(code = 429, body = body),
        )

        val error = failureOf(client)

        assertEquals(AiFailureType.RATE_LIMIT, error.aiFailure.type)
        assertEquals(429, error.aiFailure.httpCode)
    }

    @Test
    fun `401 响应标记为配置失败`() = runBlocking {
        val body = TrackingResponseBody("""{"error":{"message":"bad key"}}""")
        val client = AiSummaryClient(
            callFactory = ImmediateCallFactory(code = 401, body = body),
        )

        val error = failureOf(client)

        assertEquals(AiFailureType.CONFIG, error.aiFailure.type)
        assertEquals(401, error.aiFailure.httpCode)
        assertTrue(error.orEmptyMessage().contains("API Key 无效"))
    }

    @Test
    fun `5xx 响应标记为服务商暂时不可用`() = runBlocking {
        val body = TrackingResponseBody("""{"error":{"message":"overloaded"}}""")
        val client = AiSummaryClient(
            callFactory = ImmediateCallFactory(code = 503, body = body),
        )

        val error = failureOf(client)

        assertEquals(AiFailureType.SERVER, error.aiFailure.type)
        assertEquals(503, error.aiFailure.httpCode)
        assertTrue(error.orEmptyMessage().contains("暂时不可用"))
    }

    @Test
    fun `返回格式异常或空摘要标记为响应失败`() = runBlocking {
        val malformed = AiSummaryClient(
            callFactory = ImmediateCallFactory(code = 200, body = TrackingResponseBody("not json")),
        )
        val malformedError = failureOf(malformed)
        assertEquals(AiFailureType.RESPONSE, malformedError.aiFailure.type)
        assertTrue(malformedError.orEmptyMessage().contains("格式无法解析"))

        val empty = AiSummaryClient(
            callFactory = ImmediateCallFactory(code = 200, body = TrackingResponseBody("""{"choices":[]}""")),
        )
        val emptyError = failureOf(empty)
        assertEquals(AiFailureType.RESPONSE, emptyError.aiFailure.type)
        assertTrue(emptyError.orEmptyMessage().contains("空摘要"))
    }

    private suspend fun failureOf(client: AiSummaryClient): AiException {
        val error = runCatching {
            client.summarize(
                config = config,
                title = "标题",
                body = "正文",
                publisher = "发布者",
                publishedAt = "2026-12-01",
            )
        }.exceptionOrNull()
        assertTrue("应抛出 AiException，实际：$error", error is AiException)
        return error as AiException
    }

    private fun Throwable?.orEmptyMessage(): String = this?.message.orEmpty()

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

    private class ImmediateCallFactory(
        private val code: Int,
        private val body: ResponseBody,
    ) : Call.Factory {
        override fun newCall(request: Request): Call = ImmediateCall(request, code, body)
    }

    private class ImmediateCall(
        private val urlRequest: Request,
        private val code: Int,
        private val body: ResponseBody,
    ) : Call {
        override fun request(): Request = urlRequest

        override fun execute(): Response = throw UnsupportedOperationException("测试只用 enqueue")

        override fun enqueue(responseCallback: Callback) {
            val response = Response.Builder()
                .request(urlRequest)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message(if (code in 200..299) "OK" else "Error")
                .body(body)
                .build()
            responseCallback.onResponse(this, response)
        }

        override fun cancel() = Unit

        override fun isCanceled(): Boolean = false

        override fun isExecuted(): Boolean = false

        override fun timeout(): Timeout = Timeout.NONE

        override fun clone(): Call = this
    }

    /** 记录响应体是否被关闭；读取内容时会自动关闭一次。 */
    private class TrackingResponseBody(private val text: String) : ResponseBody() {
        val closed = AtomicBoolean(false)

        override fun contentType(): okhttp3.MediaType? = null

        override fun contentLength(): Long = text.toByteArray(Charsets.UTF_8).size.toLong()

        override fun source(): BufferedSource = Buffer().writeUtf8(text)

        override fun close() {
            closed.set(true)
            super.close()
        }
    }
}
