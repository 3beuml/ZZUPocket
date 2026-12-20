package com.zzupocket.app.data.ecard

import com.zzupocket.app.core.AppError
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 电量查询响应的解析。
 *
 * ⚠️ 这里的响应是按解析代码期望的结构**手工构造**的（字段名取自 `AccountEnvelope` / `TemplateDto`），
 * 不是从学校服务器抓下来的样本；真机抓到新形状时应补进来。
 *
 * 最要紧的一条：`success=false` 是学校按业务规则拒绝（没绑定房间、房间号不存在…），
 * 必须报「业务拒绝」并带上学校给的原因。以前不检查它，一路走到「没有 quantity 字段」，
 * 用户看到的是「学校接口返回了看不懂的数据」。
 */
class EcardEnergyResponseParseTest {

    private val client = EcardClient(
        OkHttpClient(),
        Json { ignoreUnknownKeys = true; isLenient = true },
    )

    @Test
    fun `取 templateList 里 code 为 quantity 的那一项`() {
        val body = """
            {"success":true,"message":"成功","resultData":{"templateList":[
              {"code":"roomName","name":"房间","value":"柳园20号楼101"},
              {"code":"quantity","name":"剩余电量","value":"286.35"},
              {"code":"price","name":"单价","value":"0.568"}
            ]}}
        """.trimIndent()
        assertEquals(286.35, client.parseRemainingKwh(body), 0.0001)
    }

    @Test
    fun `欠费时的负数照常返回`() {
        val body = """{"success":true,"message":"成功","resultData":{"templateList":[{"code":"quantity","value":"-3.20"}]}}"""
        assertEquals(-3.20, client.parseRemainingKwh(body), 0.0001)
    }

    @Test
    fun `quantity 是数字而不是字符串也能解析`() {
        val body = """{"success":true,"resultData":{"templateList":[{"code":"quantity","value":12}]}}"""
        assertEquals(12.0, client.parseRemainingKwh(body), 0.0001)
    }

    @Test
    fun `学校明确拒绝时是业务拒绝 不是解析失败`() {
        val body = """{"success":false,"message":"该房间未绑定","resultData":null}"""
        val e = runCatching { client.parseRemainingKwh(body) }.exceptionOrNull()
        assertTrue("应是业务拒绝，实际：$e", e is AppError.Business)
        assertEquals("学校没有返回电量：该房间未绑定", e!!.message)
    }

    @Test
    fun `学校拒绝但没写原因时也说得清`() {
        val body = """{"success":false,"resultData":null}"""
        val e = runCatching { client.parseRemainingKwh(body) }.exceptionOrNull()
        assertTrue("应是业务拒绝，实际：$e", e is AppError.Business)
        assertEquals("学校没有返回电量，也没有说明原因。", e!!.message)
    }

    @Test
    fun `success 为真但没有 quantity 仍然是解析失败`() {
        // 真实场景：请求体漏了 utilityType 时服务端回一个空的 templateList
        val body = """{"success":true,"message":"成功","resultData":{"templateList":[]}}"""
        val e = runCatching { client.parseRemainingKwh(body) }.exceptionOrNull()
        assertTrue("应是解析失败，实际：$e", e is AppError.Parse)
        assertTrue(e!!.message.orEmpty().contains("没有 quantity 字段"))
    }

    @Test
    fun `quantity 不是数字时报解析失败`() {
        val body = """{"success":true,"resultData":{"templateList":[{"code":"quantity","value":"abc"}]}}"""
        val e = runCatching { client.parseRemainingKwh(body) }.exceptionOrNull()
        assertTrue("应是解析失败，实际：$e", e is AppError.Parse)
    }

    @Test
    fun `不是 JSON 时报解析失败`() {
        val e = runCatching { client.parseRemainingKwh("<html>请先登录</html>") }.exceptionOrNull()
        assertTrue("应是解析失败，实际：$e", e is AppError.Parse)
    }
}
