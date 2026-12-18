package com.zzupocket.app.domain.news

/**
 * 资讯雷达一次刷新失败的类型化描述（[com.zzupocket.app.data.news.NewsRepository] 产出，
 * 界面层经 `NewsFailureMapping` 翻译成统一的 [com.zzupocket.app.core.FailurePresentation]）。
 *
 * 三种失败的用户含义完全不同，不能只留一句字符串：
 *  - [AllFailed]：所有栏目都没取到数据（通常是网络问题）；
 *  - [NoContent]：请求到页面了，却一条可读资讯都没解析到（可能是页面改版或栏目暂时为空）；
 *  - [Partial]：一部分栏目刷新失败，其余栏目已更新（灰底提示即可，不吓人）。
 */
sealed interface NewsRefreshFailure {
    /** 没能更新的栏目名（中文 label，按栏目顺序）。 */
    val failedSections: List<String>

    /** 兼容旧 `NewsRepository.lastError` 的字符串口径（新界面不再直接展示）。 */
    val legacyMessage: String

    /** 所有栏目都请求失败（没有任何栏目返回成功）。 */
    data class AllFailed(
        override val failedSections: List<String>,
        val cause: Throwable? = null,
    ) : NewsRefreshFailure {
        override val legacyMessage: String get() = "网络不可用，请检查网络后重试"
    }

    /**
     * 至少有一个栏目请求成功，但没有任何栏目解析出内容（或只有部分栏目请求成功且全都为空）。
     *
     * @property blankSections 请求成功但解析为空的栏目
     * @property cause 若有栏目请求失败，这里保留第一个失败原因供展开区反馈
     */
    data class NoContent(
        override val failedSections: List<String>,
        val blankSections: List<String>,
        val cause: Throwable? = null,
    ) : NewsRefreshFailure {
        override val legacyMessage: String get() = "没有读到资讯"
    }

    /** 部分栏目刷新失败，其余栏目有内容；只提示未更新栏目。 */
    data class Partial(
        override val failedSections: List<String>,
        val cause: Throwable? = null,
    ) : NewsRefreshFailure {
        override val legacyMessage: String
            get() = failedSections.joinToString("、", prefix = "部分栏目暂未更新：")
    }
}
