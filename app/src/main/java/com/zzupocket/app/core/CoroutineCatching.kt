package com.zzupocket.app.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout

/**
 * 协程里用的 `runCatching`：**非取消**异常照常装进 `Result.failure`，取消则原样重抛。
 *
 * 为什么不能用标准库 `runCatching`：
 *  - 它捕获 `Throwable`，把 [CancellationException]（含 `withTimeout` 抛的
 *    [TimeoutCancellationException]）一起吞掉并当成普通失败；
 *  - 于是协程已经被取消，后面的 `onFailure` / fallback 还会继续写状态、清 loading、
 *    弹「读取失败」或「超时」、落库、发通知，把取消误报成业务失败继续走降级；
 *  - 内层 `runCatching { suspend 调用 }` 还会把**外部取消**吞成空列表 / 默认值，
 *    让调用方以为「读到了但没有数据」而继续走成功分支、写入半截状态。
 *
 * 关于 `withTimeout` 的事实前提（kotlinx-coroutines 1.9.0 实测）：`withTimeout` 到点后即使
 * 块内把 `CancellationException` 吞掉并正常返回，`withTimeout` 仍会抛出
 * `TimeoutCancellationException`；`withTimeoutOrNull` 仍返回 null。所以「超时保护失效」
 * **不是**内层 `runCatching` 的后果；真正的风险是上面两条——**非超时的取消**被吞后继续
 * 写状态 / 落库 / 发请求，以及取消被当成失败展示给用户。
 *
 * ## 什么时候用
 *  - `runCatching { ... }` 块里**直接或间接调用了 suspend 函数**（网络 / Room / DataStore /
 *    `withTimeout` / `Flow.first()` / 其他 suspend 工具）→ 用本函数；
 *  - 块内是纯计算 / 阻塞式平台 API，错误处理与取消无关 → 标准库 `runCatching` 即可。
 *
 * ## 语义
 *  - 正常返回 → `Result.success(value)`；
 *  - 普通 `Throwable` → `Result.failure(throwable)`（与 `runCatching` 完全一致，
 *    原有 fallback / 日志 / 文案路径不变）；
 *  - [CancellationException]（包括 [TimeoutCancellationException]）→ 原样抛出，
 *    由调用方协程树 / 外层 `withTimeout` 边界处理。
 *
 * ⚠️ 若 `withTimeout` 就在你的块里、且「超时」应当作为**业务失败**展示给用户，
 * 不要用本函数包住整个 `withTimeout`（超时会漏出去取消整个协程）；
 * 改用 [runCatchingWithTimeout]，或在 `withTimeout` 边界显式
 * `catch (e: TimeoutCancellationException)` 后转成失败。
 */
@Suppress("TooGenericExceptionCaught") // 与标准库 runCatching 等价：只把「非取消」的 Throwable 收进 Result
public inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }

/**
 * 带超时预算的协程安全捕获，**只用于「超时 = 本轮业务失败，要交给调用方展示」的边界**。
 *
 * - 正常返回 → `Result.success(value)`；
 * - 块内普通异常 → `Result.failure(原异常)`；
 * - 本次 [withTimeout] 到点 → `Result.failure(TimeoutCancellationException)`，调用方按原样
 *   的 `onFailure` 逻辑给出「X 秒没有响应」之类提示（[com.zzupocket.app.core.toFailurePresentation]
 *   已把 `TimeoutCancellationException` 当超时/网络类处理）；
 * - 调用方自身被取消（切页、刷新被新请求顶掉等）→ 原样抛出 `CancellationException`，
 *   不会落入 `Result.failure`。
 *
 * 与标准库 `runCatching { withTimeout(...) { ... } }` 的差别：后者在**外部取消**时也会
 * 捕获 `CancellationException`，把整轮取消当成失败交给 `onFailure`（或依赖 `onFailure`
 * 里手工分辨 `TimeoutCancellationException` 再静默）；本函数把两种取消拆开：
 * 自己的超时是失败，别人的取消仍是取消。
 *
 * 块内若还有嵌套的 `runCatching`，必须同样可取消（[runCatchingCancellable]），
 * 否则内层会把超时异常吞掉，`withTimeout` 仍然失效。
 */
@Suppress("TooGenericExceptionCaught") // 与标准库 runCatching 等价：只把「非取消」的 Throwable 收进 Result
public suspend fun <T> runCatchingWithTimeout(
    timeoutMillis: Long,
    block: suspend CoroutineScope.() -> T,
): Result<T> =
    try {
        Result.success(withTimeout(timeoutMillis, block))
    } catch (e: TimeoutCancellationException) {
        // 区分「自己的超时」与「外层已取消」：外层 Job 已取消时继续按取消上抛，
        // 不能把整轮取消当成本次超时的业务失败去写状态。
        currentCoroutineContext().ensureActive()
        Result.failure(e)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }
