package com.zzupocket.app.ui.campus

import com.zzupocket.app.ui.components.maskStudentId
import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Test

/** 「设置」页顶部账号条的第二行文案：没登录 → 去登录；登录了 → 什么时候到期（快到期时改成提醒） */
class AccountSubtitleTest {

    private val expiresAt = Calendar.getInstance().apply {
        clear()
        set(2026, Calendar.JANUARY, 5, 8, 30, 0)
    }.timeInMillis

    @Test
    fun `没登录时引导去登录`() {
        assertEquals("点这里登录统一身份认证", accountSubtitle(loggedIn = false, expiresAt = expiresAt, daysLeft = 20))
    }

    @Test
    fun `登录了但读不到到期时间时不编一个`() {
        assertEquals("点这里管理账号与本地数据", accountSubtitle(loggedIn = true, expiresAt = null, daysLeft = null))
    }

    @Test
    fun `平时显示到期时间`() {
        assertEquals(
            "登录有效至 1月5日 08:30 · 点这里管理账号",
            accountSubtitle(loggedIn = true, expiresAt = expiresAt, daysLeft = 20),
        )
    }

    @Test
    fun `只剩两三天时改成提醒`() {
        assertEquals(
            "登录将在 2 天后过期 · 点这里重新登录",
            accountSubtitle(loggedIn = true, expiresAt = expiresAt, daysLeft = 2),
        )
        assertEquals(
            "登录将在 1 天后过期 · 点这里重新登录",
            accountSubtitle(loggedIn = true, expiresAt = expiresAt, daysLeft = 1),
        )
        assertEquals(
            "登录今天过期 · 点这里重新登录",
            accountSubtitle(loggedIn = true, expiresAt = expiresAt, daysLeft = 0),
        )
    }
}

/** 学号脱敏：账号条和账号页都不显示完整学号（用假学号测） */
class MaskStudentIdTest {

    @Test
    fun `保留首四位与末两位`() {
        assertEquals("2024****01", maskStudentId("202400000001"))
    }

    @Test
    fun `不足八位只留前两位 太短就原样`() {
        assertEquals("20****", maskStudentId("2024x"))
        assertEquals("ab", maskStudentId("ab"))
    }

    @Test
    fun `两端空白不影响`() {
        assertEquals("2024****01", maskStudentId("  202400000001 "))
    }
}
