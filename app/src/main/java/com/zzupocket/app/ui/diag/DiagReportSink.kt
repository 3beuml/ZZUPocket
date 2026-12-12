package com.zzupocket.app.ui.diag

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import android.widget.Toast

/**
 * 诊断报告的统一输出口。
 *
 * ## 为什么不直接塞剪贴板
 *
 * 实测（2026-12-11/12）遇到两个问题：
 *  1. **内容过大会失败**：部分自检报告 + 原始响应很容易超过系统剪贴板限制，
 *     抛 `Allocation of size N is above allowed limit of 1MB`；
 *  2. **隐私风险（已实证）**：魅族 ROM 会把剪贴板上传到 `picker.meizu.com`。
 *     logcat 里能看到 `ClipboardTrigger` 与
 *     `picker.meizu.com/android/unauth/clipboard/direct?text=...`，
 *     而诊断报告含脱敏手机号、上游错误信息与接口结构。
 *
 * ## 现在的做法
 *
 * **只写 logcat**（tag = [TAG]）：开发者用 `adb logcat -s DiagReport` 直接取，
 * 不碰剪贴板、不受大小限制。长报告按 [CHUNK] 分段打印，避免单行被 logcat 截断。
 *
 * 想给不接电脑的场景留一条路时，由 UI 侧显式调用 [copyToClipboard]——
 * 那是个**用户主动确认后**才执行的动作，不是自检的默认副作用。
 */
object DiagReportSink {

    private const val TAG = "DiagReport"

    /** logcat 单条消息会被截断，按这个长度分段打印 */
    private const val CHUNK = 3000

    /** 剪贴板留的安全余量（系统限制 1MB，这里给足空间） */
    private const val CLIPBOARD_SAFE_LIMIT = 200_000

    /**
     * 把一份诊断报告写进 logcat（**不碰剪贴板**）。
     *
     * @param label 报告名（写进 logcat 便于区分是哪一项自检）
     * @param text 报告正文
     */
    fun emit(context: Context, label: String, text: String) {
        if (text.isBlank()) return

        Log.i(TAG, "========== $label（${text.length} 字符）==========")
        text.chunked(CHUNK).forEachIndexed { index, chunk ->
            Log.i(TAG, "[$label#${index + 1}] $chunk")
        }
        Log.i(TAG, "========== $label 结束 ==========")

        Toast.makeText(context, "已写入日志（adb logcat -s $TAG）", Toast.LENGTH_SHORT).show()
    }

    /**
     * 手动把报告复制到剪贴板——**只在用户明确确认后调用**。
     *
     * 与 [emit] 分开的原因是隐私：部分 ROM（实测魅族）会读取并上传剪贴板内容。
     * 自检本身不该有这种副作用，但「没有电脑时把结果发给别人」是真实需求，
     * 所以保留这条路径，代价是要用户自己点一下并知情。
     */
    fun copyToClipboard(context: Context, label: String, text: String) {
        if (text.isBlank()) return
        val payload = if (text.length > CLIPBOARD_SAFE_LIMIT) {
            text.take(CLIPBOARD_SAFE_LIMIT) + "\n\n…（内容过长已截断；完整内容见日志：adb logcat -s $TAG）"
        } else {
            text
        }
        val ok = runCatching {
            val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            manager.setPrimaryClip(ClipData.newPlainText(label, payload))
            true
        }.getOrDefault(false)
        val msg = when {
            !ok -> "复制失败，请用日志查看"
            text.length > CLIPBOARD_SAFE_LIMIT -> "已复制前段（内容过长，完整内容在日志里）"
            else -> "已复制"
        }
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }
}
