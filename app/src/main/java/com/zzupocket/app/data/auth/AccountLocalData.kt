package com.zzupocket.app.data.auth

import com.zzupocket.app.data.db.AppDatabase
import com.zzupocket.app.data.db.AppSettingsEntity
import com.zzupocket.app.data.prefs.CardBalanceStore
import com.zzupocket.app.data.prefs.UiPrefsStore

/**
 * 登录态变化时，本机哪些数据跟着清、哪些必须留。
 *
 * | 时机 | 清掉 | 留着 |
 * |---|---|---|
 * | 登录成功 | —— | 记下学号 |
 * | 换账号登录（学号和本机数据的主人不同） | 校园卡流水与余额缓存、电量读数、房间设置与房间名 | —— |
 * | 退出登录 | 令牌、校园卡流水与余额缓存 | 电量读数、房间设置与房间名 |
 *
 * 为什么退出登录**不清电量**：学校不提供历史用电量，本机读数是唯一副本，删了找不回来；
 * 而且同一个人退出再登录是常事（令牌约一个月过期一次），不该让他每次都丢掉历史。
 *
 * 为什么退出登录**要清校园卡**：流水和余额随时能从学校重新同步，留在设备上只有坏处 ——
 * 增量同步是按"本地最新一笔的时间"往后接的，分不出是谁的，换账号后两份流水会混在一起。
 *
 * `app_settings.account` 记的是"**本机这份数据属于谁**"，不是"现在登录的是谁"：退出登录后它留着，
 * 下次登录拿它比对，才知道是不是换了账号。账号状态条显示的脱敏学号、课程表设置里
 * 「按学号推断入学年」读的也是它。
 */
interface AccountLocalData {

    /**
     * 登录成功。记下学号；学号和本机数据的主人不是同一个人时，清掉上一个账号的数据。
     *
     * @return 是否发生了换账号清理（界面可以据此说一句"已清除上一个账号的本地数据"）
     */
    suspend fun onLogin(account: String): Boolean

    /**
     * 退出登录。在令牌被清掉**之前**调用。
     *
     * @param lastAccount 这次登出的账号。老版本升级上来的用户，设置里从没记过学号；
     *   趁令牌还没清，用它把"这份数据是谁的"补上，否则下次换成别的账号登录时无从比对。
     */
    suspend fun onLogout(lastAccount: String?)

    /** 什么都不做（单测、androidTest 里不接数据库时用） */
    object Noop : AccountLocalData {
        override suspend fun onLogin(account: String): Boolean = false
        override suspend fun onLogout(lastAccount: String?) = Unit
    }
}

/** [AccountLocalData] 的实现：数据在 Room（设置、读数、流水）和 DataStore（房间名、余额缓存）里 */
class DbAccountLocalData(
    private val db: AppDatabase,
    private val prefs: UiPrefsStore,
    private val cardBalance: CardBalanceStore,
) : AccountLocalData {

    override suspend fun onLogin(account: String): Boolean {
        // 设置表只读一次、写一次：读到的是换账号前的快照，房间要不要清在这一份里一并决定
        val settings = db.settingsDao().get() ?: AppSettingsEntity()
        val previousOwner = settings.account
        val switched = !previousOwner.isNullOrBlank() && previousOwner != account
        db.settingsDao().upsert(
            settings.copy(
                account = account,
                // 换了账号：房间设置回到"从没设置过"（null）而不是空串 ——
                // 读数马上要删，没有可退回的旧房间
                lightRoomId = if (switched) null else settings.lightRoomId,
                acRoomId = if (switched) null else settings.acRoomId,
                updatedAt = System.currentTimeMillis(),
            ),
        )
        if (!switched) return false
        db.energyDao().deleteAll()
        prefs.setRoomLabels(light = "", ac = "")
        clearCard()
        return true
    }

    override suspend fun onLogout(lastAccount: String?) {
        val settings = db.settingsDao().get()
        if (settings != null && settings.account.isNullOrBlank() && !lastAccount.isNullOrBlank()) {
            db.settingsDao().upsert(
                settings.copy(account = lastAccount, updatedAt = System.currentTimeMillis()),
            )
        }
        clearCard()
    }

    private suspend fun clearCard() {
        db.cardTransactionDao().clear()
        cardBalance.clear()
    }
}
