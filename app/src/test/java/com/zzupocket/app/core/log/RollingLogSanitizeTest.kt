package com.zzupocket.app.core.log

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [RollingLog.sanitize] 的脱敏测试。
 *
 * 这是整个落盘日志的**安全边界**：日志文件会被用户导出、可能发给开发者，
 * 里面绝不能出现令牌、cookie、学号、手机号。脱敏放在日志层的唯一入口，
 * 所以这里的用例就是「不许漏」的清单。
 */
class RollingLogSanitizeTest {

    @Test
    fun `Bearer 令牌被抹掉`() {
        val out = RollingLog.sanitize("Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.abc.def")
        assertFalse("不能残留令牌", out.contains("eyJhbGciOiJIUzI1NiJ9"))
        assertTrue(out.contains("***"))
    }

    @Test
    fun `裸 bearer 前缀也被抹掉`() {
        val out = RollingLog.sanitize("header bearer abcdefghijklmnop123456")
        assertFalse(out.contains("abcdefghijklmnop123456"))
    }

    @Test
    fun `完整 JWT 被替换`() {
        val jwt = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0In0.signaturepart"
        val out = RollingLog.sanitize("token is $jwt")
        assertFalse("不能残留 JWT", out.contains("eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9"))
    }

    @Test
    fun `token 与 cookie 键值对都被抹掉`() {
        val out = RollingLog.sanitize("token=abcdef123456 cookie=sess_xyz987 password=hunter2")
        assertFalse(out.contains("abcdef123456"))
        assertFalse(out.contains("sess_xyz987"))
        assertFalse(out.contains("hunter2"))
    }

    @Test
    fun `12 位学号被抹掉`() {
        val out = RollingLog.sanitize("学号 202400000001 登录成功")
        assertFalse("不能残留学号", out.contains("202400000001"))
        assertTrue(out.contains("学号"))
    }

    @Test
    fun `11 位手机号被抹掉`() {
        val out = RollingLog.sanitize("手机号 13800000000 已发送验证码")
        assertFalse("不能残留手机号", out.contains("13800000000"))
    }

    @Test
    fun `普通业务文案不受影响`() {
        val msg = "课表刷新失败：HTTP 502，已保留本地缓存"
        val out = RollingLog.sanitize(msg)
        assertTrue("不该误伤正常文案", out == msg)
    }

    @Test
    fun `房间号这类非敏感标识保持原样`() {
        // 房间号是内部 ID，不含个人信息；脱敏不该把它抹掉（抹了就没法排查）
        val out = RollingLog.sanitize("照明房间 2233 空调房间 28133 刷新完成")
        assertTrue(out.contains("2233"))
        assertTrue(out.contains("28133"))
    }

    @Test
    fun `完整房间 ID 抹掉房号 留下楼栋和层级`() {
        // 完整 ID 的最后一段能定位到具体宿舍（99-16--31-101 = 主校区某号楼某层的 101）；
        // 排查"哪个片区的接口不对"只用到前面的楼栋和层级
        val out = RollingLog.sanitize("照明房间号：99-16--31-101 空调房间号：106-3--215-305")
        assertFalse("不能残留房号", out.contains("31-101"))
        assertFalse(out.contains("215-305"))
        assertTrue(out.contains("99-16--31-***"))
        assertTrue(out.contains("106-3--215-***"))
    }
}
