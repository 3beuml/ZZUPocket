package com.zzupocket.app.ui.diag

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.zzupocket.app.ui.components.GlassCard
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zzupocket.app.BuildConfig
import com.zzupocket.app.AppGraph
import com.zzupocket.app.domain.TokenStatus
import com.zzupocket.app.core.log.AppLog
import com.zzupocket.app.core.net.HttpClients
import com.zzupocket.app.core.runCatchingCancellable
import com.zzupocket.app.ui.components.maskStudentId
import com.zzupocket.app.reminder.ClassReminderScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.zzupocket.app.core.GMS_COOKIE_URL
import com.zzupocket.app.domain.GRAD_SEMESTER_ID
import com.zzupocket.app.domain.SOURCE_GMS

private val FULL_FMT = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

/**
 * 正式包（release）是否也显示下面那批「自检」卡片。
 *
 * 历史：2026-10-15 为了让用户能自己跑自检报障，这里临时改成 true；
 * **2026-10-20 恢复为 false** —— 研究生链路已经跑通，普通用户的界面上不该再出现
 * 「一卡通/教室/鉴权/研究生探测/图书馆」这些内部工具。
 *
 * 排障时怎么办：让用户装 debug 包（自检卡片仍在 debug 里），或者临时发一个 true 的包。
 * 登录状态页里的「研究生教务」卡片（已登录/检查会话/重新登录/退出）**不受此开关影响**，
 * 那是给用户用的正式功能，不是自检。
 */
private const val SHOW_PROBES_IN_RELEASE = false

data class DiagState(
    val status: TokenStatus? = null,
    val lightRoomId: String = "",
    val acRoomId: String = "",
    val readingCount: Int = 0,
    val probing: Boolean = false,
    /** 一卡通接口自检的结果（原始文本，含字段结构），空串 = 还没跑过 */
    val probeReport: String = "",
    val probeError: String = "",
    val probingRoom: Boolean = false,
    /** 教务教室接口自检结果 */
    val roomReport: String = "",
    val roomError: String = "",
    val probingLib: Boolean = false,
    /** 图书馆传输层自检结果 */
    val libReport: String = "",
    val libError: String = "",
    val probingLibRecords: Boolean = false,
    /** 图书馆记录接口自检（带会话，v2）结果 */
    val libRecordsReport: String = "",
    val libRecordsError: String = "",
    val probingEasAuth: Boolean = false,
    /** 教务鉴权自检结果（令牌形态 + 各接口状态码 + 换鉴权形状的对照） */
    val easAuthReport: String = "",
    val easAuthError: String = "",
    val probingGms: Boolean = false,
    /** 研究生系统探测报告（登录器记录到的接口）或身份类型自检结果 */
    val gmsReport: String = "",
    val gmsError: String = "",
    /** 研究生系统登录器是否打开（状态放这儿，转屏/重组都不丢） */
    val gmsDialogOpen: Boolean = false,
    // ── 研究生教务会话（固定登录位那张卡片）────────────────────────────
    val gmsLoggedIn: Boolean = false,
    /** 上次登录研究生系统的时间（0 = 没登录过） */
    val gmsLoginAt: Long = 0L,
    /** null = 还没检查；true/false = 「检查会话」的结果 */
    val gmsAlive: Boolean? = null,
    /** 图书馆会话 token 的捕获时间（0 = 从没捕获，原生记录接口用不了） */
    val libSessionAt: Long = 0L,
    /** 自检工具是否展开（默认收起，别挡住日常信息） */
    val probesOpen: Boolean = false,

    // ── 小组件几何（2026-11-06 #13 五轮起，面向所有用户的自适配排障数据）────
    /** 桌面上每个组件实例的画布上报值/尺寸通道/字体实测行高；空串 = 还没收集到 */
    val widgetReport: String = "",
    /** 小组件几何卡是否展开（默认收起：平时不打扰，反馈小组件问题时再点开截图） */
    val widgetOpen: Boolean = false,
)

class DiagnosticsViewModel : ViewModel() {
    private val auth = AppGraph.authRepository
    private val repo = AppGraph.electricityRepository

    private val _state = MutableStateFlow(DiagState())
    val state: StateFlow<DiagState> = _state.asStateFlow()

    init {
        reload()
    }

    /**
     * 读一遍本地状态：登录态、学号、房间号、读数条数、研究生与图书馆会话。
     * 只读本机，不发网络；页面回到前台（比如从登录页返回）时再调一次。
     */
    fun reload() {
        viewModelScope.launch {
            val settings = repo.settings()
            // 房间号要显示**实际生效**的那两个：用户可能在房间表里选过（写在 DataStore 的
            // roomLabel / 偏好里），而 settings 里那两串是更早的手填值，可能一直是空的。
            // 直接用 settings 会出现「照明房间号：」后面空着、但电费页明明查得到读数这种怪状态。
            val (light, ac) = repo.effectiveRooms()
            // 只更新会变的字段，不整份替换：否则用户刚点开的折叠、刚跑出来的自检报告会被冲掉
            _state.update {
                it.copy(
                    status = auth.status(settings.account),
                    lightRoomId = light.ifBlank { settings.lightRoomId.orEmpty() },
                    acRoomId = ac.ifBlank { settings.acRoomId.orEmpty() },
                    readingCount = repo.readingCount(),
                    gmsLoggedIn = AppGraph.gradSchedulePort.hasSession(),
                    gmsLoginAt = AppGraph.gradSchedulePort.loginAt(),
                    libSessionAt = AppGraph.libSessionSource.capturedAt(),
                )
            }
        }
    }

    /**
     * 一卡通新接口自检：把电费明细、交易流水、消费汇总这些接口挨个调一遍，
     * 打出状态码和**字段结构**，用来确认响应字段名（不打印任何令牌/密码）。
     */
    fun runEcardProbe() {
        if (_state.value.probing) return
        _state.update { it.copy(probing = true, probeReport = "", probeError = "") }
        viewModelScope.launch {
            val result = runCatching { AppGraph.ecardProbe.run() }
            _state.update {
                it.copy(
                    probing = false,
                    probeReport = result.getOrDefault(""),
                    probeError = result.exceptionOrNull()?.let { e -> e.message ?: e.toString() }
                        .orEmpty(),
                )
            }
        }
    }

    fun clearProbe() = _state.update { it.copy(probeReport = "", probeError = "") }

    /**
     * 教务「教室」接口自检：定位"空教室 / 教室字典"的真实路径。
     * 目的是做"教室占用表"（一行一间教室、一排节次格子、有课涂色）。
     */
    fun runRoomProbe() {
        if (_state.value.probingRoom) return
        _state.update { it.copy(probingRoom = true, roomReport = "", roomError = "") }
        viewModelScope.launch {
            val result = runCatching { AppGraph.roomProbe.run() }
            _state.update {
                it.copy(
                    probingRoom = false,
                    roomReport = result.getOrDefault(""),
                    roomError = result.exceptionOrNull()?.let { e -> e.message ?: e.toString() }
                        .orEmpty(),
                )
            }
        }
    }

    /**
     * 图书馆「传输层」自检：校外只能走明文 HTTP:80，先确认手机上通不通，
     * 以及需登录的接口是不是 cookie 会话（决定 WebView 登录器方案能否落地）。
     */
    fun runLibProbe() {
        if (_state.value.probingLib) return
        _state.update { it.copy(probingLib = true, libReport = "", libError = "") }
        viewModelScope.launch {
            val result = runCatching { AppGraph.libProbe.run() }
            _state.update {
                it.copy(
                    probingLib = false,
                    libReport = result.getOrDefault(""),
                    libError = result.exceptionOrNull()?.let { e -> e.message ?: e.toString() }
                        .orEmpty(),
                )
            }
        }
    }

    /**
     * 图书馆「记录」自检（带会话，v2）：回答会话走路由还是走 cookie、
     * 记录条目的真实字段名（热力图日期字段）与 limit 探顶。
     * 前提：先在「图书馆」页登录一次（登录后 App 自动抓 token）。
     */
    fun runLibRecordsProbe() {
        if (_state.value.probingLibRecords) return
        _state.update { it.copy(probingLibRecords = true, libRecordsReport = "", libRecordsError = "") }
        viewModelScope.launch {
            val result = runCatching { AppGraph.libRecordsProbe.run() }
            _state.update {
                it.copy(
                    probingLibRecords = false,
                    libRecordsReport = result.getOrDefault(""),
                    libRecordsError = result.exceptionOrNull()?.let { e -> e.message ?: e.toString() }
                        .orEmpty(),
                )
            }
        }
    }

    /**
     * 教务「鉴权」自检：定位"一卡通正常、唯独教务 401/403"。
     *
     * 起因是 2026-10-14 的用户报告 —— 统一身份认证与一卡通都正常，课表却始终
     * 「教务登录态已失效，请重新登录」，重新登录仍复现。教务网关拒绝时响应体是**空的**
     * （实测五种鉴权写法一律 401 + content-length 0），本地看不出原因，所以这里把原始事实摊开：
     * 令牌形态（长度 / exp / alg，**不含令牌值**）、每个在用接口的状态码与响应头、
     * 以及把同一条令牌换几种鉴权形状时的对照。**结果可以整段复制发给开发者。**
     */
    fun runEasAuthProbe() {
        if (_state.value.probingEasAuth) return
        _state.update { it.copy(probingEasAuth = true, easAuthReport = "", easAuthError = "") }
        viewModelScope.launch {
            // 课表接口要学期 id —— 那正是用户报告里失败的那个接口
            val semesterId = runCatching {
                AppGraph.scheduleRepository.semesters().firstOrNull()?.id
            }.getOrNull()
            val result = runCatching { AppGraph.easAuthProbe.run(semesterId) }
            _state.update {
                it.copy(
                    probingEasAuth = false,
                    easAuthReport = result.getOrDefault(""),
                    easAuthError = result.exceptionOrNull()?.let { e -> e.message ?: e.toString() }
                        .orEmpty(),
                )
            }
        }
    }

    /**
     * 身份类型自检：「按学籍自动路由数据源」的前提 —— 先确认学校认证服务会不会告诉我们
     * 这个账号是本科还是研究生。四种鉴权写法都试一遍，哪种能用一目了然。
     */
    fun runIdentityCheck() {
        if (_state.value.probingGms) return
        _state.update { it.copy(probingGms = true, gmsReport = "", gmsError = "") }
        viewModelScope.launch {
            val result = runCatching {
                val token = auth.requireCasToken()
                // ⚠️ 必须在 IO 线程：gmsProbe.identityCheck 里是同步 OkHttp 调用，
                // 放在主线程会抛 NetworkOnMainThreadException（2026-10-15 踩过：
                // 六种写法全报"网络失败"，其实是这个）。
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    AppGraph.gmsProbe.identityCheck(token, HttpClients.eas)
                }
            }
            _state.update {
                it.copy(
                    probingGms = false,
                    gmsReport = result.getOrDefault(""),
                    gmsError = result.exceptionOrNull()?.let { e -> e.message ?: e.toString() }
                        .orEmpty(),
                )
            }
        }
    }

    fun openGmsDialog() = _state.update { it.copy(gmsDialogOpen = true) }

    fun closeGmsDialog() = _state.update { it.copy(gmsDialogOpen = false) }

    // ── 研究生教务会话（固定登录位）────────────────────────────────────

    /** 自检工具展开/收起（默认收起，避免挡住日常信息） */
    fun toggleProbes() = _state.update { it.copy(probesOpen = !it.probesOpen) }

    /** 展开自检工具（自检模式进来时自动调用，用户不必再点一次） */
    fun expandProbes() = _state.update { it.copy(probesOpen = true) }

    fun toggleWidgetCard() = _state.update { it.copy(widgetOpen = !it.widgetOpen) }

    /**
     * 采用 WebView 登录后的会话（与课表页同一套逻辑）。
     *
     * 从 WebView 的 CookieManager 取会话 → 交给数据源落盘。密码始终输在学校页面上，我们不接触。
     * @param onDone 回调结果（true = 真的拿到了会话）
     */
    fun adoptGmsSession(onDone: (Boolean) -> Unit = {}) {
        _state.update { it.copy(gmsDialogOpen = false, gmsError = "") }
        viewModelScope.launch {
            val cookie = runCatching {
                android.webkit.CookieManager.getInstance()
                    .getCookie(GMS_COOKIE_URL)
            }.getOrNull()
            val ok = AppGraph.gradSchedulePort.onWebViewLogin(cookie)
            refreshGmsState()
            if (!ok) {
                _state.update {
                    it.copy(gmsError = "没拿到研究生系统的登录会话 —— 可能还没登录成功")
                }
            }
            onDone(ok)
        }
    }

    /** 刷新卡片上的会话状态（是否已登录 + 登录时间） */
    fun refreshGmsState() {
        val src = AppGraph.gradSchedulePort
        _state.update {
            it.copy(gmsLoggedIn = src.hasSession(), gmsLoginAt = src.loginAt(), gmsAlive = null)
        }
    }

    /** 「检查会话」：真发一次请求确认还有效 */
    fun checkGmsSession() {
        viewModelScope.launch {
            // IO 切换收在端口实现里（会真发一次请求），这里只 await。
            val alive = runCatching { AppGraph.gradSchedulePort.sessionAlive() }.getOrDefault(false)
            _state.update { it.copy(gmsAlive = alive) }
        }
    }

    /** 只退出研究生教务会话，不动统一认证登录 */
    fun logoutGms() {
        AppGraph.gradSchedulePort.clear()
        refreshGmsState()
    }

    /**
     * WebView 登录器把报告交回来。
     *
     * 报告由 GmsProbe.Recorder 生成：只有请求路径、参数名、响应字段名与类型，
     * **不含任何字段值与令牌** —— 因为这份东西是要贴到公开 issue 上的。
     */
    /** 重新采集小组件几何（刚在桌面添加/调整组件之后点一下，数据就是新的） */
    fun refreshWidgets() {
        _state.update {
            it.copy(
                widgetReport = runCatching {
                    AppGraph.appContextOrNull()?.let { ctx ->
                        com.zzupocket.app.ui.widget.WidgetDiagnostics.collect(ctx)
                    } ?: "applicationContext 未初始化"
                }.getOrElse { e -> e.message ?: e.toString() },
            )
        }
    }

    fun acceptGmsReport(text: String) = _state.update {
        it.copy(gmsDialogOpen = false, gmsReport = text, gmsError = "")
    }

    /**
     * 退出登录。界面立刻回调（该回登录页就回），清数据放在应用级作用域里跑完 ——
     * 用户点完就返回的话 viewModelScope 会被取消，放这儿清到一半就会停。
     */
    fun logout(onDone: () -> Unit) {
        // ⚠️ 统一认证退出时，研究生教务的会话必须一起清 ——
        // 否则会出现"已经退出登录、但研究生课表还能看"的怪状态。
        runCatching { AppGraph.gradSchedulePort.clear() }
        AppGraph.applicationScope.launch {
            // 研究生课表缓存也一起清：它是按账号抓的，退出后不该留在设备上
            // （本科课表随学期走、且与账号绑定方式不同，不在此处处理）
            runCatchingCancellable {
                AppGraph.scheduleRepository.clearTimetable(
                    source = SOURCE_GMS,
                    semesterId = GRAD_SEMESTER_ID,
                )
            }
            // 令牌 + 校园卡流水与余额缓存在这里清（见 AccountLocalData）；电量读数保留
            runCatchingCancellable { auth.logout() }
                .onFailure { AppLog.e("DiagVM", "退出登录失败", it) }
        }
        onDone()
    }

    /** 用户确认后清除本机电量读数。只清读数：房间设置留着，下一次刷新重新开始记录 */
    fun clearEnergyReadings() {
        viewModelScope.launch {
            runCatchingCancellable { repo.clearReadings() }
                .onSuccess { _state.update { it.copy(readingCount = 0) } }
                .onFailure { AppLog.w("DiagVM", "清除本地电量数据失败", it) }
        }
    }
}

/**
 * 这份实现服务的三个页面（见 [DiagMode]）。同一份代码用参数分流，而不是拆成三个文件：
 * 自检区段引用了二十多个 state 字段与十来个 ViewModel 方法，物理搬迁极易漏改。
 */
enum class DiagMode {
    /** 账号页：学号、登录态与到期时间、重新登录 / 退出登录、研究生教务。从「设置」顶部的账号条进 */
    ACCOUNT,

    /** 反馈与诊断：导出诊断日志、登录状态详情（默认收起）、清除本地数据。普通用户也能进 */
    FEEDBACK,

    /** 接口自检：只渲染自检工具。从「开发者工具」进 */
    PROBES,
}

/**
 * 账号 / 反馈与诊断 / 接口自检三个页面的共用实现，按 [mode] 决定渲染哪些区块。
 *
 * 2026-12-20 重组前这里叫「登录状态」页：令牌时间、设备标识、房间号和退出登录混在一页，
 * 而日志导出只在开发者工具里 —— 失败提示写着「导出日志反馈」，正式包的用户照着走不通。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsScreen(
    onBack: () -> Unit,
    onLoggedOut: () -> Unit,
    mode: DiagMode = DiagMode.ACCOUNT,
    /** 账号页的「去登录 / 重新登录」 */
    onOpenLogin: () -> Unit = {},
    vm: DiagnosticsViewModel = viewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val status = state.status
    val context = LocalContext.current
    val probeOnly = mode == DiagMode.PROBES
    // 小组件几何从「只看 debug 包」改成「看开发者模式」：release 包开了开发者模式也能用，
    // 普通用户永远看不到（2026-12-24）。
    val uiPrefs by AppGraph.uiPrefsStore.flow.collectAsStateWithLifecycle(initialValue = null)
    val developerMode = uiPrefs?.developerModeEnabled == true

    // 从登录页回来时重读一次登录态、学号和到期时间：页面还在返回栈里，ViewModel 不会重建
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.reload() }

    // 自检模式下进来就展开：用户点「接口自检」就是要看工具，不该再点一次「点开」
    LaunchedEffect(probeOnly) {
        if (probeOnly) vm.expandProbes()
    }

    // 「复制结果」的二次确认：部分 ROM（实测魅族）会上传剪贴板内容，
    // 而诊断报告含脱敏账号信息与上游错误。所以复制必须是**用户知情后的主动动作**，
    // 不能是自检的默认副作用（默认只写 logcat）。
    var pendingCopy by remember { mutableStateOf<Pair<String, String>?>(null) }

    // 「清除本地电量数据」和「退出登录」都是删了找不回来的操作，必须二次确认
    var confirmClearEnergy by remember { mutableStateOf(false) }
    var confirmLogout by remember { mutableStateOf(false) }

    // 报告一生成就**自动写 logcat**（不碰剪贴板）：这是默认出口，
    // 开发者在电脑旁用 `adb logcat -s DiagReport` 直接取，用户也不会被隐私问题连累。
    // 放在 UI 层监听而不是改 7 处 ViewModel：一是不用动各平台自检逻辑，
    // 二是"生成即输出"本来就是展示层的契约。
    //
    // 每个报告一个 LaunchedEffect，key 就是「文本 + 是否进行中」：
    // 自检结束时 busy=false、text 变为非空 → 触发一次输出。
    LaunchedEffect(state.probeReport, state.probing) {
        if (!state.probing && state.probeReport.isNotEmpty()) {
            DiagReportSink.emit(context, "probe", state.probeReport)
        }
    }
    LaunchedEffect(state.roomReport, state.probingRoom) {
        if (!state.probingRoom && state.roomReport.isNotEmpty()) {
            DiagReportSink.emit(context, "room", state.roomReport)
        }
    }
    LaunchedEffect(state.easAuthReport, state.probingEasAuth) {
        if (!state.probingEasAuth && state.easAuthReport.isNotEmpty()) {
            DiagReportSink.emit(context, "easAuth", state.easAuthReport)
        }
    }
    LaunchedEffect(state.gmsReport, state.probingGms) {
        if (!state.probingGms && state.gmsReport.isNotEmpty()) {
            DiagReportSink.emit(context, "gms", state.gmsReport)
        }
    }
    LaunchedEffect(state.libReport, state.probingLib) {
        if (!state.probingLib && state.libReport.isNotEmpty()) {
            DiagReportSink.emit(context, "lib", state.libReport)
        }
    }
    LaunchedEffect(state.libRecordsReport, state.probingLibRecords) {
        if (!state.probingLibRecords && state.libRecordsReport.isNotEmpty()) {
            DiagReportSink.emit(context, "libRecords", state.libRecordsReport)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when (mode) {
                            DiagMode.ACCOUNT -> "账号"
                            DiagMode.FEEDBACK -> "反馈与诊断"
                            DiagMode.PROBES -> "接口自检"
                        },
                    )
                },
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
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Spacer(Modifier.height(4.dp))

            // ── 账号页：我是谁、登录还有效吗，以及两个动作 ────────────────────
            // 令牌时间、会话状态、设备标识这些技术信息不在这里，收在「反馈与诊断 → 登录状态详情」。
            if (mode == DiagMode.ACCOUNT) {
                AccountHeader(
                    loggedIn = status?.loggedIn == true,
                    account = status?.account,
                    expiresAt = status?.casExpiresAt,
                    onOpenLogin = onOpenLogin,
                    onLogout = { confirmLogout = true },
                )

                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "本机加密保存登录令牌，以及用于校园网网关自动认证的账号与密码" +
                            "（不进系统备份、不随换机迁移，退出登录即清除）；不会上传到任何服务器。",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp),
                    )
                }


                // ── 研究生教务：固定的登录位（研究生课表要单独登录一次研究生院系统）──
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "研究生教务",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                if (state.gmsLoggedIn) "已登录" else "未登录",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (state.gmsLoggedIn) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                        Text(
                            "研究生课表在研究生院那套系统里，需要单独登录一次（本科课表用不着）。" +
                                "登录走学校统一身份认证，密码输在学校自己的页面上，我们不接触、也不保存。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (state.gmsLoginAt > 0L) {
                            Text(
                                "上次登录：" + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                                    .format(java.util.Date(state.gmsLoginAt)),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        state.gmsAlive?.let { alive ->
                            Text(
                                if (alive) "会话有效 ✓" else "会话已失效，需要重新登录",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (alive) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { vm.openGmsDialog() },
                                modifier = Modifier.weight(1f),
                            ) { Text(if (state.gmsLoggedIn) "重新登录" else "登录研究生系统") }
                            OutlinedButton(
                                onClick = { vm.checkGmsSession() },
                                enabled = state.gmsLoggedIn,
                                modifier = Modifier.weight(1f),
                            ) { Text("检查会话") }
                        }
                        if (state.gmsLoggedIn) {
                            OutlinedButton(onClick = { vm.logoutGms() }) { Text("退出研究生教务") }
                        }
                        if (state.gmsError.isNotEmpty()) {
                            Text(
                                state.gmsError,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (state.gmsDialogOpen) {
                            GmsProbeDialog(
                                onDismiss = { vm.closeGmsDialog() },
                                onReport = { vm.adoptGmsSession() },
                                loginMode = true,
                            )
                        }
                    }
                }
            }

            // ── 反馈与诊断：普通用户也能进的排障页 ──────────────────────────
            if (mode == DiagMode.FEEDBACK) {
                // 导出日志放在最上面：失败提示里写的「到这里导出日志」指的就是它
                DiagLogCard()
                // 预发布/正式版通用：导出日志 → 复制环境信息 → 去 GitHub 新建反馈（不自动上传）
                FeedbackActionsCard()

                // 登录状态详情默认收起：平时用不着看，反馈问题时点开截图
                var statusOpen by rememberSaveable { mutableStateOf(false) }
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { statusOpen = !statusOpen }
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (statusOpen) "登录状态详情（收起）" else "登录状态详情（点开）",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f),
                        )
                        Text(if (statusOpen) "▲" else "▼", style = MaterialTheme.typography.titleSmall)
                    }
                }
                if (statusOpen) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        StatusRow(
                            label = "统一身份认证（CAS）",
                            ok = status?.loggedIn == true,
                            detail = when {
                                status == null -> "读取中…"
                                status.loggedIn -> {
                                    "有效期至 ${status.casExpiresAt?.let { FULL_FMT.format(Date(it)) } ?: "未知"}"
                                }
                                else -> "未登录或令牌已过期，需要重新登录"
                            },
                        )
                        StatusRow(
                            label = "一卡通",
                            ok = (status?.ecardTokenAt ?: 0L) > 0L,
                            detail = if ((status?.ecardTokenAt ?: 0L) > 0L) {
                                "令牌获取于 ${FULL_FMT.format(Date(status!!.ecardTokenAt))}（每 45 分钟自动刷新）"
                            } else {
                                "尚未获取，首次查询电费时自动换取"
                            },
                        )
                        StatusRow(
                            label = "图书馆预约系统",
                            ok = state.libSessionAt > 0L,
                            detail = if (state.libSessionAt > 0L) {
                                "会话已捕获（${FULL_FMT.format(Date(state.libSessionAt))}），原生预约记录可用"
                            } else {
                                "打开「图书馆」页一次后会自动捕获会话（登录走学校统一认证，我们不碰密码）"
                            },
                        )
                    }
                }

                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("数据", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "照明房间号：${state.lightRoomId.ifBlank { "未设置" }}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "空调房间号：${state.acRoomId.ifBlank { "未设置" }}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text("已存电量读数：${state.readingCount} 条", style = MaterialTheme.typography.bodySmall)
                        Text(
                            "读数是本机定时记的余额（学校不提供历史用电量），用电趋势和「还能用几天」都靠它算。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(
                            onClick = { confirmClearEnergy = true },
                            enabled = state.readingCount > 0,
                            contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
                        ) { Text("清除本地电量数据") }
                        Text(
                            "本机设备的统一认证标识：${AppGraph.deviceId}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "登录后在统一认证「安全中心」把这个设备设为可信设备，以后就不再需要短信验证码。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }


                // 「小组件几何」已移到开发者工具 → 接口自检（由开发者模式控制），
                // 不再出现在普通用户的反馈页。

            }

            // 自检工具**只属于「开发者工具 → 接口自检」**：
            // 登录状态页（完整模式）不再出现这些排障工具，普通用户看不到任何接口细节。
            if (probeOnly) {
            // ── 自检工具：默认收起，别挡住日常信息（用户反馈：不要太影响使用）──
            // 只有 debug 包（或显式打开开关）才出现整个入口，正式包里连这行都不显示。
            // 自检模式下**不显示这个折叠头**：进来就已经自动展开，再放一个"收起/点开"
            // 只会让页面多一张多余的卡（用户反馈"自检工具还是在登录状态里面"的同类问题）。
            if (!probeOnly && (BuildConfig.DEBUG || SHOW_PROBES_IN_RELEASE)) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { vm.toggleProbes() }.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (state.probesOpen) "收起自检工具" else "自检工具（排障用，点开）",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f),
                        )
                        Text(if (state.probesOpen) "▲" else "▼", style = MaterialTheme.typography.titleSmall)
                    }
                }
            }

            // 自检模式下**恒为展开**：不依赖 state.probesOpen 的异步写入。
            // 早先用 LaunchedEffect 调 vm.expandProbes() 置位，但首帧渲染时状态还没回来，
            // 页面会先空一帧；而且 probeOnly 下这个折叠头本来就不显示，没有"收起"的路径，
            // 所以直接把条件写成「自检模式 或 用户手动展开」最准确。
            val showProbes = probeOnly || state.probesOpen
            if (showProbes && (BuildConfig.DEBUG || SHOW_PROBES_IN_RELEASE || probeOnly)) {
                // 测试通知：与其他自检工具一起收起/展开
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (!ClassReminderScheduler.hasNotificationPermission(context)) {
                                    Toast.makeText(context, "没有通知权限，先去开启", Toast.LENGTH_SHORT).show()
                                } else {
                                    AppGraph.classReminderNotifications.notifyTest()
                                    Toast.makeText(context, "已发出测试通知", Toast.LENGTH_SHORT).show()
                                }
                            }
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "测试弹出的通知",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f),
                        )
                        Text("点我", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary)
                    }
                }

                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("一卡通接口自检", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "P4 的电费图形化和校园卡消费要用几个新接口（用电明细、交易流水、" +
                                "逐日消费汇总）。这里把它们挨个调一遍，把状态码和字段结构打出来 —— " +
                                "用来确认响应字段名。结果不含任何令牌或密码。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { vm.runEcardProbe() },
                                enabled = !state.probing,
                                modifier = Modifier.weight(1f),
                            ) {
                                if (state.probing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                    )
                                    Spacer(Modifier.size(8.dp))
                                }
                                Text(if (state.probing) "自检中…" else "开始自检")
                            }
                            if (state.probeReport.isNotEmpty()) {
                                OutlinedButton(onClick = {
                                    pendingCopy = "probe" to state.probeReport
                                }) { Text("复制结果") }
                            }
                        }
                        if (state.probeError.isNotEmpty()) {
                            Text(
                                text = "自检出错：${state.probeError}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (state.probeReport.isNotEmpty()) {
                            Text(
                                "结果（也可以直接说一声，我从 logcat 里取，tag = EcardProbe）",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            SelectionContainer {
                                Text(
                                    text = state.probeReport,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                    ),
                                )
                            }
                        }
                    }
                }

                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("教务教室接口自检", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "P5 要做「教室占用表」（一行一间教室、一排节次格子、有课涂色），" +
                                "需要两个接口：教室字典（校区→楼栋→教室）和某日期某节次的空闲教室列表。" +
                                "这两个路径目前未知，这里用已登录的教务令牌挨个试一批候选路径 —— " +
                                "200 = 命中，405 = 路径存在但要用 POST，404 = 不存在。" +
                                "第一项是对照组（课表在用的节次接口，必须成功）。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { vm.runRoomProbe() },
                                enabled = !state.probingRoom,
                                modifier = Modifier.weight(1f),
                            ) {
                                if (state.probingRoom) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                    )
                                    Spacer(Modifier.size(8.dp))
                                }
                                Text(if (state.probingRoom) "自检中…" else "开始教室自检")
                            }
                            if (state.roomReport.isNotEmpty()) {
                                OutlinedButton(onClick = {
                                    pendingCopy = "room" to state.roomReport
                                }) { Text("复制结果") }
                            }
                        }
                        if (state.roomError.isNotEmpty()) {
                            Text(
                                text = "自检出错：${state.roomError}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (state.roomReport.isNotEmpty()) {
                            Text(
                                "结果（也可以直接说一声，我从 logcat 取，tag = RoomProbe）",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            SelectionContainer {
                                Text(
                                    text = state.roomReport,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                    ),
                                )
                            }
                        }
                    }
                }

                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("教务鉴权自检", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "课表报「教务登录态已失效」、而一卡通正常、重新登录也没用时，跑这个。" +
                                "它会报告令牌形态（长度 / exp / alg，不含令牌值）、教务各接口的状态码与响应头，" +
                                "再把同一条令牌换成几种鉴权写法各试一次 —— 只要有一种能过，" +
                                "就说明问题在请求形态而不是账号或令牌。结果可以整段复制发出来。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { vm.runEasAuthProbe() },
                                enabled = !state.probingEasAuth,
                                modifier = Modifier.weight(1f),
                            ) {
                                if (state.probingEasAuth) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                    )
                                    Spacer(Modifier.size(8.dp))
                                }
                                Text(if (state.probingEasAuth) "自检中…" else "开始教务鉴权自检")
                            }
                            if (state.easAuthReport.isNotEmpty()) {
                                OutlinedButton(onClick = {
                                    pendingCopy = "easAuth" to state.easAuthReport
                                }) { Text("复制结果") }
                            }
                        }
                        if (state.easAuthError.isNotEmpty()) {
                            Text(
                                text = "自检出错：${state.easAuthError}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (state.easAuthReport.isNotEmpty()) {
                            Text(
                                "结果（也可以直接说一声，我从 logcat 取，tag = EasAuthProbe）",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            SelectionContainer {
                                Text(
                                    text = state.easAuthReport,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                    ),
                                )
                            }
                        }
                    }
                }

                // 研究生系统探测卡片。放在图书馆自检上面一张。
                // 背景：研究生课表不在本科教务里，而我们没有研究生账号，只能借一次真实会话摸接口。
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("研究生系统自检（探测）", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "研究生课表不在本科教务里，而在研究生院那套系统（它走学校统一身份认证跳转）。" +
                                "我们这边没有研究生账号，所以只能借一次真实会话来摸接口：" +
                                "点「打开研究生系统」会在 App 内打开它，用你自己的账号登录" +
                                "（密码在学校自己的页面上输，我们不接触），登录后进课表页翻一下，" +
                                "再点「生成报告」。报告里只有接口路径与字段名，不含任何令牌、姓名、学号。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { vm.openGmsDialog() },
                                modifier = Modifier.weight(1f),
                            ) { Text("打开研究生系统") }
                            OutlinedButton(
                                onClick = { vm.runIdentityCheck() },
                                enabled = !state.probingGms,
                                modifier = Modifier.weight(1f),
                            ) {
                                if (state.probingGms) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                    )
                                    Spacer(Modifier.size(8.dp))
                                }
                                Text("学籍探测")
                            }
                        }
                        if (state.gmsError.isNotEmpty()) {
                            Text(
                                text = "自检出错：${state.gmsError}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (state.gmsReport.isNotEmpty()) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "结果（可直接复制；也可以说一声，我从 logcat 取，tag = GmsProbe）",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedButton(onClick = {
                                    pendingCopy = "gms" to state.gmsReport
                                }) { Text("复制结果") }
                            }
                            SelectionContainer {
                                Text(
                                    text = state.gmsReport,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                    ),
                                )
                            }
                        }
                        if (state.gmsDialogOpen) {
                            GmsProbeDialog(
                                onDismiss = { vm.closeGmsDialog() },
                                onReport = { vm.acceptGmsReport(it) },
                            )
                        }
                    }
                }

                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("图书馆接口自检（传输层）", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "图书馆座位系统校外只能走明文 HTTP:80（443 被校园网拒绝）。" +
                                "这里用 3 个只读请求确认：手机上能不能访问、明文放行有没有生效、" +
                                "需登录的接口是不是 cookie 会话（决定能不能用「WebView 登录器 + 原生查询」）。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { vm.runLibProbe() },
                                enabled = !state.probingLib,
                                modifier = Modifier.weight(1f),
                            ) {
                                if (state.probingLib) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                    )
                                    Spacer(Modifier.size(8.dp))
                                }
                                Text(if (state.probingLib) "自检中…" else "开始图书馆自检")
                            }
                            if (state.libReport.isNotEmpty()) {
                                OutlinedButton(onClick = {
                                    pendingCopy = "lib" to state.libReport
                                }) { Text("复制结果") }
                            }
                        }
                        if (state.libError.isNotEmpty()) {
                            Text(
                                text = "自检出错：${state.libError}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (state.libReport.isNotEmpty()) {
                            Text(
                                "结果（也可以直接说一声，我从 logcat 取，tag = LibProbe）",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            SelectionContainer {
                                Text(
                                    text = state.libReport,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                    ),
                                )
                            }
                        }
                    }
                }

                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("图书馆记录接口自检（带会话）", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "新功能「原生预约记录 + 热力图」要靠会话调记录接口。" +
                                "这里做三件事：① 同一接口分别只带 Authorization / 只带 Cookie，" +
                                "确认服务端认哪个会话通道；② 把 seat / renege / my_wait / seminar：" +
                                "books、reneges 的**真实字段名与值形态** dump 出来（热力图日期字段以它为准）；" +
                                "③ limit 探顶。前提：先在「图书馆」页登录一次（App 会自动抓会话），" +
                                "再跑本自检。结果不含任何令牌。tag = LibRecordsProbe。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { vm.runLibRecordsProbe() },
                                enabled = !state.probingLibRecords,
                                modifier = Modifier.weight(1f),
                            ) {
                                if (state.probingLibRecords) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                    )
                                    Spacer(Modifier.size(8.dp))
                                }
                                Text(if (state.probingLibRecords) "自检中…" else "开始记录自检")
                            }
                            if (state.libRecordsReport.isNotEmpty()) {
                                OutlinedButton(onClick = {
                                    pendingCopy = "libRecords" to state.libRecordsReport
                                }) { Text("复制结果") }
                            }
                        }
                        if (state.libRecordsError.isNotEmpty()) {
                            Text(
                                text = "自检出错：${state.libRecordsError}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (state.libRecordsReport.isNotEmpty()) {
                            Text(
                                "结果（也可以直接说一声，我从 logcat 取）",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            SelectionContainer {
                                Text(
                                    text = state.libRecordsReport,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
            }  // 自检工具只在 probeOnly 模式渲染

            // ── 小组件几何（排障数据，仅开发者模式）─────────────────────
            // 桌面组件显示不对时的反馈凭据：报数偏差/字体度量/尺寸通道三类问题，
            // 这张卡片的截图基本都能定位。只读几何，无个人信息。
            // 2026-12-24：从「BuildConfig.DEBUG」改成「开发者模式」控制并移到接口自检页，
            // release 包开了开发者模式也能用；普通用户看不到。
            if (probeOnly && developerMode) {
                WidgetGeometryCard(
                    open = state.widgetOpen,
                    report = state.widgetReport,
                    onToggle = vm::toggleWidgetCard,
                    onRefresh = vm::refreshWidgets,
                )
            }

            // ── 诊断日志导出 ─────────────────────────────────────────────
            // 只在「反馈与诊断」顶部放一张（见上方 DiagLogCard()）——自检页底部不再重复。
            // 日志本身在 filesDir/logs，只有点「导出」才会复制到 cache 并经 FileProvider 分享。

            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmClearEnergy) {
        AlertDialog(
            onDismissRequest = { confirmClearEnergy = false },
            title = { Text("清除本地电量数据？") },
            text = {
                Text(
                    "删除本机保存的 ${state.readingCount} 条电量读数，之后从零开始记录。" +
                        "学校不提供历史用电量，删除前的用电趋势找不回来。" +
                        "不影响学校那边的余额，房间设置也保留。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearEnergy = false
                    vm.clearEnergyReadings()
                }) { Text("清除") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearEnergy = false }) { Text("取消") }
            },
        )
    }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("退出登录？") },
            text = {
                Text(
                    "将清除本机保存的登录令牌、校园卡流水和余额缓存。" +
                        "电量读数与房间设置会保留（学校不提供历史用电量，清了找不回来）。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmLogout = false
                    vm.logout(onLoggedOut)
                }) { Text("退出登录") }
            },
            dismissButton = {
                TextButton(onClick = { confirmLogout = false }) { Text("取消") }
            },
        )
    }

    // 「复制结果」的二次确认。报告默认只写 logcat（无剪贴板副作用）；
    // 用户主动要求复制时才提示一次隐私边界——部分 ROM 会上传剪贴板内容。
    pendingCopy?.let { (label, text) ->
        AlertDialog(
            onDismissRequest = { pendingCopy = null },
            title = { Text("复制到剪贴板？") },
            text = {
                Text(
                    "报告里含脱敏账号信息与接口返回内容。" +
                        "部分手机（如魅族）会把剪贴板内容上传到厂商服务器。" +
                        "只在本机排障时，直接用日志更稳妥：adb logcat -s DiagReport\n\n" +
                        "仍要复制的话点「复制」。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingCopy = null
                    DiagReportSink.copyToClipboard(context, label, text)
                }) { Text("复制") }
            },
            dismissButton = {
                TextButton(onClick = { pendingCopy = null }) { Text("取消") }
            },
        )
    }
}

/**
 * 诊断日志卡：导出 / 清空。反馈页和接口自检页共用（以前只在接口自检页里有）。
 */
@Composable
private fun DiagLogCard() {
    val context = LocalContext.current
    var logSize by remember { mutableStateOf(DiagLogExporter.sizeText()) }
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("诊断日志", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            Text(
                "关键事件与崩溃记录，只存本机。令牌、cookie、学号、手机号在写盘前已脱敏。" +
                    "遇到闪退或异常时导出后发给开发者，比口头描述更快定位。当前 $logSize。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row {
                OutlinedButton(onClick = {
                    DiagLogExporter.share(context)
                }) { Text("导出日志") }
                Spacer(Modifier.size(8.dp))
                OutlinedButton(onClick = {
                    DiagLogExporter.clear(context)
                    logSize = DiagLogExporter.sizeText()
                }) { Text("清空") }
            }
        }
    }
}

/**
 * 小组件几何（排障数据，仅开发者模式下的接口自检页）：
 * 桌面组件显示不对时的反馈凭据——报数偏差/字体度量/尺寸通道三类问题，截图基本都能定位。
 * 只读几何，无个人信息。
 */
@Composable
private fun WidgetGeometryCard(
    open: Boolean,
    report: String,
    onToggle: () -> Unit,
    onRefresh: () -> Unit,
) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (open) "小组件几何（收起）" else "小组件几何（排障用，点开）",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                Text(if (open) "▲" else "▼", style = MaterialTheme.typography.titleSmall)
            }
            if (open) {
                Text(
                    "桌面小组件显示不正常时，把这整张卡片截图发到反馈里即可（只含尺寸数据，无个人信息）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        onClick = onRefresh,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    ) {
                        Text("重新采集", style = MaterialTheme.typography.labelSmall)
                    }
                }
                Text(
                    report.ifBlank { "正在采集…" },
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

/**
 * 账号页顶部：我是谁、登录还有效吗，以及两个动作（去登录 / 重新登录、退出登录）。
 *
 * 令牌时间、会话状态这些技术信息不在这里，收在「反馈与诊断 → 登录状态详情」。
 */
@Composable
private fun AccountHeader(
    loggedIn: Boolean,
    /** 完整学号（只在本机读出来，显示前脱敏）；null = 本机没记下学号 */
    account: String?,
    /** 登录令牌的到期时间（毫秒）；null = 读不到 */
    expiresAt: Long?,
    onOpenLogin: () -> Unit,
    onLogout: () -> Unit,
) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    if (loggedIn) Icons.Filled.Person else Icons.AutoMirrored.Filled.Login,
                    contentDescription = null,
                    tint = if (loggedIn) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = when {
                            !loggedIn -> "未登录"
                            account.isNullOrBlank() -> "已登录"
                            else -> "学号 ${maskStudentId(account)}"
                        },
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = when {
                            !loggedIn -> "登录后才能读取课表、电费、校园卡等数据"
                            // 令牌约一个月过期，过期后要重新登录一次：把到期时间摆出来，免得突然"掉登录"
                            expiresAt == null -> "已登录"
                            else -> "登录有效至 ${FULL_FMT.format(Date(expiresAt))}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onOpenLogin, modifier = Modifier.weight(1f)) {
                    Text(if (loggedIn) "重新登录" else "去登录")
                }
                if (loggedIn) {
                    OutlinedButton(
                        onClick = onLogout,
                        modifier = Modifier.weight(1f),
                    ) { Text("退出登录") }
                }
            }
        }
    }
}

@Composable
private fun StatusRow(label: String, ok: Boolean, detail: String) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (ok) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
                contentDescription = null,
                tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.size(12.dp))
            Column {
                Text(label, style = MaterialTheme.typography.titleSmall)
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
