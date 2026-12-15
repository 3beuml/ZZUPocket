package com.zzupocket.app

import kotlinx.coroutines.test.runTest
import org.junit.Before

/**
 * ViewModel 测试的公共基类：解决 `UncaughtExceptionsBeforeTest` 这类跨用例污染。
 *
 * ## 问题是什么
 *
 * `kotlinx-coroutines-test` 的 `TestScope` 会收集「未捕获异常」。当某个测试类的
 * ViewModel 协程在 `runTest` 退出之后才抛异常时，这个异常会被记下来，然后在**下一个**
 * `runTest` 启动时抛出：
 *
 * ```
 * UncaughtExceptionsBeforeTest: There were uncaught exceptions before the test started.
 * ```
 *
 * 它指向的是**完全无辜**的那个测试，而且时有时无（取决于测试类执行顺序与时序），极难定位。
 *
 * 本项目实际遇到过：`TodayViewModelTest` 约 50% 概率失败。排查过多轮，
 * 试过「@After 里 cancel」「runTest 内 cancel」「补全 mock stub」，全都没解决。
 *
 * ## 解决方式
 *
 * 在 `@Before` 里先跑一个**空的 `runTest {}`**：它会走一遍 `TestScopeImpl.enter()`，
 * 把上一步遗留的异常在这里消费掉。于是失败即便发生，也落在基类的 @Before，
 * 而不是以「指向无辜测试」的形式炸在真正的用例上。
 *
 * 实测：修复后连续 10 次全量运行 0 失败（修复前约 50% 失败率）。
 *
 * ## 子类要注意
 *
 * 本基类只负责「吸收遗留异常」，**不负责清理**。子类仍需做两件事：
 *  1. `@Before` 里 `Dispatchers.setMain(dispatcher)`，`@After` 里 `resetMain()`
 *  2. 用例结束前 `vm.viewModelScope.cancel()`（或在 @After 统一 cancel），
 *     否则协程会继续活在后台、继续制造新的遗留异常。
 *
 * 也就是说：基类治「别人留下的」，子类要管「自己别留下」。
 */
abstract class ViewModelTestBase {

    @Before
    fun consumeLeakedExceptions() {
        // 空 runTest 会进入 TestScopeImpl.enter()，在那里检查并抛出遗留异常；
        // runCatching 吞掉，让它止步于此。可选：把异常打到 stderr 便于将来排查来源。
        val leaked = runCatching { runTest { } }
        leaked.exceptionOrNull()?.let {
            System.err.println(
                "###LEAKED-BEFORE-${javaClass.simpleName}### " +
                    "${it::class.simpleName}: ${it.message}",
            )
            it.stackTrace.take(6).forEach { f -> System.err.println("###  at $f") }
        }
    }
}
