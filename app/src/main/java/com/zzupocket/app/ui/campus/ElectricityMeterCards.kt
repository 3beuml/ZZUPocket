package com.zzupocket.app.ui.campus

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.zzupocket.app.domain.EnergyAlertLevel
import com.zzupocket.app.domain.EnergyStats
import com.zzupocket.app.domain.energyAlertLevel
import com.zzupocket.app.ui.components.DescriptionText
import com.zzupocket.app.ui.components.GlassCard
import com.zzupocket.app.ui.components.RelativeTime

/**
 * 电费页顶部那两格表卡：照明 / 空调各一张（单表计的楼是「电量 + 房间」两张）。
 *
 * 从 [ElectricityScreen] 拆出来只是为了控制单文件的函数数量（detekt），行为与样式不变。
 * 每张卡上的信息分四层：余额 → 警示（欠费 / 偏低）→ 还能用几天 → 这一路自己的数据时间与刷新结果。
 */
@Composable
internal fun MeterCard(
    meter: MeterUi,
    price: Double,
    modifier: Modifier = Modifier,
    /** 卡上的标题；只有一路表计时传「电量」（那栋楼只有一个表，叫照明/空调都不对） */
    title: String = meter.label,
    /** 页面顶部失败卡已经在说的原因；这一路的原因和它相同时不再重复一遍 */
    pageFailureReason: String? = null,
) {
    val alert = energyAlertLevel(meter.kwh)
    GlassCard(modifier) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = meter.kwh?.let { "%.2f 度".format(it) } ?: "—",
                style = MaterialTheme.typography.titleLarge,
            )
            meter.kwh?.let {
                Text(
                    text = "≈ %.2f 元".format(EnergyStats.cost(it, price)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // 欠费 / 偏低：与首页电费卡、桌面小组件是同一个词（energyAlertLevel）。
            // 以前这里欠费时不标，只在下面写「还能用 0.0 天」
            if (alert.alerts()) {
                Text(
                    text = alertText(alert, meter.kwh),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            DaysLeftLine(meter)
            Text(
                text = roomLine(meter),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            MeterFreshness(meter, pageFailureReason)
        }
    }
}

/** 「已欠费」带上欠了多少度；「电量偏低」就是这四个字 */
private fun alertText(alert: EnergyAlertLevel, kwh: Double?): String =
    alert.label + (kwh?.takeIf { it < 0 }?.let { " %.2f 度".format(-it) } ?: "")

/** 这一路的房间名：用**这一路自己**的，别拿两路共用的（见 MeterUi.roomLabel 的说明） */
private fun roomLine(meter: MeterUi): String = when {
    meter.roomLabel.isNotBlank() -> meter.roomLabel
    meter.roomId.isBlank() -> "未设置房间"
    else -> "房间 ${meter.roomId}"
}

/**
 * 卡片最后一行：这一路自己的数据时间。本次刷新失败时标出来 —— 卡上的数是上一次取的，不是刚取的。
 * 以前只有单表计模式的右卡显示「数据截至」，双表计时两路的数分别是几点钟的看不出来。
 */
@Composable
private fun MeterFreshness(meter: MeterUi, pageFailureReason: String?) {
    val asOf = meter.fetchedAt?.let { "数据截至 ${RelativeTime.ago(it)}" }
    val failure = meter.failure
    val headline = if (failure != null) listOfNotNull("刷新失败", asOf).joinToString(" · ") else asOf ?: return
    Text(
        text = headline,
        style = MaterialTheme.typography.labelSmall,
        color = if (failure != null) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
    )
    // 页面顶部的失败卡已经在说同一个原因时不重复；这一路另有原因才写出来
    if (failure != null && failure.reason != pageFailureReason) {
        Text(
            text = failure.reason,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            maxLines = 3,
        )
    }
}

/**
 * 「还能用几天」那一行 + 口径说明。[MeterCard] 与 [MeterRoomCard] 共用，两处的写法必须一致。
 *
 * 欠费时不显示天数（卡上已经写了「已欠费」）。采样稀疏时写成约数，并在描述层说明是估算。
 */
@Composable
internal fun DaysLeftLine(meter: MeterUi) {
    if (energyAlertLevel(meter.kwh) == EnergyAlertLevel.ARREARS) return
    val days = meter.daysLeft ?: return
    Text(
        text = if (meter.daysLeftEstimated) "还能用约 %.0f 天".format(days) else "还能用 %.1f 天".format(days),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
    )
    // 口径跟着数字走：不写清楚会被当成「和上面的日均对不上」（历史上的真实困惑），
    // 小组件上的「可用约 N 天」也是这个数的取整
    DescriptionText(
        if (meter.daysLeftEstimated) {
            "按最近 ${EnergyStats.DAYS_LEFT_WINDOW_DAYS} 天用量推算；采样间隔较长，为估算值"
        } else {
            "按最近 ${EnergyStats.DAYS_LEFT_WINDOW_DAYS} 天用量推算"
        },
    )
}

/**
 * 单表计模式下右格那张卡：**这一路自己的信息**（房间名 / 可用天数 / 数据截至）。
 *
 * 为什么这么摆：单表计的楼（亿达）没有照明/空调两路，但**版式要与双表计那一行保持一致**
 * （两格并排），所以左格放数字、右格放信息；直接一张宽卡会显得空、突兀。
 * 「刷新失败」的标记在左卡（数字旁边才看得出是哪个数旧了），这里不重复。
 */
@Composable
internal fun MeterRoomCard(meter: MeterUi?, modifier: Modifier = Modifier) {
    GlassCard(modifier) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "房间",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = meter?.roomLabel?.takeIf { it.isNotBlank() }
                    ?: meter?.roomId?.takeIf { it.isNotBlank() }
                    ?: "未设置",
                style = MaterialTheme.typography.bodyMedium,
            )
            meter?.let { DaysLeftLine(it) }
            meter?.fetchedAt?.let {
                Text(
                    text = "数据截至 ${RelativeTime.ago(it)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
