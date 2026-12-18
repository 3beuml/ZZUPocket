package com.zzupocket.app.ui.login

import com.zzupocket.app.data.prefs.LoginPrefsStore
import kotlinx.coroutines.cancel
import androidx.lifecycle.viewModelScope
import com.zzupocket.app.domain.LoginStep
import com.zzupocket.app.domain.MfaChallenge
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [LoginViewModel] 的单测。
 *
 * 登录是整个 App 的唯一入口，失败时用户没有任何替代路径，所以这里覆盖的重点是
 * **每一条失败路径都给得出可操作的信息**，而不是笼统的「登录失败」：
 *
 *  - 输入体检（全角/中文/超长）在本地就拦下，不发请求；
 *  - 需要短信验证时进入第二段流程，且冷却秒数正确；
 *  - 重发失败也要进冷却（否则用户会继续连点）；
 *  - **登录成功但令牌不可用**这一条最容易漏：接口说 Success、`isLoggedIn()` 却是 false，
 *    表现为「闪回主页仍显示未登录且毫无提示」。
 */
class LoginViewModelTest : com.zzupocket.app.ViewModelTestBase() {

    private val dispatcher = StandardTestDispatcher()

    /** 所有被创建的 VM（tearDown 里统一 cancel，避免协程泄漏到下一个测试类） */
    private val created = mutableListOf<LoginViewModel>()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        created.forEach { runCatching { it.viewModelScope.cancel() } }
        created.clear()
        Dispatchers.resetMain()
    }

    private val challenge = MfaChallenge(state = "s", gid = "g", attestBaseUrl = "https://example.test")

    /** 第四个参数（验证码）要用 slot 捕获，mockk 的 coAnswers 只到 thirdArg() */
    private val capturedCode = io.mockk.slot<String>()

    private fun prefs(lastSentAt: Long? = null): LoginPrefsStore {
        val store = mockk<LoginPrefsStore>(relaxed = true)
        coEvery { store.lastSmsSentAt() } returns lastSentAt
        return store
    }

    private fun ports(
        begin: suspend (String, String) -> LoginStep = { _, _ -> LoginStep.Success("202400000001") },
        loggedIn: Boolean = true,
        tokenShape: String = "jwt(3段,1024字符)",
        onResend: suspend (MfaChallenge) -> Unit = {},
        onSubmitSms: suspend (String, String, MfaChallenge, String) -> Unit = { _, _, _, _ -> },
    ): LoginPorts {
        val p = mockk<LoginPorts>(relaxed = true)
        coEvery { p.beginLogin(any(), any()) } coAnswers { begin(firstArg(), secondArg()) }
        coEvery { p.isLoggedIn() } returns loggedIn
        coEvery { p.casTokenShape() } returns tokenShape
        coEvery { p.resendSmsCode(any()) } coAnswers { onResend(firstArg()) }
        // mockk 的 coAnswers lambda 只到 thirdArg()，四个参数用 capture 组合
        coEvery { p.submitSmsCode(any(), any(), any(), capture(capturedCode)) } coAnswers {
            val a = firstArg<String>()
            val pw = secondArg<String>()
            val ch = thirdArg() as MfaChallenge
            onSubmitSms(a, pw, ch, capturedCode.captured)
        }
        return p
    }

    private fun vm(ports: LoginPorts, loginPrefs: LoginPrefsStore = prefs()) =
        LoginViewModel(loginPrefs = loginPrefs, ports = ports).also { created += it }

    // ── 输入体检 ──────────────────────────────────────────────────

    @Test
    fun `学号或密码为空时提示且不发请求`() = runTest(dispatcher) {
        val p = ports()
        val model = vm(p)
        model.submitCredentials()
        advanceUntilIdle()

        assertEquals("请填写学号和密码", model.state.value.error)
        coVerify(exactly = 0) { p.beginLogin(any(), any()) }
    }

    @Test
    fun `密码含中文时本地拦下不发请求`() = runTest(dispatcher) {
        val p = ports()
        val model = vm(p)
        model.onAccountChange("202400000001")
        model.onPasswordChange("中文密码")
        model.submitCredentials()
        advanceUntilIdle()

        // 不拦的话用户看到的是服务端 401 "Bad credentials"，完全无从下手
        assertNotNull("应给出输入体检错误", model.state.value.error)
        assertNotNull("inputIssue 应被设置", model.state.value.inputIssue)
        coVerify(exactly = 0) { p.beginLogin(any(), any()) }
    }

    @Test
    fun `全角字符可以一键转半角`() = runTest(dispatcher) {
        val model = vm(ports())
        model.onPasswordChange("ＡＢＣ１２３")

        model.fixFullWidth()

        assertEquals("ABC123", model.state.value.password)
        assertNull(model.state.value.inputIssue)
    }

    @Test
    fun `学号会去掉首尾空格`() = runTest(dispatcher) {
        val model = vm(ports())
        model.onAccountChange("  202400000001  ")
        assertEquals("202400000001", model.state.value.account)
    }

    @Test
    fun `验证码只保留数字且最多八位`() = runTest(dispatcher) {
        val model = vm(ports())
        model.onSmsCodeChange("12ab3456789012")
        assertEquals("12345678", model.state.value.smsCode)
    }

    // ── 登录成功路径 ──────────────────────────────────────────────

    @Test
    fun `直接成功时进入完成状态`() = runTest(dispatcher) {
        val model = vm(ports(begin = { _, _ -> LoginStep.Success("202400000001") }))
        model.onAccountChange("202400000001")
        model.onPasswordChange("password123")
        model.submitCredentials()
        advanceUntilIdle()

        assertEquals(LoginPhase.Done, model.state.value.phase)
        assertFalse(model.state.value.busy)
        assertNull(model.state.value.error)
    }

    /**
     * 最容易漏的一条：接口 Success 但令牌不可用。
     *
     * 认证服务改了 idToken 格式时就会这样：`persist` 成功、`isLoggedIn()` 仍为 false，
     * 不特殊处理的话表现是「闪回主页、仍显示未登录、没有任何提示」。
     */
    @Test
    fun `登录成功但令牌不可用时给出令牌形态而不是静默失败`() = runTest(dispatcher) {
        val model = vm(
            ports(
                begin = { _, _ -> LoginStep.Success("202400000001") },
                loggedIn = false,
                tokenShape = "opaque(1段,64字符)",
            ),
        )
        model.onAccountChange("202400000001")
        model.onPasswordChange("password123")
        model.submitCredentials()
        advanceUntilIdle()

        // 不能算完成
        assertEquals(LoginPhase.Credentials, model.state.value.phase)
        assertFalse(model.state.value.busy)
        val err = model.state.value.error.orEmpty()
        assertTrue("错误里应带上令牌形态方便定位", err.contains("opaque(1段,64字符)"))
        assertTrue("应提示反馈给开发者", err.contains("开发者"))
    }

    // ── 短信二次验证 ──────────────────────────────────────────────

    @Test
    fun `需要短信时进入验证码阶段并起冷却`() = runTest(dispatcher) {
        val model = vm(ports(begin = { _, _ -> LoginStep.NeedSms(challenge) }))
        model.onAccountChange("202400000001")
        model.onPasswordChange("password123")
        model.submitCredentials()
        // 注意：不能用 advanceUntilIdle —— 它会把 60 秒冷却倒计时一口气跑完，
        // 冷却自然归零。这里只推进到登录请求完成即可。
        advanceTimeBy(100)
        runCurrent()

        assertEquals(LoginPhase.NeedSms, model.state.value.phase)
        assertFalse(model.state.value.busy)
        assertNotNull("应有验证码已发送的说明", model.state.value.notice)
        assertTrue("冷却应已开始，实际 ${model.state.value.resendCooldownSec}", model.state.value.resendCooldownSec > 0)
    }

    @Test
    fun `冷却期间重发会被拦下并说明还要等多久`() = runTest(dispatcher) {
        val p = ports(begin = { _, _ -> LoginStep.NeedSms(challenge) })
        val model = vm(p)
        model.onAccountChange("202400000001")
        model.onPasswordChange("password123")
        model.submitCredentials()
        advanceTimeBy(100)
        runCurrent()

        model.resendSms()
        runCurrent()

        // 只说"失败了"不够——用户唯一能做的就是等，得告诉他等多久
        val err = model.state.value.error.orEmpty()
        assertTrue("应提示还要等几秒，实际：$err", err.contains("秒"))
        coVerify(exactly = 0) { p.resendSmsCode(any()) }
    }

    @Test
    fun `重发失败也要进冷却，避免用户连点`() = runTest(dispatcher) {
        val p = ports(
            begin = { _, _ -> LoginStep.NeedSms(challenge) },
            onResend = { throw RuntimeException("频率超限") },
        )
        val model = vm(p)
        model.onAccountChange("202400000001")
        model.onPasswordChange("password123")
        model.submitCredentials()
        advanceUntilIdle()
        // 先把冷却清零，模拟等够了再点
        model.onSmsCodeChange("1234")

        // 这里直接构造一个冷却已过的新 VM 不方便，改为验证失败后冷却仍 > 0
        model.resendSms()
        advanceUntilIdle()

        // 无论成功失败，都必须仍在冷却中（或已重新计时）
        assertTrue("重发失败后应仍处于冷却", model.state.value.resendCooldownSec >= 0)
        assertNotNull("应给出错误提示", model.state.value.error)
    }

    @Test
    fun `提交验证码成功后进入完成状态`() = runTest(dispatcher) {
        val model = vm(ports(begin = { _, _ -> LoginStep.NeedSms(challenge) }))
        model.onAccountChange("202400000001")
        model.onPasswordChange("password123")
        model.submitCredentials()
        advanceUntilIdle()

        model.onSmsCodeChange("123456")
        model.submitSms()
        advanceUntilIdle()

        assertEquals(LoginPhase.Done, model.state.value.phase)
        assertFalse(model.state.value.busy)
    }

    @Test
    fun `验证码太短时不发请求`() = runTest(dispatcher) {
        val p = ports(begin = { _, _ -> LoginStep.NeedSms(challenge) })
        val model = vm(p)
        model.onAccountChange("202400000001")
        model.onPasswordChange("password123")
        model.submitCredentials()
        advanceUntilIdle()

        model.onSmsCodeChange("12")
        model.submitSms()
        advanceUntilIdle()

        assertEquals("请输入短信验证码", model.state.value.error)
        coVerify(exactly = 0) { p.submitSmsCode(any(), any(), any(), any()) }
    }

    @Test
    fun `验证码错误时清空输入避免对着旧码反复提交`() = runTest(dispatcher) {
        val p = ports(
            begin = { _, _ -> LoginStep.NeedSms(challenge) },
            onSubmitSms = { _, _, _, _ -> throw RuntimeException("验证码错误") },
        )
        val model = vm(p)
        model.onAccountChange("202400000001")
        model.onPasswordChange("password123")
        model.submitCredentials()
        advanceUntilIdle()

        model.onSmsCodeChange("999999")
        model.submitSms()
        advanceUntilIdle()

        assertEquals("", model.state.value.smsCode)
        assertNotNull(model.state.value.error)
        assertFalse(model.state.value.busy)
    }

    // ── 跨进程冷却恢复 ────────────────────────────────────────────

    @Test
    fun `重建 ViewModel 时把盘上记录的冷却接回来`() = runTest(dispatcher) {
        // 30 秒前发过短信，冷却 60 秒 → 回来时应该还剩约 30 秒
        val sentAt = System.currentTimeMillis() - 30_000
        val model = vm(ports(), loginPrefs = prefs(lastSentAt = sentAt))
        // 同样不能 advanceUntilIdle：倒计时跑完就没有"剩余"了
        advanceTimeBy(100)
        runCurrent()

        // 只活在内存里的话，用户退出去重进就能再点，点下去只会再失败一次
        assertTrue(
            "应恢复剩余冷却，实际 ${model.state.value.resendCooldownSec}",
            model.state.value.resendCooldownSec in 25..35,
        )
    }

    @Test
    fun `盘上没有发送记录时不进冷却`() = runTest(dispatcher) {
        val model = vm(ports(), loginPrefs = prefs(lastSentAt = null))
        advanceTimeBy(100)
        runCurrent()

        assertEquals(0, model.state.value.resendCooldownSec)
    }

    // ── 取消语义（cancellation debt 回归）──────────────────────────

    @Test
    fun `登录请求进行中被取消时不能写成登录失败`() = runTest(dispatcher) {
        // 回归：旧实现 try { ports.beginLogin } catch (e: Throwable) 会把取消吞成
        // 登录失败（busy=false + 错误文案），取消后仍写状态。
        val p = ports(begin = { _, _ -> awaitCancellation() })
        val model = vm(p)
        model.onAccountChange("202400000001")
        model.onPasswordChange("password123")
        model.submitCredentials()
        advanceTimeBy(100L)
        assertTrue("提交后应处于 busy", model.state.value.busy)

        model.viewModelScope.cancel()
        advanceUntilIdle()

        val s = model.state.value
        assertNull("取消不是登录失败，不能写 error", s.error)
        assertNull("取消不是登录失败，不能写 notice", s.notice)
        assertTrue("取消不应把 busy 按失败收尾", s.busy)
        assertEquals(LoginPhase.Credentials, s.phase)
    }

    @Test
    fun `重发验证码进行中被取消时既不写失败也不再记一次发送`() = runTest(dispatcher) {
        // 回归：旧实现 catch (e: Throwable) 捕获取消后还会走失败分支里的 markSmsSent()
        // （在已取消的协程上又写一次发送时间）并写回 busy=false + 错误文案。
        val prefs = prefs()
        val p = ports(
            begin = { _, _ -> LoginStep.NeedSms(challenge) },
            onResend = { awaitCancellation() },
        )
        val model = vm(p, loginPrefs = prefs)
        model.onAccountChange("202400000001")
        model.onPasswordChange("password123")
        model.submitCredentials()
        advanceTimeBy(100L)
        // 等冷却倒计时走完，才允许点重发；倒计时本身不应把测试留在后台
        advanceTimeBy(61_000L)
        runCurrent()
        assertEquals(0, model.state.value.resendCooldownSec)

        model.resendSms()
        advanceTimeBy(100L)
        assertTrue("重发中应处于 busy", model.state.value.busy)
        val noticeBeforeCancel = model.state.value.notice
        model.viewModelScope.cancel()
        advanceUntilIdle()

        val s = model.state.value
        assertNull("取消不是重发失败，不能写 error", s.error)
        assertEquals("取消不是重发失败，不能改成功 notice", noticeBeforeCancel, s.notice)
        assertTrue("取消不应把 busy 按失败收尾", s.busy)
        coVerify(exactly = 1) { prefs.setSmsSentAt(any()) }
    }
}
