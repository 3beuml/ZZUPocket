package com.zzupocket.app.ui.campus


import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zzupocket.app.core.log.AppLog
import com.zzupocket.app.AppGraph
import com.zzupocket.app.core.AppError
import com.zzupocket.app.core.FailurePresentation
import com.zzupocket.app.core.toFailurePresentation
import com.zzupocket.app.core.toUserMessage
import com.zzupocket.app.data.repo.RoomRepository
import com.zzupocket.app.data.repo.ScheduleRepository
import com.zzupocket.app.domain.Building
import com.zzupocket.app.domain.Campus
import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.RoomBuildingOrder
import com.zzupocket.app.domain.RoomNames
import com.zzupocket.app.domain.RoomOccupation
import com.zzupocket.app.domain.RoomOccupancyGrid
import com.zzupocket.app.domain.RoomRow
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.zzupocket.app.domain.ROOM_PAGE_SIZE
import com.zzupocket.app.domain.RoomSnapshotSummary
import com.zzupocket.app.domain.ROOM_PAGE_SIZE_LARGE
import com.zzupocket.app.domain.ROOM_SNAPSHOT_COMPLETE_MIN_ROOMS

data class RoomUiState(
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    /**
     * 本次加载/刷新失败时的**统一失败呈现**（标题/原因/动作/数据截至/可展开解释）。
     * null = 无失败；有快照的非鉴权失败用 [failureSubtle] 渲染成灰底不抢眼的提示。
     */
    val failure: FailurePresentation? = null,
    /** true = 有缓存、只是这次没刷新成功：用灰底变体（红色错误会让人以为账号坏了而反复重登） */
    val failureSubtle: Boolean = false,
    val campuses: List<Campus> = emptyList(),
    val campusId: Long? = null,
    /** 当前校区的楼栋，**已按展示顺序排好**（北1–5、南1–5 置顶） */
    val buildings: List<Building> = emptyList(),
    /** 选中的楼栋；空 = 全部 */
    val selectedBuildings: Set<Long> = emptySet(),
    val date: LocalDate = LocalDate.now(),
    /** 当前学期的起止日；日历只允许在这区间里选（避免翻到假期看到空表） */
    val semesterRange: Pair<LocalDate, LocalDate>? = null,
    val periods: List<Period> = emptyList(),
    /** 选中的节次（indexNo）；空 = 不按节次过滤 */
    val selectedUnits: Set<Int> = emptySet(),
    val groups: List<Pair<String, List<RoomRow>>> = emptyList(),
    val loadedRooms: Int = 0,
    val page: Int = 1,
    val totalPages: Int = 1,
    val lastFetchedAt: Long? = null,
    /** true = 当前表格来自本地快照（教务暂时取不到） */
    val fromCache: Boolean = false,
    /**
     * 缓存提示（一行灰字）：null = 什么都不显示。
     *
     * 空教室是"当天某时刻"的数据，过期了会误导人，所以提示必须**常显获取时间**；
     * 但不用红字 —— 红字会让人以为是自己账号的问题。
     */
    val notice: String? = null,
    val showFilter: Boolean = false,
    val showDatePicker: Boolean = false,
    /** 长按教室号弹出的原始字段（排查用） */
    val rawRoom: RoomRow? = null,
    val hiddenVirtual: Int = 0,
    /**
     * 本地快照清单（筛选面板"本地保存"区）：按日期聚合（教室数/楼栋数/抓取时间）。
     * bootstrap 与打开筛选面板时刷新，手动保存后也会刷新。
     */
    val localSnapshots: List<RoomSnapshotSummary> = emptyList(),
    /** 正在手动保存的日期（非空 = 保存进行中，按钮转文字）；null = 空闲 */
    val savingDay: java.time.LocalDate? = null,
    /** 手动保存的结果提示（失败时显示在"本地保存"区）；null = 无 */
    val saveResult: String? = null,
    /**
     * error 是"校园网安全网关要求认证"类提示时置 true：界面据此给
     * 「去补录密码」按钮（跳登录页）——老用户已登录且无登出功能，
     * 这是他们把密码交给自动认证的唯一路径（2026-11-12）。
     */
    val errorNeedsRelogin: Boolean = false,
    /**
     * 快照自带的校区名（字典没起来时界面汇总行用它，别把北校区写成"主校区"）。
     * 字典加载成功后置回 null。
     */
    val snapshotCampusName: String? = null,
) {
    val campusName: String
        get() = campuses.firstOrNull { it.id == campusId }?.nameZh
            ?: snapshotCampusName
            ?: "主校区"

    val buildingSummary: String
        get() = if (selectedBuildings.isEmpty()) {
            "全部楼栋（${buildings.size}）"
        } else {
            "已选 ${selectedBuildings.size} 栋"
        }

    val visibleCount: Int get() = groups.sumOf { it.second.size }

    /** "全部节次" / "第 3、4 节" */
    val unitSummary: String
        get() = if (selectedUnits.isEmpty()) {
            "全部节次"
        } else {
            "第 " + selectedUnits.sorted().joinToString("、") + " 节"
        }
}

/**
 * 空教室页。构造参数带默认值，`viewModel()` 照常可用；单测可传假实现。
 *
 * 这里同时依赖教室仓库与课表仓库：节次表和学期边界都来自课表侧。
 *
 * [scheduleRepo] 用 `by lazy` 包一层：`init {}` 的协程会用到它，
 * 而 Kotlin 的 `init` 先于构造参数赋值执行，直接读会编译报错。
 */
class RoomViewModel(
    private val repo: RoomRepository = AppGraph.roomRepository,
    scheduleRepoProvider: () -> ScheduleRepository = { AppGraph.scheduleRepository },
) : ViewModel() {
    private val scheduleRepo: ScheduleRepository by lazy(scheduleRepoProvider)
    private val _state = MutableStateFlow(RoomUiState())
    val state: StateFlow<RoomUiState> = _state.asStateFlow()

    /** 全量教室（未按节次过滤），改节次筛选时不用重新请求 */
    private var allRooms: List<RoomRow> = emptyList()

    /** 与 [allRooms] 平行的原始行（未算格子），随分页累积——翻到最后一页时一次性落库 */
    private var allRawRows: List<com.zzupocket.app.domain.RoomCacheRow> = emptyList()

    /** 一次动作里最多自动续几页（防止"筛出来的太少"时无限拉） */
    private var autoFills = 0

    // ── 请求代次 / 取消（防竞态：旧请求的结果或失败不能覆盖/清空新画面）──────────
    //
    // 代次规则（谁 +1、谁不 +1）：
    //  - 会改变屏幕查询目标的用户操作各自**开启新一代**并取消上一轮页面任务：
    //    setDate/shiftDate（换日期）、setCampus（换校区）、setBuildings（换楼栋筛选）、
    //    refresh（显式重拉当前日期/校区）；bootstrap 的缓存/抓取固定在初始代次 0。
    //  - loadMore 属于**当前代次**：不 +1、不取消任何请求，只捕获当前代次；期间用户换
    //    日期/校区/楼栋或刷新时由对方 +1 并取消它，它的过期结果/失败直接丢弃。
    //  - 节次筛选（toggleUnit/selectAllUnits/clearUnits/applyUnits）**不 +1、不取消请求**：
    //    它只在本地 allRooms 上重算分组，不改变查询条件；fetch/快照写回时用"当前"的
    //    selectedUnits 重建分组，避免请求期间点节次后画面与选中态不一致。
    //  - saveDay（手动保存）、openFilter 的本地快照清单、prefetch（RoomPrefetch，app 级）
    //    是独立副作用，不参与代次、也不会被切换操作取消；它们只写各自的 state 字段。
    //  - 任何协程在**写 allRooms/allRawRows/_state 或走降级分支之前**都要校验自己的代次
    //    仍是当前代次（isCurrent）；过期就静默丢弃，既不改数据也不动 loading/notice/failure。
    //  - 取消旧 job 只是尽快停掉旧请求（省流量/省时）；**正确性不依赖取消生效**——仓库
    //    若不配合取消仍把旧结果送回来，代次校验也会把它挡掉。
    //  - loading/loadingMore 只由"当前代次"的流程收尾；开启新一代时立即重置 loadingMore，
    //    新流程负责把 loading 置回 false（成功/降级/无快照提示都有出口），旧流程不能碰。
    private var requestGeneration = 0L

    /** 当前页面请求任务（setDate/setCampus/setBuildings/refresh/loadMore）；bootstrap 不在此列 */
    private var requestJob: Job? = null

    /** 用户明确选过校区（setCampus）后，bootstrap 迟到的字典结果不能把 campusId/buildings 改回默认校区 */
    private var userPickedCampusId: Long? = null

    /** 节次表/学期边界已从本地读出（bootstrap 最开始做）；切换操作等它，避免用空节次表算格子 */
    private val periodsReady = CompletableDeferred<Unit>()

    /** bootstrap 的字典加载已有结论（成功/失败都会 complete）；切换操作等它后再联网，避免"校区字典未加载"误报 */
    private val dictionarySettled = CompletableDeferred<Unit>()

    init {
        viewModelScope.launch { bootstrap() }
    }

    /** 开启新一轮查询：**先**代次 +1，再取消上一轮页面任务（顺序不能反：取消可能同步触发旧协程收尾） */
    private fun beginRequest(): Long {
        requestGeneration += 1
        val gen = requestGeneration
        requestJob?.cancel()
        return gen
    }

    /** 自己的代次是否仍是当前代次（主线程读写；所有状态写回前都要过这一关） */
    private fun isCurrent(gen: Long): Boolean = gen == requestGeneration

    private suspend fun bootstrap() {
        // bootstrap 的初始代次固定为 0（构造时无用户请求）；用户切换操作 >= 1。
        // 所以 bootstrap 在字典加载期间被切日期/校区顶掉后，它后面的缓存/抓取/降级一律过期。
        val gen = 0L
        try {
            _state.update { it.copy(loading = true, error = null, failure = null, failureSubtle = false) }
            AppLog.i(TAG, "bootstrap：进页")
            val periods = scheduleRepo.periods()
            val semester = scheduleRepo.currentSemester()
            val range = if (semester?.startDate != null && semester.endDate != null) {
                semester.startDate to semester.endDate
            } else {
                null
            }
            _state.update {
                it.copy(periods = periods, semesterRange = range)
            }
            // 节次表就绪：切日期/楼栋/校区的请求等它再渲染缓存，避免用空节次表算占用格子
            periodsReady.complete(Unit)
            // ① 先用本地快照渲染（教务挂了/断网也能看今天早上抓到的状态）。
            // ⚠️ 快照渲染必须放在任何网络调用之前：断网时 campuses() 会抛，
            // 走不到快照渲染的话明明有数据也整页红条（2026-11-05 用户蜂窝实测，#15 复发）。
            // 只有仍是初始代次才渲染：用户已切走日期/校区的话，由用户自己的请求缓存先行。
            val shownFromCache = if (isCurrent(gen)) renderCachedSnapshot(gen) else false
            runCatchingCancellable { refreshLocalSnapshots() } // 筛选面板"本地保存"区的数据源
            AppLog.i(
                TAG,
                "bootstrap：快照渲染 shown=$shownFromCache rows=${_state.value.loadedRooms} " +
                    "fetchedAt=${_state.value.lastFetchedAt} campusId=${_state.value.campusId}",
            )
            // ② 校区/楼栋字典失败不再炸整页：有快照就停在快照 + 灰字，没快照才红条
            val dictResult = runCatchingCancellable {
                val campuses = repo.campuses()
                val campus = campuses.firstOrNull { it.nameZh.contains("主校区") } ?: campuses.firstOrNull()
                if (campus != null) {
                    val buildings = RoomViewModelSupport.orderedBuildings(repo.buildings(campus.id))
                    _state.update {
                        RoomViewModelSupport.applyBootstrapDictionary(
                            it, campuses, campus, buildings, userPickedCampusId,
                        )
                    }
                }
                campus != null
            }
            // 字典已有结论（成功/失败都放行）：等它的切换请求继续走各自的联网/降级文案
            dictionarySettled.complete(Unit)
            if (!dictResult.getOrDefault(false)) {
                AppLog.w(TAG, "bootstrap：字典加载失败", dictResult.exceptionOrNull())
                // 字典彻底拿不到（网络 + 盘里都没有）：从快照行反推楼栋列表，
                // 保住筛选弹窗可用——断网也该能按楼栋看快照（2026-11-12 用户实测：
                // 字典失败后弹窗 0 栋、刷新卡死，一整天只能瞪着快照）。
                // 用户已经切走（代次变了）就别再写降级/楼栋：新请求会自己处理。
                if (!isCurrent(gen)) return
                deriveBuildingsFromSnapshot(gen)
                degradeToCache(
                    dictResult.exceptionOrNull() ?: IllegalStateException("校区字典不可用"),
                    gen,
                )
                return
            }
            AppLog.i(TAG, "bootstrap：字典 OK buildings=${_state.value.buildings.size}")
            // 字典加载期间用户已切日期/校区/楼栋或刷新：新请求会接管（代次已是别人的），
            // bootstrap 不再抢着抓取/写降级；预取仍按当前画面（今天/校区/楼栋）判断是否启动。
            if (!isCurrent(gen)) {
                startPrefetchIfOnline(_state.value)
                return
            }
            fetchOnBootstrap(shownFromCache)
        } catch (e: CancellationException) {
            // 取消不是「bootstrap 异常」：不能降级成失败卡 / 写状态，原样上抛让协程收尾
            throw e
        } catch (e: Throwable) {
            AppLog.w(TAG, "bootstrap：异常降级", e)
            // 初始代次已被用户切走：旧失败不能写进新画面
            if (isCurrent(gen)) degradeToCache(e, gen)
        } finally {
            // 任何出口（含异常/取消）都放行等待者，避免切换请求永远卡在等初始化
            periodsReady.complete(Unit)
            dictionarySettled.complete(Unit)
        }
    }

    /**
     * bootstrap 字典就绪后的收尾（只在初始代次仍有效时调用）：快照够新就跳过联网，
     * 否则从第一页抓取；结束时按当前画面启动预取。
     * 抽出来让 [bootstrap] 的控制流保持简单（复杂度阈值），也固定"只有初始代次才走到这里"。
     */
    private suspend fun fetchOnBootstrap(shownFromCache: Boolean) {
        // ③ 距上次成功抓取不足 30 分钟就不联网了（空教室是分钟级数据，但也不该每秒重拉）
        if (shownFromCache && !com.zzupocket.app.core.SyncPolicy.shouldRefresh(
                now = System.currentTimeMillis(),
                lastFetchedAt = _state.value.lastFetchedAt,
                ttlMs = ROOM_TTL_MS,
            )
        ) {
            AppLog.i(TAG, "bootstrap：快照够新（${_state.value.lastFetchedAt}），跳过联网")
            _state.update { it.copy(loading = false) }
            startPrefetchIfOnline(_state.value)
            return
        }
        AppLog.i(TAG, "bootstrap：开始联网抓取")
        fetch(reset = true)
        AppLog.i(TAG, "bootstrap：抓取完成 rooms=${_state.value.loadedRooms}")
        startPrefetchIfOnline(_state.value)
    }

    /**
     * 网络失败的统一降级：**有快照就不报红错**（红字会让人以为账号出问题），
     * 留一行灰字说明数据是几点抓的；真没快照才红条。
     */
    /**
     * 切换（日期 / 楼栋 / 校区）后的离线兜底：为**切换后的新状态**读本地快照并渲染。
     *
     * 之前的降级只把**旧状态的数据**留在屏上（灰字提示"获取于 HH:MM"）——
     * 用户切了日期看到的还是上一个日期的占用，切了楼栋筛选看起来毫无反应
     * （2026-11-11 用户实测）。快照覆盖 昨天~今天+5（在线时抓取即存 + 预取 +1~+5），
     * 切进这个窗口应当直接出快照数据，而不是老画面。
     *
     * 返回 false = 新状态确实没有可用快照（调用方再走 [degradeToCache]）。
     */
    private suspend fun renderSnapshotForCurrentState(gen: Long): Boolean {
        if (!isCurrent(gen)) return false
        val s = _state.value
        val snap = runCatchingCancellable {
            // 先精确匹配当前校区；campusId 未知（boot 未完成）才退「该日期最近抓取的任意校区」
            // ——切校区离线时 campusId 已知，退到别的校区的快照会张冠李戴
            s.campusId?.let {
                scheduleRepo.cachedRoomSnapshot(s.date.toString(), it)
            } ?: scheduleRepo.cachedRoomSnapshotAnyCampus(s.date.toString())
        }.getOrNull() ?: return false
        if (snap.rows.isEmpty()) return false
        // 读盘期间用户可能又切了日期/校区/楼栋（代次已 +1）：这张旧快照不能写回屏幕
        if (!isCurrent(gen)) return false
        // campusId 初始未知才按任意校区读盘；读盘期间 bootstrap 字典可能已回来并确定了校区。
        // 若快照属于别的校区，不能把它当成当前校区数据（宁可走联网/降级，别张冠李戴）。
        if (s.campusId == null) {
            val knownCampusId = _state.value.campusId
            if (knownCampusId != null && snap.campusId != null && knownCampusId != snap.campusId) {
                return false
            }
        }
        val units = s.periods.map { it.startTime to it.endTime }
        val rows = RoomViewModelSupport.snapshotRows(snap.rows, units)
        // 楼栋筛选是服务端做的（快照按抓取时的筛选落盘）——离线在本地补一道
        val filtered = if (s.selectedBuildings.isEmpty()) {
            rows
        } else {
            rows.filter { it.buildingId in s.selectedBuildings }
        }
        if (filtered.isEmpty()) return false
        // 节次筛选不换代次（见字段区注释）：用"当前"选中节次/楼栋顺序重建分组，
        // 避免读盘期间用户点了节次后，分组还是按旧选中态算的
        val current = _state.value
        val groups = rebuildGroupsOf(filtered, current.buildings.map { it.id }, current.selectedUnits, current.periods)
        allRooms = filtered
        _state.update {
            it.copy(
                loading = false,
                loadingMore = false,
                error = null,
                failure = null,
                failureSubtle = false,
                campusId = s.campusId ?: snap.campusId,
                snapshotCampusName = filtered.first().campusName.ifBlank { null },
                groups = groups,
                loadedRooms = filtered.size,
                lastFetchedAt = snap.fetchedAt,
                fromCache = true,
                notice = roomNoticeOf(snap.fetchedAt),
            )
        }
        return true
    }

    /**
     * 字典彻底拿不到时，从已渲染的快照行反推楼栋列表（id + 楼栋名），
     * 让筛选弹窗在断网时也有东西可选、离线筛选有 ids 可用。
     * 只在 buildings 为空时生效；字典恢复后会被正常字典覆盖。
     */
    private fun deriveBuildingsFromSnapshot(gen: Long) {
        if (!isCurrent(gen)) return
        val s = _state.value
        if (s.buildings.isNotEmpty() || allRooms.isEmpty()) return
        val derived = RoomViewModelSupport.snapshotBuildings(allRooms)
        if (derived.isEmpty()) return
        _state.update { it.copy(buildings = derived) }
    }

    private suspend fun degradeToCache(e: Throwable, gen: Long) {
        if (!isCurrent(gen)) return
        AppLog.w(TAG, "空教室降级：快照兜底 rows=${allRooms.size} auth=${e is com.zzupocket.app.core.AppError.ReLoginRequired}", e)
        val failure = e.toFailurePresentation(
            dataAsOf = _state.value.lastFetchedAt,
            isOnline = AppGraph.isOnline(),
        )
        if (allRooms.isNotEmpty()) {
            // 鉴权失效必须亮出来（红条）：温和的灰字会把它吞掉——用户不知道要重新登录，
            // 只会觉得"点了刷新没反应"（2026-11-12 用户实测）。其余失败有快照时只给灰底说明。
            if (!isCurrent(gen)) return
            _state.update { roomCacheDegraded(it, authMessageOf(e), failure, e is AppError.ZeroTrustAuthRequired) }
        } else {
            // 断网/被拦且**当前日期没有本地数据**：把"本地已有的快照日期"就地列出——
            // 直接回答"存没存、存了哪几天"（2026-11-15 用户反馈的黑盒问题）。
            val localDays = runCatchingCancellable { localSnapshotDays(scheduleRepo) }.getOrNull().orEmpty()
            // 查本地快照日期是挂起点：期间用户可能已切走，旧失败不能写进新画面
            if (!isCurrent(gen)) return
            _state.update { noCacheRoomDegraded(it, e, failure, localDays) }
        }
    }

    /** 空教室缓存有效期：30 分钟（当天课表，变化少但毕竟是"现在是否有课"） */
    private val ROOM_TTL_MS = 30L * 60 * 1000

    /**
     * 用本地快照渲染当前日期；返回 true 表示有可用快照。
     *
     * 快照里存的是**原始占用时间段**，所以这里用当前节次表重新算格子 ——
     * 作息变了也不会错位。不依赖校区字典（断网时字典拿不到，快照自带 campusId）。
     */
    private suspend fun renderCachedSnapshot(gen: Long): Boolean {
        if (!isCurrent(gen)) return false
        val s = _state.value
        val snap = runCatchingCancellable {
            scheduleRepo.cachedRoomSnapshotAnyCampus(s.date.toString())
        }.getOrNull() ?: return false
        if (snap.rows.isEmpty()) return false
        // 读盘期间用户可能已切走（代次变化）：旧快照不能覆盖新画面
        if (!isCurrent(gen)) return false
        val units = s.periods.map { it.startTime to it.endTime }
        val rows = RoomViewModelSupport.snapshotRows(snap.rows, units)
        // 节次筛选不换代次：用"当前"选中节次/楼栋顺序重建分组
        val current = _state.value
        val groups = rebuildGroupsOf(rows, current.buildings.map { it.id }, current.selectedUnits, current.periods)
        allRooms = rows
        val snapCampusId = snap.campusId
        val snapCampusName = rows.firstOrNull()?.campusName.orEmpty()
        _state.update {
            it.copy(
                loading = false,
                error = null,
                failure = null,
                failureSubtle = false,
                // 快照自带 campusId：字典没起来时用它顶上（校区名同取快照），
                // 这样后续 refresh 的 fetch 有 campusId 可用，不会卡死
                campusId = it.campusId ?: snapCampusId,
                campuses = it.campuses.ifEmpty {
                    listOfNotNull(
                        snapCampusId?.let { id ->
                            Campus(id = id, nameZh = snapCampusName)
                        },
                    )
                },
                snapshotCampusName = snapCampusName.ifBlank { null },
                groups = groups,
                loadedRooms = rows.size,
                lastFetchedAt = snap.fetchedAt,
                fromCache = true,
                // 只要来自快照就必须标时间，避免被当成"此刻的实时状态"
                notice = roomNoticeOf(snap.fetchedAt),
            )
        }
        return true
    }

    /** 拉教室（[reset] = 从第一页开始） */
    private suspend fun fetch(reset: Boolean) {
        // fetch 只在"当前代次"的调用链里执行：调用方在进入前刚校验过代次（中间没有挂起点），
        // 这里捕获当前代次，之后每个写入/降级点都比对它。签名保持不变（detekt baseline 按签名冻结）。
        val gen = requestGeneration
        val s = _state.value
        AppLog.i(
            TAG,
            "fetch：reset=$reset date=${s.date} campusId=${s.campusId} " +
                "buildings=${s.buildings.size} selected=${s.selectedBuildings.size} page=${s.page} gen=$gen",
        )
        // ⚠️ campusId 没就绪必须**抛错**而不是静默 return：静默返回会让调用方
        // （refresh 的 loading=true）永远等不到 loading=false——之后 refresh 的
        // `if (loading) return` 把所有刷新永远拒之门外，用户看到的就是
        // "刷新/筛选都没反应"（2026-11-12 用户实测 0.36.1）。
        val campusId = s.campusId ?: throw IllegalStateException("校区字典未加载，无法查询教室")
        val ids = if (s.selectedBuildings.isEmpty()) {
            s.buildings.map { it.id }
        } else {
            s.buildings.map { it.id }.filter { it in s.selectedBuildings }
        }
        if (ids.isEmpty()) {
            if (!isCurrent(gen)) return
            allRooms = emptyList()
            _state.update { it.copy(loading = false, loadingMore = false, groups = emptyList(), loadedRooms = 0) }
            return
        }
        if (reset) {
            repo.invalidateRooms()
            autoFills = 0
        }
        val page = if (reset) 1 else s.page + 1
        // 选定了楼栋时把每页提到 100 间：一栋楼通常 15–60 间，一次基本就够，
        // 免得筛完节次还要手动划好几页
        val pageSize = if (s.selectedBuildings.isEmpty()) {
            ROOM_PAGE_SIZE
        } else {
            ROOM_PAGE_SIZE_LARGE
        }
        val result = repo.roomsPage(
            date = s.date,
            buildingIds = ids,
            page = page,
            pageSize = pageSize,
        )
        AppLog.i(TAG, "fetch：拿到 ${result.data.size} 间（page=$page/${result.page?.totalPages}）")
        // 请求期间用户切了日期/校区/楼栋或刷新（代次已 +1）：旧结果直接丢弃，
        // 绝不写 allRooms/allRawRows，也不动新请求的 loading/notice/failure。
        if (!isCurrent(gen)) {
            AppLog.i(TAG, "fetch：丢弃过期结果（gen=$gen 当前=$requestGeneration）")
            return
        }
        val units = s.periods.map { it.startTime to it.endTime }
        val buildingNames = s.buildings.associate { it.id to it.nameZh }
        val newRows = result.data.filterNot { it.virtual }.map { room ->
            RoomRow(
                id = room.id,
                code = RoomNames.numberOf(room.nameZh, room.code),
                buildingId = room.buildingId,
                buildingName = buildingNames[room.buildingId] ?: "未知楼栋",
                campusName = room.campusNameZh.orEmpty(),
                // 纯展示用：分组和过滤都靠它
                occupied = RoomOccupancyGrid.grid(
                    room.roomOccupationInfoVms.map {
                        RoomOccupation(it.startTime, it.endTime, it.activityType.orEmpty())
                    },
                    units,
                ),
                rawNameZh = room.nameZh,
                rawCode = room.code,
            )
        }
        val nextRooms = if (reset) newRows else (allRooms + newRows).distinctBy { it.id }
        // 原始行同步累积（与 allRooms 同口径：剔除虚拟教室）——翻到最后一页时一次性落库
        val pageRawRows = roomRowsToCacheRows(result, s.buildings)
        val nextRawRows = if (reset) pageRawRows else (allRawRows + pageRawRows).distinctBy { it.roomId }
        val totalPages = result.page?.totalPages ?: 1
        val currentPage = result.page?.currentPage ?: page
        // ⚠️ **完整才落库**：旧实现在这里逐页落库——reset（第一页，30 间）就会把
        // 当天快照 replace 成残缺，还带着最新 fetchedAt，面板显示"已保存"但表格
        // 空（2026-11-24 用户实测"以为保留完了实际没保留完全"）。现在只有
        // "无筛选且真的翻到最后一页"才一次性落库；预取/手动保存走 RoomPrefetch
        // 的分批管线。筛选态永不落库（快照语义 = 该日期+校区的全量占用）。
        if (shouldSaveSnapshotOnBrowse(s.selectedBuildings.isEmpty(), currentPage, totalPages)) {
            // 落库是挂起点：写库用本次结果自己的 nextRawRows（不依赖可能已被新代次改写的字段）；
            // 落库期间用户可能又切走——写完后再校验一次代次，过期就不把结果写回屏幕。
            runCatchingCancellable {
                scheduleRepo.saveRoomSnapshot(
                    date = s.date.toString(),
                    campusId = campusId,
                    rows = nextRawRows,
                )
            }
            if (!isCurrent(gen)) {
                AppLog.i(TAG, "fetch：落库后已过期（gen=$gen 当前=$requestGeneration），不写回屏幕")
                return
            }
        }
        // 以下到 _state.update 之间没有挂起点（主线程）：写字段与更新 state 是原子的
        allRooms = nextRooms
        allRawRows = nextRawRows
        val order = s.buildings.map { it.id }
        // 节次筛选不换代次（见 applyUnits 注释）：用"当前"选中节次重建分组，
        // 请求期间用户点了节次 chips 也能得到与选中态一致的分组
        val current = _state.value
        val groups = rebuildGroupsOf(nextRooms, order, current.selectedUnits, current.periods)
        _state.update {
            it.copy(
                loading = false,
                loadingMore = false,
                error = null,
                failure = null,
                failureSubtle = false,
                page = currentPage,
                totalPages = totalPages,
                loadedRooms = nextRooms.size,
                lastFetchedAt = System.currentTimeMillis(),
                hiddenVirtual = it.hiddenVirtual + result.data.count { room -> room.virtual },
                groups = groups,
                fromCache = false,
                notice = null,
                // 网络实抓成功：汇总行回到字典口径
                snapshotCampusName = null,
            )
        }

        // 筛出来的太少就自动续页（最多 5 页），省得手动划
        val visible = groups.sumOf { it.second.size }
        if (visible < MIN_VISIBLE && currentPage < totalPages && autoFills < 5) {
            if (!isCurrent(gen)) return
            autoFills++
            _state.update { it.copy(loadingMore = true) }
            fetch(reset = false)
        }
    }

    /** 手动保存某一天（筛选面板"本地保存"区）：与自动预取共用同一条分批管线 */
    fun saveDay(date: java.time.LocalDate) {
        if (_state.value.savingDay != null) return // 一次只存一天
        viewModelScope.launch {
            _state.update { it.copy(savingDay = date, saveResult = null) }
            val s = _state.value
            // 手动保存是独立副作用（不参与请求代次，也不被切换日期/校区取消）：
            // 只写 savingDay/saveResult/localSnapshots，不碰画面数据；仅 VM 销毁取消时按取消上抛。
            val result = runCatchingCancellable {
                val campusId = s.campusId ?: error("校区字典未就绪，无法保存")
                if (s.buildings.isEmpty()) error("楼栋字典未就绪，无法保存")
                RoomPrefetch.fetchAndSaveDay(campusId, s.buildings, date)
            }.getOrElse { e ->
                AppLog.w(TAG, "手动保存 $date 失败", e)
                null
            }
            refreshLocalSnapshots()
            _state.update {
                it.copy(
                    savingDay = null,
                    // 诚实反馈：中断留下的部分快照也要说清存了几批（核心楼在最前）
                    saveResult = when {
                        result?.complete == true -> null
                        result != null && result.savedBatches > 0 ->
                            "${date.monthValue}-${date.dayOfMonth} 已保存部分" +
                                "（${result.savedBatches}/${result.totalBatches} 批）· 联网后自动补全"
                        else ->
                            "${date.monthValue}-${date.dayOfMonth} 保存未成功（需要联网，且门户/教务正常）"
                    },
                )
            }
        }
    }

    fun refresh() {
        if (_state.value.loading) {
            AppLog.w(TAG, "refresh：被 loading 守卫拦下（上一轮未结束）")
            return
        }
        // 显式刷新开启新一代：取消上一轮（如仍在跑的 loadMore），旧结果/旧失败不再写回
        val gen = beginRequest()
        _state.update {
            it.copy(loading = true, loadingMore = false, error = null, failure = null, failureSubtle = false)
        }
        requestJob = viewModelScope.launch {
            // 字典强刷一次（成功则落盘也更新）。失败**不能吞**：
            // campusId 还没就绪时 fetch 无从谈起，把真实原因（典型：登录已失效）
            // 交给 degradeToCache 亮出来——否则用户看到的就是"刷新没反应"。
            val dictError = runCatchingCancellable {
                repo.campuses(force = true)
                _state.value.campusId?.let { repo.buildings(it, force = true) }
            }.exceptionOrNull()
            // 强刷字典期间用户可能已切日期/校区/楼栋：这轮 refresh 已过期，整段不再写状态
            if (!isCurrent(gen)) return@launch
            if (dictError != null) AppLog.w(TAG, "refresh：字典强刷失败", dictError)
            if (_state.value.campusId == null) {
                val dictErr = dictError ?: IllegalStateException("校区字典未加载")
                // 字典强刷失败 + 本地无数据：也要重读快照（同 fetch 失败分支的缺口）
                degradeOrRenderSnapshot(dictErr, gen)
                return@launch
            }
            runCatchingCancellable {
                // 字典强刷后若 state.buildings 仍为空（例如切换校区途中被应用/刷新打断），先补上再 fetch，
                // 避免 fetch 因 buildings 为空静默返回、页面停在「全部楼栋（0）· 显示 0 间」
                RoomViewModelSupport.loadCampusBuildingsIfEmpty(gen, _state.value, { repo.buildings(it) }, ::isCurrent) { b ->
                    _state.update { it.copy(buildings = b) }
                }
                fetch(reset = true)
            }
                .onFailure { e ->
                    // 已被新一轮取代：旧失败不能降级/清空/写旧提示到新画面
                    if (!isCurrent(gen)) return@onFailure
                    // ⚠️ 断网重试时**必须重读本地快照**：进页时若当天快照缺失/抓取失败，
                    // allRooms 是空的，只降级不重读快照的话，"点此重试"永远只会报错——
                    // 明明库里存着快照却捞不出来（2026-11-16 用户实测：校外换流量后
                    // 保存过的数据也显示不出来）。
                    degradeOrRenderSnapshot(e, gen)
                }
            if (isCurrent(gen)) startPrefetchIfOnline(_state.value)
        }
    }

    /**
     * 刷新失败/字典不可用时的统一兜底：有内存数据就降级；没有就重读本地快照，
     * 重读不到才降级。每一步写状态前都校验代次（被新一轮取代就静默退出）。
     * 抽出来是为了让 [refresh] 的控制流保持简单、两条失败路径共用一份逻辑。
     */
    private suspend fun degradeOrRenderSnapshot(e: Throwable, gen: Long) {
        if (!isCurrent(gen)) return
        if (allRooms.isNotEmpty()) {
            degradeToCache(e, gen)
            return
        }
        val rendered = runCatchingCancellable { renderCachedSnapshot(gen) }.getOrDefault(false)
        if (!isCurrent(gen)) return
        if (!rendered) {
            degradeToCache(e, gen)
        } else {
            // 快照渲染成功后从快照行反推楼栋，筛选弹窗才不会是空的
            deriveBuildingsFromSnapshot(gen)
        }
    }

    /** 滑到底加载下一页 */
    fun loadMore() {
        val s = _state.value
        if (s.loading || s.loadingMore || s.page >= s.totalPages) return
        // loadMore 属于当前代次：不 +1、不取消别人；只捕获当前代次。
        // 期间用户换日期/校区/楼栋或刷新 → 对方 +1 并取消本轮，本轮过期结果/失败一律丢弃。
        val gen = requestGeneration
        _state.update { it.copy(loadingMore = true) }
        requestJob = viewModelScope.launch {
            if (!isCurrent(gen)) return@launch
            runCatchingCancellable { fetch(reset = false) }
                .onFailure { e ->
                    if (!isCurrent(gen)) return@onFailure
                    degradeToCache(e, gen)
                }
        }
    }

    fun setCampus(id: Long) {
        if (_state.value.campusId == id) return
        // 换校区：开启新一代、取消上一轮页面任务
        val gen = beginRequest()
        userPickedCampusId = id
        // 旧校区的表格/数据截至/提示不能留在新校区标题下面：先清空（有本地快照会随后毫秒级填回）
        allRooms = emptyList()
        allRawRows = emptyList()
        autoFills = 0
        _state.update {
            it.clearedForSwitch().copy(
                campusId = id,
                selectedBuildings = emptySet(),
                buildings = emptyList(),
            )
        }
        requestJob = viewModelScope.launch {
            // 等节次表读出（bootstrap 最开始做）：避免用空节次表算占用格子；被取代会取消等待
            periodsReady.await()
            if (!isCurrent(gen)) return@launch
            // ① **缓存先行**：新校区的本地快照先渲染（毫秒级），联网放后台
            val cachedRendered = runCatchingCancellable { renderSnapshotForCurrentState(gen) }.getOrDefault(false)
            if (!isCurrent(gen)) return@launch
            if (cachedRendered) deriveBuildingsFromSnapshot(gen)
            // ② 联网刷新：成功覆盖缓存；失败保留缓存 + 按真实原因提示
            runCatchingCancellable {
                val buildings = RoomViewModelSupport.orderedBuildings(repo.buildings(id))
                // 等新校区楼栋字典期间用户又切走：旧校区字典不能写进新画面，更不能接着发请求
                if (!isCurrent(gen)) return@launch
                _state.update { it.copy(buildings = buildings) }
                fetch(reset = true)
            }.onFailure { e ->
                if (!isCurrent(gen)) return@onFailure
                if (!cachedRendered) {
                    // 切校区离线：内存里的行属于旧校区，不能套用；没有快照就明确空态
                    // （别把旧校区的数据留在屏上冒充新校区）。
                    showNoSnapshotNotice("这个校区还没有本地快照 · 联网后自动重试", gen)
                } else {
                    _state.update { it.copy(loading = false, loadingMore = false, notice = noticeForSwitchFailure(e)) }
                }
            }
        }
    }

    /**
     * 离线切换楼栋筛选：在**内存快照**（[allRooms]）上本地过滤，保证"已选 N 栋"
     * 与屏幕内容一致。返回 true = 已处理（含"所选楼栋在本地快照里没有数据"的空态，
     * 此时给明确说明，而不是把旧的全量数据留在屏上）；false = 内存里也没有数据。
     */
    private fun filterInMemoryBySelection(gen: Long): Boolean {
        if (!isCurrent(gen)) return false
        if (allRooms.isEmpty()) return false
        val s = _state.value
        val filtered = if (s.selectedBuildings.isEmpty()) {
            allRooms
        } else {
            allRooms.filter { it.buildingId in s.selectedBuildings }
        }
        val groups = rebuildGroupsOf(filtered, s.buildings.map { it.id }, s.selectedUnits, s.periods)
        _state.update {
            it.copy(
                loading = false,
                loadingMore = false,
                error = null,
                failure = null,
                failureSubtle = false,
                groups = groups,
                loadedRooms = filtered.size,
                fromCache = true,
                notice = if (filtered.isEmpty()) {
                    if (allRooms.size < ROOM_SNAPSHOT_COMPLETE_MIN_ROOMS) {
                        // 残缺快照（旧版分页残留）缺楼很常见：照实说，别让人以为"没有排课信息"
                        "本地快照不完整（仅 ${allRooms.size} 间，可能缺所选楼栋）· 联网后自动重试"
                    } else {
                        "本地快照里没有所选楼栋的数据 · 联网后自动重试"
                    }
                } else {
                    roomNoticeOf(it.lastFetchedAt)
                },
            )
        }
        return true
    }

    /**
     * 离线切到没有快照的日期/校区：清空表格并给出明确说明。
     * 比"保留旧数据 + 新筛选/新日期标签"诚实得多——那会造成"显示的还是默认界面"的错觉。
     */
    private fun showNoSnapshotNotice(text: String, gen: Long) {
        // 只有仍是当前代次的失败才允许清空画面/写提示：旧请求的失败不能抹掉新请求已成功的画面
        if (!isCurrent(gen)) return
        allRooms = emptyList()
        allRawRows = emptyList()
        _state.update {
            it.copy(
                loading = false,
                loadingMore = false,
                error = null,
                failure = null,
                failureSubtle = false,
                groups = emptyList(),
                loadedRooms = 0,
                fromCache = true,
                notice = text,
            )
        }
    }

    fun setBuildings(ids: Set<Long>) {
        // 换楼栋筛选：开启新一代、取消上一轮页面任务
        val gen = beginRequest()
        _state.update { it.copy(selectedBuildings = ids, loading = true, loadingMore = false) }
        requestJob = viewModelScope.launch {
            // 等节次表读出（bootstrap 最开始做）：避免用空节次表算占用格子；被取代会取消等待
            periodsReady.await()
            if (!isCurrent(gen)) return@launch
            // ① **缓存先行**：先按新筛选渲染（内存快照优先，读盘兜底）——
            // "已选 N 栋"必须与屏幕内容一致（2026-11-16 用户实测的教训）。
            val cachedRendered = filterInMemoryBySelection(gen) ||
                runCatchingCancellable { renderSnapshotForCurrentState(gen) }.getOrDefault(false)
            if (!isCurrent(gen)) return@launch
            // 等 bootstrap 字典有结论（成功/失败都放行）再联网，避免字典未就绪时误报
            dictionarySettled.await()
            if (!isCurrent(gen)) return@launch
            // 字典失败时可能只有快照行：从快照反推楼栋，筛选/请求才有 ids 可用
            if (_state.value.buildings.isEmpty() && allRooms.isNotEmpty()) deriveBuildingsFromSnapshot(gen)
            // ② 联网刷新：成功覆盖；失败保留已渲染的筛选结果 + 按原因提示
            runCatchingCancellable {
                RoomViewModelSupport.loadCampusBuildingsIfEmpty(gen, _state.value, { repo.buildings(it) }, ::isCurrent) { b ->
                    _state.update { it.copy(buildings = b) }
                }
                fetch(reset = true)
            }
                .onFailure { e ->
                    // 已被新一轮取代：旧失败不能清空/写旧提示到新画面
                    if (!isCurrent(gen)) return@onFailure
                    if (!cachedRendered) {
                        if (!filterInMemoryBySelection(gen) && !renderSnapshotForCurrentState(gen)) {
                            showNoSnapshotNotice("本地快照里没有所选楼栋的数据 · 联网后自动重试", gen)
                        }
                    } else {
                        _state.update { it.copy(loading = false, loadingMore = false, notice = noticeForSwitchFailure(e)) }
                    }
                }
        }
    }

    fun setDate(date: LocalDate) {
        // 换日期：开启新一代、取消上一轮页面任务
        val gen = beginRequest()
        // 旧日期的表格/数据截至/提示不能留在新日期标题下面：先清空（有本地快照会随后毫秒级填回）
        allRooms = emptyList()
        allRawRows = emptyList()
        autoFills = 0
        _state.update { it.clearedForSwitch().copy(date = date, showDatePicker = false) }
        requestJob = viewModelScope.launch {
            // 等节次表读出（bootstrap 最开始做）：避免用空节次表算占用格子；被取代会取消等待
            periodsReady.await()
            if (!isCurrent(gen)) return@launch
            // ① **缓存先行**：新日期的本地快照先渲染（毫秒级），联网放后台
            val cachedRendered = runCatchingCancellable { renderSnapshotForCurrentState(gen) }.getOrDefault(false)
            if (!isCurrent(gen)) return@launch
            // 等 bootstrap 字典有结论（成功/失败都放行）：避免字典还在路上时把"未加载"误当离线失败
            dictionarySettled.await()
            if (!isCurrent(gen)) return@launch
            // 字典失败时可能只有快照行：从快照反推楼栋，筛选/请求才有 ids 可用
            if (_state.value.buildings.isEmpty() && allRooms.isNotEmpty()) deriveBuildingsFromSnapshot(gen)
            // ② 联网刷新：成功覆盖；失败保留缓存 + 按真实原因提示
            runCatchingCancellable {
                RoomViewModelSupport.loadCampusBuildingsIfEmpty(gen, _state.value, { repo.buildings(it) }, ::isCurrent) { b ->
                    _state.update { it.copy(buildings = b) }
                }
                fetch(reset = true)
            }
                .onFailure { e ->
                    // 已被新一轮取代：旧失败不能清空/写旧提示/旧 loading 到新画面
                    if (!isCurrent(gen)) return@onFailure
                    if (!cachedRendered) {
                        // 切日期离线：内存里的行属于**旧日期**，不能套用；没有快照就明确空态
                        // （别把旧日期的数据留在屏上冒充新日期）。
                        showNoSnapshotNotice(
                            "这一天的空教室还没有本地快照 · 联网后自动重试" +
                                "（联网时可在筛选面板「保存这一天」）",
                            gen,
                        )
                    } else {
                        _state.update { it.copy(loading = false, loadingMore = false, notice = noticeForSwitchFailure(e)) }
                    }
                }
        }
    }

    fun shiftDate(days: Long) = setDate(_state.value.date.plusDays(days))

    /** 节次筛选 */
    fun toggleUnit(indexNo: Int) {
        val current = _state.value.selectedUnits
        val next = if (indexNo in current) current - indexNo else current + indexNo
        applyUnits(next)
    }

    /** 整天空（= 原来的"只看空闲"） */
    fun selectAllUnits() = applyUnits(_state.value.periods.map { it.indexNo }.toSet())

    fun clearUnits() = applyUnits(emptySet())

    private fun applyUnits(units: Set<Int>) {
        // 节次筛选只在本地重算分组：不换代次、不取消在跑请求（见字段区注释）。
        // 在跑的 fetch/快照写回会用最新 selectedUnits 重建 groups，所以无需与网络同步。
        val s = _state.value
        _state.update { RoomViewModelSupport.applyUnitSelection(it, allRooms, units, s) }
    }

    fun openFilter() {
        _state.update { it.copy(showFilter = true) }
        // 打开筛选面板时刷新一次清单——"本地保存"区要显示最新的存了哪几天
        viewModelScope.launch { refreshLocalSnapshots() }
    }

    fun closeFilter() = _state.update { it.copy(showFilter = false) }

    private suspend fun refreshLocalSnapshots() = RoomViewModelSupport.reloadLocalSnapshots(scheduleRepo) { list ->
        _state.update { it.copy(localSnapshots = list) }
    }

    fun openDatePicker() = _state.update { it.copy(showDatePicker = true) }

    fun closeDatePicker() = _state.update { it.copy(showDatePicker = false) }

    /** 长按教室号：看接口原始字段（学校改字段名时靠它秒定位） */
    fun openRaw(room: RoomRow) = _state.update { it.copy(rawRoom = room) }

    fun closeRaw() = _state.update { it.copy(rawRoom = null) }

    /** 当前时间对应的节次序号（-1 = 不在上课时段），用来高亮那一列 */
    fun currentUnitNo(): Int {
        val s = _state.value
        if (s.date != LocalDate.now()) return -1
        val now = java.time.LocalTime.now()
        val hhmm = now.hour * 100 + now.minute
        return s.periods.firstOrNull { hhmm in it.startTime..it.endTime }?.indexNo ?: -1
    }

    private companion object {
        private const val TAG = "RoomViewModel"

        /** 过滤后少于这个数就自动续页 */
        const val MIN_VISIBLE = 15
    }
}

/**
 * 协程取消安全的 runCatching：CancellationException 原样上抛（取消不是业务失败，
 * 不能落进 onFailure/降级分支写状态），其余异常照常进 Result.failure 走原有降级路径。
 * 提到类外给 RoomViewModel 减负（LargeClass 阈值），行为与 core.runCatchingCancellable 等价。
 */
@Suppress("TooGenericExceptionCaught")
private inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }

/**
 * RoomViewModel 的纯函数辅助（字典写回 / 楼栋排序 / 快照行转换）。
 * 收进私有 object 既给 [RoomViewModel] 减负（LargeClass 阈值），
 * 又不让文件顶层函数超过 TooManyFunctions 阈值；都无状态、不碰仓库。
 */
private object RoomViewModelSupport {

    /**
     * bootstrap 字典结果写回：校区列表总是更新；用户已经明确切过别的校区（setCampus）时，
     * 绝不把 campusId/buildings 改回默认校区。没明确选过（含快照先渲染出的 campusId）：
     * 沿用旧行为，用字典默认校区覆盖。
     */
    fun applyBootstrapDictionary(
        cur: RoomUiState,
        campuses: List<Campus>,
        campus: Campus,
        buildings: List<Building>,
        pickedCampusId: Long?,
    ): RoomUiState = if (pickedCampusId != null && pickedCampusId != campus.id) {
        cur.copy(campuses = campuses)
    } else {
        cur.copy(
            campuses = campuses,
            campusId = campus.id,
            buildings = buildings,
            snapshotCampusName = null,
        )
    }

    /** 楼栋展示顺序（北1–南5 置顶） */
    fun orderedBuildings(list: List<Building>): List<Building> =
        RoomBuildingOrder.sorted(list) { it.nameZh.ifBlank { it.code } }

    /** 快照行 → 展示行（用当前节次表重算占用格子）；两条快照渲染路径共用 */
    fun snapshotRows(
        rows: List<com.zzupocket.app.domain.RoomCacheRow>,
        units: List<Pair<Int, Int>>,
    ): List<RoomRow> = rows.map { r ->
        RoomRow(
            id = r.roomId,
            code = r.code,
            buildingId = r.buildingId,
            buildingName = r.buildingName,
            campusName = r.campusName,
            occupied = RoomOccupancyGrid.grid(r.occupations, units),
        )
    }

    /** 从已渲染的快照行反推楼栋列表（字典拿不到时的兜底） */
    fun snapshotBuildings(rooms: List<RoomRow>): List<Building> = rooms
        .filter { it.buildingName.isNotBlank() }
        .distinctBy { it.buildingId }
        .map { Building(id = it.buildingId, nameZh = it.buildingName) }

    /** 节次筛选只在本地重算分组：不换代次、不取消请求（在跑 fetch 写回时会按当前选中态重建）。 */
    fun applyUnitSelection(
        cur: RoomUiState,
        allRooms: List<RoomRow>,
        units: Set<Int>,
        snapshot: RoomUiState,
    ): RoomUiState = cur.copy(
        selectedUnits = units,
        groups = rebuildGroupsOf(allRooms, snapshot.buildings.map { b -> b.id }, units, snapshot.periods),
    )

    /** 重读本地快照清单（筛选面板"本地保存"区）；独立数据，不参与请求代次。 */
    suspend fun reloadLocalSnapshots(
        scheduleRepo: ScheduleRepository,
        onLoaded: (List<com.zzupocket.app.domain.RoomSnapshotSummary>) -> Unit,
    ) {
        val list = runCatchingCancellable { scheduleRepo.roomSnapshotSummary() }
            .getOrDefault(emptyList())
        onLoaded(list)
    }

    /**
     * 确保当前校区的楼栋字典已就绪（类外辅助，给 RoomViewModel 减负，避免 LargeClass）。
     *
     * 典型场景：在筛选面板点了另一个校区（setCampus），紧接着点「应用」（setBuildings）——
     * 应用会开启新一代并取消 setCampus 的加载任务，新校区的楼栋字典得由这里补回来；
     * 否则 fetch 因 buildings 为空而静默返回，页面停在「全部楼栋（0）· 显示 0 间」，既没加载也没提示。
     * 失败时异常交给调用方的 onFailure 走真实提示；被新代次取代时静默返回（不写状态）。
     */
    suspend fun loadCampusBuildingsIfEmpty(
        gen: Long,
        state: RoomUiState,
        loadBuildings: suspend (Long) -> List<Building>,
        isCurrent: (Long) -> Boolean,
        onLoaded: (List<Building>) -> Unit,
    ) {
        if (state.buildings.isNotEmpty()) return
        val campusId = state.campusId ?: return
        val buildings = orderedBuildings(loadBuildings(campusId))
        if (!isCurrent(gen)) return
        onLoaded(buildings)
    }
}

/** 切换失败的提示行文案：按真实原因，别都写成"连不上教务系统" */
private fun noticeForSwitchFailure(e: Throwable): String = when (e) {
    is com.zzupocket.app.core.AppError.ZeroTrustAuthRequired -> "学校验证网关要求认证 · 点此重试"
    is com.zzupocket.app.core.AppError.ReLoginRequired -> "登录已失效 · 重新登录"
    is com.zzupocket.app.core.AppError.Network -> "暂时连不上教务系统 · 点此重试"
    else -> "教务系统暂时异常 · 点此重试"
}

/** 按楼栋分组、按节次筛选（选中的节次全都空着才留下）；纯函数，提到类外给 RoomViewModel 减负 */
private fun rebuildGroupsOf(
    rooms: List<RoomRow>,
    buildingOrder: List<Long>,
    selectedUnits: Set<Int>,
    periods: List<Period>,
): List<Pair<String, List<RoomRow>>> {
    val posOf = periods.withIndex().associate { (index, period) -> period.indexNo to index }
    val filtered = if (selectedUnits.isEmpty()) {
        rooms
    } else {
        rooms.filter { room ->
            selectedUnits.all { no -> room.occupied.getOrNull(posOf[no] ?: -1) == false }
        }
    }
    return RoomOccupancyGrid.groupByBuilding(filtered, buildingOrder)
}

/**
 * 一次进页只触发一轮预取（app 级跑完，管线见 [RoomPrefetch]）：
 * 只有浏览"今天"才预取（切到别的日期不触发）；手动保存走 [RoomViewModel.saveDay]。
 * 只读当前 state、不写 state，也不参与请求代次（app 级 appScope 跑，不随切换取消）。
 */
private fun startPrefetchIfOnline(s: RoomUiState) {
    if (RoomPrefetch.isRunning) return
    if (s.date != LocalDate.now()) return
    val campusId = s.campusId ?: return
    if (s.buildings.isEmpty()) return
    RoomPrefetch.start(campusId, s.buildings)
}

/**
 * UI 浏览路径的落库条件（纯函数，单测见 RoomSnapshotPanelTest）：
 * 无楼栋筛选且**真的翻到最后一页**（小校区教室少也算完整）。
 * 预取/手动保存走 RoomPrefetch 的分批管线，不经过这里。
 */
internal fun shouldSaveSnapshotOnBrowse(
    buildingFilterEmpty: Boolean,
    page: Int,
    totalPages: Int,
): Boolean = buildingFilterEmpty && totalPages > 0 && page >= totalPages

/**
 * 一行灰字里的"获取于 HH:MM"；不是今天的快照要带日期——昨天的 09:34 看起来像今天会误导人。
 * 提到类外是给 RoomViewModel 减负（静态检查 LargeClass 阈值），也方便直接单测。
 */
internal fun roomNoticeOf(fetchedAt: Long?): String? = fetchedAt?.let {
    val zoned = java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault())
    val time = zoned.toLocalTime().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
    val day = when (zoned.toLocalDate()) {
        java.time.LocalDate.now() -> ""
        java.time.LocalDate.now().minusDays(1) -> "昨天 "
        else -> zoned.toLocalDate().format(java.time.format.DateTimeFormatter.ofPattern("M月d日 ")) + " "
    }
    "获取于 " + day + time
}

/** 只有会改变处置方式的鉴权类失败才亮出红条；网络类的有快照时走灰底说明。 */
private fun authMessageOf(e: Throwable): String? = when (e) {
    is AppError.ReLoginRequired -> e.toUserMessage()
    // 统一身份验证网关要求认证：重登教务令牌解决不了，必须引导去浏览器认证
    is AppError.ZeroTrustAuthRequired -> e.toUserMessage()
    else -> null
}

/**
 * 有快照时的降级状态：鉴权失败（[authMessage] 非空）红条 + 正常色卡；
 * 其余失败只给灰底 FailureCard（[RoomUiState.failureSubtle]），不吓人。
 */
internal fun roomCacheDegraded(
    s: RoomUiState,
    authMessage: String?,
    failure: FailurePresentation,
    gateway: Boolean,
): RoomUiState = s.copy(
    loading = false,
    loadingMore = false,
    error = authMessage,
    errorNeedsRelogin = gateway,
    failure = failure,
    failureSubtle = authMessage == null,
    fromCache = true,
    notice = if (authMessage != null) null else roomNoticeOf(s.lastFetchedAt) ?: "暂时连不上教务系统 · 点此重试",
)

/** 无快照时的降级状态：统一失败卡 + 把本地已保存的快照日期如实列出来。 */
internal fun noCacheRoomDegraded(
    s: RoomUiState,
    e: Throwable,
    failure: FailurePresentation,
    localDays: String,
): RoomUiState {
    val localNote = if (localDays.isNotBlank()) "本地已有快照：$localDays" else null
    val legacyError = e.toUserMessage() +
        if (localDays.isNotBlank()) {
            // 「空教室本地快照」那一行早就不在任何页面上，旧提示指向一个不存在的入口；
            // 离线查看的入口是筛选面板的「本地保存」，和下面失败卡的 whatToDo 保持同一个说法
            "\n本地已有快照：$localDays\n（可在筛选面板的「本地保存」里离线查看）"
        } else {
            ""
        }
    return s.copy(
        loading = false,
        // 与 roomCacheDegraded 对齐：失败收尾时 loadingMore 也必须有出口，不能卡着分页转圈
        loadingMore = false,
        error = legacyError,
        errorNeedsRelogin = e is AppError.ZeroTrustAuthRequired,
        failure = failure.copy(
            dataAsOf = null,
            note = localNote,
            whatToDo = if (localDays.isNotBlank()) {
                failure.whatToDo + " 你本地已保存过这些日期的快照：$localDays，可以在筛选面板的「本地保存」里离线查看。"
            } else {
                failure.whatToDo
            },
        ),
        failureSubtle = false,
    )
}

/** 本地已保存的快照日期清单（"今天（36 间）、明天（12 间）"）。 */
private suspend fun localSnapshotDays(repo: ScheduleRepository): String {
    val today = java.time.LocalDate.now()
    return repo.roomSnapshotSummary()
        .sortedBy { it.date }
        .joinToString("、") { s ->
            val d = java.time.LocalDate.parse(s.date)
            val label = when (java.time.temporal.ChronoUnit.DAYS.between(today, d)) {
                0L -> "今天"
                1L -> "明天"
                2L -> "后天"
                -1L -> "昨天"
                else -> d.format(java.time.format.DateTimeFormatter.ofPattern("M月d日"))
            }
            "$label（${s.rooms} 间）"
        }
}
