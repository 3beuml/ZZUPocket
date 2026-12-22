package com.zzupocket.app.core

/**
 * 统一的失败类型。
 *
 * 刻意区分这几种，因为界面上要给完全不同的提示：
 *  - [ReLoginRequired]：令牌彻底失效 → 引导重新登录
 *  - [MfaRequired]    ：需要短信验证码 → 弹验证码输入
 *  - [Network]        ：网络问题 → 提示"数据截至 XX:XX"而不是报错
 *  - [Parse]          ：学校接口结构变了 → 记日志，提示"数据格式异常"
 */
sealed class AppError(message: String, cause: Throwable? = null) : Exception(message, cause) {

    /**
     * 需要用户重新登录（令牌失效且无法自动刷新）。
     *
     * [notLoggedIn] 区分两种完全不同的处境，界面文案必须分开：
     *  - false（默认）：以前登录过、令牌过期/失效了 →「登录已过期，需要重新登录」；
     *  - true：从没登录过（或已退出、本机没有令牌）→「还没有登录」，动作是「去登录」。
     *   以前新装用户进空教室会被说成「登录已过期」，文案误导。
     */
    class ReLoginRequired(
        message: String = "登录已失效，请重新登录",
        val notLoggedIn: Boolean = false,
    ) : AppError(message)

    /** 需要短信验证码才能继续登录 */
    class MfaRequired(val state: String, val gid: String, val attestBaseUrl: String) :
        AppError("需要短信验证码")

    /** 网络不可达 / 超时 */
    class Network(message: String, cause: Throwable? = null) : AppError(message, cause)

    /** 学校接口返回的结构和预期不符（改版了） */
    class Parse(message: String, cause: Throwable? = null) : AppError(message, cause)

    /** 服务端明确返回业务错误（code != 0） */
    class Server(val code: Int, message: String) : AppError(message)

    /**
     * 学校服务**按业务规则拒绝**了这次请求：HTTP 是成功的，但响应里 `success=false`，
     * 原因写在 [message] 里（没有绑定房间、房间号不存在、账号没开通…）。
     *
     * 和 [Server]（状态码 / 业务码）、[Parse]（结构变了）分开：这不是故障，重试和重新登录都没用，
     * 界面要**原样转述学校给的原因**，而不是「接口改版」或「稍后重试」。
     */
    class Business(message: String) : AppError(message)

    /** 账号或密码错误 */
    class BadCredentials(message: String = "学号或密码错误") : AppError(message)

    /**
     * 学校统一身份验证网关要求认证：整条访问路径的
     * "可信会话"掉了，教务所有接口都会被 302 到认证门户。app 无法代登，
     * 用户必须去浏览器完成一次认证。与 [ReLoginRequired]（教务令牌）是两回事，
     * 界面提示必须分开——用户重登教务令牌解决不了这个。
     *
     * [needsAppLogin]：本机还没存过自动认证凭据（升级后没重新登录过）。
     * 用浏览器认证仍然有效，但完成后最好在 App 里再登录一次，之后网关过期才能自动续期。
     */
    class ZeroTrustAuthRequired(
        message: String,
        val needsAppLogin: Boolean = false,
    ) : AppError(message)
}
