package com.zzupocket.app.ui.about

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.zzupocket.app.ui.components.GlassCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.widget.Toast
import com.zzupocket.app.AppGraph
import com.zzupocket.app.BuildConfig
import kotlinx.coroutines.launch

/** ⚠️ 发布前把这里改成你自己的仓库地址 */
private const val REPO_URL = "https://github.com/3beuml/ZZUPocket"

/** 作者主页 */
private const val AUTHOR_URL = "https://github.com/3beuml"

/**
 * 「关于」页：**这个 App 是什么、数据从哪来、怎么用你的数据、开源与致谢**。
 *
 * 之前这里顶着一块「非官方项目」的声明（按用户要求已删除）——
 * 同样的边界说明保留在仓库 README 与 [数据与隐私] 卡里，产品内不再重复。
 *
 * 同时这里是**开发者模式的唯一入口**：连点版本号 7 次（Android 惯例）。
 * 为什么放这里：开发者工具属于「元信息」，和关于页同类；放主界面会污染日常使用。
 * 而且这解决了原来「release 包看不到任何自检工具、报障只能塞 debug 包」的问题
 * ——开关存偏好，任何包都能临时开启。
 *
 * @param onOpenDeveloperTools 非空且开发者模式开启时，页面显示「开发者工具」入口
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(
    onBack: () -> Unit,
    onOpenDeveloperTools: (() -> Unit)? = null,
) {
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs by AppGraph.uiPrefsStore.flow.collectAsStateWithLifecycle(initialValue = null)
    val developerMode = prefs?.developerModeEnabled == true

    // 连点计数的状态机：只在本次进页面内有效，离开页面即重置。
    // 用递减提示而不是静默计数：用户点了两下就该知道"这里好像有东西"，
    // 否则容易以为点错了就放弃。
    var tapCount by remember { mutableIntStateOf(0) }
    var hint by remember { mutableStateOf<String?>(null) }

    fun registerVersionTap() {
        if (developerMode) return // 已开启就不用再数了
        tapCount++
        val remaining = DEVELOPER_TAP_COUNT - tapCount
        when {
            remaining <= 0 -> {
                tapCount = 0
                hint = null
                scope.launch {
                    AppGraph.uiPrefsStore.setDeveloperModeEnabled(true)
                    Toast.makeText(context, "已进入开发者模式", Toast.LENGTH_SHORT).show()
                }
            }
            // 只在「快到目标」时提示：一开始就提示会显得吵，也容易被当成引导
            remaining <= 3 -> hint = "再点 $remaining 次进入开发者模式"
            else -> hint = null
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("关于") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                ),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("ZZUPocket", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "把学校分散的网页系统（课表、教室占用、电费、校园卡、图书馆座位）" +
                            "整理成一个原生 Android App。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            AboutCard("数据与隐私") {
                Bullet(
                    "登录只走学校统一身份认证。本机加密保存登录令牌，以及用于校园网网关自动认证的" +
                        "账号与密码（不进系统备份、不随换机迁移，退出登录即清除），不会上传。",
                )
                Bullet("课表、专注记录、电费采样等数据只存在本机数据库，没有自建服务器，也不会上传。")
                Bullet("退出登录会清除令牌、校园卡流水与余额缓存，电费采样保留；卸载 App 会一并清掉所有本地数据。")
                Bullet("只读接口：不做电费充值、不做校园卡转账、不做自动抢座。")
            }

            AboutCard("数据从哪来") {
                Bullet("课表 / 教室占用：教务系统（按真实日期匹配，调休调课也能对上）。")
                Bullet("电费：一卡通平台。学校不提供历史用电量接口，所以历史曲线由本机定时采样推算。")
                Bullet("校园卡：一卡通平台消费流水（本地留存，只增不改）。")
                Bullet("图书馆座位：内嵌学校原版网页。")
            }

            AboutCard("开源与致谢") {
                Text(
                    text = "本项目以 MIT 许可证开源，接口协议参考/对齐了以下社区项目：",
                    style = MaterialTheme.typography.bodySmall,
                )
                LinkRow("Illustar0/ZZU.Py（MIT）", "https://github.com/Illustar0/ZZU.Py", uriHandler)
                LinkRow(
                    "Elykia093/ZZU-Electricity-Monitor（MIT）",
                    "https://github.com/Elykia093/ZZU-Electricity-Monitor",
                    uriHandler,
                )
                LinkRow(
                    "rimrose/ZZU-Dorm-Electricity-Balance-Base（MIT）",
                    "https://github.com/rimrose/ZZU-Dorm-Electricity-Balance-Base",
                    uriHandler,
                )
                TextButton(onClick = { uriHandler.openUri(AUTHOR_URL) }) { Text("作者主页（GitHub）") }
                TextButton(onClick = { uriHandler.openUri(REPO_URL) }) { Text("项目仓库") }
            }

            // 版本号：**连点 7 次进入开发者模式**（见函数注释）。
            // 这里不做成按钮外观——它平时就是一个版本号，只有知道的人才会去点。
            Text(
                text = "版本 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .clickable(onClick = ::registerVersionTap)
                    .padding(vertical = 4.dp),
            )
            hint?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            // 开发者模式开启后出现的入口。放最底部：它是元信息，不该抢「数据来源/致谢」的位置。
            if (developerMode && onOpenDeveloperTools != null) {
                Spacer(Modifier.height(8.dp))
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text("开发者工具", style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "接口自检、诊断输出、危险操作。仅供排查问题使用。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = onOpenDeveloperTools) { Text("打开开发者工具") }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 连点多少次开启开发者模式（Android 惯例是 7 次） */
private const val DEVELOPER_TAP_COUNT = 7

@Composable
private fun AboutCard(title: String, content: @Composable () -> Unit) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            content()
        }
    }
}

@Composable
private fun Bullet(text: String) {
    Text(
        text = "· $text",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun LinkRow(label: String, url: String, uriHandler: androidx.compose.ui.platform.UriHandler) {
    TextButton(onClick = { uriHandler.openUri(url) }) { Text(label) }
}
