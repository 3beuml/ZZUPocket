package com.zzupocket.app.data.auth

import com.zzupocket.app.data.db.AppDatabase
import com.zzupocket.app.data.db.AppSettingsDao
import com.zzupocket.app.data.db.AppSettingsEntity
import com.zzupocket.app.data.db.CardTransactionDao
import com.zzupocket.app.data.db.EnergyReadingDao
import com.zzupocket.app.data.prefs.CardBalanceStore
import com.zzupocket.app.data.prefs.UiPrefsStore
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 登录态变化时本机数据怎么清（规则见 `docs/design/UI与登录设计.md` §2.8）。
 *
 * 钉的是三条用户确认过的规则：
 *  - 退出登录**保留电量读数**：学校不提供历史用电量，本机读数是唯一副本；
 *  - 退出登录**清校园卡**：以前不清，换账号后两份流水会混在一起；
 *  - 换账号登录才清电量读数和房间设置。
 *
 * 学号一律是假数据。
 */
class DbAccountLocalDataTest {

    private val alice = "202400000001"
    private val bob = "202400000002"

    private val settingsDao = mockk<AppSettingsDao>(relaxUnitFun = true)
    private val energyDao = mockk<EnergyReadingDao>(relaxUnitFun = true)
    private val cardDao = mockk<CardTransactionDao>(relaxUnitFun = true)
    // 这两个 Store 的写方法返回的是 DataStore 的 Preferences（不是 Unit），所以要用 relaxed 而不是 relaxUnitFun
    private val prefs = mockk<UiPrefsStore>(relaxed = true)
    private val cardBalance = mockk<CardBalanceStore>(relaxed = true)

    private val localData: AccountLocalData = DbAccountLocalData(db(), prefs, cardBalance)

    private fun db(): AppDatabase = mockk {
        every { settingsDao() } returns settingsDao
        every { energyDao() } returns energyDao
        every { cardTransactionDao() } returns cardDao
    }

    /** 本机设置表现状：[owner] = 这份数据属于谁（null = 从没记过学号） */
    private fun stored(owner: String?, light: String? = "1-2--3-101", ac: String? = "1-2--3-8101") {
        coEvery { settingsDao.get() } returns AppSettingsEntity(
            account = owner,
            lightRoomId = light,
            acRoomId = ac,
        )
    }

    /** 测试期间每次写回设置表的内容，按先后次序 */
    private fun savedSettings(): List<AppSettingsEntity> {
        val saved = mutableListOf<AppSettingsEntity>()
        coVerify { settingsDao.upsert(capture(saved)) }
        return saved
    }

    private fun verifyNothingCleared() {
        coVerify(exactly = 0) { energyDao.deleteAll() }
        coVerify(exactly = 0) { cardDao.clear() }
        coVerify(exactly = 0) { cardBalance.clear() }
        coVerify(exactly = 0) { prefs.setRoomLabels(any(), any()) }
    }

    @Test
    fun `第一次登录只记下学号 不清任何数据`() = runTest {
        stored(owner = null)

        assertTrue(!localData.onLogin(alice))

        val saved = savedSettings().single()
        assertEquals(alice, saved.account)
        // 房间设置原样留着
        assertEquals("1-2--3-101", saved.lightRoomId)
        verifyNothingCleared()
    }

    @Test
    fun `同一个学号再登录什么都不清`() = runTest {
        stored(owner = alice)

        assertTrue(!localData.onLogin(alice))

        verifyNothingCleared()
    }

    @Test
    fun `换了账号登录 清掉上一个账号的电量与校园卡数据`() = runTest {
        stored(owner = alice)

        assertTrue(localData.onLogin(bob))

        coVerify(exactly = 1) { energyDao.deleteAll() }
        coVerify(exactly = 1) { cardDao.clear() }
        coVerify(exactly = 1) { cardBalance.clear() }
        coVerify(exactly = 1) { prefs.setRoomLabels(light = "", ac = "") }
        // 房间设置回到「从没设置过」：读数已经没了，不能再退回旧房间
        val saved = savedSettings().last()
        assertEquals(bob, saved.account)
        assertNull(saved.lightRoomId)
        assertNull(saved.acRoomId)
    }

    @Test
    fun `退出登录清校园卡 电量读数和房间设置留着`() = runTest {
        stored(owner = alice)

        localData.onLogout(alice)

        coVerify(exactly = 1) { cardDao.clear() }
        coVerify(exactly = 1) { cardBalance.clear() }
        coVerify(exactly = 0) { energyDao.deleteAll() }
        coVerify(exactly = 0) { settingsDao.upsert(any()) }
        coVerify(exactly = 0) { prefs.setRoomLabels(any(), any()) }
    }

    @Test
    fun `退出登录时设置里还没记学号 就用登出账号补记`() = runTest {
        // 老版本升级上来的用户：设置里从没写过学号，只有令牌库知道这次登出的是谁。
        // 不补记的话，他下次换成别的账号登录就无从比对，旧数据会留给下一个账号。
        stored(owner = null)

        localData.onLogout(alice)

        assertEquals(alice, savedSettings().single().account)
    }

    @Test
    fun `登出时连账号都没有就不乱记`() = runTest {
        stored(owner = null)

        localData.onLogout(null)

        coVerify(exactly = 0) { settingsDao.upsert(any()) }
    }
}

/** [AuthRepository.logout] 先清令牌、再整理本地数据：界面立刻是「未登录」，数据库慢也不拖住。 */
class AuthRepositoryLogoutTest {

    @Test
    fun `退出登录的顺序是先清令牌再整理本地数据`() = runTest {
        val store = mockk<TokenStore>(relaxUnitFun = true)
        every { store.noxAccount } returns "202400000001"
        val calls = mutableListOf<String>()
        every { store.clearAll() } answers { calls += "clearAll" }
        val localData = mockk<AccountLocalData>()
        coEvery { localData.onLogout("202400000001") } answers { calls += "onLogout" }

        AuthRepository(store, mockk(relaxed = true), mockk(relaxed = true), localData).logout()

        assertEquals(listOf("clearAll", "onLogout"), calls)
    }
}
