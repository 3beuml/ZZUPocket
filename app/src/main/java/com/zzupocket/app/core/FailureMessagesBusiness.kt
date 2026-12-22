package com.zzupocket.app.core

/**
 * 「学校按业务规则拒绝」的文案（[FailurePresentation] 的生成细则之一）。
 *
 * 和 `FailureMessages.kt` 分开放，只因为那个文件已经到了单文件函数数的静态检查上限；
 * 入口同样是 [toFailurePresentation]，改文案时两边一起看。
 */

/**
 * 学校按业务规则拒绝（`success=false`）：原因由学校给出，原样放在「原因」里。
 *
 * 不套「接口改版」或「稍后重试」：这类失败重试和重新登录都没用，用户要看的就是学校那句话。
 * 以前电量接口的 `success=false` 没被检查，一路走到「没有 quantity 字段」，
 * 用户看到的是「学校接口返回了看不懂的数据」。
 */
internal fun businessPresentation(e: AppError.Business, dataAsOf: Long?): FailurePresentation = FailurePresentation(
    kind = FailureKind.SERVER_ERROR,
    title = "学校系统没有完成这次查询",
    reason = e.message?.takeIf { it.isNotBlank() } ?: "学校没有说明原因。",
    action = FailureAction.RETRY,
    actionLabel = "重试",
    why = "学校服务按业务规则拒绝了这次请求，并把原因写在了上面。这不是网络问题，也不是登录过期或接口改版。",
    whatToDo = "按上面的原因处理（常见的是房间或账号在学校那边没有绑定、没有开通）。" +
        "原因看不懂或反复出现时，请到「${NavPaths.FEEDBACK}」导出日志反馈。",
    dataAsOf = dataAsOf,
)
