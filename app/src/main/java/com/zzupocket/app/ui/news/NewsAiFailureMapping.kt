package com.zzupocket.app.ui.news

import com.zzupocket.app.core.NavPaths

import com.zzupocket.app.core.FailureAction
import com.zzupocket.app.core.FailureKind
import com.zzupocket.app.core.FailurePresentation
import com.zzupocket.app.domain.ai.AiFailure
import com.zzupocket.app.domain.ai.AiFailureType

/**
 * AI 摘要调用失败 → 统一失败呈现（纯函数，便于单测）。
 *
 * 取舍：**只有真正的调用失败**（网络 / HTTP / 响应解析异常）才产出失败呈现；
 * 「未配置 API Key」「正文为空」「当前筛选下没有可速览的资讯」是操作指引/空态，
 * 仍由 `NewsAiDetailUi.error` / `NewsAiOverviewUi.error` 以中性文案展示，不套失败卡，
 * 也不会出现「数据截至」这种对 AI 摘要没有意义的说法（渲染时 `showDataAsOf = false`）。
 *
 * AI 请求直连用户配置的第三方服务商，因此不使用 CAMPUS_NETWORK_REQUIRED / SERVER_ERROR
 * 这类学校服务归因；只有设备离线时才用统一的 OFFLINE。
 *
 * @param aiFailure 来自 `AiException.aiFailure` 的结构化分类；非 AI 异常传 null
 * @param isOnline 设备当前是否有可用网络；离线时网络类失败归因为 OFFLINE
 */
fun aiFailurePresentation(
    cause: Throwable,
    aiFailure: AiFailure? = null,
    isOnline: Boolean = true,
): FailurePresentation {
    val raw = aiFailure?.message?.takeIf { it.isNotBlank() }
        ?: cause.message?.takeIf { it.isNotBlank() }
    if (!isOnline && shouldTreatAsOffline(aiFailure)) {
        return offlineAiPresentation(raw)
    }
    return when (aiFailure?.type) {
        AiFailureType.CONFIG -> aiConfigPresentation(aiFailure, raw)
        AiFailureType.NETWORK -> aiNetworkPresentation(raw)
        AiFailureType.RATE_LIMIT -> aiRateLimitPresentation(raw)
        AiFailureType.SERVER -> aiServerPresentation(aiFailure.httpCode, raw)
        AiFailureType.RESPONSE -> aiResponsePresentation(raw)
        AiFailureType.UNKNOWN, null -> aiUnknownPresentation(cause, raw)
    }
}

/** 离线时只有「网络类 / 未能归类」的失败才归因为手机没网；配置、限流、响应问题仍按原分类提示。 */
private fun shouldTreatAsOffline(aiFailure: AiFailure?): Boolean =
    aiFailure == null ||
        aiFailure.type == AiFailureType.NETWORK ||
        aiFailure.type == AiFailureType.UNKNOWN

private fun offlineAiPresentation(detail: String?): FailurePresentation = FailurePresentation(
    kind = FailureKind.OFFLINE,
    title = "手机当前没有网络",
    reason = "手机处于离线状态（飞行模式，或没有可用的 Wi-Fi / 移动数据），暂时无法调用 AI 服务。",
    action = FailureAction.OPEN_NETWORK_SETTINGS,
    actionLabel = "打开网络设置",
    why = "AI 摘要需要联网调用你配置的第三方 AI 服务；离线时请求发不出去。",
    whatToDo = "打开 Wi-Fi 或移动数据，确认能上网后回到本页点「重新生成」或重试。",
    dataAsOf = null,
    showDataAsOf = false,
    detail = detail,
)

private fun aiConfigPresentation(failure: AiFailure, detail: String?): FailurePresentation {
    val (title, reason) = when (failure.httpCode) {
        401 -> "AI 服务商认为 API Key 无效" to "服务商拒绝了这个 API Key：可能输错、已过期或已被撤销。"
        402 -> "AI 服务商账户余额不足" to "AI 服务商账户余额不足或额度已用尽，暂时无法生成摘要。"
        403 -> "AI 服务商拒绝了这次访问" to "当前 API Key 无权访问这个接口或模型。"
        404 -> "AI 接口地址不存在" to "Base URL 指向的接口地址不存在，可能是地址填错了。"
        else -> "AI 提供商配置可能需要检查" to "调用 AI 服务时被拒绝：请检查 API Key、Base URL 与模型名称是否正确。"
    }
    return FailurePresentation(
        kind = FailureKind.AI_SERVICE_ERROR,
        title = title,
        reason = reason,
        action = FailureAction.OPEN_AI_SETTINGS,
        actionLabel = "去检查 AI 配置",
        why = "AI 摘要由你配置的第三方 AI 服务生成；Key 无效、余额不足、模型无权限或 Base URL 不对时，" +
            "请求会被服务商拒绝，单纯重试通常没用。",
        whatToDo = "点上方按钮到「${NavPaths.AI_PROVIDER}」检查 API Key、Base URL 和模型名称（以及账户余额 / 额度）；" +
            "改好后回到资讯页重新生成。",
        dataAsOf = null,
        showDataAsOf = false,
        detail = detail,
    )
}

private fun aiNetworkPresentation(detail: String?): FailurePresentation = FailurePresentation(
    kind = FailureKind.AI_SERVICE_ERROR,
    title = "连不上 AI 服务商",
    reason = "手机能上网，但连不上你配置的 AI 服务地址：可能是 Base URL 不对、服务商临时不可用，或当前网络访问不了它。",
    action = FailureAction.RETRY,
    actionLabel = "重试",
    why = "AI 请求从手机直连你配置的服务地址；地址不对、服务商故障或网络限制都会连不上。",
    whatToDo = "先点重试；如果反复失败，到「${NavPaths.AI_PROVIDER}」检查 Base URL 是否正确，或换一个网络 / 服务商再试。",
    dataAsOf = null,
    showDataAsOf = false,
    detail = detail,
)

private fun aiRateLimitPresentation(detail: String?): FailurePresentation = FailurePresentation(
    kind = FailureKind.AI_SERVICE_ERROR,
    title = "AI 服务商请求过于频繁",
    reason = "请求过于频繁或额度已用尽（HTTP 429）。",
    action = FailureAction.RETRY,
    actionLabel = "稍后重试",
    why = "AI 服务商对调用频率或账户额度有限制；短时间连续生成会触发限流。",
    whatToDo = "等一会儿再点重试；如果一直提示额度用尽，可到「${NavPaths.AI_PROVIDER}」检查账户余额或换一个服务商。",
    dataAsOf = null,
    showDataAsOf = false,
    detail = detail,
)

private fun aiServerPresentation(httpCode: Int?, detail: String?): FailurePresentation {
    val codeText = httpCode?.let { "（HTTP $it）" }.orEmpty()
    return FailurePresentation(
        kind = FailureKind.AI_SERVICE_ERROR,
        title = "AI 服务商暂时不可用$codeText",
        reason = "AI 服务商那边处理失败了，通常不是你的网络或 Key 的问题。",
        action = FailureAction.RETRY,
        actionLabel = "稍后重试",
        why = "请求已经到达 AI 服务商，但对方返回了服务端错误（常见于过载或维护）。",
        whatToDo = "等 1–2 分钟再点重试；如果一直失败，可能是服务商正在维护。",
        dataAsOf = null,
        showDataAsOf = false,
        detail = detail,
    )
}

private fun aiResponsePresentation(detail: String?): FailurePresentation = FailurePresentation(
    kind = FailureKind.AI_SERVICE_ERROR,
    title = "AI 返回的内容无法使用",
    reason = "服务商返回了格式异常或空的摘要，可以重试一次。",
    action = FailureAction.RETRY,
    actionLabel = "重试",
    why = "AI 接口的返回格式和预期不一致，或模型这次没有输出任何内容。",
    whatToDo = "点重试重新生成；如果反复出现，可到「${NavPaths.AI_PROVIDER}」换一个模型或服务商。",
    dataAsOf = null,
    showDataAsOf = false,
    detail = detail,
)

private fun aiUnknownPresentation(cause: Throwable, detail: String?): FailurePresentation = FailurePresentation(
    kind = FailureKind.AI_SERVICE_ERROR,
    title = "AI 摘要生成失败",
    reason = "调用 AI 服务时出了点意外，没有拿到结果。",
    action = FailureAction.RETRY,
    actionLabel = "重试",
    why = "请求没有落到已知的配置、网络、限流或服务端错误分类里；原始信息放在展开区。",
    whatToDo = "先点重试；如果反复出现，可到「${NavPaths.AI_PROVIDER}」测试连通性，或到「${NavPaths.FEEDBACK}」导出日志反馈。",
    dataAsOf = null,
    showDataAsOf = false,
    detail = detail ?: cause.javaClass.simpleName.takeIf { it.isNotBlank() },
)
