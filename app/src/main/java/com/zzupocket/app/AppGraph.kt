package com.zzupocket.app

import android.content.Context
import com.zzupocket.app.data.auth.AuthRepository
import com.zzupocket.app.data.auth.CasClient
import com.zzupocket.app.data.auth.DbAccountLocalData
import com.zzupocket.app.data.auth.TokenStore
import com.zzupocket.app.data.db.AppDatabase
import com.zzupocket.app.data.eas.EasAuthProbe
import com.zzupocket.app.data.eas.EasClient
import com.zzupocket.app.data.eas.RoomProbe
import com.zzupocket.app.data.ecard.EcardClient
import com.zzupocket.app.data.ecard.EcardProbe
import com.zzupocket.app.data.prefs.CardBalanceStore
import com.zzupocket.app.data.prefs.FocusAutoBackupStore
import com.zzupocket.app.data.prefs.FocusPrefsStore
import com.zzupocket.app.data.prefs.LoginPrefsStore
import com.zzupocket.app.data.prefs.RoomVisitStore
import com.zzupocket.app.data.prefs.UiPrefsStore
import com.zzupocket.app.data.room.RoomCatalog
import com.zzupocket.app.data.repo.CardRepository
import com.zzupocket.app.data.repo.ElectricityRepository
import com.zzupocket.app.data.repo.FocusRepository
import com.zzupocket.app.data.repo.RoomRepository
import com.zzupocket.app.data.repo.ScheduleRepository
import com.zzupocket.app.data.widget.RepositoriesWidgetSnapshotSources
import com.zzupocket.app.data.widget.WidgetSnapshot
import com.zzupocket.app.data.widget.WidgetSnapshotBuilder
import com.zzupocket.app.data.widget.widgetDomainsFor
import com.zzupocket.app.core.net.HttpClients
import com.zzupocket.app.focus.PomodoroEngine
import com.zzupocket.app.focus.PomodoroNotifications
import com.zzupocket.app.reminder.ClassReminderNotifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json

/**
 * 极简手动依赖容器。
 *
 * P1 刻意不上 Hilt：当前依赖只有 6 个，而 P1 最大的风险是认证协议能否跑通、
 * 不是依赖注入。等 P2 依赖变多、结构稳定后再引入 Hilt，改动面也很小
 * （各 Repository/Client 已经是构造器注入的写法）。
 */
object AppGraph {

    private lateinit var appContext: Context

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /**
     * 应用级协程作用域：给"离开页面也要跑完"的后台任务用（空教室快照预取）。
     *
     * 为什么不用 viewModelScope：预取跑一半用户翻出页面，作用域即被取消——
     * 分批管线"逐批落库"的设计本可保住已完成批，但"补全其余批"就只剩下次进页了；
     * 放 app scope 让一轮预取完整跑完。进程被杀属尽力而为，下次进页按批自愈。
     * （先例：UpdateCenter 自带 scope 的模式，AppUpdate.kt。）
     */
    val applicationScope: CoroutineScope by lazy {
        CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    /**
     * 统一认证的 deviceId：**每台设备唯一**。
     *
     * 学校按它判定"是不是可信设备"（决定要不要短信验证码），统一认证「安全中心」里显示的设备名也是它。
     *
     * ⚠️ 这里曾经是一个固定字符串 `"com.zzupocket.app"` —— 那等于**所有装本 App 的人共用同一台设备**：
     * 只要有人把这个"设备"设为可信设备，别人登录时学校就会认为设备已可信、可能免掉短信验证
     * （等于把一个人的信任借给了所有人）；学校将来做"每账号限设备数/异地登录校验"时也会互相干扰。
     *
     * 现在用 SSAID（`Settings.Secure.ANDROID_ID`）：同一签名 + 同一设备 + 同一用户下**稳定**，
     * 重装/升级都不会变 —— 所以用户不会因为重装而突然变成"新设备"、被再次索要短信验证码。
     */
    val deviceId: String by lazy {
        val ssaid = runCatching {
            android.provider.Settings.Secure.getString(
                appContext.contentResolver,
                android.provider.Settings.Secure.ANDROID_ID,
            )
        }.getOrNull().orEmpty()
        // SSAID 拿不到（极罕见）时退回随机值：仍然保证"每台设备唯一"，只是重装后会变
        if (ssaid.isBlank()) {
            "zzupocket-" + java.util.UUID.randomUUID().toString().take(8)
        } else {
            "zzupocket-$ssaid"
        }
    }

    /** 给需要在非 Composable 环境里拿 Context 的地方用（比如 ViewModel 清理背景图文件） */
    fun appContextOrNull(): Context? = if (::appContext.isInitialized) appContext else null

    /**
     * 设备当前有没有可用网络。给「失败可解释」区分「手机断网」与「有网但连不上校内服务」用。
     *
     * 只在真正发生失败时才查询（懒加载），不做全局网络监听：少一个常驻回调，也少一处状态源。
     */
    val networkAvailability: com.zzupocket.app.core.net.NetworkAvailability by lazy {
        com.zzupocket.app.core.net.AndroidNetworkAvailability(appContext)
    }

    /**
     * 当前是否在线。纯 JVM 单测里 [init] 没跑过 → 不碰 Android 系统服务，保守当作在线
     * （这样单测默认走到「有网但访问不到校内」分支；要测断网可注入 `isOnline = { false }`）。
     */
    fun isOnline(): Boolean = appContextOrNull()?.let { networkAvailability.isOnline() } ?: true

    val json: Json by lazy {
        Json {
            ignoreUnknownKeys = true   // 学校改版加字段不应该让 App 崩
            isLenient = true
            coerceInputValues = true
            // ⚠️ 必须为 true：kotlinx.serialization 默认不序列化"等于默认值"的字段，
            // 而学校接口要求的空字符串字段（bigArea/unit/subArea）和 utilityType="electric"
            // 都恰好是默认值 —— 漏发 utilityType 会让一卡通返回一个空的 templateList，
            // 表现为"电量响应里没有 quantity 字段"，非常难猜。
            encodeDefaults = true
        }
    }

    val tokenStore: TokenStore by lazy { TokenStore(appContext) }

    val uiPrefsStore: UiPrefsStore by lazy { UiPrefsStore(appContext) }

    /** 登录流程的跨页面状态（目前只有"上一次发验证码的时刻"，用于冷却倒计时接着算） */
    val loginPrefsStore: LoginPrefsStore by lazy { LoginPrefsStore(appContext) }

    /**
     * 校园卡余额的本地缓存。
     *
     * 桌面组件不能联网，而余额只能联网查 —— 所以 App 每次查到就存一份，组件只读这份缓存。
     * 详见 `CardBalanceStore` 的注释。
     */
    val cardBalanceStore: CardBalanceStore by lazy { CardBalanceStore(appContext) }

    /**
     * 空教室到访记录（用户点教室号自报的「我去了这间」）。
     *
     * 独立于学习记录与备份：没有学习时长，不进学习统计、不进备份；
     * 只用于空教室页的「我的空教室」统计卡。详见 `RoomVisitStore` 的注释。
     */
    val roomVisitStore: RoomVisitStore by lazy { RoomVisitStore(appContext, json) }

    /** 宿舍房间表（assets/rooms.json）：电费页的"选楼栋 → 选房间"用它 */
    val roomCatalog: RoomCatalog by lazy { RoomCatalog(appContext) }

    val casClient: CasClient by lazy { CasClient(HttpClients.cas, json, deviceId) }

    val ecardClient: EcardClient by lazy { EcardClient(HttpClients.ecard, json) }

    /** 统一身份验证网关自动认证（学校 2026-11 新增网关；网关认证管理页与 EasClient 共用） */
    val noxGateway: com.zzupocket.app.data.auth.NoxGatewayClient by lazy {
        com.zzupocket.app.data.auth.NoxGatewayClient(tokenStore)
    }

    val easClient: EasClient by lazy {
        EasClient(HttpClients.eas, json, noxGateway)
    }

    /** 图书馆（order.lib.zzu.edu.cn）： WebView 抓会话 → 原生查询预约记录 */
    val libSessionSource: com.zzupocket.app.data.lib.LibSessionSource by lazy {
        com.zzupocket.app.data.lib.LibSessionSource(tokenStore)
    }

    val libClient: com.zzupocket.app.data.lib.LibClient by lazy {
        com.zzupocket.app.data.lib.LibClient(HttpClients.lib, json) { libSessionSource.current() }
    }

    /** 图书馆预约记录（原生「我的预约记录」页的数据源；带本地缓存，不登录也能看历史） */
    val libRecordRepository: com.zzupocket.app.data.repo.LibRecordRepository by lazy {
        com.zzupocket.app.data.repo.LibRecordRepository(libClient, db, json)
    }

    /** 研究生教务（gmsstu）的会话 Cookie 罐：WebView 登录后注入，接口请求自动带上 */
    val gmsCookieJar: com.zzupocket.app.data.gms.GmsCookieJar by lazy {
        com.zzupocket.app.data.gms.GmsCookieJar()
    }

    /**
     * 研究生课表数据源。协议、客户端与解析器由贡献者 Inspire2431 在真实会话里逆出（PR #3）；
     * 这里只接「会话从哪来」—— 走 App 内置 WebView 登录拿 Cookie，不碰密码。
     */
    val gmsScheduleSource: com.zzupocket.app.data.gms.GmsScheduleSource by lazy {
        com.zzupocket.app.data.gms.GmsScheduleSource(
            gms = com.zzupocket.app.data.gms.GmsClient(
                com.zzupocket.app.data.gms.GmsClient.newClient(gmsCookieJar),
                json,
            ),
            jar = gmsCookieJar,
            store = tokenStore,
        ).also { it.restore() }
    }

    val db: AppDatabase by lazy { AppDatabase.get(appContext) }

    /** 登录态变化时跟着变的本机数据（记学号、换账号清数据、退出登录清校园卡），见类注释 */
    val accountLocalData: com.zzupocket.app.data.auth.AccountLocalData by lazy {
        DbAccountLocalData(db, uiPrefsStore, cardBalanceStore)
    }

    val authRepository: AuthRepository by lazy {
        AuthRepository(tokenStore, casClient, ecardClient, accountLocalData)
    }

    /**
     * 电费页需要的窄口子：登录判断 + 房间表。
     *
     * `check-architecture.sh` 只放行 ui 注入 Repository 与 *Store，所以不能把
     * AuthRepository / RoomCatalog 直接传进 ViewModel；在 ui 层声明 ElectricityPorts、
     * 由这里提供实现，既守住分层，也让那个 ViewModel 可单测。
     */
    val electricityPorts: com.zzupocket.app.ui.campus.ElectricityPorts by lazy {
        object : com.zzupocket.app.ui.campus.ElectricityPorts {
            override fun isLoggedIn(): Boolean = authRepository.isLoggedIn()
            override suspend fun loadRoomCatalog() = roomCatalog.load()
            override suspend fun roomLabel(roomId: String?) = roomCatalog.labelForRoom(roomId)
        }
    }

    /**
     * 登录页需要的窄口子：CAS 登录的五个入口。
     *
     * 同 [electricityPorts] 的理由 —— AuthRepository 属于 data 内部实现，
     * ui 只能注入 Repository 与 *Store。登录流程是核心路径，不注入就没法单测。
     */
    val loginPorts: com.zzupocket.app.ui.login.LoginPorts by lazy {
        object : com.zzupocket.app.ui.login.LoginPorts {
            override suspend fun beginLogin(account: String, password: String) =
                authRepository.beginLogin(account, password)
            override suspend fun resendSmsCode(challenge: com.zzupocket.app.domain.MfaChallenge) =
                authRepository.resendSmsCode(challenge)
            override suspend fun submitSmsCode(
                account: String,
                password: String,
                challenge: com.zzupocket.app.domain.MfaChallenge,
                code: String,
            ) {
                authRepository.submitSmsCode(account, password, challenge, code)
            }
            override fun isLoggedIn(): Boolean = authRepository.isLoggedIn()
            override fun casTokenShape(): String = authRepository.casTokenShape()
        }
    }

    /**
     * 课表页需要的窄口子：登录态 + 学籍探测。
     *
     * 同 [loginPorts] / [electricityPorts] 的理由 —— AuthRepository 在 data.auth，
     * 学籍探测是 AppGraph 上的函数，都没有可注入的类型；不注入
     * [com.zzupocket.app.ui.schedule.ScheduleViewModel] 就无法在纯 JVM 单测里构造它。
     */
    val schedulePorts: com.zzupocket.app.ui.schedule.SchedulePorts by lazy {
        object : com.zzupocket.app.ui.schedule.SchedulePorts {
            override fun isLoggedIn(): Boolean = authRepository.isLoggedIn()
            override suspend fun requireCasToken(): String = authRepository.requireCasToken()
            override suspend fun detectAcademicTrack(
                token: String,
            ): com.zzupocket.app.domain.AcademicTrack? =
                // 真网络调用放在 IO 线程（原先这层 withContext 在 ViewModel 里，
                // 挪到实现的目的是让单测的假端口跑在测试调度器上，不触发真实 IO 线程）
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    this@AppGraph.detectAcademicTrack(token)
                }
        }
    }

    val electricityRepository: ElectricityRepository by lazy {
        ElectricityRepository(db, ecardClient, authRepository)
    }

    val scheduleRepository: ScheduleRepository by lazy {
        ScheduleRepository(db, easClient, authRepository)
    }

    val focusRepository: FocusRepository by lazy { FocusRepository(db) }

    val cardRepository: CardRepository by lazy {
        CardRepository(db, ecardClient, authRepository)
    }

    val focusPrefsStore: FocusPrefsStore by lazy { FocusPrefsStore(appContext, json) }

    /** 恢复前自动快照的本地目录（App 私有 filesDir/focus_backup_auto，已在备份规则中排除）。 */
    val focusAutoBackupStore: FocusAutoBackupStore by lazy {
        FocusAutoBackupStore(java.io.File(appContext.filesDir, "focus_backup_auto"))
    }

    val pomodoroNotifications: PomodoroNotifications by lazy { PomodoroNotifications(appContext) }

    /** 课程提醒：普通通知（默认提示音，不抢占闹铃） */
    val classReminderNotifications: ClassReminderNotifications by lazy {
        ClassReminderNotifications(appContext)
    }

    /** 起床 / 明日预告通知（起床走 IMPORTANCE_HIGH + 闹钟铃声） */
    val automationNotifications: com.zzupocket.app.automation.AutomationNotifications by lazy {
        com.zzupocket.app.automation.AutomationNotifications(appContext)
    }

    /** 上课免打扰控制（setInterruptionFilter 的封装；需「勿扰访问权限」） */
    val dndController: com.zzupocket.app.automation.DndController by lazy {
        com.zzupocket.app.automation.DndController(appContext)
    }

    /** 上课静音控制（只调铃声模式到静音不振动；同样需「勿扰访问权限」） */
    val muteController: com.zzupocket.app.automation.MuteController by lazy {
        com.zzupocket.app.automation.MuteController(appContext)
    }

    val pomodoroEngine: PomodoroEngine by lazy {
        PomodoroEngine(
            context = appContext,
            prefs = focusPrefsStore,
            repo = focusRepository,
            notifier = pomodoroNotifications,
        )
    }

    /** 一卡通接口自检（P4 开发期用，确认新接口的返回字段） */
    val ecardProbe: EcardProbe by lazy {
        EcardProbe(ecardClient, authRepository, db, json)
    }

    /** 图书馆记录接口自检（带会话，v2） */
    val libRecordsProbe: com.zzupocket.app.data.lib.LibRecordsProbe by lazy {
        com.zzupocket.app.data.lib.LibRecordsProbe(libClient, libSessionSource, json)
    }

    /** 教务「教室」接口自检（P5 开发期用，定位空教室/教室字典接口） */
    val roomProbe: RoomProbe by lazy {
        RoomProbe(easClient, authRepository, db, json)
    }

    /**
     * 教务鉴权自检：回答"是我们发得不对，还是服务端不认这个令牌"。
     * 起因是 2026-10-14 的报告 —— 一卡通正常、唯独教务 401/403，重新登录仍复现。
     */
    val easAuthProbe: EasAuthProbe by lazy {
        EasAuthProbe(authRepository)
    }

    val roomRepository: RoomRepository by lazy {
        RoomRepository(easClient, authRepository, db)
    }

    /**
     * 待考安排。缓存复用 `kv_cache`（零 Room 迁移），
     * 网络失败时退回上次缓存 —— 考试信息旧一点也远好过看不到。
     */
    val examRepository: com.zzupocket.app.data.exam.ExamRepository by lazy {
        com.zzupocket.app.data.exam.ExamRepository(easClient, authRepository, db, json)
    }

    /**
     * 检测更新的进程内状态中心（「设置」页入口、更新弹窗、dock 角标共用）。
     *
     * 放在组装根上，ui 就能 `AppGraph.updateCenter` 取到它，不必 import `data.update`
     * ——那条链路上 ui 只消费它的 `StateFlow` 与两个方法。
     */
    val updateCenter: com.zzupocket.app.data.update.UpdateCenter by lazy {
        com.zzupocket.app.data.update.UpdateCenter
    }

    /** 本机 versionName（红点判定/弹窗展示都要）；ui 通过组装根取，不必 import data.update */
    fun localVersionName(): String = com.zzupocket.app.data.update.AppUpdate.localVersion(appContext)

    /**
     * 「某一天有哪些课」的唯一口径（本科 + 研究生合并）。
     *
     * 今日页与桌面组件都要问同一个问题，两者都在 ui 层；暴露在组装根上，
     * 它们就不必 import `data.repo.TodayTimetable`。
     */
    val todayTimetable: com.zzupocket.app.data.repo.TodayTimetable
        get() = com.zzupocket.app.data.repo.TodayTimetable

    /**
     * 研究生系统 / 图书馆的**开发期自检探针**（诊断页用）。
     *
     * 它们是 data 层的只读探测工具；暴露成 AppGraph 属性后，诊断页
     * `AppGraph.gmsProbe.xxx` 即可，不必 import `data.gms.GmsProbe` 这类类型。
     */
    val gmsProbe: com.zzupocket.app.data.gms.GmsProbe
        get() = com.zzupocket.app.data.gms.GmsProbe

    val libProbe: com.zzupocket.app.data.lib.LibProbe
        get() = com.zzupocket.app.data.lib.LibProbe

    /**
     * 研究生课表的 DTO→领域映射器（创建 Session/Course/Semester、默认节次、教学周反推）。
     *
     * 它是 data 层的协议细节；消费方一律经 [gradSchedulePort]，这里保留只是给端口默认
     * 实现 [com.zzupocket.app.data.gms.DefaultGradSchedulePort] 装配用，ui 不直接碰它。
     */
    val gmsScheduleMapper: com.zzupocket.app.data.gms.GmsScheduleMapper
        get() = com.zzupocket.app.data.gms.GmsScheduleMapper

    /**
     * **研究生课表的端口绑定**：整个 App 唯一决定「用哪套研究生教务实现」的地方。
     *
     * 当前默认实现 [com.zzupocket.app.data.gms.DefaultGradSchedulePort] 把 gms 的
     * `gmsScheduleSource` + `gmsScheduleMapper` 合起来（它同时是 `GradSchedulePort` 与
     * `GradScheduleGateway`）。换代时只需新增一个实现类，并改这里的一行绑定 ——
     * `TodayTimetable` / `ScheduleRepository` / `ScheduleViewModel` / 诊断页 / 日历导出
     * 全部只认端口与 `domain.ScheduleSources` 常量，不需要跟着改。
     *
     * 接口定义在 data.gms（返回值含原始 DTO），护栏对它单独放行；不注入
     * `ScheduleViewModel` 就无法在纯 JVM 单测里构造它。
     */
    val gradScheduleGateway: com.zzupocket.app.data.gms.GradScheduleGateway by lazy {
        com.zzupocket.app.data.gms.DefaultGradSchedulePort(gmsScheduleSource, gmsScheduleMapper)
    }

    /** 同一个绑定的端口视角：只需要会话/拉取/周次的消费方（TodayTimetable、诊断页）用它。 */
    val gradSchedulePort: com.zzupocket.app.data.gms.GradSchedulePort
        get() = gradScheduleGateway

    /** 兼容旧名：等价于 [gradScheduleGateway]；新代码请用 [gradScheduleGateway] / [gradSchedulePort]。 */
    val gmsScheduleGateway: com.zzupocket.app.data.gms.GmsScheduleGateway
        get() = gradScheduleGateway

    /**
     * 学籍层次探测（本科 / 研究生分流）：拿本校教务的用户信息接口问一次。
     *
     * 这是**真网络调用**，留在 data 层；课表页只关心「判定结论」，
     * 通过组装根拿到探测入口，就不必 `import data.eas.UndergradIdentityProbe`。
     */
    suspend fun detectAcademicTrack(token: String): com.zzupocket.app.domain.AcademicTrack? =
        com.zzupocket.app.data.eas.UndergradIdentityProbe
            .probe(token, com.zzupocket.app.core.net.HttpClients.eas)
            .track
    /** 公开校园资讯：独立数据源，不依赖校园账号登录；Room 只缓存公开网页快照。 */
    val newsRepository: com.zzupocket.app.data.news.NewsRepository by lazy {
        com.zzupocket.app.data.news.NewsRepository(db)
    }

    val newsPrefsStore: com.zzupocket.app.data.prefs.NewsPrefsStore by lazy {
        com.zzupocket.app.data.prefs.NewsPrefsStore(appContext, json)
    }

    /** AI 摘要配置：独立加密存储，不随校园账号登出清除。 */
    val aiProviderStore: com.zzupocket.app.data.ai.AiProviderStore by lazy {
        com.zzupocket.app.data.ai.AiProviderStore(appContext)
    }

    /**
     * 桌面小组件的一次性数据快照（路线图②）。
     *
     * 取数在 `data/widget`（只读本地 Room/DataStore，不联网），各数据域独立 2.5s 超时、
     * 单域失败只留空该域；ui 层只消费 [WidgetSnapshot]，不 import `data.widget` 的实现类。
     * 暴露成组装根上的 suspend 入口，渲染层无需知道 builder / sources 的存在。
     */
    private val widgetSnapshotBuilder: WidgetSnapshotBuilder by lazy {
        WidgetSnapshotBuilder(
            sources = RepositoriesWidgetSnapshotSources(
                scheduleRepository = scheduleRepository,
                uiPrefsStore = uiPrefsStore,
                examRepository = examRepository,
                electricityRepository = electricityRepository,
                cardRepository = cardRepository,
                cardBalanceStore = cardBalanceStore,
                roomCatalog = roomCatalog,
                gradSchedulePort = gradSchedulePort,
            ),
        )
    }

    /**
     * 构建一份小组件快照；各域超时/失败由 builder 内部隔离并记入 completeness，不会因单域失败抛出。
     *
     * 按需取数：三个开关由调用方（`Widgets.refreshNow`）按桌面上**实际挂载的组件**计算，
     * 未请求的域不读库、不占 2.5s 超时，快照里记为 `SKIPPED`：
     *  - [needSchedule]：日课表 + 考试（考试会并入今明课表）—— 下一节 / 今日课表组件需要；
     *  - [needWeek]：周课表 —— 一周课表组件需要；
     *  - [needEnergy]：宿舍电量 + 校园卡余额/消费 —— 电量与校园卡组件需要。
     *
     * 偏好（外观 / 显示开关）总是读取。三个参数默认都是 true（全部五域，与旧行为等价），
     * 既有调用方零改动。ui 层只传布尔量，不必 import `data.widget` 的 `Domain` 等实现类型。
     */
    suspend fun loadWidgetSnapshot(
        needSchedule: Boolean = true,
        needWeek: Boolean = true,
        needEnergy: Boolean = true,
    ): WidgetSnapshot = widgetSnapshotBuilder.build(
        widgetDomainsFor(
            needSchedule = needSchedule,
            needWeek = needWeek,
            needEnergy = needEnergy,
        ),
    )
}
