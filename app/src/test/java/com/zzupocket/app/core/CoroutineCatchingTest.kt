package com.zzupocket.app.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * [runCatchingCancellable] / [runCatchingWithTimeout] 的协程语义单测。
 *
 * 重点只有一条：**取消必须原样上抛，不能被当成普通失败**；而「本次超时」到底算取消
 * 还是算业务失败，由调用方选哪个工具明确表达。
 */
class CoroutineCatchingTest {

    @Test
    fun `runCatchingCancellable 正常返回装入 success`() {
        val result = runCatchingCancellable { 21 + 21 }
        assertEquals(42, result.getOrNull())
        assertTrue(result.isSuccess)
    }

    @Test
    fun `runCatchingCancellable 普通异常装进 failure 与 runCatching 一致`() {
        val boom = IllegalStateException("示例失败")
        val result = runCatchingCancellable { throw boom }
        assertTrue("普通异常不应抛出", result.isFailure)
        assertSame("应保留原异常实例", boom, result.exceptionOrNull())
    }

    @Test
    fun `runCatchingCancellable 原样重抛 CancellationException`() = runTest {
        val cancel = CancellationException("示例取消")
        val thrown = try {
            runCatchingCancellable {
                throw cancel
            }
            null
        } catch (e: CancellationException) {
            e
        }
        assertSame("取消必须原样上抛，而不是装进 Result.failure", cancel, thrown)
    }

    @Test
    fun `runCatchingCancellable 不吞 withTimeout 的超时异常`() = runTest {
        var returned: Result<Int>? = null
        try {
            returned = runCatchingCancellable {
                withTimeout(1_000L) {
                    delay(5_000L)
                    1
                }
            }
            fail("超时异常被吞掉了，返回了 $returned")
        } catch (_: TimeoutCancellationException) {
            assertTrue("应在 1 秒虚拟时间点触发超时", currentTime == 1_000L)
            assertTrue("超时后返回结果不应被写入", returned == null)
        }
    }

    @Test
    fun `runCatchingCancellable 把 TimeoutCancellationException 也按取消处理`() = runTest {
        // 先拿一个真实的 TimeoutCancellationException
        val timeout = try {
            withTimeout(10L) { delay(1_000L) }
            null
        } catch (e: TimeoutCancellationException) {
            e
        }
        val thrown = try {
            runCatchingCancellable { throw timeout!! }
            null
        } catch (e: CancellationException) {
            e
        }
        assertSame("TimeoutCancellationException 属于取消，必须原样上抛", timeout, thrown)
    }

    @Test
    fun `runCatchingCancellable 内核是 suspend 调用时取消照样上抛`() = runTest {
        var result: Result<Int>? = null
        val job = launch {
            result = runCatchingCancellable {
                awaitCancellation()
            }
        }
        delay(100L)
        job.cancelAndJoin()
        assertNull("被取消的调用不应产出 Result", result)
        assertTrue("协程应处于取消态", job.isCancelled)
    }

    // ── runCatchingWithTimeout：本次超时是失败、外部取消仍是取消 ─────────

    @Test
    fun `runCatchingWithTimeout 正常返回装入 success`() = runTest {
        val result = runCatchingWithTimeout(1_000L) {
            delay(100L)
            "ok"
        }
        assertEquals("ok", result.getOrNull())
        assertTrue(result.isSuccess)
    }

    @Test
    fun `runCatchingWithTimeout 普通异常装进 failure`() = runTest {
        val boom = AppError.Network("示例网络失败")
        val result = runCatchingWithTimeout(1_000L) { throw boom }
        assertTrue(result.isFailure)
        // 异常穿过 withTimeout 的协程边界时，协程调试模式会复制一份堆栈（同一类型/消息），
        // 所以这里断言类型与消息，而不是引用相等。
        val got = result.exceptionOrNull()
        assertTrue("应保留原异常类型，实际：$got", got is AppError.Network)
        assertEquals("示例网络失败", got?.message)
    }

    @Test
    fun `对照 标准库 runCatching 吞掉取消但 withTimeout 仍会按超时收尾`() = runTest {
        // 记录 kotlinx-coroutines 1.9 的真实行为：withTimeout 到点后即使块内把取消吞了并返回，
        // withTimeout 自身仍以 TimeoutCancellationException 收尾。所以「内层 runCatching 吞取消」
        // 的破坏点不在超时本身，而在于：非超时的外部取消被吞后代码会继续跑（写状态/落库/发通知），
        // 以及取消被 onFailure 当业务失败。
        val outcome = try {
            val value = withTimeout(1_000L) {
                runCatching {
                    delay(5_000L)
                    "late"
                }.getOrDefault("fallback")
            }
            "returned:$value"
        } catch (_: TimeoutCancellationException) {
            "timeout"
        }
        assertEquals("timeout", outcome)
    }

    @Test
    fun `runCatchingWithTimeout 把本次超时作为 failure 返回`() = runTest {
        val result = runCatchingWithTimeout(1_000L) {
            delay(5_000L)
            1
        }
        assertTrue("到点应作为失败返回给调用方展示", result.isFailure)
        assertTrue(
            "失败原因应保留 TimeoutCancellationException，原有文案映射不变",
            result.exceptionOrNull() is TimeoutCancellationException,
        )
        assertEquals("应在超时点收尾，而不是等到块自己结束", 1_000L, currentTime)
    }

    @Test
    fun `runCatchingWithTimeout 内层改用 runCatchingCancellable 后超时依然生效`() = runTest {
        // helper 语义：内层用可取消捕获后，外部超时仍应作为 failure 交付给调用方，
        // 不能被内层当成成功/默认值（反之，内层标准库 runCatching 吞掉超时后，
        // withTimeout 自己仍会抛超时——见上一个对照用例；本用例防止内层捕获破坏超时交付）。
        val result = runCatchingWithTimeout(1_000L) {
            runCatchingCancellable {
                delay(5_000L)
                "迟到的结果"
            }.getOrDefault("fallback")
        }
        assertTrue("内层可取消捕获不能吞掉本次超时", result.isFailure)
        assertTrue(result.exceptionOrNull() is TimeoutCancellationException)
        assertEquals(1_000L, currentTime)
    }

    @Test
    fun `runCatchingWithTimeout 外部取消时原样上抛而不是当超时失败`() = runTest {
        var result: Result<Int>? = null
        val job = launch {
            result = runCatchingWithTimeout(60_000L) {
                awaitCancellation()
            }
        }
        delay(100L)
        job.cancelAndJoin()
        assertNull("外部取消不应产出 Result.failure（那会被当成超时/业务失败写状态）", result)
        assertTrue(job.isCancelled)
    }

    @Test
    fun `runCatchingWithTimeout 外层已取消时即使撞上超时也不当业务失败`() = runTest {
        var result: Result<Int>? = null
        val job = launch {
            // 先把自己取消掉，再进入超时边界；ensureActive 应把取消上抛而不是返回 failure
            runCatchingWithTimeout(1_000L) {
                awaitCancellation()
            }.also { result = it }
        }
        delay(100L)
        job.cancel()
        // 取消与超时都发生在 1s 之后：以取消为准
        delay(5_000L)
        assertNull("外层取消后不应产出超时失败结果", result)
        assertTrue(job.isCancelled)
    }
}
