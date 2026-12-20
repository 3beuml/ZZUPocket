package com.zzupocket.app.ui.library

import com.zzupocket.app.core.NavPaths

import com.zzupocket.app.core.FailureAction
import com.zzupocket.app.core.FailureKind
import com.zzupocket.app.core.FailurePresentation
import com.zzupocket.app.core.sanitizeUrlForDisplay

/**
 * 图书馆 WebView 主页面加载失败 → 统一失败呈现（纯函数，便于单测）。
 *
 * 归因必须保留预检结果（[reachable]），不能一律怪「校外」：
 *  - 设备离线：无论预检结果如何，都是「手机当前没有网络」；
 *  - 在线 + `reachable == false`：当前网络到不了图书馆服务器（不限于校园网，也可能只是网络波动）；
 *  - 在线 + `reachable == true`：网络能到服务器但页面没加载完成，更可能是学校系统临时故障；
 *  - 在线 + `reachable == null`：预检还没出结果，如实说暂时无法判断，直接重试。
 *
 * 动作统一为「重试」：这不是数据页，没有「重新登录/打开网络设置后自动恢复」的机制 ——
 * 网络恢复或校外换网后，WebView 仍需重新加载页面；`onRetry` 对应 `restart()`。
 * 设备离线时 `why` / `whatToDo` 会先引导恢复网络再重试，不误导用户空点。
 *
 * @param message onReceivedError 的原始说明，作为展开区「技术细节」保留
 * @param lastUrl 刚尝试打开的地址（含换票后的地址）；展示前会脱敏为 scheme+host+path
 * @param reachable 预检结果：true=服务器可达；false=不可达；null=还没探完
 * @param isOnline 设备当前是否有可用网络
 */
fun libraryFailurePresentation(
    message: String?,
    lastUrl: String?,
    reachable: Boolean?,
    isOnline: Boolean,
): FailurePresentation {
    val detail = message?.takeIf { it.isNotBlank() }
    // lastUrl 可能是带着 CAS ticket 的换票重定向地址：展示前只留 scheme + host + path。
    val note = sanitizeLibraryUrl(lastUrl)?.let { "刚尝试的地址：$it" }
    // WebView 错误页没有「数据截至」概念：显式关闭该行，不显示「当前没有缓存数据」。
    val base = FailurePresentation(
        kind = FailureKind.UNKNOWN,
        title = "",
        reason = "",
        action = FailureAction.RETRY,
        actionLabel = "重试",
        why = "",
        whatToDo = "",
        dataAsOf = null,
        detail = detail,
        note = note,
        showDataAsOf = false,
    )
    if (!isOnline) {
        return base.copy(
            kind = FailureKind.OFFLINE,
            title = "手机当前没有网络",
            reason = "手机处于离线状态（飞行模式，或没有可用的 Wi-Fi / 移动数据），暂时打不开图书馆系统。",
            why = "图书馆页面需要联网从学校服务器加载；手机现在没有可用网络，WebView 拿不到页面。",
            whatToDo = "打开 Wi-Fi 或移动数据，确认能上网后回到本页点重试（也可点右上角刷新）。",
        )
    }
    return when (reachable) {
        false -> base.copy(
            kind = FailureKind.CAMPUS_NETWORK_REQUIRED,
            title = "看起来连不上图书馆服务器",
            reason = "图书馆服务器没有响应。它不限于校园网，也可能是当前网络波动或校外访问受限；可以先换网络（校园网 / 移动数据）再试。",
            why = "打开页面前会顺带探测图书馆服务器是否可达；探测失败说明当前网络到不了它，页面因此没能加载完成。",
            whatToDo = "切换到校园网或移动数据（也可检查 VPN / 代理设置）后回到本页点重试；如果换了网络仍打不开，稍等片刻再试。",
        )
        true -> base.copy(
            kind = FailureKind.SERVER_ERROR,
            title = "能连上图书馆服务器，但页面没有加载完成",
            reason = "学校图书馆系统可能临时故障，或页面加载被意外中断；通常不是你的网络问题。",
            why = "可达性探测成功，说明网络能到学校服务器；但 WebView 加载主页面时仍然出错，更可能是学校系统临时异常或页面返回了错误。",
            whatToDo = "稍等片刻点重试；如果一直打不开，可稍后再试，或到「${NavPaths.FEEDBACK}」导出日志反馈。",
        )
        null -> base.copy(
            kind = FailureKind.UNKNOWN,
            title = "页面没有加载完成",
            reason = "页面没能加载完成；网络检查还没出结果，可以直接重试。",
            why = "打开页面时发生了加载错误，而可达性检查（最长 2.5 秒）还没返回，暂时无法判断是网络还是学校系统的问题。",
            whatToDo = "直接点重试；如果反复失败，可稍等片刻再试，或到「${NavPaths.FEEDBACK}」导出日志反馈。",
        )
    }
}

/**
 * 图书馆页的 URL 脱敏入口（失败卡与 `LibraryScreen` 日志共用）。
 * 实现统一放在 core 的 [sanitizeUrlForDisplay]，与 CAS 换票日志保持同一口径。
 */
internal fun sanitizeLibraryUrl(raw: String?): String? = sanitizeUrlForDisplay(raw)
