package com.zzupocket.app.data.update

import com.zzupocket.app.core.AppVersion
import com.zzupocket.app.domain.AppRelease
import com.zzupocket.app.domain.AppReleaseRules
import com.zzupocket.app.domain.UpdateChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 检测更新的纯逻辑回归：版本比较 + 红点判定。
 * 定义都在 AppUpdate（纯 Kotlin），这里钉的是对外承诺的行为。
 */
class AppUpdateTest {

    // ── compareVersions：语义比较，前缀 v 自动剥，短段补 0 ─────────────────

    @Test
    fun `比较_新版大于当前`() {
        assertEquals(1, AppUpdate.compareVersions("0.33.0", "0.32.5"))
        assertEquals(-1, AppUpdate.compareVersions("0.32.5", "0.33.0"))
        // 本地 versionName 没有v 前缀，tag常见的 v 前缀也能比
        assertEquals(1, AppUpdate.compareVersions("v0.33.0", "0.32.5"))
        assertEquals(1, AppUpdate.compareVersions("V0.33.0", "0.32.5"))
    }

    @Test
    fun `比较_相等与段数不齐`() {
        assertEquals(0, AppUpdate.compareVersions("0.32.5", "0.32.5"))
        // 短段补 0："0.33" 与 "0.33.0" 同义
        assertEquals(0, AppUpdate.compareVersions("0.33", "0.33.0"))
        assertEquals(0, AppUpdate.compareVersions(null, null))
        assertEquals(0, AppUpdate.compareVersions("", ""))
    }

    @Test
    fun `比较_非法段按0处理不抛异常`() {
        // tag 里偶尔会带尾巴（"0.33.0-rc1"）：数字前缀截断拿值，其余当 0
        assertEquals(1, AppUpdate.compareVersions("0.33.0-rc1", "0.32.5"))
        // 段首不是数字 → 该段 0；比大小看更前面的段
        assertEquals(1, AppUpdate.compareVersions("1.0", "0.x.1"))
    }

    @Test
    fun `比较_预发后缀_rc小于正式`() {
        // 核心场景：装了 rc1 的用户，正式 0.33.0 发布后必须能看到红点
        assertEquals(-1, AppUpdate.compareVersions("0.33.0-rc1", "0.33.0"))
        assertEquals(1, AppUpdate.compareVersions("0.33.0", "0.33.0-rc1"))
        assertEquals(0, AppUpdate.compareVersions("0.33.0-rc1", "0.33.0-rc1"))
        // rc 之间比后缀数字
        assertEquals(-1, AppUpdate.compareVersions("0.33.0-rc1", "0.33.0-rc2"))
        // 数字段有差时后缀不参与
        assertEquals(-1, AppUpdate.compareVersions("0.32.9-rc2", "0.33.0-rc1"))
    }

    // ── shouldShowDot：红点状态机 ───────────────────────────────────────

    @Test
    fun `红点_有新版才亮`() {
        assertTrue(AppUpdate.shouldShowDot("0.32.5", "0.33.0", muted = null))
        assertFalse(AppUpdate.shouldShowDot("0.33.0", "0.33.0", muted = null))
        assertFalse(AppUpdate.shouldShowDot("0.33.0", "0.32.5", muted = null))
        // 远端还没查到过（null）：红点不亮 —— 不确定的事不吓唬人
        assertFalse(AppUpdate.shouldShowDot("0.32.5", latest = null, muted = null))
    }

    @Test
    fun `红点_屏蔽只认具体版本`() {
        // 屏蔽 0.33.0 后，再拉到 0.33.0 不亮
        assertFalse(AppUpdate.shouldShowDot("0.32.5", "0.33.0", muted = "0.33.0"))
        // 但出了更新的 0.34.0，照样亮（屏蔽不等于一键关提醒）
        assertTrue(AppUpdate.shouldShowDot("0.32.5", "0.34.0", muted = "0.33.0"))
        // 屏蔽的版本比远端旧（用户从老版本直接来的）：照样亮
        val latest = "0.34.0"
        assertTrue(AppUpdate.shouldShowDot("0.32.5", latest, muted = "0.32.9"))
    }

    // ── 更新通道：正式版 / 预发布 ───────────────────────────────────────

    @Test
    fun `预发布判定_只认rc后缀`() {
        assertTrue(AppVersion.isPrerelease("1.0.0-rc1"))
        assertTrue(AppVersion.isPrerelease("1.0.0-rc12"))
        assertFalse(AppVersion.isPrerelease("1.0.0"))
        assertFalse(AppVersion.isPrerelease("1.0.0-rc"))
        assertFalse(AppVersion.isPrerelease(null))
    }

    @Test
    fun `release标签归一_只接受正式版与rc版本`() {
        assertEquals("1.0.0", AppReleaseRules.normalizeReleaseVersion("v1.0.0"))
        assertEquals("1.0.0-rc1", AppReleaseRules.normalizeReleaseVersion("1.0.0-rc1"))
        assertNull(AppReleaseRules.normalizeReleaseVersion("archive/main-before-pr29"))
        assertNull(AppReleaseRules.normalizeReleaseVersion("v1.0.0-beta1"))
        assertNull(AppReleaseRules.normalizeReleaseVersion(""))
    }

    @Test
    fun `更新通道_正式版忽略更高的预发布`() {
        val releases = listOf(
            release("0.42.0"),
            release("1.0.0-rc1", prerelease = true),
        )
        assertEquals("0.42.0", AppReleaseRules.latestForChannel(releases, UpdateChannel.STABLE)?.version)
        assertEquals("1.0.0-rc1", AppReleaseRules.latestForChannel(releases, UpdateChannel.PRERELEASE)?.version)
    }

    @Test
    fun `更新通道_预发布也按语义版本取最高`() {
        // 预发布通道不是「永远优先 rc」：正式 1.0.0 比 1.0.0-rc2 新，必须提示升级到正式版。
        val releases = listOf(
            release("1.0.0-rc2", prerelease = true),
            release("1.0.0"),
            release("0.99.0", prerelease = true),
        )
        assertEquals("1.0.0", AppReleaseRules.latestForChannel(releases, UpdateChannel.PRERELEASE)?.version)
        assertEquals("1.0.0", AppReleaseRules.latestForChannel(releases, UpdateChannel.STABLE)?.version)
    }

    @Test
    fun `更新通道_预发布旧于正式版时回退正式版`() {
        val releases = listOf(
            release("1.0.0"),
            release("0.99.0-rc9", prerelease = true),
        )
        assertEquals("1.0.0", AppReleaseRules.latestForChannel(releases, UpdateChannel.PRERELEASE)?.version)
        assertNull(AppReleaseRules.latestForChannel(emptyList(), UpdateChannel.PRERELEASE))
    }

    @Test
    fun `更新通道_rc之间取更高rc且字段标错也按版本号兜底`() {
        val releases = listOf(
            release("1.1.0-rc1"),
            // 故意不标 prerelease：归一化逻辑以外，纯选择也按 -rcN 后缀兜底，不能把它推给正式版通道
            release("1.1.0-rc2", prerelease = false),
        )
        assertEquals("1.1.0-rc2", AppReleaseRules.latestForChannel(releases, UpdateChannel.PRERELEASE)?.version)
        assertNull(AppReleaseRules.latestForChannel(releases, UpdateChannel.STABLE))
    }

    @Test
    fun `更新通道_红点只看当前通道且屏蔽仍按具体版本`() {
        val beforeFinal = listOf(
            release("0.42.0"),
            release("1.0.0-rc1", prerelease = true),
        )
        assertFalse(AppReleaseRules.shouldShowUpdateDot("0.42.0", beforeFinal, UpdateChannel.STABLE, muted = null))
        assertTrue(AppReleaseRules.shouldShowUpdateDot("0.42.0", beforeFinal, UpdateChannel.PRERELEASE, muted = null))
        assertFalse(
            AppReleaseRules.shouldShowUpdateDot("0.42.0", beforeFinal, UpdateChannel.PRERELEASE, muted = "1.0.0-rc1"),
        )

        val afterFinal = listOf(
            release("1.0.0"),
            release("1.0.0-rc1", prerelease = true),
        )
        // 装了 rc1 的用户：正式 1.0.0 发布后，无论哪个通道都应看到升级。
        assertTrue(AppReleaseRules.shouldShowUpdateDot("1.0.0-rc1", afterFinal, UpdateChannel.STABLE, muted = null))
        assertTrue(AppReleaseRules.shouldShowUpdateDot("1.0.0-rc1", afterFinal, UpdateChannel.PRERELEASE, muted = null))
        assertFalse(AppReleaseRules.shouldShowUpdateDot("1.0.0", afterFinal, UpdateChannel.STABLE, muted = null))
        assertFalse(AppReleaseRules.shouldShowUpdateDot("1.0.0", afterFinal, UpdateChannel.PRERELEASE, muted = null))
    }

    private fun release(version: String, prerelease: Boolean = false): AppRelease = AppRelease(
        version = version,
        notes = "",
        pageUrl = "https://github.com/3beuml/ZZUPocket/releases/tag/v$version",
        downloadUrl = null,
        isPrerelease = prerelease,
    )
}
