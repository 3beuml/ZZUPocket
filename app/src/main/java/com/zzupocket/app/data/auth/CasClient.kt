package com.zzupocket.app.data.auth

import com.zzupocket.app.core.AppError
import com.zzupocket.app.core.log.AppLog
import com.zzupocket.app.core.sanitizeUrlForDisplay
import com.zzupocket.app.domain.MfaChallenge
import com.zzupocket.app.core.crypto.Crypto

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.TimeUnit

/**
 * 郑州大学统一认证（App 端 JWT 流程）。
 *
 * 协议逐条对齐 ZZU.Py 的 `CASClient`（MIT），没有一处是靠猜的：
 *
 *  1. GET  /token/jwt/publicKey                        → PEM 公钥
 *  2. POST /token/mfa/detect?username&password&deviceId → {state, need, mfaTypeSecurePhone}
 *     （需要 MFA 时）
 *  3. GET  /token/mfa/initByType/securephone?state      → {gid, attestServerUrl}
 *  4. POST {attest}/api/guard/securephone/send          → 发短信
 *  5. POST {attest}/api/guard/securephone/valid         → 校验，data.status 必须为 2
 *  6. POST /token/password/passwordLogin?username&password&appId&osType&geo&deviceId&clientId&mfaState
 *                                                       → {idToken, refreshToken}
 *
 * ⚠️ 两个易错点：
 *  - 第 2、6 步的参数在 **query string 上**，不是 JSON body（POST 一个空 body）。
 *  - 登录相关请求的 UA 必须是 `SWSuperApp/1.1.1()`，只有取公钥那一步用 `okhttp/3.12.1`。
 */
class CasClient(
    private val client: OkHttpClient,
    private val json: Json,
    private val deviceId: String,
) {

    @Serializable
    private data class Envelope<T>(val code: Int = -1, val message: String? = null, val data: T? = null)

    @Serializable
    private data class LoginData(val idToken: String, val refreshToken: String)

    @Serializable
    private data class MfaDetectData(
        val state: String = "",
        val need: Boolean = false,
        val mfaTypeSecurePhone: Boolean = false,
    )

    @Serializable
    private data class MfaInitData(val gid: String = "", val attestServerUrl: String? = null)

    @Serializable
    private data class MfaVerifyData(val status: Int = -1, val result: String? = null)

    data class LoginResult(val userToken: String, val refreshToken: String)

    /**
     * /mfa/detect 的结果。
     *
     * ⚠️ **`state` 必须始终保留并传给 passwordLogin**，即使 `required == false`。
     * 传空字符串会让服务端返回 400 `exception.mfa.verify.error`
     * （已在电脑端对这个接口实测确认）。这是最容易漏的一处。
     */
    data class MfaDetectResult(
        val state: String,
        val required: Boolean,
        val challenge: MfaChallenge?,
    )

    private var publicKey: RSAPublicKey? = null

    private suspend fun ensurePublicKey(): RSAPublicKey = publicKey ?: withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(PUBLIC_KEY_URL)
            .header("User-Agent", UA_PUBLIC_KEY)
            .get()
            .build()
        val pem = execute(request)
        val key = try {
            Crypto.parseRsaPublicKey(pem.toByteArray(Charsets.UTF_8))
        } catch (e: Exception) {
            throw AppError.Parse("认证服务公钥格式无效", e)
        }
        publicKey = key
        key
    }

    /**
     * 第一步：检测是否需要 MFA，并拿到 state。
     *
     * 返回的 `state` 无论是否要求 MFA 都必须保留，登录时要原样传回去。
     */
    suspend fun detectMfa(account: String, password: String): MfaDetectResult {
        val key = ensurePublicKey()
        val url = MFA_DETECT_URL.toHttpUrl().newBuilder()
            .addQueryParameter("username", Crypto.encryptAndEncode(account, key))
            .addQueryParameter("password", Crypto.encryptAndEncode(password, key))
            .addQueryParameter("deviceId", deviceId)
            .build()

        val body = execute(
            Request.Builder().url(url).header("User-Agent", UA_APP)
                .post("".toRequestBody(null)).build(),
        )
        val env = try {
            json.decodeFromString<Envelope<MfaDetectData>>(body)
        } catch (e: Exception) {
            throw AppError.Parse("MFA 检测响应无法解析", e)
        }
        if (env.code != 0) {
            if (env.code == 1) throw AppError.BadCredentials(env.message ?: "学号或密码错误")
            throw AppError.Server(env.code, env.message ?: "MFA 检测失败")
        }
        val data = env.data ?: throw AppError.Parse("MFA 检测响应缺少 data")
        if (!data.need) {
            // 不需要 MFA —— 但 state 仍要留着给 login 用
            return MfaDetectResult(state = data.state, required = false, challenge = null)
        }
        if (!data.mfaTypeSecurePhone) {
            throw AppError.Server(0, "该账号不支持手机号 MFA，无法在此 App 登录")
        }
        // 初始化手机号 MFA，拿 gid
        val initUrl = MFA_INIT_URL.toHttpUrl().newBuilder()
            .addQueryParameter("state", data.state)
            .build()
        val initBody = execute(
            Request.Builder().url(initUrl).header("User-Agent", UA_APP).get().build(),
        )
        val initEnv = try {
            json.decodeFromString<Envelope<MfaInitData>>(initBody)
        } catch (e: Exception) {
            throw AppError.Parse("手机号 MFA 初始化响应无法解析", e)
        }
        val init = initEnv.data
        if (initEnv.code != 0 || init == null || init.gid.isEmpty()) {
            throw AppError.Server(initEnv.code, initEnv.message ?: "手机号 MFA 初始化失败")
        }
        return MfaDetectResult(
            state = data.state,
            required = true,
            challenge = MfaChallenge(
                state = data.state,
                gid = init.gid,
                attestBaseUrl = init.attestServerUrl?.takeIf { it.isNotBlank() } ?: ATTEST_BASE,
            ),
        )
    }

    /** 发送短信验证码 */
    suspend fun sendSmsCode(challenge: MfaChallenge) {
        val body = execute(
            Request.Builder()
                .url(attestUrl(challenge, "api/guard/securephone/send"))
                .header("User-Agent", UA_APP)
                .post(json.encodeToString(SendSmsBody.serializer(), SendSmsBody(gid = challenge.gid))
                    .toRequestBody(JSON_MEDIA))
                .build(),
        )
        val env = try {
            json.decodeFromString<Envelope<MfaVerifyData>>(body)
        } catch (e: Exception) {
            throw AppError.Parse("短信发送响应无法解析", e)
        }
        if (env.code != 0) throw AppError.Server(env.code, env.message ?: "短信验证码发送失败")
    }

    /** 校验短信验证码 */
    suspend fun verifySmsCode(challenge: MfaChallenge, code: String) {
        val payload = json.encodeToString(
            VerifySmsBody.serializer(),
            VerifySmsBody(gid = challenge.gid, code = code),
        )
        val body = execute(
            Request.Builder()
                .url(attestUrl(challenge, "api/guard/securephone/valid"))
                .header("User-Agent", UA_APP)
                .post(payload.toRequestBody(JSON_MEDIA))
                .build(),
        )
        val env = try {
            json.decodeFromString<Envelope<MfaVerifyData>>(body)
        } catch (e: Exception) {
            throw AppError.Parse("验证码校验响应无法解析", e)
        }
        if (env.code != 0) throw AppError.Server(env.code, env.message ?: "验证码校验失败")
        if (env.data?.status != 2) throw AppError.Server(0, "验证码错误或已过期")
    }

    /** 最后一步：账密登录，拿 idToken / refreshToken */
    suspend fun login(
        account: String,
        password: String,
        mfaState: String,
    ): LoginResult {
        val key = ensurePublicKey()
        val url = LOGIN_URL.toHttpUrl().newBuilder()
            .addQueryParameter("username", Crypto.encryptAndEncode(account, key))
            .addQueryParameter("password", Crypto.encryptAndEncode(password, key))
            .addQueryParameter("appId", APP_ID)
            .addQueryParameter("osType", OS_TYPE)
            .addQueryParameter("geo", "")
            .addQueryParameter("deviceId", deviceId)
            .addQueryParameter("clientId", "")
            .addQueryParameter("mfaState", mfaState)
            .build()

        val body = execute(
            Request.Builder().url(url).header("User-Agent", UA_APP)
                .post("".toRequestBody(null)).build(),
        )
        val env = try {
            json.decodeFromString<Envelope<LoginData>>(body)
        } catch (e: Exception) {
            throw AppError.Parse("登录响应无法解析", e)
        }
        val data = env.data
        if (env.code != 0 || data == null) {
            val msg = env.message ?: "未知错误"
            if (env.code != 0 && msg.contains("密码")) throw AppError.BadCredentials(msg)
            throw AppError.Server(env.code, msg)
        }
        return LoginResult(userToken = data.idToken, refreshToken = data.refreshToken)
    }

    private fun attestUrl(challenge: MfaChallenge, path: String): String =
        challenge.attestBaseUrl.trimEnd('/') + "/" + path.trimStart('/')

    /**
     * 用 `userToken` 向 CAS 换一张**服务票据（service ticket）**，返回带票据的完整跳转地址。
     *
     * 为什么需要：图书馆那类学校自建 H5 认的是 **CAS 的浏览器会话票据**，不认我们手里的
     * `userToken`。直接打开裸地址，页面会认为「没登录」并跳登录页——用户得在里面再登一次。
     * 拿 token 去 `/cas/a/login?service=...` 换一张一次性票据，把返回的 Location 直接交给
     * WebView，打开时就已经是登录态（TeishuCan / libzzu 的做法）。
     *
     * @param service 目标系统在 CAS 注册的 service 地址（必须与学校侧登记的完全一致）
     * @return 带 ticket 的重定向地址；拿不到时返回 null（调用方据此退回裸地址，不比原来差）
     */
    suspend fun serviceTicketUrl(userToken: String?, service: String): String? =
        withContext(Dispatchers.IO) {
            if (service.isBlank() || userToken.isNullOrBlank()) return@withContext null
            val url = "$BASE/cas/a/login".toHttpUrl().newBuilder()
                .addQueryParameter("service", service)
                .build()
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", UA_APP)
                // 与 libzzu 一致：Cookie 与头都带一份，服务端对两种读法都认
                .header("Cookie", "X-Id-Token=$userToken")
                .header("X-Id-Token", userToken)
                .get()
                .build()
            runCatching {
                // 必须**不跟随重定向**：票据就在 302 的 Location 里
                noRedirectClient().newCall(request).execute().use { response ->
                    val location = response.header("Location")
                    if (location.isNullOrBlank()) {
                        // 换票失败是用户登录链最常断的一环，落盘才能在报障时回溯
                        AppLog.w(TAG, "换票无 Location：HTTP ${response.code} service=${service.take(60)}")
                        null
                    } else {
                        // Location 带一次性 ticket（query 参数）：日志只留 scheme+host+path，与失败卡同一口径。
                        AppLog.i(TAG, "换票成功 HTTP ${response.code} → ${sanitizeUrlForDisplay(location)}")
                        location
                    }
                }
            }.getOrElse { cause ->
                AppLog.w(TAG, "换票失败 service=${service.take(60)}", cause)
                null
            }
        }

    private suspend fun execute(request: Request): String = withContext(Dispatchers.IO) {
        val response = try {
            client.newCall(request).execute()
        } catch (e: IOException) {
            throw AppError.Network("无法连接认证服务器，请检查网络", e)
        }
        response.use {
            val text = it.body?.string().orEmpty()
            if (it.isSuccessful) return@use text

            // 服务端的 message 字段通常直接说明原因（例如 exception.mfa.verify.error），
            // 一定要带出来 —— 否则界面上只剩一个 HTTP 状态码，无法定位。
            val serverMsg = Regex("\"message\"\\s*:\\s*\"([^\"]*)\"").find(text)?.groupValues?.get(1)
            val detail = buildString {
                append("HTTP ${it.code}")
                if (!serverMsg.isNullOrBlank()) append("：$serverMsg")
                append("（${request.url.encodedPath}）")
            }
            if (it.code == 401 || it.code == 403) throw AppError.BadCredentials(detail)
            throw AppError.Server(it.code, detail)
        }
    }

    @Serializable
    private data class SendSmsBody(val gid: String)

    @Serializable
    private data class VerifySmsBody(val gid: String, val code: String)

    companion object {
        const val APP_VERSION = "SWSuperApp/1.1.1"
        const val APP_ID = "com.supwisdom.zzu"
        const val OS_TYPE = "android"

        private const val TAG = "CasTicket"

        private val UA_APP = "$APP_VERSION()"
        private const val UA_PUBLIC_KEY = "okhttp/3.12.1"

        /** 图书馆空间预约在 CAS 注册的 service 地址（与 libzzu 的 LIBRARY_RESERVATION_URL 一致）。 */
        const val SERVICE_LIBRARY_RESERVATION = "http://order.lib.zzu.edu.cn/v4/login/cas"

        /**
         * 换票专用 client：**必须关闭自动重定向**，否则 OkHttp 会把 302 跟到底，
         * 票据所在的 Location 头就取不到了。
         */
        private val redirectlessClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .build()
        }

        internal fun noRedirectClient(): OkHttpClient = redirectlessClient

        private const val BASE = "https://cas.s.zzu.edu.cn"
        private const val PUBLIC_KEY_URL = "$BASE/token/jwt/publicKey"
        private const val LOGIN_URL = "$BASE/token/password/passwordLogin"
        private const val MFA_DETECT_URL = "$BASE/token/mfa/detect"
        private const val MFA_INIT_URL = "$BASE/token/mfa/initByType/securephone"
        private const val ATTEST_BASE = "$BASE/attest/api/guard"

        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        /** userToken 剩余不足这个时间就认为需要重新登录（对齐 zzupy 的 15 分钟提前量） */
        val TOKEN_SAFETY_WINDOW_MS: Long = TimeUnit.MINUTES.toMillis(15)
    }
}
