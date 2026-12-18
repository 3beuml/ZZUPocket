package com.zzupocket.app.ui.widget

import com.zzupocket.app.data.widget.WidgetSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 刷新防抖窗口：连续触发（例如用户在组件设置页连点两个开关）在窗口内只合并成一次刷新 */
const val WIDGET_REFRESH_DEBOUNCE_MS = 300L

/** 相邻两个组件 provider 的渲染间隔：避免多个 RemoteViews 同时密集 `updateAppWidget` 把系统拖住 */
const val WIDGET_PROVIDER_SPACING_MS = 300L

/**
 * 尾沿（trailing）防抖调度器：**300ms 窗口内的多次触发只执行一次 [onFlush]，且最后一次触发不丢**。
 *
 * ## 为什么不是"每次 request 自己 delay 再判断"
 * 触发刷新的大多是 `lifecycleScope.launch` / `goAsync()` 里的临时协程：如果计时器挂在调用方
 * 身上，用户切走页面（作用域取消）会把最后一次触发一起取消。所以计时器统一挂在构造时注入的
 * 长期作用域上（生产 = `AppGraph.applicationScope`，进程级、SupervisorJob），调用方只等待结果。
 *
 * ## 行为
 *  - 每次 [request] 把待刷新标记往后推 [debounceMs] 并取消尚未到点的旧计时器；
 *  - 窗口到点时只跑一次 [onFlush]；所有等待中的调用方在 flush 结束后一起返回；
 *  - 两次触发间隔 > 窗口 → 各自 flush 一次；
 *  - flush 进行中再来新触发：旧 flush 不会被取消（它已到点），新触发在窗口后安排下一轮；
 *    且新调用方会等到**自己那一轮** flush 结束才返回（上一轮收尾不会把它提前唤醒）；
 *  - 没有持有调用方作用域、也没有常驻轮询，计时器跑完即释放；`waiters` 在 flush 后清空。
 *
 * 纯协程实现（无 Android 依赖），可在 `runTest` 虚拟时间里验证时序与次数。
 *
 * @param onFlush 真正干活（加载快照 + 渲染）；应自行吞掉业务异常（生产由 `Widgets` 包 `runCatching`），
 *   若抛出则会把异常传播给**本轮**等待中的调用方（不会泄漏成作用域里的未捕获异常）。
 */
class WidgetRefreshGate(
    private val scope: CoroutineScope,
    private val debounceMs: Long = WIDGET_REFRESH_DEBOUNCE_MS,
    private val onFlush: suspend () -> Unit,
) {
    private val mutex = Mutex()
    private var generation = 0L
    private var timer: Job? = null
    private var waiters: MutableList<CompletableDeferred<Unit>> = mutableListOf()

    /** 请求一次刷新；挂起直到包含本次触发的 flush 跑完（被后续触发合并时等同一轮 flush） */
    suspend fun request() {
        val waiter = CompletableDeferred<Unit>()
        mutex.withLock {
            waiters += waiter
            generation += 1
            val myGeneration = generation
            // 只取消还在 delay 窗口内的旧计时器；已经到点开跑的 flush 不在 timer 里，不会被误杀
            timer?.cancel()
            timer = scope.launch { flushAfterDelay(myGeneration) }
        }
        waiter.await()
    }

    private suspend fun flushAfterDelay(myGeneration: Long) {
        delay(debounceMs)
        // 只取「本轮 flush 开始时已经在等待」的调用方。flush 进行中新增的触发属于下一轮，
        // 不能被这一轮的收尾提前唤醒——否则调用方以为刷完了，实际第二轮还没跑。
        val batch = mutex.withLock {
            if (generation == myGeneration) {
                timer = null
                val current = waiters
                waiters = mutableListOf()
                current
            } else {
                null
            }
        } ?: return
        // 用 runCatching 而不是 catch (Throwable)：不 rethrow（计时器跑在进程级作用域上，
        // 抛出会变成未捕获异常），只把失败交给本轮的等待者处理。行为与原 catch 等价。
        runCatching { onFlush() }.fold(
            onSuccess = { batch.forEach { it.complete(Unit) } },
            onFailure = { t -> batch.forEach { it.completeExceptionally(t) } },
        )
    }
}

/**
 * 逐组件 provider 的渲染编排：**每个 provider 依次渲染，相邻两者之间 `delay(providerSpacingMs)`**。
 *
 * 为什么需要间隔：多个组件同时触发时，每个 RemoteViews 都带测量/排版/`updateAppWidget` 的
 * 跨进程开销；错开 300ms 让启动器逐张处理，避免一轮刷新把桌面线程压住（拾光 WidgetUpdateHelper 做法）。
 *
 * 单个 provider 渲染抛异常不会阻断后面的组件（记录到 [onProviderError] 后继续），
 * 保证"某域/某张卡出问题"不会变成"所有组件都不刷新"。
 */
class WidgetRefreshEngine(
    private val providerSpacingMs: Long = WIDGET_PROVIDER_SPACING_MS,
    private val onProviderError: (String, Throwable) -> Unit = { _, _ -> },
) {

    /** 一个组件 provider 的渲染动作；[render] 内部对每个 widget id 调用一次 `updateAppWidget` */
    data class Provider(
        val name: String,
        val render: suspend (WidgetSnapshot) -> Unit,
    )

    @Suppress("TooGenericExceptionCaught") // 单个 provider 的渲染失败必须被隔离，不能阻断后续组件
    suspend fun render(snapshot: WidgetSnapshot, providers: List<Provider>) {
        providers.forEachIndexed { index, provider ->
            if (index > 0) delay(providerSpacingMs)
            try {
                provider.render(snapshot)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                onProviderError(provider.name, t)
            }
        }
    }
}
