package com.zzupocket.app.ui.components

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.material.icons.filled.SyncProblem
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.zzupocket.app.core.FailureAction
import com.zzupocket.app.ui.theme.AppSurfaceColors
import com.zzupocket.app.core.FailureKind
import com.zzupocket.app.core.FailurePresentation
import com.zzupocket.app.core.NoxGatewaySite
import com.zzupocket.app.core.dataAsOfLabel

/**
 * 「去登录页」的全局入口，由 `AppNav` 在导航宿主外下发。
 *
 * 这样失败卡的 `RELOGIN` 动作不需要每个页面都多传一个 `onOpenLogin` 参数
 * （改页面签名会牵动既有的长函数静态检查基线，也徒增样板）。
 */
val LocalOpenLogin = staticCompositionLocalOf<() -> Unit> { {} }

/**
 * 「去 AI 提供商设置」的入口，由 AI 摘要弹层用 `CompositionLocalProvider` 下发。
 *
 * AI 弹层里已有「去配置 AI 提供商」的导航回调（先收起弹层再跳设置页），
 * 失败卡的 `OPEN_AI_SETTINGS` 动作复用它，避免给弹层函数再加参数而触发静态检查基线漂移。
 * 未下发（null）时该动作不显示按钮，只保留展开说明。
 */
val LocalOpenAiSettings = staticCompositionLocalOf<(() -> Unit)?> { null }

/**
 * **全 App 统一的失败提示卡**（「失败可解释」的呈现层）。
 *
 * 契约见 [FailurePresentation]：标题 + 一句话原因 + 一个可执行动作 + 数据截至时间；
 * 点「为什么会这样？我该怎么办？」展开 [FailurePresentation.why] / [whatToDo] ——
 * 这是给普通用户看的解释，不是开发者工具（原始异常只在一行小字里附给反馈用）。
 *
 * 动作的落地集中在这里，页面只管传 `onRetry`（`onRelogin` 不传则走 [LocalOpenLogin]）：
 *  - [FailureAction.RETRY] → `onRetry`
 *  - [FailureAction.RELOGIN] → `onRelogin` / [LocalOpenLogin]
 *  - [FailureAction.OPEN_GATEWAY_AUTH] → 系统浏览器打开教务系统（零信任网关认证）
 *  - [FailureAction.OPEN_WIFI_SETTINGS] / [FailureAction.OPEN_NETWORK_SETTINGS] → 系统网络设置
 *  - [FailureAction.OPEN_AI_SETTINGS] → [LocalOpenAiSettings]（去 AI 提供商设置）
 *
 * @param subtle true = 灰底不抢眼的变体。给「有缓存、只是这次没刷新成功」的提示用
 *   （历史教训：红色错误会让用户以为账号坏了而反复重登）；硬失败用默认的红色调。
 */
@Composable
fun FailureCard(
    failure: FailurePresentation,
    modifier: Modifier = Modifier,
    subtle: Boolean = false,
    onRetry: () -> Unit = {},
    onRelogin: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val defaultRelogin = LocalOpenLogin.current
    val defaultAiSettings = LocalOpenAiSettings.current
    val scheme = MaterialTheme.colorScheme
    var expanded by rememberSaveable(failure.kind, failure.title) { mutableStateOf(false) }
    val container = if (subtle) scheme.surfaceVariant else scheme.errorContainer
    val content = if (subtle) scheme.onSurfaceVariant else scheme.onErrorContainer
    val accent = if (subtle) scheme.primary else scheme.error
    val action = resolveFailureAction(
        action = failure.action,
        context = context,
        onRetry = onRetry,
        onRelogin = onRelogin ?: defaultRelogin,
        onOpenAiSettings = defaultAiSettings,
    )

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = container,
        contentColor = content,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FailureHeader(failure, accent, content)
            if (action != null && failure.actionLabel.isNotBlank()) {
                Button(
                    onClick = action,
                    modifier = Modifier.padding(top = 4.dp).heightIn(min = 36.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                ) {
                    Text(failure.actionLabel)
                }
            }
            FailureExplainToggle(expanded, accent) { expanded = !expanded }
            if (expanded) FailureExplanation(failure, accent, content)
        }
    }
}

/**
 * 应用内动作（重试 / 重新登录 / 去 AI 配置）到回调的纯映射；系统级动作
 * （浏览器认证 / 打开网络设置）需要 Context，由 [resolveFailureAction] 绑定。
 *
 * 单独拆成纯函数是为了能在 JVM 单测里锁定「呈现里的动作 → 页面回调」这条路由。
 */
internal fun failureActionCallback(
    action: FailureAction,
    onRetry: () -> Unit,
    onRelogin: () -> Unit,
    onOpenAiSettings: (() -> Unit)?,
): (() -> Unit)? = when (action) {
    FailureAction.RETRY -> onRetry
    FailureAction.RELOGIN -> onRelogin
    FailureAction.OPEN_AI_SETTINGS -> onOpenAiSettings
    FailureAction.OPEN_GATEWAY_AUTH,
    FailureAction.OPEN_WIFI_SETTINGS,
    FailureAction.OPEN_NETWORK_SETTINGS,
    FailureAction.NONE,
    -> null
}

/** 把契约里的动作枚举落成真正可点的回调（集中一处，避免每个页面各写一遍 when）。 */
internal fun resolveFailureAction(
    action: FailureAction,
    context: Context,
    onRetry: () -> Unit,
    onRelogin: () -> Unit,
    onOpenAiSettings: (() -> Unit)? = null,
): (() -> Unit)? = when (action) {
    FailureAction.RETRY -> onRetry
    FailureAction.RELOGIN -> onRelogin
    FailureAction.OPEN_AI_SETTINGS -> onOpenAiSettings
    FailureAction.OPEN_GATEWAY_AUTH -> { { openInBrowser(context, NoxGatewaySite.PORTAL_URL) } }
    FailureAction.OPEN_WIFI_SETTINGS -> { { openNetworkSettings(context, wifiOnly = true) } }
    FailureAction.OPEN_NETWORK_SETTINGS -> { { openNetworkSettings(context, wifiOnly = false) } }
    FailureAction.NONE -> null
}

@Composable
private fun FailureHeader(
    failure: FailurePresentation,
    accent: Color,
    content: Color,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = iconOf(failure.kind),
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = failure.title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
    }
    Text(failure.reason, style = MaterialTheme.typography.bodySmall, color = content)
    if (failure.showDataAsOf) {
        Text(
            text = dataAsOfLabel(failure.dataAsOf),
            style = MaterialTheme.typography.labelSmall,
            color = AppSurfaceColors.failureMeta(content),
        )
    }
    failure.note?.takeIf { it.isNotBlank() }?.let { note ->
        Text(note, style = MaterialTheme.typography.labelSmall, color = AppSurfaceColors.failureNote(content))
    }
}

@Composable
private fun FailureExplainToggle(expanded: Boolean, accent: Color, onToggle: () -> Unit) {
    TextButton(
        onClick = onToggle,
        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
        modifier = Modifier.heightIn(min = 32.dp),
    ) {
        Text(
            text = if (expanded) "收起说明 ▲" else "为什么会这样？我该怎么办？ ▼",
            style = MaterialTheme.typography.labelMedium,
            color = accent,
        )
    }
}

@Composable
private fun FailureExplanation(failure: FailurePresentation, accent: Color, content: Color) {
    Column(
        modifier = Modifier.padding(top = 2.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = "为什么会这样",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = accent,
        )
        Text(failure.why, style = MaterialTheme.typography.bodySmall, color = content)
        Spacer(Modifier.width(2.dp))
        Text(
            text = "我该怎么办",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = accent,
        )
        Text(failure.whatToDo, style = MaterialTheme.typography.bodySmall, color = content)
        failure.detail?.takeIf { it.isNotBlank() }?.let { detail ->
            Spacer(Modifier.width(2.dp))
            Text(
                text = "技术细节（反馈时可附上）：$detail",
                style = MaterialTheme.typography.labelSmall,
                color = AppSurfaceColors.failureDetail(content),
            )
        }
    }
}

internal fun iconOf(kind: FailureKind): ImageVector = when (kind) {
    FailureKind.OFFLINE -> Icons.Filled.WifiOff
    FailureKind.CAMPUS_NETWORK_REQUIRED -> Icons.Filled.SettingsInputAntenna
    FailureKind.RELOGIN_REQUIRED -> Icons.Filled.Lock
    FailureKind.GATEWAY_AUTH_REQUIRED -> Icons.Filled.VpnKey
    FailureKind.BAD_CREDENTIALS -> Icons.Filled.Person
    FailureKind.MFA_REQUIRED -> Icons.Filled.Lock
    FailureKind.PARTIAL_REFRESH -> Icons.Filled.SyncProblem
    FailureKind.AI_SERVICE_ERROR -> Icons.Filled.AutoAwesome
    FailureKind.SERVER_ERROR, FailureKind.PARSE_ERROR, FailureKind.UNKNOWN -> Icons.Filled.ErrorOutline
}
