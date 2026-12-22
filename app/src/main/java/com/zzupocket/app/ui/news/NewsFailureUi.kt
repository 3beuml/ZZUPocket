package com.zzupocket.app.ui.news

import com.zzupocket.app.core.NavPaths

import com.zzupocket.app.core.AppError
import com.zzupocket.app.core.FailureAction
import com.zzupocket.app.core.FailureKind
import com.zzupocket.app.core.FailurePresentation
import com.zzupocket.app.core.toFailurePresentation
import com.zzupocket.app.domain.news.NewsRefreshFailure
import java.io.IOException
import kotlinx.coroutines.TimeoutCancellationException

/** 资讯列表页的失败呈现：统一契约 + 是否用灰底（有缓存时这次没刷成功，不吓人）。 */
data class NewsFailureUi(
    val presentation: FailurePresentation,
    val subtle: Boolean,
)

/**
 * 把资讯仓库的类型化失败翻译成统一失败呈现（纯函数，便于单测）。
 *
 * @param hasCache 当前是否已有可看的资讯（决定灰底/红底与「数据截至」）
 * @param dataAsOf 最近一次已应用刷新的时间（[com.zzupocket.app.data.news.NewsRepository.lastUpdated]）
 * @param isOnline 设备有没有可用网络；全失败时靠它区分「断网」与「访问不到校内服务」
 */
fun newsFailureUi(
    failure: NewsRefreshFailure,
    hasCache: Boolean,
    dataAsOf: Long?,
    isOnline: Boolean,
): NewsFailureUi = when (failure) {
    is NewsRefreshFailure.AllFailed -> NewsFailureUi(
        presentation = allFailedPresentation(failure, dataAsOf, isOnline),
        subtle = hasCache,
    )
    is NewsRefreshFailure.NoContent -> NewsFailureUi(
        presentation = noContentPresentation(
            failedSections = failure.failedSections,
            blankSections = failure.blankSections,
            dataAsOf = dataAsOf,
            detail = failure.cause?.message?.takeIf { it.isNotBlank() },
        ),
        subtle = hasCache,
    )
    is NewsRefreshFailure.Partial -> NewsFailureUi(
        presentation = partialPresentation(failure, dataAsOf),
        subtle = true,
    )
}

private fun allFailedPresentation(
    failure: NewsRefreshFailure.AllFailed,
    dataAsOf: Long?,
    isOnline: Boolean,
): FailurePresentation {
    val cause = failure.cause
    val detail = cause?.message?.takeIf { it.isNotBlank() }
    // 请求都失败了但原因是页面内容解析问题：按「没有读到资讯」解释，不误报成断网。
    if (cause is AppError.Parse) {
        return noContentPresentation(
            failedSections = failure.failedSections,
            blankSections = emptyList(),
            dataAsOf = dataAsOf,
            detail = detail,
        )
    }
    val note = "本次未能读取的栏目：${failure.failedSections.joinToString("、")}"
    if (cause == null || isNewsNetworkLike(cause)) {
        if (!isOnline) {
            // 真离线才用统一 OFFLINE 文案（「手机当前没有网络」+ 打开网络设置）。
            return (cause ?: AppError.Network("无法连接学校资讯站点")).toFailurePresentation(
                dataAsOf = dataAsOf,
                isOnline = false,
            ).newsCopy(note = note, detail = detail)
        }
        // 资讯源是公网可达的学校官网（www / news.zzu.edu.cn），不是校园网专属服务：
        // 在线却连不上时不能归成 CAMPUS_NETWORK_REQUIRED（「访问不到校内服务」+ 切 Wi-Fi 是误诊）。
        // 用中性文案 + 重试；不新增页面专属 kind，归入 UNKNOWN 由文案表达真实原因。
        return FailurePresentation(
            kind = FailureKind.UNKNOWN,
            title = "暂时访问不到学校资讯站点",
            reason = "手机能上网，但这次连不上学校官网的资讯栏目：可能是资讯站点临时不可用、学校网络限制，或当前网络访问不了它。",
            action = FailureAction.RETRY,
            actionLabel = "重试",
            why = "资讯来自学校官网的公开栏目页，不是校园网专属服务；站点临时故障、维护，或当前网络到学校官网不通时都会请求失败。",
            whatToDo = "先检查手机网络后点重试；如果一直打不开，可以稍后再试，或换一个网络（如校园网 / 移动数据）再试。",
            dataAsOf = dataAsOf,
            detail = detail,
            note = note,
        )
    }
    val base = cause.toFailurePresentation(dataAsOf = dataAsOf, isOnline = isOnline)
    return if (base.kind == FailureKind.UNKNOWN) {
        base.copy(
            title = "资讯加载失败",
            reason = "这次没能从学校资讯栏目读到内容，可能是网络波动或学校页面临时异常；通常不是你的账号问题。",
            why = "资讯来自学校官网公开栏目页；请求或解析出现意外时，就会一条也读不到。",
            whatToDo = "先点重试；如果反复出现，可稍后再试，或到「${NavPaths.FEEDBACK}」导出日志反馈。",
            note = note,
            detail = base.detail ?: detail,
        )
    } else {
        base.copy(note = base.note ?: note, detail = base.detail ?: detail)
    }
}

/** 给统一网络文案补上「哪些栏目没读到」与原始异常说明，不改 kind/动作。 */
private fun FailurePresentation.newsCopy(
    note: String?,
    detail: String?,
): FailurePresentation = copy(
    note = this.note ?: note,
    detail = this.detail ?: detail,
)

private fun noContentPresentation(
    failedSections: List<String>,
    blankSections: List<String>,
    dataAsOf: Long?,
    detail: String? = null,
): FailurePresentation {
    val parts = buildList {
        if (failedSections.isNotEmpty()) add("未能连接：${failedSections.joinToString("、")}")
        if (blankSections.isNotEmpty()) add("没有解析到内容：${blankSections.joinToString("、")}")
    }
    return FailurePresentation(
        kind = FailureKind.PARSE_ERROR,
        title = "没有读到资讯",
        reason = "学校资讯栏目这次没有返回可阅读的内容，可能是页面改版或临时异常；通常不是你的网络问题。",
        action = FailureAction.RETRY,
        actionLabel = "重试",
        why = "App 从学校官网的资讯栏目页提取标题和链接；如果栏目暂时为空、页面改版或返回了异常内容，就会一条都读不到。",
        whatToDo = "先点重试；如果反复出现，可稍后再试，或到「${NavPaths.FEEDBACK}」导出日志反馈。",
        dataAsOf = dataAsOf,
        detail = detail,
        note = parts.joinToString("；").takeIf { it.isNotEmpty() },
    )
}

private fun partialPresentation(
    failure: NewsRefreshFailure.Partial,
    dataAsOf: Long?,
): FailurePresentation {
    val failed = failure.failedSections.joinToString("、")
    return FailurePresentation(
        kind = FailureKind.PARTIAL_REFRESH,
        title = "部分栏目暂未更新",
        reason = "这些栏目这次没刷新成功：$failed；其余栏目已更新，已缓存的内容仍可查看。",
        action = FailureAction.RETRY,
        actionLabel = "重试",
        why = "资讯由多个学校官网栏目分别抓取；某个栏目临时不可用、请求超时或页面结构异常时，只保留该栏目的旧内容，不影响其他栏目。",
        whatToDo = "稍后点重试刷新缺失栏目；已经显示的资讯可以正常阅读。",
        dataAsOf = dataAsOf,
        detail = failure.cause?.message?.takeIf { it.isNotBlank() },
    )
}

/** 与 `FailureMessages.networkLikePresentation` 同一口径：网络异常 / 超时 / 未包装 IO 异常。 */
private fun isNewsNetworkLike(cause: Throwable): Boolean =
    cause is AppError.Network || cause is IOException || cause is TimeoutCancellationException
