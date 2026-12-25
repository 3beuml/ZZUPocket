package com.zzupocket.app.domain

import com.zzupocket.app.core.AppVersion

/**
 * 检测更新的纯选择逻辑（不碰网络/Android，UI 可以直接用）。
 *
 * 版本比较用 [AppVersion.compare]，不依赖 GitHub 返回顺序：
 *  · 正式版通道只从非预发布里选版本号最大的；
 *  · 预发布通道从正式版 + 预发布里选版本号最大的 —— `1.0.0-rc1` 之后出了正式 `1.0.0`
 *    也会正确提示升级；旧 RC 不会盖掉更新的正式版。
 */
object AppReleaseRules {

    private val RELEASE_VERSION = Regex("^[vV]?(\\d+\\.\\d+\\.\\d+(?:-rc\\d+)?)$")

    /**
     * GitHub 的 release tag 归一成 App 的 versionName；不认识的 tag（archive/、alpha 等）返回 null。
     * 只认本仓库发版规范会产出的 `X.Y.Z` / `X.Y.Z-rcN`，避免把无关标签当成可用版本。
     */
    fun normalizeReleaseVersion(tag: String?): String? =
        RELEASE_VERSION.matchEntire(tag?.trim().orEmpty())?.groupValues?.get(1)

    /** 选择某通道的候选。版本号带 -rcN 的即使 GitHub 标错也按预发布，不能放给正式版通道。 */
    fun latestForChannel(releases: List<AppRelease>, channel: UpdateChannel): AppRelease? =
        releases
            .filter { channel == UpdateChannel.PRERELEASE || !(it.isPrerelease || AppVersion.isPrerelease(it.version)) }
            .maxWithOrNull { a, b -> AppVersion.compare(a.version, b.version) }

    /** 红点跟当前通道走：正式版通道永远不因预发布亮红点；屏蔽仍按具体版本号。 */
    fun shouldShowUpdateDot(
        current: String?,
        releases: List<AppRelease>,
        channel: UpdateChannel,
        muted: String?,
    ): Boolean = AppVersion.shouldShowDot(current, latestForChannel(releases, channel)?.version, muted)
}
