package com.zzupocket.app.data.gms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 「换代只改 1 个文件」的静态证明：扫描 `src/main` 源码（剥掉注释），
 * 断言 gms 课表实现类只允许出现在 `data/gms/` 与 `AppGraph.kt` 的绑定点，
 * 其他消费方（TodayTimetable / ScheduleRepository / ScheduleViewModel / 诊断页 / 日历导出）
 * 只经 [GradSchedulePort] / [GradScheduleGateway] 与 `domain.ScheduleSources` 常量使用研究生课表。
 *
 * 为什么用源码扫描而不是单测注入：注入 fake 只能证明「可以换」，证明不了
 * 「换实现时别的文件不需要动」。这条断言把「1 个文件」钉成可执行的回归。
 * `tools/check-architecture.sh` 里有同口径的 shell 版本（CI 也跑）。
 *
 * 注：`GmsProbe` / `GmsProbeDialog` 是独立的开发期接口自检工具（不进课表数据链路），
 * 不在本边界内，故不计入实现类名单。
 */
class GradSchedulePortBoundaryTest {

    /** gms 课表数据链路的实现类型：只允许在 data/gms/ 与 AppGraph.kt 出现 */
    private val gmsImplTokens = listOf(
        "GmsScheduleSource",
        "GmsScheduleMapper",
        "GmsClient",
        "GmsWeekAlign",
        "GmsCookieJar",
        "GmsCookie",
        "GmsScheduleParser",
        "GmsRedact",
        "DefaultGradSchedulePort",
        "GmsSourcePort",
        "DefaultGmsScheduleGateway",
    )

    /** 只属于「默认实现与装配」的符号：除 data/gms/ 外只允许 AppGraph.kt 出现 */
    private val bindingTokens = listOf(
        "DefaultGradSchedulePort",
        "GmsSourcePort",
        "DefaultGmsScheduleGateway",
    )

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

    /** 剥掉行注释 / KDoc / 块注释行后的代码文本（行尾 `//` 也去掉） */
    private fun codeOf(file: File): String = file.readLines().joinToString("\n") { raw ->
        val trimmed = raw.trimStart()
        if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
            ""
        } else {
            raw.substringBefore("//")
        }
    }

    private fun hits(file: File, tokens: List<String>): List<String> {
        val code = codeOf(file)
        return tokens.filter { code.contains(it) }.map { "${rel(file)} -> $it" }
    }

    @Test
    fun `非 gms 生产代码不引用 gms 课表实现类（只留端口与领域常量）`() {
        val offenders = mainSources()
            .filterNot { rel(it).startsWith("data/gms/") || rel(it) == "AppGraph.kt" }
            .flatMap { hits(it, gmsImplTokens) }
        assertTrue(
            "这些非 gms 文件仍引用 gms 课表实现类（换实现时会被迫跟着改）：\n${offenders.joinToString("\n")}",
            offenders.isEmpty(),
        )
    }

    @Test
    fun `gms 默认实现只能在 data gms 与 AppGraph 绑定点出现`() {
        val references = mainSources()
            .filterNot { rel(it).startsWith("data/gms/") }
            .filter { hits(it, bindingTokens).isNotEmpty() }
            .map { rel(it) }
            .toSet()
        assertEquals(
            "默认实现的构造/引用只应出现在装配根 AppGraph.kt（换实现只改它 + 新实现文件）",
            setOf("AppGraph.kt"),
            references,
        )
    }

    @Test
    fun `AppGraph 只有一处端口实现绑定`() {
        val code = codeOf(source("AppGraph.kt"))
        assertEquals(
            "AppGraph 应只有一行 DefaultGradSchedulePort(...) 绑定",
            1,
            Regex("DefaultGradSchedulePort\\(").findAll(code).count(),
        )
        assertTrue(
            "AppGraph 应暴露 GradScheduleGateway 绑定（gradSchedulePort 是它的端口视图）",
            code.contains("val gradScheduleGateway: com.zzupocket.app.data.gms.GradScheduleGateway by lazy"),
        )
        assertTrue(
            "AppGraph 应暴露只读端口视图 gradSchedulePort",
            code.contains("val gradSchedulePort: com.zzupocket.app.data.gms.GradSchedulePort"),
        )
        assertTrue(
            "绑定应把 gms 数据源与映射器交给默认实现",
            code.contains("DefaultGradSchedulePort(gmsScheduleSource, gmsScheduleMapper)"),
        )
    }

    @Test
    fun `TodayTimetable 经 GradSchedulePort weekAt 取周次并用领域常量`() {
        val file = source("data/repo/TodayTimetable.kt")
        val code = codeOf(file)
        assertTrue(
            "TodayTimetable 应依赖 GradSchedulePort 边界类型",
            code.contains("import com.zzupocket.app.data.gms.GradSchedulePort"),
        )
        assertTrue("TodayTimetable 应经端口取周次（grad.weekAt）", code.contains("grad.weekAt(prefs, date)"))
        assertTrue("TodayTimetable 应使用 domain.GRAD_SEMESTER_ID", code.contains("GRAD_SEMESTER_ID"))
        assertTrue("TodayTimetable 应使用 domain.SOURCE_GMS", code.contains("SOURCE_GMS"))
        assertFalse(
            "TodayTimetable 不应再 import 任何 data.gms.Gms* 实现类型",
            file.readText().contains("import com.zzupocket.app.data.gms.Gms"),
        )
        assertTrue(
            "TodayTimetable 不应出现 GmsScheduleMapper / GmsScheduleSource",
            hits(file, listOf("GmsScheduleMapper", "GmsScheduleSource")).isEmpty(),
        )
    }

    @Test
    fun `ScheduleRepository 用 domain GRAD_SEMESTER_ID 且不引用 gms 实现`() {
        val file = source("data/repo/ScheduleRepository.kt")
        val code = codeOf(file)
        assertTrue(
            "ScheduleRepository 应 import domain.GRAD_SEMESTER_ID",
            code.contains("import com.zzupocket.app.domain.GRAD_SEMESTER_ID"),
        )
        assertTrue("研究生撞课检查应使用领域常量", code.contains("val gradId = GRAD_SEMESTER_ID"))
        assertTrue(
            "ScheduleRepository 不应引用 gms 实现类",
            hits(file, gmsImplTokens).isEmpty(),
        )
    }

    @Test
    fun `ScheduleViewModel 只注入 GradScheduleGateway（GradSchedulePort 超集）`() {
        val file = source("ui/schedule/ScheduleViewModel.kt")
        val code = codeOf(file)
        assertTrue(
            "ScheduleViewModel 应注入 GradScheduleGateway",
            code.contains("import com.zzupocket.app.data.gms.GradScheduleGateway"),
        )
        assertTrue(
            "默认注入应来自 AppGraph.gradScheduleGateway",
            code.contains("private val gms: GradScheduleGateway = AppGraph.gradScheduleGateway"),
        )
        assertFalse(
            "ScheduleViewModel 不应再引用旧网关名 GmsScheduleGateway",
            code.contains("GmsScheduleGateway"),
        )
        assertTrue(
            "ScheduleViewModel 不应出现 gms 实现类",
            hits(file, gmsImplTokens).isEmpty(),
        )
    }

    @Test
    fun `诊断页经端口访问研究生会话生命周期`() {
        val file = source("ui/diag/DiagnosticsScreen.kt")
        val code = codeOf(file)
        assertTrue(
            "诊断页应经 AppGraph.gradSchedulePort 管理研究生会话",
            code.contains("AppGraph.gradSchedulePort.hasSession()"),
        )
        assertTrue(code.contains("AppGraph.gradSchedulePort.onWebViewLogin(cookie)"))
        assertTrue(code.contains("AppGraph.gradSchedulePort.sessionAlive()"))
        assertTrue(code.contains("AppGraph.gradSchedulePort.clear()"))
        assertFalse("诊断页不应再直接访问 gmsScheduleSource", code.contains("gmsScheduleSource"))
        assertTrue("诊断页不应出现 gms 课表实现类", hits(file, gmsImplTokens).isEmpty())
    }

    @Test
    fun `日历导出链路不依赖 gms 实现细节`() {
        val files = listOf(
            "domain/CalendarExport.kt",
            "data/calendar/CalendarSyncRepository.kt",
            "ui/schedule/CalendarExportViewModel.kt",
        ).map { source(it) }
        val offenders = files.filter { file ->
            codeOf(file).contains("gms", ignoreCase = true)
        }.map { rel(it) }
        assertTrue(
            "日历导出只读领域模型/已落库 Session，不应出现任何 gms 依赖：${offenders.joinToString()}",
            offenders.isEmpty(),
        )
    }

    @Test
    fun `端口网关与旧别名关系写死在契约里`() {
        val file = source("data/gms/GmsScheduleGateway.kt")
        val code = codeOf(file)
        assertTrue(
            "GradScheduleGateway 必须是 GradSchedulePort 的超集",
            code.contains("interface GradScheduleGateway : GradSchedulePort"),
        )
        assertTrue(
            "旧名 GmsScheduleGateway 应保留为 GradScheduleGateway 的 typealias",
            code.contains("typealias GmsScheduleGateway = GradScheduleGateway"),
        )
        assertTrue(
            "GradSchedulePort 应声明 terms / weekEntries / currentWeek / weekAt",
            listOf("suspend fun terms()", "suspend fun weekEntries(termCode: String)", "suspend fun currentWeek()", "suspend fun weekAt(")
                .all { codeOf(source("data/gms/GradSchedulePort.kt")).contains(it) },
        )
    }
}
