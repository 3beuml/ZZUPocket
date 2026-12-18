package com.zzupocket.app.core

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 取消语义的静态护栏（低误报，只扫「协程入口 / 协调者」）：
 *
 * 1. 这些文件里允许 `catch (e: Throwable)` / `catch (e: Exception)`（日志、兜底等），
 *    但**必须先重抛 `CancellationException`**：要么同一 try 链前面已有
 *    `catch (...: CancellationException) { throw e }`，要么在该 catch 体内显式
 *    `if (e is CancellationException) throw e`。否则取消会被当成业务失败继续写状态。
 *    基线（27b494b）上有 11 处违规（LoginViewModel / CalendarExportViewModel /
 *    ScheduleViewModel.bootstrap / RoomViewModel.bootstrap / RoomPrefetch /
 *    AutomationReceiver / ClassReminderReceiver / EnergySamplingWorker），本轮已清零。
 * 2. 本轮已把 `runCatching` 全部换成 `runCatchingCancellable` 的几个高风险文件，
 *    不允许再出现标准库 `runCatching {`（防回归；这些文件里新代码请用
 *    `runCatchingCancellable` / `runCatchingWithTimeout`）。
 *
 * 范围刻意不含：客户端解析层（JSON 解析 / 阻塞 OkHttp 的 catch 不会遇到挂起点）、
 * 诊断探针（GmsProbe/RoomProbe/EcardProbe/DiagnosticsScreen；开发期工具，见报告残余）、
 * 以及 room-race 负责的 RoomViewModel（合并时以竞态版本为底，不在本护栏里锁死）。
 */
class CoroutineCancellationGuardTest {

    private fun appMainRoot(): File {
        val cwd = File(System.getProperty("user.dir") ?: ".").absoluteFile
        listOf(
            File(cwd, "src/main/java/com/zzupocket/app"),
            File(cwd, "app/src/main/java/com/zzupocket/app"),
        ).firstOrNull { it.isDirectory }?.let { return it }
        return generateSequence(cwd) { it.parentFile }
            .map { File(it, "app/src/main/java/com/zzupocket/app") }
            .firstOrNull { it.isDirectory }
            ?: error("找不到 app 主源码目录（user.dir=$cwd）")
    }

    private fun mainSources(): List<File> =
        appMainRoot().walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    private fun rel(file: File): String = file.relativeTo(appMainRoot()).invariantSeparatorsPath

    private fun source(relativePath: String): File {
        val file = File(appMainRoot(), relativePath)
        require(file.isFile) { "源码不存在：$relativePath" }
        return file
    }

    /** 剥掉 `//` / KDoc / 块注释行后的代码文本（行尾 `//` 也去掉；与 GradSchedulePortBoundaryTest 同口径） */
    private fun codeOf(file: File): String = file.readLines().joinToString("\n") { raw ->
        val trimmed = raw.trimStart()
        if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
            ""
        } else {
            raw.substringBefore("//")
        }
    }

    /** 协程入口 / 协调者：这些地方把取消吞掉最可能变成「取消后仍写状态/副作用」 */
    private fun isCoroutineBoundary(rel: String): Boolean =
        (rel.startsWith("ui/") && rel.endsWith("ViewModel.kt")) ||
            rel in setOf(
                "ui/campus/RoomPrefetch.kt",
                "automation/AutomationReceiver.kt",
                "reminder/ClassReminderReceiver.kt",
                "data/work/EnergySamplingWorker.kt",
                "data/widget/WidgetSnapshotBuilder.kt",
                "ui/widget/WidgetRefresh.kt",
            )

    private fun lineOf(text: String, pos: Int): Int = text.substring(0, pos).count { it == '\n' } + 1

    private fun catchBody(code: String, from: Int): String {
        val open = code.indexOf('{', from)
        if (open < 0) return ""
        var depth = 0
        var i = open
        while (i < code.length) {
            when (code[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return code.substring(open, i + 1)
                }
            }
            i++
        }
        return code.substring(open)
    }

    @Test
    fun `协程边界捕获 Throwable 或 Exception 必须先处理 CancellationException`() {
        val catchPat = Regex("""catch\s*\(\s*(\w+)\s*:\s*(Throwable|Exception)\s*\)""")
        val ceCatchPat = Regex("""catch\s*\([^)]*:\s*[^)]*CancellationException\s*\)""")
        val offenders = mutableListOf<String>()
        for (file in mainSources()) {
            val relative = rel(file)
            if (!isCoroutineBoundary(relative)) continue
            val code = codeOf(file)
            for (m in catchPat.findAll(code)) {
                val before = code.substring(maxOf(0, m.range.first - 400), m.range.first)
                val body = catchBody(code, m.range.last + 1)
                val hasPrecedingCeCatch = ceCatchPat.containsMatchIn(before)
                val rethrowsInside = body.contains("CancellationException") && body.contains("throw")
                if (!hasPrecedingCeCatch && !rethrowsInside) {
                    val snippet = code.substring(m.range.first, minOf(code.length, m.range.first + 90))
                        .replace(Regex("\\s+"), " ")
                    offenders += "$relative:${lineOf(code, m.range.first)} -> $snippet"
                }
            }
        }
        assertTrue(
            "以下协程边界里的 catch (Throwable/Exception) 会把取消当成业务失败；" +
                "请在前面加 catch (...: CancellationException) { throw e }，或改用 runCatchingCancellable：\n" +
                offenders.joinToString("\n"),
            offenders.isEmpty(),
        )
    }

    @Test
    fun `已收口的高风险文件不再使用标准库 runCatching`() {
        val locked = listOf(
            "data/repo/TodayTimetable.kt",
            "data/exam/ExamRepository.kt",
            "data/repo/LibRecordRepository.kt",
            "data/gms/GradSchedulePort.kt",
            "data/room/RoomCatalog.kt",
            "ui/campus/RoomPrefetch.kt",
            "ui/campus/CardViewModel.kt",
            "ui/campus/ElectricityViewModel.kt",
            "ui/today/TodayViewModel.kt",
            "ui/today/TodayCardBalance.kt",
            "ui/today/TodayTimelineCard.kt",
            "ui/exam/ExamListScreen.kt",
            "ui/focus/FocusViewModel.kt",
            "ui/library/LibRecordsScreen.kt",
            "ui/login/LoginViewModel.kt",
            "ui/schedule/CalendarExportViewModel.kt",
            "ui/settings/AiProviderViewModel.kt",
            "reminder/ClassReminderReceiver.kt",
        )
        val offenders = locked.filter { rel ->
            Regex("""\brunCatching\s*\{""").containsMatchIn(codeOf(source(rel)))
        }
        assertTrue(
            "这些文件的取消语义已收口，不允许再出现标准库 runCatching { ... }；" +
                "请用 com.zzupocket.app.core.runCatchingCancellable（超时边界用 runCatchingWithTimeout）：\n" +
                offenders.joinToString("\n"),
            offenders.isEmpty(),
        )
    }
}
