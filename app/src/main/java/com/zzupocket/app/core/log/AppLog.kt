package com.zzupocket.app.core.log

import android.util.Log
import com.zzupocket.app.BuildConfig

/**
 * 统一的日志出口。
 *
 * ## 为什么不直接用 `Log.*`
 *
 * `Log.*` 只进 logcat：**用户导出诊断日志时拿不到**。而用户报障时真正需要的证据
 * （CAS 跳转链路、网关拦截、GMS 探测、课件解析失败）恰好都在那些 `Log.*` 里 ——
 * 项目对外承诺「失败可解释」，但证据留在开发者才能看到的地方，等于没有。
 *
 * 所以 `src/main` 下的业务日志都走这里：**重要级别落盘**，其余只进 logcat。
 *
 * ## 级别怎么分
 *
 * | 级别 | 落盘 | 用途 |
 * |---|---|---|
 * | [d] / [i] | ❌ 只 logcat | 高频过程信息（"冷却中，跳过"这类），落盘会淹没关键事件 |
 * | [w] / [e] | ✅ 落盘 | 失败与异常。用户报障时最需要的正是这些 |
 *
 * 这个分法是**刻意**的：如果所有级别都落盘，512 KB 的滚动窗口几天就被过程日志填满，
 * 真正的失败反而被挤掉。
 *
 * ## 脱敏
 *
 * 落盘前由 [RollingLog] 统一做脱敏（令牌、cookie、授权头、学号、手机号），
 * 调用方不需要自己处理。
 *
 * ## debug 构建
 *
 * debug 构建下 [d] 与 [i] 仍写 logcat（方便开发时 tail），release 下 [i] 也照样写
 * logcat —— 保持原有可观测性，只是多了一条落盘通路。
 */
object AppLog {

    /** 过程信息。只进 logcat，不落盘。 */
    fun d(tag: String, message: String) {
        if (BuildConfig.DEBUG) Log.d(tag, message)
    }

    /** 关键成功事件。只进 logcat，不落盘（失败才是需要事后回溯的）。 */
    fun i(tag: String, message: String) {
        Log.i(tag, message)
    }

    /** 可恢复的失败。落盘 —— 用户报障时最常需要的就是这一档。 */
    fun w(tag: String, message: String, throwable: Throwable? = null) {
        if (throwable != null) Log.w(tag, message, throwable) else Log.w(tag, message)
        RollingLog.event(tag, message, throwable)
    }

    /** 不可恢复的失败 / 异常。落盘。 */
    fun e(tag: String, message: String, throwable: Throwable? = null) {
        if (throwable != null) Log.e(tag, message, throwable) else Log.e(tag, message)
        RollingLog.event(tag, message, throwable)
    }
}
