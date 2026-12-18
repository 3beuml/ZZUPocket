package com.zzupocket.app.core

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 用户可见失败的统一大类。
 *
 * 「失败可解释」的现状：`AppError` 在类型层已经分得很细，但每个页面各写各的文案，
 * 用户最常看到的还是一句「网络错误」。这里把每一种失败翻译成**同一份呈现契约**
 * （见 [FailurePresentation]），所有页面共用同一个组件来画。
 */
enum class FailureKind {
    /** 手机没有可用网络（飞行模式 / Wi-Fi 与移动数据都关着） */
    OFFLINE,

    /** 手机有网，但连不上学校服务（未连校园网 / 未认证 / 学校服务暂时不可达） */
    CAMPUS_NETWORK_REQUIRED,

    /** 登录令牌过期/失效，需要重新登录 */
    RELOGIN_REQUIRED,

    /** 学校零信任网关拦截，需要用浏览器完成统一身份验证 */
    GATEWAY_AUTH_REQUIRED,

    /** 学校服务端出错（HTTP 5xx 或业务错误） */
    SERVER_ERROR,

    /** 学校接口返回结构变化、解析失败 */
    PARSE_ERROR,

    /** 学号或密码错误（登录表单内） */
    BAD_CREDENTIALS,

    /** 需要短信验证码（登录表单内） */
    MFA_REQUIRED,

    /** 认不出来的其他失败 */
    UNKNOWN,
}

/**
 * 失败提示里**唯一**的可执行动作。
 *
 * 一个失败只给一个动作，避免用户在选择里犹豫；动作由统一组件按类型落地：
 * 重试 / 去登录 / 用系统浏览器完成校园网认证 / 打开网络设置。
 */
enum class FailureAction {
    RETRY,
    RELOGIN,
    OPEN_GATEWAY_AUTH,
    OPEN_WIFI_SETTINGS,
    OPEN_NETWORK_SETTINGS,
    NONE,
}

/**
 * 失败的**统一呈现契约**：标题 + 一句话原因 + 一个可执行动作 + 数据截至时间。
 *
 * 第 2 层是给"想弄明白 / 想自己解决"的用户准备的展开内容（[why] / [whatToDo]），
 * 不需要看展开的人只用前 4 项就能知道发生了什么、下一步点什么。
 *
 * @property dataAsOf 页面当前展示的数据是什么时候的（毫秒时间戳）；null = 还没有任何缓存。
 *   由页面从自己的缓存时间填进来——失败不等于数据消失，要如实告诉用户看的是几点钟的数据。
 * @property detail 技术细节（原始异常信息，可能很长）；只在展开区以"给开发者看的"小字出现。
 *   不放进标题/原因，避免把 `HTTP 500`、类名之类糊到用户脸上。
 * @property note 页面补充的上下文（如「本地已有快照：今天（36 间）」）；常显在卡片里，
 *   不影响统一契约的字段结构。
 */
data class FailurePresentation(
    val kind: FailureKind,
    val title: String,
    val reason: String,
    val action: FailureAction,
    val actionLabel: String,
    val why: String,
    val whatToDo: String,
    val dataAsOf: Long? = null,
    val detail: String? = null,
    val note: String? = null,
)

/**
 * 把任意异常翻译成统一呈现契约。
 *
 * @param dataAsOf 当前页面缓存数据的获取时间；没缓存传 null
 * @param isOnline 设备当前有没有可用网络（断网 / 有网但连不上校内服务靠它区分）。
 *   默认 true：调用方拿不到网络状态时不出「断网」结论，只说"访问不到校内服务"。
 */
fun Throwable.toFailurePresentation(
    dataAsOf: Long? = null,
    isOnline: Boolean = true,
): FailurePresentation = when (this) {
    is AppError.BadCredentials -> badCredentialsPresentation(this, dataAsOf)
    is AppError.MfaRequired -> mfaPresentation(dataAsOf)
    is AppError.ReLoginRequired -> reLoginPresentation(this, dataAsOf)
    is AppError.ZeroTrustAuthRequired -> gatewayPresentation(this, dataAsOf)
    is AppError.Server -> serverPresentation(this, dataAsOf)
    is AppError.Parse -> parsePresentation(this, dataAsOf)
    else -> networkLikePresentation(dataAsOf, isOnline) ?: unknownPresentation(this, dataAsOf)
}

/** 数据截至时间的统一文案（首页电费卡的「数据截至 HH:mm」沿用同一口径）。 */
fun dataAsOfLabel(
    dataAsOf: Long?,
    now: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    if (dataAsOf == null) return "当前没有缓存数据"
    val at = Instant.ofEpochMilli(dataAsOf).atZone(zone)
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val day = at.toLocalDate()
    val time = at.format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT))
    return when {
        day == today -> "数据截至 $time"
        day == today.minusDays(1) -> "数据截至 昨天 $time"
        day.year == today.year -> "数据截至 ${day.monthValue}月${day.dayOfMonth}日 $time"
        else -> "数据截至 ${day.year}年${day.monthValue}月${day.dayOfMonth}日 $time"
    }
}

