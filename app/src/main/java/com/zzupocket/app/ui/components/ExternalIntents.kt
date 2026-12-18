package com.zzupocket.app.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast

/**
 * 用**系统默认浏览器**打开一个外部网址。
 *
 * 为什么不内嵌 WebView：外部站点（如第三方充电桩站）随时可能改版、失效或要求登录，
 * 内嵌就得跟着适配，而且用户看不到地址栏、难以判断"这是不是官方站"。交给浏览器最稳，
 * App 只负责带路。
 *
 * 零信任网关认证也走这里：网关按设备记录信任，浏览器里完成一次统一身份验证后，
 * App 的直连请求即恢复（入口是 `core.NoxGatewaySite.PORTAL_URL` 的认证门户）。
 *
 * 打不开时给一句 Toast：设备上没有浏览器（极少见但确实存在，如精简 ROM）时
 * `startActivity` 会抛 ActivityNotFoundException，静默失败用户只会以为"点了没反应"。
 */
internal fun openInBrowser(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }.onFailure {
        Toast.makeText(context, "没有找到可用的浏览器", Toast.LENGTH_SHORT).show()
    }
}

/**
 * 打开系统的网络设置页（失败提示里的「打开网络设置 / 打开 Wi-Fi 设置」动作用）。
 *
 * 只跳到系统设置，不替用户开关任何东西——App 不申请也不该申请修改网络状态的权限。
 * 个别 ROM 上某个 action 可能不存在，此时退回系统设置首页；再不行给一句 Toast。
 */
internal fun openNetworkSettings(context: Context, wifiOnly: Boolean) {
    val actions = if (wifiOnly) {
        listOf(Settings.ACTION_WIFI_SETTINGS, Settings.ACTION_WIRELESS_SETTINGS, Settings.ACTION_SETTINGS)
    } else {
        listOf(Settings.ACTION_WIRELESS_SETTINGS, Settings.ACTION_SETTINGS)
    }
    var opened = false
    for (action in actions) {
        val ok = runCatching {
            context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
        if (ok) {
            opened = true
            break
        }
    }
    if (!opened) {
        Toast.makeText(context, "没有找到系统网络设置，请手动打开 Wi-Fi / 移动数据", Toast.LENGTH_SHORT).show()
    }
}
