package com.zzupocket.app.core.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * 设备当前有没有可用网络（Wi-Fi / 移动数据 / 以太网）。
 *
 * 抽成接口是为了让「失败可解释」的单测能分别模拟：
 *  - 断网（离线）→ 提示「手机当前没有网络」；
 *  - 有网但访问不到校内服务 → 提示「当前网络访问不到校内服务」（未连校园网 / 需 VPN）。
 *
 * ⚠️ 只回答「有没有网」，不判断「校园网是否已认证」。后者要靠真实请求的结果。
 */
fun interface NetworkAvailability {
    fun isOnline(): Boolean
}

/**
 * Android 实现：有活动网络且声明了 INTERNET 能力即算在线；飞行模式 / 无网络为离线。
 *
 * 用 `NET_CAPABILITY_INTERNET` 而不是 `VALIDATED`：校园网未认证时网络本身是通的
 * （只是上不了外网），把它算成「离线」会给出错误的下一步（去开流量而不是认证校园网）。
 * 取不到系统服务时保守地当作在线（宁可给「访问不到校内服务」也不误报断网）。
 */
class AndroidNetworkAvailability(context: Context) : NetworkAvailability {

    private val appContext = context.applicationContext

    override fun isOnline(): Boolean = runCatching {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return@runCatching true
        val network = cm.activeNetwork ?: return@runCatching false
        val caps = cm.getNetworkCapabilities(network) ?: return@runCatching false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(true)
}
