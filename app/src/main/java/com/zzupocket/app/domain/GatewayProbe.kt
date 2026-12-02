package com.zzupocket.app.domain

/**
 * 统一身份验证网关对教务的可达性探测结果。
 *
 * 网关会拦截教务请求并 302 到认证页；「可达」指没被拦（教务自己回 401/403 属正常）。
 * 界面要按这个结果给不同文案，所以它是跨层的领域枚举，不该挂在 data 的客户端上。
 */
enum class GatewayProbe {
    /** 网关放行（GET 与 POST 都没被 302） */
    OPEN,

    /** 被网关 302 拦截，需要认证 */
    BLOCKED,

    /** 网络不通 */
    UNREACHABLE,
}
