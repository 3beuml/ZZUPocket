package com.zzupocket.app.core

import kotlinx.coroutines.TimeoutCancellationException

/**
 * 各失败类型的中文文案（[FailurePresentation] 的生成细则）。
 *
 * 与 [FailurePresentation] 分文件是为了让「数据模型」与「文案表」各自独立演进，
 * 也避免单文件函数数超过静态检查阈值；入口仍是 [toFailurePresentation]。
 */

// ── 各失败类型的文案 ────────────────────────────────────────────────
// 验收口径：断网 / 令牌过期 / 未连校园网 / 网关拦截 / 后端 500 五种情况
// 标题与原因必须两两不同，且「动作」都能直接点。

internal fun offlinePresentation(dataAsOf: Long?) = FailurePresentation(
    kind = FailureKind.OFFLINE,
    title = "手机当前没有网络",
    reason = "手机处于离线状态（飞行模式，或没有可用的 Wi-Fi / 移动数据），拿不到最新数据。",
    action = FailureAction.OPEN_NETWORK_SETTINGS,
    actionLabel = "打开网络设置",
    why = "这次操作需要联网向学校系统取最新数据，但手机现在没有任何可用网络。页面上已经缓存的数据仍然可以查看。",
    whatToDo = "打开 Wi-Fi 或移动数据，确认能上网后回到本页点刷新（首页会自动重试）。",
    dataAsOf = dataAsOf,
)

internal fun campusNetworkPresentation(dataAsOf: Long?) = FailurePresentation(
    kind = FailureKind.CAMPUS_NETWORK_REQUIRED,
    title = "当前网络访问不到校内服务",
    reason = "手机能上网，但连不上学校服务器：可能没有连接校园网（或未登录校园网 / VPN），也可能是学校服务临时不可用。",
    action = FailureAction.OPEN_WIFI_SETTINGS,
    actionLabel = "打开 Wi-Fi 设置",
    why = "部分校内系统只对校园网或学校 VPN 开放，用移动数据或校外 Wi-Fi 会连接失败或超时；少数情况是学校服务器本身拥堵。",
    whatToDo = "切换到校园网（如 ZZU-WLAN）或学校 VPN 后回到本页点重试；如果已经连着校园网，稍等片刻再点重试。",
    dataAsOf = dataAsOf,
)

internal fun reLoginPresentation(e: AppError.ReLoginRequired, dataAsOf: Long?): FailurePresentation {
    // 「从没登录过」与「登录过期」是两回事：新装用户进空教室曾被说成"登录已过期"。
    if (e.notLoggedIn) {
        val notLoggedInGeneric = e.message.isNullOrBlank() ||
            e.message == "还没登录，请先登录" ||
            e.message == "登录已失效，请重新登录"
        return FailurePresentation(
            kind = FailureKind.RELOGIN_REQUIRED,
            title = "还没有登录",
            reason = if (notLoggedInGeneric) {
                "你还没有登录学校统一身份认证；登录一次后才能获取最新数据。"
            } else {
                e.message.orEmpty()
            },
            action = FailureAction.RELOGIN,
            actionLabel = "去登录",
            why = "教务、一卡通、研究生系统或图书馆的数据都需要先登录一次才能读取；登录前页面只能显示本地已有的缓存。",
            whatToDo = "点「去登录」，用学号和密码（以及短信验证码）登录一次；完成后回到本页点重试。",
            dataAsOf = dataAsOf,
        )
    }
    val generic = e.message.isNullOrBlank() || e.message == "登录已失效，请重新登录"
    return FailurePresentation(
        kind = FailureKind.RELOGIN_REQUIRED,
        title = "登录已过期，需要重新登录",
        reason = if (generic) {
            "学校系统的登录令牌过期或失效了，重新登录一次即可恢复。"
        } else {
            e.message.orEmpty()
        },
        action = FailureAction.RELOGIN,
        actionLabel = "重新登录",
        why = "教务、一卡通、研究生系统或图书馆的登录态各有有效期，过期后刷新请求会被拒绝；已经缓存的数据仍会保留。",
        whatToDo = "点「重新登录」，用学号和密码（以及短信验证码）登录一次；完成后回到本页点重试。",
        dataAsOf = dataAsOf,
    )
}

internal fun gatewayPresentation(e: AppError.ZeroTrustAuthRequired, dataAsOf: Long?): FailurePresentation {
    val why = "学校在教务系统前加了一层统一身份验证网关，按设备记录信任状态。信任过期后所有教务请求都会被拦到认证门户；" +
        "手机流量或换网络后都可能触发。"
    // 真机实测：网关门户 nox 在移动数据下可能超时/打不开（“时通时断”）。浏览器打不开时，
    // 给用户一条 App 内兜底路径（同一门户地址，WebView 内打开），避免点了按钮卡在错误页。
    val fallback = "若浏览器打不开认证页，可到「${NavPaths.GATEWAY_AUTH} → 在 app 内打开认证网页」再试一次。"
    // 没存过自动认证凭据（升级后还没重新登录过）：先引导在 App 里重新登录一次，
    // App 记住凭据后下次网关过期会自动续期；浏览器认证仍可用，但不是首选。
    if (e.needsAppLogin) {
        return FailurePresentation(
            kind = FailureKind.GATEWAY_AUTH_REQUIRED,
            title = "校园网安全网关要求重新认证",
            reason = "学校统一身份验证网关拦截了这次请求；本机还没保存自动认证凭据，所以 App 没能自动续期。",
            action = FailureAction.RELOGIN,
            actionLabel = "重新登录（记住密码后可自动认证）",
            why = "$why App 只有在保存过登录凭据时才能自动续期，新版会在登录时记住凭据。",
            whatToDo = "点上方按钮，用学号和密码登录一次（必要时完成短信验证），App 会保存凭据；" +
                "登录完成后回到本页点重试。",
            dataAsOf = dataAsOf,
            detail = e.message.takeIf { !it.isNullOrBlank() },
        )
    }
    // 已有凭据但自动认证失败（图形验证码、设备绑定、密码变更等）：一键走系统浏览器认证
    return FailurePresentation(
        kind = FailureKind.GATEWAY_AUTH_REQUIRED,
        title = "校园网安全网关要求重新认证",
        reason = "学校统一身份验证网关拦截了这次请求；教务登录令牌本身没有失效，重新登录教务解决不了。",
        action = FailureAction.OPEN_GATEWAY_AUTH,
        actionLabel = "用浏览器完成校园网认证",
        why = why,
        whatToDo = "点上方按钮，系统浏览器会打开学校统一身份验证页面；按页面提示完成认证后，回到 App 点刷新或重新进入本页。" +
            fallback,
        dataAsOf = dataAsOf,
        detail = e.message.takeIf { !it.isNullOrBlank() },
    )
}

internal fun serverPresentation(e: AppError.Server, dataAsOf: Long?): FailurePresentation {
    val code = e.code
    return when {
        // 只把 500..599 当 HTTP 5xx：业务码也可能 >500（如 1001），不能误报成服务端崩溃
        code in 500..599 -> FailurePresentation(
            kind = FailureKind.SERVER_ERROR,
            title = "学校服务暂时出错（HTTP $code）",
            reason = "学校服务器内部出错，通常不是你的网络或账号问题。",
            action = FailureAction.RETRY,
            actionLabel = "稍后重试",
            why = "学校服务端返回了 $code，说明请求已经到了学校，是对方处理失败（常见于维护、过载或接口故障）。",
            whatToDo = "等 1–2 分钟再点重试；如果一直这样，可能是学校系统正在维护，稍晚再试。",
            dataAsOf = dataAsOf,
            detail = e.message?.takeIf { it.isNotBlank() },
        )
        code in 400..499 -> {
            val raw = e.message.orEmpty().trim()
            // 4xx 的原始 message 常带内部路径/技术句式（如「HTTP 400，路径 /server/auth/getToken」）。
            // 给用户的一句话原因必须是人话；原始信息只放展开区的「技术细节」。
            // 例外：「没有课表权限」那条本身就是给用户的处置指引，保留原文。
            val technical = raw.isEmpty() || (
                !raw.contains("没有课表权限") &&
                    (raw.contains("HTTP") || raw.contains("路径") || raw.contains("响应") || raw.contains("/server/"))
                )
            FailurePresentation(
                kind = FailureKind.SERVER_ERROR,
                title = "学校服务拒绝了这次请求（HTTP $code）",
                reason = if (technical) "学校服务没有接受这次请求（可能是账号权限或接口调整）。" else raw,
                action = FailureAction.RETRY,
                actionLabel = "重试",
                why = "请求到了学校服务，但对方按规则拒绝了；可能是账号权限与当前系统不匹配，或接口有调整。",
                whatToDo = if (raw.contains("没有课表权限")) {
                    "按上面说明的路径处理（例如研究生改去研究生系统登录）；重新登录本科教务通常没用。"
                } else {
                    "先点重试；如果反复出现，可能是账号权限或学校接口有调整，请到「${NavPaths.FEEDBACK}」导出日志反馈。"
                },
                dataAsOf = dataAsOf,
                detail = raw.takeIf { it.isNotBlank() },
            )
        }
        else -> FailurePresentation(
            kind = FailureKind.SERVER_ERROR,
            title = "学校服务返回了错误（代码 $code）",
            reason = e.message.orEmpty().ifBlank { "学校服务没有按预期完成这次请求。" },
            action = FailureAction.RETRY,
            actionLabel = "重试",
            why = "学校服务明确返回了业务错误；这类错误通常和具体操作或账号状态有关。",
            whatToDo = "先点重试；如果反复出现，请到「${NavPaths.FEEDBACK}」导出日志反馈。",
            dataAsOf = dataAsOf,
        )
    }
}

internal fun parsePresentation(e: AppError.Parse, dataAsOf: Long?): FailurePresentation = FailurePresentation(
    kind = FailureKind.PARSE_ERROR,
    title = "学校接口返回了看不懂的数据",
    reason = "学校系统的返回格式和预期不一致，可能接口改版了；通常不是你的网络或账号问题。",
    action = FailureAction.RETRY,
    actionLabel = "重试",
    why = "App 按学校接口原有的结构解析数据，结构一变就会解析失败。",
    whatToDo = "先点重试；如果反复出现，请到「${NavPaths.FEEDBACK}」导出日志反馈。",
    dataAsOf = dataAsOf,
    detail = e.message.takeIf { !it.isNullOrBlank() },
)

internal fun badCredentialsPresentation(e: AppError.BadCredentials, dataAsOf: Long?): FailurePresentation =
    FailurePresentation(
        kind = FailureKind.BAD_CREDENTIALS,
        title = "学号或密码不正确",
        reason = e.message?.takeIf { it.isNotBlank() && it != "学号或密码错误" }
            ?: "请检查学号和密码是否与豫见郑大 / 校园网一致。",
        action = FailureAction.NONE,
        actionLabel = "",
        why = "统一身份认证拒绝了这次登录；连续输错可能触发账号保护，请谨慎重试。",
        whatToDo = "检查学号、密码（注意大小写和全角字符）后重新输入并登录。",
        dataAsOf = dataAsOf,
    )

internal fun mfaPresentation(dataAsOf: Long?): FailurePresentation = FailurePresentation(
    kind = FailureKind.MFA_REQUIRED,
    title = "需要短信验证码",
    reason = "学校要求完成短信二次验证后才能继续登录。",
    action = FailureAction.NONE,
    actionLabel = "",
    why = "统一身份认证对陌生设备或风险登录会要求短信验证码。",
    whatToDo = "在登录页输入收到的验证码；没有收到可以等冷却结束后重新发送。",
    dataAsOf = dataAsOf,
)

internal fun unknownPresentation(e: Throwable, dataAsOf: Long?): FailurePresentation = FailurePresentation(
    kind = FailureKind.UNKNOWN,
    title = "出了点意外，这次操作没有成功",
    reason = "App 没有认出这次失败的具体类型，可能是没遇到过的新情况。",
    action = FailureAction.RETRY,
    actionLabel = "重试",
    why = "错误没有落到已知的网络、登录、网关或服务端分类里；原始信息放在展开区。",
    whatToDo = "先点重试；如果反复出现，请到「${NavPaths.FEEDBACK}」导出日志反馈。",
    dataAsOf = dataAsOf,
    detail = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName,
)

/**
 * 网络类失败：`AppError.Network`、协程超时、没被包成 AppError 的 IO 异常。
 *
 * 有网 / 没网决定两份完全不同的文案：
 *  - 没网（离线）→「手机当前没有网络」+ 打开网络设置
 *  - 有网却连不上学校 →「当前网络访问不到校内服务」+ 切换校园网
 */
internal fun Throwable.networkLikePresentation(dataAsOf: Long?, isOnline: Boolean): FailurePresentation? {
    val isNetwork = this is AppError.Network ||
        this is TimeoutCancellationException ||
        this is java.io.IOException
    if (!isNetwork) return null
    return if (isOnline) campusNetworkPresentation(dataAsOf) else offlinePresentation(dataAsOf)
}
