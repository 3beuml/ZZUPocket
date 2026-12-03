package com.zzupocket.app.data.ai

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

class AiException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * OpenAI 兼容的对话补全客户端。
 *
 * 隐私边界：
 *  - 使用独立 OkHttpClient，不挂日志拦截器，Key 与正文不进 logcat；
 *  - 只在用户点「AI 提炼 / AI 速览」时调用，不后台自动请求；
 *  - 请求从设备直连用户配置的服务商，不经过本项目任何服务器。
 */
class AiSummaryClient(
    private val callFactory: Call.Factory = defaultClient(),
) : AiSummaryService {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    suspend fun test(config: AiProviderConfig): String {
        val content = chat(
            config = config,
            system = "你是连通性测试助手，只回复 OK。",
            user = "ping",
            maxTokens = 8,
        )
        return content.ifBlank { "连接成功" }
    }

    override suspend fun summarize(
        config: AiProviderConfig,
        title: String,
        body: String,
        publisher: String,
        publishedAt: String,
    ): String = chat(
        config = config,
        system = AiPrompts.articleSystem(),
        user = AiPrompts.articleUser(title, body, publisher, publishedAt),
        maxTokens = 500,
    )

    override suspend fun overview(
        config: AiProviderConfig,
        articles: List<AiPrompts.OverviewItem>,
    ): String {
        require(articles.isNotEmpty()) { "没有可速览的资讯" }
        return chat(
            config = config,
            system = AiPrompts.overviewSystem(),
            user = AiPrompts.overviewUser(articles),
            maxTokens = 450,
        )
    }

    private suspend fun chat(
        config: AiProviderConfig,
        system: String,
        user: String,
        maxTokens: Int,
    ): String {
        val key = config.apiKey.trim()
        if (key.isBlank()) throw AiException("还没有配置 API Key")
        val url = runCatching { AiEndpoint.chatUrl(config.effectiveBaseUrl) }
            .getOrElse { throw AiException(it.message ?: "Base URL 不正确") }

        val payload = ChatRequest(
            model = config.effectiveModel,
            messages = listOf(
                ChatMessage("system", system),
                ChatMessage("user", user),
            ),
            maxTokens = maxTokens,
        )
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $key")
            .header("Accept", "application/json")
            .post(json.encodeToString(ChatRequest.serializer(), payload).toRequestBody(JSON_MEDIA))
            .build()

        val call = callFactory.newCall(request)
        return suspendCancellableCoroutine { continuation ->
            // 关闭速览/离开页面会取消协程；必须同时取消底层 HTTP，否则请求
            // 还会继续跑完并可能计费。
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isActive) return
                    continuation.resumeWithException(
                        AiException("无法连接 AI 服务商，请检查网络或 Base URL", e),
                    )
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching { response.use(::readResponse) }
                    if (!continuation.isActive) return
                    result.fold(
                        onSuccess = { continuation.resume(it) },
                        onFailure = { continuation.resumeWithException(it) },
                    )
                }
            })
        }
    }

    /** 读取并校验响应；[Response.use] 保证成功/失败/解析异常都会关闭连接。 */
    private fun readResponse(response: Response): String {
        val raw = response.body?.string().orEmpty()
        if (!response.isSuccessful) throw AiException(httpMessage(response.code, raw))
        val content = runCatching {
            json.decodeFromString(ChatResponse.serializer(), raw)
                .choices.firstOrNull()?.message?.content.orEmpty().trim()
        }.getOrElse { throw AiException("AI 返回格式无法解析") }
        if (content.isBlank()) throw AiException("服务商返回了空摘要")
        return content
    }

    private fun httpMessage(code: Int, raw: String): String {
        val providerMessage = runCatching {
            json.parseToJsonElement(raw).jsonObject["error"]?.jsonObject
                ?.get("message")?.jsonPrimitive?.content
        }.getOrNull()?.trim().orEmpty()

        val base = when (code) {
            401 -> "API Key 无效或已过期"
            402 -> "账户余额不足"
            403 -> "无权访问该接口或模型"
            404 -> "接口地址不存在，请检查 Base URL"
            429 -> "请求过于频繁或额度已用尽"
            in 500..599 -> "AI 服务商暂时不可用"
            else -> "请求失败"
        }
        val detail = providerMessage.take(180).takeIf(String::isNotBlank)
        return if (detail == null) "$base（HTTP $code）" else "$base（HTTP $code）：$detail"
    }

    private companion object {
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}

@Serializable
private data class ChatMessage(
    val role: String,
    val content: String,
)

@Serializable
private data class ChatRequest(
    val model: String,
    val messages: List<ChatMessage>,
    val temperature: Double = 0.2,
    @SerialName("max_tokens") val maxTokens: Int = 500,
    val stream: Boolean = false,
)

@Serializable
private data class ChatResponse(
    val choices: List<ChatChoice> = emptyList(),
)

@Serializable
private data class ChatChoice(
    val message: ChatMessage? = null,
)
