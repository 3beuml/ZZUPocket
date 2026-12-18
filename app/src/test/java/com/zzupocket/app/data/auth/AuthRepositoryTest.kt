package com.zzupocket.app.data.auth

import com.zzupocket.app.core.AppError
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [AuthRepository.requireCasToken] 的「未登录」与「登录过期」区分。
 *
 * 真机验证发现：全新安装（本机没有令牌）进空教室，原来被说成「登录已过期，需要重新登录」；
 * 这里锁住根因——本机有没有存过令牌决定抛出的 [AppError.ReLoginRequired.notLoggedIn]。
 */
class AuthRepositoryTest {

    private fun repoWithToken(token: String?): AuthRepository {
        val store = mockk<TokenStore>(relaxed = true)
        every { store.casUserToken } returns token
        return AuthRepository(store, mockk(relaxed = true), mockk(relaxed = true))
    }

    @Test
    fun `本机没有令牌时抛未登录而不是登录过期`() {
        val e = runCatching { repoWithToken(null).requireCasToken() }.exceptionOrNull()
        assertTrue("应抛 ReLoginRequired，实际：$e", e is AppError.ReLoginRequired)
        e as AppError.ReLoginRequired
        assertTrue("全新安装/已退出应是未登录", e.notLoggedIn)
        assertEquals("还没登录，请先登录", e.message)
    }

    @Test
    fun `有令牌但已失效时仍按登录过期处理`() {
        // 非 JWT（没有 '.'）→ currentCasToken 判为不可用；但本机确实存过令牌 → 属于过期/失效
        val e = runCatching { repoWithToken("not-a-jwt").requireCasToken() }.exceptionOrNull()
        assertTrue("应抛 ReLoginRequired，实际：$e", e is AppError.ReLoginRequired)
        e as AppError.ReLoginRequired
        assertFalse("本机曾存过令牌，不应说成从未登录", e.notLoggedIn)
        assertEquals("登录已失效，请重新登录", e.message)
    }
}
