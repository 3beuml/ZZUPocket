package com.zzupocket.app.core

/**
 * 反馈问题用的纯文本（不依赖 Android，可单测）。
 *
 * 只拼版本号、构建号、设备型号与 Android 版本，不包含学号、房间号、令牌等个人信息。
 * 这些内容必须由用户主动点「复制环境信息」才会进剪贴板。
 */
object FeedbackText {

    const val ISSUE_URL = "https://github.com/3beuml/ZZUPocket/issues/new?template=rc_feedback.yml"

    fun environmentInfo(
        versionName: String,
        versionCode: Long,
        deviceModel: String,
        androidRelease: String,
        sdkInt: Int,
    ): String {
        val version = versionName.trim().ifBlank { "unknown" }
        val device = deviceModel.trim().ifBlank { "unknown" }
        val android = androidRelease.trim().ifBlank { "unknown" }
        return buildString {
            append("ZZUPocket ").append(version).append(" (").append(versionCode).append(")")
            if (AppVersion.isPrerelease(version)) append(" · 预发布")
            append(" · ").append(device).append(" · Android ").append(android).append(" (API ").append(sdkInt).append(")")
        }
    }
}
