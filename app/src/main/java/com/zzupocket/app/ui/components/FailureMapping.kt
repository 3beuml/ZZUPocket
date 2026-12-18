package com.zzupocket.app.ui.components

import com.zzupocket.app.AppGraph
import com.zzupocket.app.core.FailurePresentation
import com.zzupocket.app.core.toFailurePresentation

/**
 * 页面 / ViewModel 里把异常转成**统一失败呈现**的入口：网络是否在线从 [AppGraph] 取。
 *
 * 纯 JVM 单测里 AppGraph 没初始化 → [AppGraph.isOnline] 保守返回 true，即默认走
 * 「有网但访问不到校内服务」；「断网」分支的分类由 core 的 `FailurePresentationTest` 覆盖。
 */
fun Throwable.toPageFailure(dataAsOf: Long? = null): FailurePresentation =
    toFailurePresentation(dataAsOf = dataAsOf, isOnline = AppGraph.isOnline())
