package com.zzupocket.app.ui.campus

import com.zzupocket.app.data.prefs.CardBalanceStore
import kotlinx.coroutines.cancel
import androidx.lifecycle.viewModelScope
import com.zzupocket.app.core.AppError
import com.zzupocket.app.core.FailureAction
import com.zzupocket.app.core.FailureKind
import com.zzupocket.app.data.repo.CardRepository
import com.zzupocket.app.domain.CardTransaction
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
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
import java.time.LocalDate
import java.time.ZoneId

/**
 * [CardViewModel] 的单测。
 *
 * 校园卡页面的核心逻辑是**本地筛选与合计**（数据已经全在 SQLite 里，筛选不联网），
 * 所以重点测这层：日期预设、类型筛选、金额区间、关键词、以及「筛选后合计」的口径。
 *
 * 另一半是 bootstrap 的健壮性：余额或流水任一失败都不能把 loading 卡住
 * （0.36.2「无限转圈」事故的同类回归点）。
 */
class CardViewModelTest : com.zzupocket.app.ViewModelTestBase() {

    private val dispatcher = StandardTestDispatcher()

    /** 所有被创建的 VM（tearDown 里统一 cancel，避免协程泄漏到下一个测试类） */
    private val created = mutableListOf<CardViewModel>()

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

    private fun tx(
        journo: String,
        daysAgo: Int,
        amount: Double,
        merchant: String = "示例超市",
        summary: String = "消费",
    ): CardTransaction {
        val day = LocalDate.now().minusDays(daysAgo.toLong())
        val ts = day.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        return CardTransaction(
            journo = journo,
            summary = summary,
            merchantName = merchant,
            dateText = day.toString(),
            ts = ts,
            amount = amount,
            isRefund = false,
            tradeType = "消费",
        )
    }

    private fun vmWith(records: List<CardTransaction>): CardViewModel {
        val repo = mockk<CardRepository>(relaxed = true)
        coEvery { repo.count() } returns records.size
        coEvery { repo.all() } returns records
        coEvery { repo.balance() } returns 88.5
        coEvery { repo.syncRecent(any()) } returns 0
        val store = mockk<CardBalanceStore>(relaxed = true)
        return CardViewModel(repo = repo, balanceStore = store).also { created += it }
    }

    // ── 筛选逻辑 ──────────────────────────────────────────────────

    @Test
    fun `默认不筛选时返回全部流水`() = runTest(dispatcher) {
        val vm = vmWith(listOf(tx("1", 0, -10.0), tx("2", 1, 50.0)))
        advanceUntilIdle()
        assertEquals(2, vm.filtered().size)
    }

    @Test
    fun `按消费与充值分开筛选`() = runTest(dispatcher) {
        val vm = vmWith(listOf(tx("1", 0, -10.0), tx("2", 1, 50.0), tx("3", 2, -3.5)))
        advanceUntilIdle()

        vm.setFilter(CardFilter.SPEND)
        assertEquals(2, vm.filtered().size)
        assertTrue("消费筛出来必须都是负数", vm.filtered().all { it.amount < 0 })

        vm.setFilter(CardFilter.INCOME)
        assertEquals(1, vm.filtered().size)
        assertTrue("充值筛出来必须是正数", vm.filtered().all { it.amount > 0 })
    }

    @Test
    fun `近7天预设只保留最近七天内的流水`() = runTest(dispatcher) {
        val vm = vmWith(listOf(tx("1", 0, -10.0), tx("2", 6, -10.0), tx("3", 20, -10.0)))
        advanceUntilIdle()

        vm.updateFilterState(CardFilterState(preset = DatePreset.WEEK))
        assertEquals("应只剩 0 天与 6 天前两条", 2, vm.filtered().size)
    }

    @Test
    fun `自定义日期区间压过预设`() = runTest(dispatcher) {
        val today = LocalDate.now()
        val vm = vmWith(listOf(tx("1", 1, -10.0), tx("2", 10, -10.0), tx("3", 40, -10.0)))
        advanceUntilIdle()

        vm.updateFilterState(
            CardFilterState(
                preset = DatePreset.ALL,
                customFrom = today.minusDays(15),
                customTo = today,
            ),
        )
        assertEquals(2, vm.filtered().size)
    }

    @Test
    fun `金额区间与关键词同时生效`() = runTest(dispatcher) {
        val vm = vmWith(
            listOf(
                tx("1", 0, -10.0, merchant = "示例食堂"),
                tx("2", 0, -30.0, merchant = "示例食堂"),
                tx("3", 0, -30.0, merchant = "示例书店"),
            ),
        )
        advanceUntilIdle()

        vm.updateFilterState(CardFilterState(minAmount = 20.0, keyword = "食堂"))
        val result = vm.filtered()
        assertEquals(1, result.size)
        assertEquals("2", result.first().journo)
    }

    @Test
    fun `重置筛选后恢复全部`() = runTest(dispatcher) {
        val vm = vmWith(listOf(tx("1", 0, -10.0), tx("2", 1, 50.0)))
        advanceUntilIdle()

        vm.setFilter(CardFilter.SPEND)
        assertEquals(1, vm.filtered().size)

        vm.resetFilter()
        assertEquals(2, vm.filtered().size)
        assertEquals(CardFilter.ALL, vm.state.value.filter)
    }

    @Test
    fun `商户候选按笔数降序且最多十四条`() = runTest(dispatcher) {
        val records = (1..16).flatMap { i ->
            listOf(tx("a$i", 0, -1.0, merchant = "商户$i"), tx("b$i", 0, -1.0, merchant = "商户$i"))
        }
        val vm = vmWith(records)
        advanceUntilIdle()

        val options = vm.state.value.merchantOptions
        assertEquals(14, options.size)
        assertEquals("商户1", options.first())
    }

    // ── 合计 ──────────────────────────────────────────────────────

    @Test
    fun `筛选后合计只统计命中的流水`() = runTest(dispatcher) {
        val vm = vmWith(listOf(tx("1", 0, -10.0), tx("2", 0, -30.0), tx("3", 0, 100.0)))
        advanceUntilIdle()

        vm.setFilter(CardFilter.SPEND)
        val totals = vm.filteredTotals()
        // spend 是金额绝对值口径（10 + 30），100 的充值不该被算进来
        assertEquals(40.0, totals.spend, 0.001)
        assertEquals(0.0, totals.income, 0.001)
        assertEquals(2, totals.count)
    }

    // ── bootstrap 健壮性 ───────────────────────────────────────────

    @Test
    fun `正常加载后 loading 必须收回并带上余额`() = runTest(dispatcher) {
        val vm = vmWith(listOf(tx("1", 0, -10.0)))
        advanceUntilIdle()

        assertFalse("加载结束不应仍 loading", vm.state.value.loading)
        assertEquals(88.5, vm.state.value.balance!!, 0.001)
        assertTrue("应标记已同步", vm.state.value.synced)
        assertNull(vm.state.value.error)
    }

    @Test
    fun `流水拉取失败时 loading 也要收回并给出错误`() = runTest(dispatcher) {
        val repo = mockk<CardRepository>(relaxed = true)
        coEvery { repo.count() } returns 0
        coEvery { repo.syncAll(any(), any()) } throws RuntimeException("断网")
        coEvery { repo.balance() } throws RuntimeException("断网")
        coEvery { repo.all() } returns emptyList()
        val store = mockk<CardBalanceStore>(relaxed = true)

        val vm = CardViewModel(repo = repo, balanceStore = store)
        advanceUntilIdle()

        // 关键回归点：失败路径也必须把 loading 收回来，否则刷新按钮被守卫永久拦下
        assertFalse("失败后不应仍 loading", vm.state.value.loading)
        assertNotNull("失败应有错误文案", vm.state.value.error)
        assertNotNull("失败应有统一失败呈现", vm.state.value.failure)
        assertNull("未知异常没有可用的缓存时间", vm.state.value.failure!!.dataAsOf)
    }

    @Test
    fun `一卡通令牌过期时失败呈现给重新登录动作并带数据截至时间`() = runTest(dispatcher) {
        val repo = mockk<CardRepository>(relaxed = true)
        coEvery { repo.count() } returns 1
        coEvery { repo.syncRecent(any()) } throws AppError.ReLoginRequired("一卡通会话已过期，请重新登录")
        coEvery { repo.balance() } returns 88.5
        coEvery { repo.all() } returns listOf(tx("1", 0, -10.0))
        val store = mockk<CardBalanceStore>(relaxed = true)

        val vm = CardViewModel(repo = repo, balanceStore = store)
        advanceUntilIdle()

        val f = vm.state.value.failure
        assertNotNull(f)
        assertEquals(FailureKind.RELOGIN_REQUIRED, f!!.kind)
        assertEquals(FailureAction.RELOGIN, f.action)
        assertEquals("重新登录", f.actionLabel)
        assertNotNull("余额查到了 → 数据截至时间应有值", f.dataAsOf)
        assertEquals(vm.state.value.balanceAt, f.dataAsOf)
        vm.viewModelScope.cancel()
    }

    @Test
    fun `余额查询成功时会写入缓存供桌面组件读取`() = runTest(dispatcher) {
        val repo = mockk<CardRepository>(relaxed = true)
        coEvery { repo.count() } returns 1
        coEvery { repo.syncRecent(any()) } returns 0
        coEvery { repo.balance() } returns 66.0
        coEvery { repo.all() } returns emptyList()
        val store = mockk<CardBalanceStore>(relaxed = true)

        CardViewModel(repo = repo, balanceStore = store)
        advanceUntilIdle()

        // 组件不能联网，余额只能读这份缓存 —— 不写就会显示旧值
        coVerify { store.save(66.0, any()) }
    }

    // ── 详情弹层 ──────────────────────────────────────────────────

    @Test
    fun `打开与关闭详情`() = runTest(dispatcher) {
        val vm = vmWith(listOf(tx("1", 0, -10.0)))
        advanceUntilIdle()

        val record = vm.filtered().first()
        vm.openDetail(record)
        assertEquals(record, vm.state.value.detail)

        vm.closeDetail()
        assertNull(vm.state.value.detail)
    }

    @Test
    fun `同步中被取消时不能把取消写成失败状态`() = runTest(dispatcher) {
        // 回归：旧实现 runCatching 吞掉取消异常后继续走「余额查询 → 写失败状态」，
        // 取消会被写成一条错误提示与统一失败呈现（还把 loading 收成 false）。
        val repo = mockk<CardRepository>(relaxed = true)
        coEvery { repo.count() } returns 0
        coEvery { repo.syncAll() } coAnswers { awaitCancellation() }
        coEvery { repo.balance() } coAnswers { awaitCancellation() }
        coEvery { repo.all() } returns emptyList()
        val store = mockk<CardBalanceStore>(relaxed = true)
        val vm = CardViewModel(repo = repo, balanceStore = store).also { created += it }
        advanceUntilIdle()
        assertTrue("同步应已开始并处于 loading", vm.state.value.loading)

        vm.viewModelScope.cancel()
        advanceUntilIdle()

        val s = vm.state.value
        assertNull("取消不是失败，不能写统一失败呈现", s.failure)
        assertNull("取消不是失败，不能写错误文案", s.error)
        assertFalse("取消后不应被当成一轮同步完成（synced）", s.synced)
        assertNull("取消后不应把取消异常冒出来的余额写进状态", s.balance)
    }
}
