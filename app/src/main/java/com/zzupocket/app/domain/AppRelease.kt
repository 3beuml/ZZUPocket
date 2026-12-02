package com.zzupocket.app.domain

/**
 * 一次可用的「新版本」信息。字段全部来自 GitHub Releases 的 latest 接口：
 *
 *  · [version] —— tag 去掉 v/V 前缀后的主版本（与本地 versionName 同口径比较）；
 *  · [notes]   —— release body，就是发布时写的更新说明；
 *  · [pageUrl] —— release 页（浏览器兜底入口）；
 *  · [downloadUrl] —— assets 里第一个 .apk 的直链（走 GitHub 的 CDN，校园网直连不保证）。
 *
 * 它是 ui 直接渲染的展示模型（"更多"页的更新弹窗），所以放领域层，
 * 不让界面为了一个类型注解去 import data.update。
 */
data class AppRelease(
    val version: String,
    val notes: String,
    val pageUrl: String,
    val downloadUrl: String?,
)

/** 手动检查更新的阶段性状态（弹窗用来显示「正在检查 / 已是最新 / 网络不通」） */
sealed interface UpdatePhase {
    data object Idle : UpdatePhase
    data object Checking : UpdatePhase
    data object Done : UpdatePhase
}
