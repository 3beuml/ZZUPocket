package com.zzupocket.app.data.auth

import com.zzupocket.app.core.log.AppLog
import com.zzupocket.app.core.AppError
import com.zzupocket.app.core.crypto.Crypto
import com.zzupocket.app.data.ecard.EcardClient
import com.zzupocket.app.domain.LoginStep
import com.zzupocket.app.domain.MfaChallenge
import com.zzupocket.app.domain.TokenStatus
import com.zzupocket.app.core.runCatchingCancellable

/**
 * 认证中枢：统一管理 CAS 与一卡通两套令牌的生命周期。
 *
 * 令牌关系：
 *   CAS userToken（约 1 个月）
 *        └─(host/open)→ tid ─(getToken)→ 一卡通 accessToken（45 分钟）
 *
 * ⚠️ **不持久化密码**：userToken 过期后需要用户重新登录一次。换来的好处是设备上
 * 不存在可直接复用的账号密码。首次登录时把本设备在统一认证安全中心设为可信设备后，
 * 重新登录不再需要短信验证码。
 */
class AuthRepository(
    private val store: TokenStore,
    private val cas: CasClient,
    private val ecard: EcardClient,
) {


    // ── CAS 令牌 ──────────────────────────────────────────────────────

    /** 返回可用的 userToken；即将过期或已过期时返回 null（需要重新登录） */
    fun currentCasToken(): String? {
        val token = store.casUserToken ?: return null
        val expiresAt = Crypto.jwtExpiresAtMillis(token) ?: return null
        val remaining = expiresAt - System.currentTimeMillis()
        return if (remaining > CasClient.TOKEN_SAFETY_WINDOW_MS) token else null
    }

    fun isLoggedIn(): Boolean = currentCasToken() != null

    fun casTokenExpiresAt(): Long? = store.casUserToken?.let { Crypto.jwtExpiresAtMillis(it) }

    /**
     * 诊断用：只描述令牌形态，不返回令牌值。
     *
     * 登录接口返回 Success、但 [isLoggedIn] 仍为 false 时，用它区分
     * "令牌不是 JWT / 缺 exp" 与 "令牌已过期"，避免界面静默回到未登录。
     */
    fun casTokenShape(): String {
        val token = store.casUserToken ?: return "无令牌"
        val parts = token.split('.')
        val payload = parts.getOrNull(1)?.let { part ->
            runCatching {
                String(
                    android.util.Base64.decode(
                        part,
                        android.util.Base64.URL_SAFE or
                            android.util.Base64.NO_WRAP or
                            android.util.Base64.NO_PADDING,
                    ),
                    Charsets.UTF_8,
                )
            }.getOrDefault("")
        }.orEmpty()
        val keys = Regex("\"([^\"]+)\"\\s*:").findAll(payload)
            .map { it.groupValues[1] }.take(12).joinToString(",")
        return "段数=${parts.size}，长度=${token.length}，含exp=${payload.contains("\"exp\"")}，载荷字段=$keys"
    }

    /** 取可用的 userToken（教务等系统直接用这个当 Authorization） */
    fun requireCasToken(): String {
        currentCasToken()?.let { return it }
        // 从没登录过（或退出后本机没有令牌）→ 说「还没登录」；以前登录过、令牌过期/失效 → 说「登录已过期」。
        if (store.casUserToken.isNullOrEmpty()) {
            throw AppError.ReLoginRequired("还没登录，请先登录", notLoggedIn = true)
        }
        throw AppError.ReLoginRequired()
    }

    /**
     * 用当前 CAS 登录态换一张**服务票据地址**，用于让内嵌网页「打开即已登录」。
     *
     * 背景：图书馆预约那类学校自建 H5 认的是 CAS 的浏览器会话票据，不认我们手里的
     * userToken；直接打开裸地址会跳登录页，用户得在里面再登一次（TeishuCan 之所以
     * 点开就进去，就是因为它先换了票再打开）。
     *
     * @return 带 ticket 的地址；未登录或换票失败时返回 null —— 调用方应退回裸地址，
     *   行为与优化前一致，不会更差。
     */
    suspend fun libraryReservationTicketUrl(): String? = runCatchingCancellable {
        cas.serviceTicketUrl(requireCasToken(), CasClient.SERVICE_LIBRARY_RESERVATION)
    }.getOrElse { cause ->
        AppLog.w("CasTicket", "图书馆换票失败", cause)
        null
    }

    // ── 登录编排（账密 → 可能再要短信码 → 换令牌）─────────────────────

    suspend fun beginLogin(account: String, password: String): LoginStep {
        val detect = cas.detectMfa(account, password)
        val challenge = detect.challenge
        if (challenge != null) {
            // 立刻发一次短信，用户不用再点一次
            cas.sendSmsCode(challenge)
            // 密码先记住：网关自动认证要用（短信通过后走 submitSmsCode 再确认一次）
            store.noxAccount = account
            store.noxPassword = password
            return LoginStep.NeedSms(challenge)
        }
        // ⚠️ 即使不需要 MFA，也必须把 detect 返回的 state 传回去；
        // 传空字符串服务端会直接 400（exception.mfa.verify.error）。
        return persist(cas.login(account, password, mfaState = detect.state), account, password)
    }

    suspend fun resendSmsCode(challenge: MfaChallenge) {
        cas.sendSmsCode(challenge)
    }

    suspend fun submitSmsCode(
        account: String,
        password: String,
        challenge: MfaChallenge,
        code: String,
    ): LoginStep.Success {
        cas.verifySmsCode(challenge, code)
        // 同样要带上 state —— 它来自 /mfa/detect，短信校验通过后一并交给 passwordLogin
        val result = cas.login(account, password, mfaState = challenge.state)
        return persist(result, account, password)
    }

    private fun persist(
        result: CasClient.LoginResult,
        account: String,
        /** 非空时同步给统一身份验证网关自动认证用（加密存储，2026-11-12 用户拍板） */
        password: String? = null,
    ): LoginStep.Success {
        store.casUserToken = result.userToken
        store.casRefreshToken = result.refreshToken
        store.lastLoginAt = System.currentTimeMillis()
        if (password != null) {
            store.noxAccount = account
            store.noxPassword = password
        }
        // CAS 令牌换了，一卡通的二级令牌一起作废
        store.ecardAccessToken = null
        store.ecardRefreshToken = null
        store.ecardTokenAt = 0L
        return LoginStep.Success(account)
    }

    fun logout() {
        store.clearAll()
    }

    // ── 一卡通令牌（二级）──────────────────────────────────────────────

    /**
     * 拿到可用的 accessToken。命中缓存就直接用，否则用 userToken 换 tid 再换令牌。
     * 一卡通官方周期是 45 分钟，这里按 40 分钟提前刷新。
     */
    suspend fun requireEcardAccessToken(): String {
        val cached = store.ecardAccessToken
        val age = System.currentTimeMillis() - store.ecardTokenAt
        if (!cached.isNullOrEmpty() && age in 0 until EcardClient.TOKEN_TTL_MS) return cached

        val userToken = requireCasToken()
        val tid = ecard.fetchTid(userToken)
        val tokens = ecard.fetchTokens(tid)
        val now = System.currentTimeMillis()
        store.ecardAccessToken = tokens.accessToken
        store.ecardRefreshToken = tokens.refreshToken
        store.ecardTokenAt = now
        return tokens.accessToken
    }

    fun status(account: String?): TokenStatus = TokenStatus(
        loggedIn = isLoggedIn(),
        casExpiresAt = casTokenExpiresAt(),
        lastLoginAt = store.lastLoginAt,
        ecardTokenAt = store.ecardTokenAt,
        account = account,
    )
}
