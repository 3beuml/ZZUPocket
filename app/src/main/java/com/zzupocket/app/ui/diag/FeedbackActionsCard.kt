package com.zzupocket.app.ui.diag

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.zzupocket.app.AppGraph
import com.zzupocket.app.core.AppVersion
import com.zzupocket.app.core.FeedbackText
import com.zzupocket.app.ui.components.GlassCard

/**
 * 「反馈问题」卡：把现有诊断能力串成三步——先在上面导出日志，再复制环境信息，最后去 GitHub 新建 Issue。
 * 这里只复制版本/机型等非敏感信息；日志导出仍走系统分享面板，App 不自动上传任何东西。
 */
@Composable
internal fun FeedbackActionsCard() {
    val context = LocalContext.current
    val versionName = remember { AppGraph.localVersionName() }
    val isPrerelease = AppVersion.isPrerelease(versionName)
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(
                "反馈问题",
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                if (isPrerelease) {
                    "当前是预发布版本 v$versionName。遇到问题先导出上面的诊断日志，再点「复制环境信息」，" +
                        "最后到 GitHub 新建 Issue；附上复现步骤会更快定位。"
                } else {
                    "遇到问题先导出上面的诊断日志，再点「复制环境信息」，最后到 GitHub 新建 Issue；" +
                        "附上复现步骤会更快定位。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            // 竖排两个整行按钮：大字体/窄屏也不挤，不截断文案。
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = {
                    DiagReportSink.copyToClipboard(context, "ZZUPocket 环境信息", environmentInfo(context))
                }) { Text("复制环境信息") }
                OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { openFeedbackIssue(context) }) {
                    Text("去 GitHub 反馈")
                }
            }
        }
    }
}

private fun environmentInfo(context: Context): String {
    val info = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
    return FeedbackText.environmentInfo(
        versionName = info?.versionName ?: AppGraph.localVersionName(),
        versionCode = info?.longVersionCode ?: 0L,
        deviceModel = Build.MODEL.orEmpty(),
        androidRelease = Build.VERSION.RELEASE.orEmpty(),
        sdkInt = Build.VERSION.SDK_INT,
    )
}

private fun openFeedbackIssue(context: Context) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(FeedbackText.ISSUE_URL))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
        .onFailure { Toast.makeText(context, "没有找到可用的浏览器", Toast.LENGTH_SHORT).show() }
}
