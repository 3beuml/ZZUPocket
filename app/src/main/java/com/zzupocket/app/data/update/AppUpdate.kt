package com.zzupocket.app.data.update

import android.content.Context
import com.zzupocket.app.AppGraph
import com.zzupocket.app.core.AppVersion
import com.zzupocket.app.domain.AppReleaseRules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** 展示模型本体在 `domain/AppRelease.kt`（ui 直接渲染它） */
typealias AppRelease = com.zzupocket.app.domain.AppRelease

/**
 * 检测更新的纯逻辑（有单测，见 AppUpdateTest）。
 *
 * 版本比较刻意用 **versionName 语义比较**而不是 versionCode：
 * versionCode 是构建期间的数字，远端 release 只有 tag/versionName，
 * 用同一口径即可；激进用户从 0.32.4 direct 跳 0.33.0 也天然正确。
 */
object AppUpdate {

    /** 版本比较（纯逻辑本体在 `core/AppVersion.kt`，界面也要用） */
    fun compareVersions(a: String?, b: String?): Int = com.zzupocket.app.core.AppVersion.compare(a, b)

    /**
     * 红点 = 远端有比本地**新**的版本，且不是用户已经点过「不再提醒」的那一个。
     * 屏蔽只认具体版本：之后出了更新的版本，仍然会提醒 —— 所以这里只判不等。
     */
    fun shouldShowDot(current: String?, latest: String?, muted: String?): Boolean =
        AppVersion.shouldShowDot(current, latest, muted)

    /** 本机 versionName；读不到（理论不可能）返回空串，红点判定的所有比较都按「最旧」处理 */
    fun localVersion(context: Context): String =
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: ""
}
/**
 * GitHub Releases 的只读拉取。公开仓不需要 token；访问 `api.github.com` 即可，`github.com` 被校园网拦也不影响检测。
 *
 * 拉列表而不是 `/releases/latest`：后者只返回最新稳定版，预发布版本永远看不到。
 * 这里只负责把全部候选（含预发布）解析出来，选哪个由 [AppReleaseRules.latestForChannel] 做纯逻辑。
 */
object AppReleaseClient {

    private const val RELEASES_URL =
        "https://api.github.com/repos/3beuml/ZZUPocket/releases?per_page=30"

    /** 检测只求「问一下」：起连/整次都用短超时，开屏静默场景与手动场景都不该卡很久 */
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    /** 最近 30 个 Release（GitHub 侧已按创建时间倒序）；失败返回 null，交给界面显示网络不通。 */
    suspend fun releases(): List<AppRelease>? = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(RELEASES_URL)
                .header("Accept", "application/vnd.github+json")
                .build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val root = json.parseToJsonElement(response.body?.string().orEmpty()).jsonArray
                root.mapNotNull { element -> parseRelease(element.jsonObject) }
            }
        }.getOrNull()
    }

    private fun parseRelease(root: kotlinx.serialization.json.JsonObject): AppRelease? {
        if (root["draft"]?.jsonPrimitive?.content.equals("true", ignoreCase = true)) return null
        val tag = root["tag_name"]?.jsonPrimitive?.content?.trim().orEmpty()
        val version = AppReleaseRules.normalizeReleaseVersion(tag) ?: return null
        val assets = root["assets"]?.jsonArray ?: JsonArray(emptyList())
        val apk = assets.map { it.jsonObject }
            .firstOrNull { (it["name"]?.jsonPrimitive?.content ?: "").endsWith(".apk", ignoreCase = true) }
        val flaggedPrerelease = root["prerelease"]?.jsonPrimitive?.content.equals("true", ignoreCase = true)
        return AppRelease(
            version = version,
            notes = root["body"]?.jsonPrimitive?.content.orEmpty(),
            pageUrl = root["html_url"]?.jsonPrimitive?.content
                ?: "https://github.com/3beuml/ZZUPocket/releases/tag/$tag",
            downloadUrl = apk?.get("browser_download_url")?.jsonPrimitive?.content,
            // 版本号带 -rcN 即使 GitHub 标错也按预发布；正式版通道不能把它放给用户。
            isPrerelease = flaggedPrerelease || AppVersion.isPrerelease(version),
        )
    }
}

/**
 * 检测更新的进程内状态中心：设置页入口、弹窗、dock 角标共享同一份。
 *
 *  · 开屏静默查一次（[checkSilently]，失败无声，红点不误报也不打扰）；
 *  · 手动查（[checkExplicit]）给弹窗完整的 Checking→结论 状态；
 *  · 「不再提醒」落在 UiPrefsStore（[setUpdateMutedVersion]），重启后依然生效。
 */
object UpdateCenter {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _releases = MutableStateFlow<List<AppRelease>?>(null)
    /** 最近一次拉到的全部 Release（含预发布）；null = 还没查到过/网络失败（不等于没有新版） */
    val releases: StateFlow<List<AppRelease>?> = _releases


    private val _phase = MutableStateFlow<com.zzupocket.app.domain.UpdatePhase>(
        com.zzupocket.app.domain.UpdatePhase.Idle,
    )
    val phase: StateFlow<com.zzupocket.app.domain.UpdatePhase> = _phase

    /** 被「不再提醒」的版本号；持久化在 UiPrefsStore，重启后依然生效 */
    val mutedVersion: StateFlow<String?> =
        AppGraph.uiPrefsStore.flow
            .map { it.updateMutedVersion }
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /** 静默检查：只改 [releases]，失败保持 null（红点自然不亮） */
    fun checkSilently() {
        scope.launch { _releases.value = AppReleaseClient.releases() }
    }

    /** 手动检查：完整走一遍 Checking → Done，结论状态由 phase + release 表达 */
    fun checkExplicit() {
        scope.launch {
            _phase.value = com.zzupocket.app.domain.UpdatePhase.Checking
            val result = AppReleaseClient.releases()
            _releases.value = result
            _phase.value = com.zzupocket.app.domain.UpdatePhase.Done
        }
    }

    suspend fun setUpdateMutedVersion(v: String?) {
        AppGraph.uiPrefsStore.setUpdateMutedVersion(v)
    }
}
