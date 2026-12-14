package com.zzupocket.app.ui.login

import com.zzupocket.app.domain.LoginStep
import com.zzupocket.app.domain.MfaChallenge

/**
 * 登录页需要的窄口子。
 *
 * 为什么不直接注入 `AuthRepository`：它在 `data.auth`，属于 data 的内部实现，
 * `tools/check-architecture.sh` 明令 ui 只能注入 Repository 与 *Store。
 * 而登录流程要调的就是这五个方法，为此在 ui 层声明接口、由 AppGraph 提供实现即可，
 * 既守住分层，也让 [LoginViewModel] 能在纯 JVM 单测里跑完整条登录链路
 * （包括短信二次验证与令牌形态异常这两条关键路径）。
 */
interface LoginPorts {

    /** 提交学号密码。返回「需要短信验证」或「直接成功」 */
    suspend fun beginLogin(account: String, password: String): LoginStep

    /** 重发短信验证码 */
    suspend fun resendSmsCode(challenge: MfaChallenge)

    /** 提交短信验证码 */
    suspend fun submitSmsCode(account: String, password: String, challenge: MfaChallenge, code: String)

    /** 令牌是否真的可用（决定登录算不算完成） */
    fun isLoggedIn(): Boolean

    /** 令牌形态描述（只含段数/长度/字段名，不含值），用于报错时定位问题 */
    fun casTokenShape(): String
}
