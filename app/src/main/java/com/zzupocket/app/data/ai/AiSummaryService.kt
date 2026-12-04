package com.zzupocket.app.data.ai

/**
 * 「AI 提炼 / 速览」实际发请求的入口。
 *
 * 抽成接口只为了单元测试能注入假实现，生产代码仍然只有 [AiSummaryClient] 一个实现。
 */
interface AiSummaryService {
    suspend fun summarize(
        config: AiProviderConfig,
        title: String,
        body: String,
        publisher: String = "",
        publishedAt: String = "",
    ): String

    suspend fun overview(
        config: AiProviderConfig,
        articles: List<AiPrompts.OverviewItem>,
    ): String
}
