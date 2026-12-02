package com.zzupocket.app.domain

/**
 * 统一认证短信（MFA）挑战。
 *
 * CAS 在账密校验通过后返回它，后续「重发验证码 / 提交验证码」都要把它原样带回去。
 * 它是纯数据、且登录界面（ViewModel）要持有它，所以放领域层，
 * 不让 ui 为了一个类型去 import `data.auth.CasClient`。
 *
 * ⚠️ `state` 必须始终保留并回传，即使 MFA 不是必填 —— 传空串服务端会回
 * `exception.mfa.verify.error`。
 */
data class MfaChallenge(
    val state: String,
    val gid: String,
    val attestBaseUrl: String,
)

/**
 * 一次登录尝试的结果。
 *
 * 只有两步：要么直接成功，要么被短信验证卡住（需要用户填码）。
 * 界面据此切到验证码步骤，不认识任何网络/加密细节。
 */
sealed interface LoginStep {
    /** 登录成功（[account] 是最终生效的账号） */
    data class Success(val account: String) : LoginStep

    /** 需要短信验证码 */
    data class NeedSms(val challenge: MfaChallenge) : LoginStep
}

/**
 * 令牌状态（诊断页展示用）：两套令牌各自的有效期与最近登录时刻。
 *
 * 诊断页只是把它渲染成几行字，不该为此 import `data.auth.AuthRepository`。
 */
data class TokenStatus(
    val loggedIn: Boolean,
    val casExpiresAt: Long?,
    val lastLoginAt: Long,
    val ecardTokenAt: Long,
    val account: String?,
)
