package com.zzupocket.app.domain.ai

/**
 * 调用第三方 AI 摘要服务的原因分类。
 *
 * AI 摘要与学校数据链路完全无关（请求从手机直连用户配置的服务商），
 * 所以不能套用「学校服务端出错 / 访问不到校内服务」那套归因；这里单独分类，
 * 由界面层映射成 `AI_SERVICE_ERROR` 的失败呈现。
 */
enum class AiFailureType {
    /** API Key 缺失/无效、余额不足、无权访问、Base URL 不对（HTTP 401–404 等）→ 去检查 AI 配置 */
    CONFIG,

    /** 连不上服务商（DNS/超时/连接被拒）→ 可重试；离线时由界面按 OFFLINE 呈现 */
    NETWORK,

    /** HTTP 429：请求过于频繁或额度耗尽 */
    RATE_LIMIT,

    /** HTTP 5xx：服务商自身暂时不可用 */
    SERVER,

    /** 返回格式无法解析或内容为空 */
    RESPONSE,

    /** 其它未能归类的调用失败 */
    UNKNOWN,
}

/**
 * 一次 AI 调用失败的结构化信息。
 *
 * @property type 原因分类，决定失败卡的标题/动作
 * @property httpCode 服务商返回的 HTTP 状态码（网络失败/解析失败时为 null）
 * @property message 给展开区「技术细节」用的原始说明；中文展示文案由界面层按 [type] 生成
 */
data class AiFailure(
    val type: AiFailureType,
    val httpCode: Int? = null,
    val message: String? = null,
)
