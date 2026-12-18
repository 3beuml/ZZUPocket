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

    init {
        viewModelScope.launch { bootstrap() }
    }

    private suspend fun bootstrap() {
        _state.update { it.copy(loading = true, error = null, failure = null, failureSubtle = false) }
        AppLog.i(TAG, "bootstrap：进页")
        try {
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
            // ① 先用本地快照渲染（教务挂了/断网也能看今天早上抓到的状态）。
            // ⚠️ 快照渲染必须放在任何网络调用之前：断网时 campuses() 会抛，
            // 走不到快照渲染的话明明有数据也整页红条（2026-11-05 用户蜂窝实测，#15 复发）。
            val shownFromCache = renderCachedSnapshot()
            runCatching { refreshLocalSnapshots() } // 筛选面板"本地保存"区的数据源
            AppLog.i(
                TAG,
                "bootstrap：快照渲染 shown=$shownFromCache rows=${_state.value.loadedRooms} " +
                    "fetchedAt=${_state.value.lastFetchedAt} campusId=${_state.value.campusId}",
            )
            // ② 校区/楼栋字典失败不再炸整页：有快照就停在快照 + 灰字，没快照才红条
            val dictResult = runCatching {
                val campuses = repo.campuses()
                val campus = campuses.firstOrNull { it.nameZh.contains("主校区") } ?: campuses.firstOrNull()
                if (campus != null) {
                    val buildings = orderedBuildings(repo.buildings(campus.id))
                    _state.update {
                        it.copy(
                            campuses = campuses,
                            campusId = campus.id,
                            buildings = buildings,
                            // 字典回来了：汇总行别再用快照里的校区名
                            snapshotCampusName = null,
                        )
                    }
                }
                campus != null
            }
            if (!dictResult.getOrDefault(false)) {
                AppLog.w(TAG, "bootstrap：字典加载失败", dictResult.exceptionOrNull())
                // 字典彻底拿不到（网络 + 盘里都没有）：从快照行反推楼栋列表，
                // 保住筛选弹窗可用——断网也该能按楼栋看快照（2026-11-12 用户实测：
                // 字典失败后弹窗 0 栋、刷新卡死，一整天只能瞪着快照）。
                deriveBuildingsFromSnapshot()
                degradeToCache(
                    dictResult.exceptionOrNull() ?: IllegalStateException("校区字典不可用"),
                )
                return
            }
            AppLog.i(TAG, "bootstrap：字典 OK buildings=${_state.value.buildings.size}")
            // ③ 距上次成功抓取不足 30 分钟就不联网了（空教室是分钟级数据，但也不该每秒重拉）
            if (shownFromCache && !com.zzupocket.app.core.SyncPolicy.shouldRefresh(
                    now = System.currentTimeMillis(),
                    lastFetchedAt = _state.value.lastFetchedAt,
                    ttlMs = ROOM_TTL_MS,
                )
            ) {
                AppLog.i(TAG, "bootstrap：快照够新（${_state.value.lastFetchedAt}），跳过联网")
                _state.update { it.copy(loading = false) }
                startPrefetchIfOnline()
                return
            }
            AppLog.i(TAG, "bootstrap：开始联网抓取")
            fetch(reset = true)
            AppLog.i(TAG, "bootstrap：抓取完成 rooms=${_state.value.loadedRooms}")
            startPrefetchIfOnline()
        } catch (e: Throwable) {
            AppLog.w(TAG, "bootstrap：异常降级", e)
            degradeToCache(e)
        }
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
    private suspend fun renderSnapshotForCurrentState(): Boolean {
        val s = _state.value
        val snap = runCatching {
            // 先精确匹配当前校区；campusId 未知（boot 未完成）才退「该日期最近抓取的任意校区」
            // ——切校区离线时 campusId 已知，退到别的校区的快照会张冠李戴
            s.campusId?.let {
                scheduleRepo.cachedRoomSnapshot(s.date.toString(), it)
            } ?: scheduleRepo.cachedRoomSnapshotAnyCampus(s.date.toString())
        }.getOrNull() ?: return false
        if (snap.rows.isEmpty()) return false
        val units = s.periods.map { it.startTime to it.endTime }
        val rows = snap.rows.map { r ->
            RoomRow(
                id = r.roomId,
                code = r.code,
                buildingId = r.buildingId,
                buildingName = r.buildingName,
                campusName = r.campusName,
                occupied = RoomOccupancyGrid.grid(r.occupations, units),
            )
        }
        // 楼栋筛选是服务端做的（快照按抓取时的筛选落盘）——离线在本地补一道
        val filtered = if (s.selectedBuildings.isEmpty()) {
            rows
        } else {
            rows.filter { it.buildingId in s.selectedBuildings }
        }
        if (filtered.isEmpty()) return false
        allRooms = filtered
        val groups = rebuildGroups(filtered, s.buildings.map { it.id }, s.selectedUnits)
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
    private fun deriveBuildingsFromSnapshot() {
        val s = _state.value
        if (s.buildings.isNotEmpty() || allRooms.isEmpty()) return
        val derived = allRooms
            .filter { it.buildingName.isNotBlank() }
            .distinctBy { it.buildingId }
            .map { Building(id = it.buildingId, nameZh = it.buildingName) }
        if (derived.isEmpty()) return
        _state.update { it.copy(buildings = derived) }
    }

    private suspend fun degradeToCache(e: Throwable) {
        AppLog.w(TAG, "空教室降级：快照兜底 rows=${allRooms.size} auth=${e is com.zzupocket.app.core.AppError.ReLoginRequired}", e)
        val failure = e.toFailurePresentation(
            dataAsOf = _state.value.lastFetchedAt,
            isOnline = AppGraph.isOnline(),
        )
        if (allRooms.isNotEmpty()) {
            // 鉴权失效必须亮出来（红条）：温和的灰字会把它吞掉——用户不知道要重新登录，
            // 只会觉得"点了刷新没反应"（2026-11-12 用户实测）。其余失败有快照时只给灰底说明。
            _state.update { roomCacheDegraded(it, authMessageOf(e), failure, e is AppError.ZeroTrustAuthRequired) }
        } else {
            // 断网/被拦且**当前日期没有本地数据**：把"本地已有的快照日期"就地列出——
            // 直接回答"存没存、存了哪几天"（2026-11-15 用户反馈的黑盒问题）。
            val localDays = runCatching { localSnapshotDays(scheduleRepo) }.getOrNull().orEmpty()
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
    private suspend fun renderCachedSnapshot(): Boolean {
        val s = _state.value
        val snap = runCatching {
            scheduleRepo.cachedRoomSnapshotAnyCampus(s.date.toString())
        }.getOrNull() ?: return false
        if (snap.rows.isEmpty()) return false
        val units = s.periods.map { it.startTime to it.endTime }
        val rows = snap.rows.map { r ->
            RoomRow(
                id = r.roomId,
                code = r.code,
                buildingId = r.buildingId,
                buildingName = r.buildingName,
                campusName = r.campusName,
                occupied = RoomOccupancyGrid.grid(r.occupations, units),
            )
        }
        allRooms = rows
        val groups = rebuildGroups(rows, s.buildings.map { it.id }, s.selectedUnits)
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
                campusId = s.campusId ?: snapCampusId,
                campuses = s.campuses.ifEmpty {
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

    private fun orderedBuildings(
        list: List<Building>,
    ): List<Building> = RoomBuildingOrder.sorted(list) { it.nameZh.ifBlank { it.code } }

    /** 拉教室（[reset] = 从第一页开始） */
    private suspend fun fetch(reset: Boolean) {
        val s = _state.value
        AppLog.i(
            TAG,
            "fetch：reset=$reset date=${s.date} campusId=${s.campusId} " +
                "buildings=${s.buildings.size} selected=${s.selectedBuildings.size} page=${s.page}",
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
            allRooms = emptyList()
            _state.update { it.copy(loading = false, groups = emptyList(), loadedRooms = 0) }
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
        allRooms = if (reset) newRows else (allRooms + newRows).distinctBy { it.id }
        // 原始行同步累积（与 allRooms 同口径：剔除虚拟教室）——翻到最后一页时一次性落库
        val pageRawRows = roomRowsToCacheRows(result, s.buildings)
        allRawRows = if (reset) pageRawRows else (allRawRows + pageRawRows).distinctBy { it.roomId }
        val totalPages = result.page?.totalPages ?: 1
        val currentPage = result.page?.currentPage ?: page
        // ⚠️ **完整才落库**：旧实现在这里逐页落库——reset（第一页，30 间）就会把
        // 当天快照 replace 成残缺，还带着最新 fetchedAt，面板显示"已保存"但表格
        // 空（2026-11-24 用户实测"以为保留完了实际没保留完全"）。现在只有
        // "无筛选且真的翻到最后一页"才一次性落库；预取/手动保存走 RoomPrefetch
        // 的分批管线。筛选态永不落库（快照语义 = 该日期+校区的全量占用）。
        if (shouldSaveSnapshotOnBrowse(s.selectedBuildings.isEmpty(), currentPage, totalPages)) {
            runCatching {
                scheduleRepo.saveRoomSnapshot(
                    date = s.date.toString(),
                    campusId = campusId,
                    rows = allRawRows,
                )
            }
        }
        val order = s.buildings.map { it.id }
        val groups = rebuildGroups(allRooms, order, s.selectedUnits)
        _state.update {
            it.copy(
                loading = false,
                loadingMore = false,
                error = null,
                failure = null,
                failureSubtle = false,
                page = currentPage,
                totalPages = totalPages,
                loadedRooms = allRooms.size,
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
            autoFills++
            _state.update { it.copy(loadingMore = true) }
            fetch(reset = false)
        }
    }

    /**
     * 一次进页只触发一轮预取（app 级跑完，管线见 [RoomPrefetch]）：
     * 只有浏览"今天"才预取（切到别的日期不触发）；手动保存走 [saveDay]。
     */
    private fun startPrefetchIfOnline() {
        if (RoomPrefetch.isRunning) return
        val s = _state.value
        if (s.date != LocalDate.now()) return
        val campusId = s.campusId ?: return
        if (s.buildings.isEmpty()) return
        RoomPrefetch.start(campusId, s.buildings)
    }

    /** 手动保存某一天（筛选面板"本地保存"区）：与自动预取共用同一条分批管线 */
    fun saveDay(date: java.time.LocalDate) {
        if (_state.value.savingDay != null) return // 一次只存一天
        viewModelScope.launch {
            _state.update { it.copy(savingDay = date, saveResult = null) }
            val s = _state.value
            val result = runCatching {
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

    private fun rebuildGroups(
        rooms: List<RoomRow>,
        buildingOrder: List<Long>,
        selectedUnits: Set<Int>,
    ): List<Pair<String, List<RoomRow>>> {
        val periods = _state.value.periods
        val posOf = periods.withIndex().associate { (index, period) -> period.indexNo to index }
        val filtered = if (selectedUnits.isEmpty()) {
            rooms
        } else {
            // 选中的这几节**全都空着**才留下
            rooms.filter { room ->
                selectedUnits.all { no -> room.occupied.getOrNull(posOf[no] ?: -1) == false }
            }
        }
        return RoomOccupancyGrid.groupByBuilding(filtered, buildingOrder)
    }

    fun refresh() {
        if (_state.value.loading) {
            AppLog.w(TAG, "refresh：被 loading 守卫拦下（上一轮未结束）")
            return
        }
        _state.update { it.copy(loading = true, error = null, failure = null, failureSubtle = false) }
        viewModelScope.launch {
            // 字典强刷一次（成功则落盘也更新）。失败**不能吞**：
            // campusId 还没就绪时 fetch 无从谈起，把真实原因（典型：登录已失效）
            // 交给 degradeToCache 亮出来——否则用户看到的就是"刷新没反应"。
            val dictError = runCatching {
                repo.campuses(force = true)
                _state.value.campusId?.let { repo.buildings(it, force = true) }
            }.exceptionOrNull()
            if (dictError != null) AppLog.w(TAG, "refresh：字典强刷失败", dictError)
            if (_state.value.campusId == null) {
                val dictErr = dictError ?: IllegalStateException("校区字典未加载")
                // 字典强刷失败 + 本地无数据：也要重读快照（同 fetch 失败分支的缺口）
                if (allRooms.isNotEmpty()) {
                    degradeToCache(dictErr)
                } else {
                    val rendered = runCatching { renderCachedSnapshot() }.getOrDefault(false)
                    if (!rendered) {
                        degradeToCache(dictErr)
                    } else {
                        // 快照渲染成功后从快照行反推楼栋，筛选弹窗才不会是空的
                        deriveBuildingsFromSnapshot()
                    }
                }
                return@launch
            }
            runCatching { fetch(reset = true) }
                .onFailure { e ->
                    // ⚠️ 断网重试时**必须重读本地快照**：进页时若当天快照缺失/抓取失败，
                    // allRooms 是空的，只降级不重读快照的话，"点此重试"永远只会报错——
                    // 明明库里存着快照却捞不出来（2026-11-16 用户实测：校外换流量后
                    // 保存过的数据也显示不出来）。
                    if (allRooms.isNotEmpty()) {
                        degradeToCache(e)
                    } else {
                        val rendered = runCatching { renderCachedSnapshot() }.getOrDefault(false)
                        if (!rendered) {
                            degradeToCache(e)
                        } else {
                            deriveBuildingsFromSnapshot()
                        }
                    }
                }
            startPrefetchIfOnline()
        }
    }

    /** 滑到底加载下一页 */
    fun loadMore() {
        val s = _state.value
        if (s.loading || s.loadingMore || s.page >= s.totalPages) return
        _state.update { it.copy(loadingMore = true) }
        viewModelScope.launch {
            runCatching { fetch(reset = false) }
                .onFailure { e -> degradeToCache(e) }
        }
    }

    fun setCampus(id: Long) {
        if (_state.value.campusId == id) return
        _state.update {
            it.copy(
                campusId = id,
                selectedBuildings = emptySet(),
                buildings = emptyList(),
                snapshotCampusName = null,
                loading = true,
            )
        }
        viewModelScope.launch {
            // ① **缓存先行**：新校区的本地快照先渲染（毫秒级），联网放后台
            val cachedRendered = runCatching { renderSnapshotForCurrentState() }.getOrDefault(false)
            if (cachedRendered) deriveBuildingsFromSnapshot()
            // ② 联网刷新：成功覆盖缓存；失败保留缓存 + 按真实原因提示
            runCatching {
                val buildings = orderedBuildings(repo.buildings(id))
                _state.update { it.copy(buildings = buildings) }
                fetch(reset = true)
            }.onFailure { e ->
                if (!cachedRendered) {
                    // 切校区离线：内存里的行属于旧校区，不能套用；没有快照就明确空态
                    // （别把旧校区的数据留在屏上冒充新校区）。
                    showNoSnapshotNotice("这个校区还没有本地快照 · 联网后自动重试")
                } else {
                    _state.update { it.copy(loading = false, notice = noticeForSwitchFailure(e)) }
                }
            }
        }
    }

    /** 切换失败的提示行文案：按真实原因，别都写成"连不上教务系统" */
    private fun noticeForSwitchFailure(e: Throwable): String = when (e) {
        is com.zzupocket.app.core.AppError.ZeroTrustAuthRequired -> "学校验证网关要求认证 · 点此重试"
        is com.zzupocket.app.core.AppError.ReLoginRequired -> "登录已失效 · 重新登录"
        is com.zzupocket.app.core.AppError.Network -> "暂时连不上教务系统 · 点此重试"
        else -> "教务系统暂时异常 · 点此重试"
    }

    /**
     * 离线切换楼栋筛选：在**内存快照**（[allRooms]）上本地过滤，保证"已选 N 栋"
     * 与屏幕内容一致。返回 true = 已处理（含"所选楼栋在本地快照里没有数据"的空态，
     * 此时给明确说明，而不是把旧的全量数据留在屏上）；false = 内存里也没有数据。
     */
    private fun filterInMemoryBySelection(): Boolean {
        if (allRooms.isEmpty()) return false
        val s = _state.value
        val filtered = if (s.selectedBuildings.isEmpty()) {
            allRooms
        } else {
            allRooms.filter { it.buildingId in s.selectedBuildings }
        }
        val groups = rebuildGroups(filtered, s.buildings.map { it.id }, s.selectedUnits)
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
    private fun showNoSnapshotNotice(text: String) {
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
        _state.update { it.copy(selectedBuildings = ids, loading = true) }
        viewModelScope.launch {
            // ① **缓存先行**：先按新筛选渲染（内存快照优先，读盘兜底）——
            // "已选 N 栋"必须与屏幕内容一致（2026-11-16 用户实测的教训）。
            val cachedRendered = filterInMemoryBySelection() ||
                runCatching { renderSnapshotForCurrentState() }.getOrDefault(false)
            // ② 联网刷新：成功覆盖；失败保留已渲染的筛选结果 + 按原因提示
            runCatching { fetch(reset = true) }
                .onFailure { e ->
                    if (!cachedRendered) {
                        if (!filterInMemoryBySelection() && !renderSnapshotForCurrentState()) {
                            showNoSnapshotNotice("本地快照里没有所选楼栋的数据 · 联网后自动重试")
                        }
                    } else {
                        _state.update { it.copy(loading = false, notice = noticeForSwitchFailure(e)) }
                    }
                }
        }
    }

    fun setDate(date: LocalDate) {
        _state.update { it.copy(date = date, loading = true, showDatePicker = false) }
        viewModelScope.launch {
            // ① **缓存先行**：新日期的本地快照先渲染（毫秒级），联网放后台
            val cachedRendered = runCatching { renderSnapshotForCurrentState() }.getOrDefault(false)
            // ② 联网刷新：成功覆盖；失败保留缓存 + 按真实原因提示
            runCatching { fetch(reset = true) }
                .onFailure { e ->
                    if (!cachedRendered) {
                        // 切日期离线：内存里的行属于**旧日期**，不能套用；没有快照就明确空态
                        // （别把旧日期的数据留在屏上冒充新日期）。
                        showNoSnapshotNotice(
                            "这一天的空教室还没有本地快照 · 联网后自动重试" +
                                "（联网时可在筛选面板「保存这一天」）",
                        )
                    } else {
                        _state.update { it.copy(loading = false, notice = noticeForSwitchFailure(e)) }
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
        val s = _state.value
        _state.update {
            it.copy(
                selectedUnits = units,
                groups = rebuildGroups(allRooms, s.buildings.map { b -> b.id }, units),
            )
        }
    }

    fun openFilter() {
        _state.update { it.copy(showFilter = true) }
        // 打开筛选面板时刷新一次清单——"本地保存"区要显示最新的存了哪几天
        viewModelScope.launch { refreshLocalSnapshots() }
    }

    fun closeFilter() = _state.update { it.copy(showFilter = false) }

    private suspend fun refreshLocalSnapshots() {
        val list = runCatching { scheduleRepo.roomSnapshotSummary() }
            .getOrDefault(emptyList())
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
            "\n本地已有快照：$localDays\n（详情见首页右上角的登录状态页 →「空教室本地快照」）"
        } else {
            ""
        }
    return s.copy(
        loading = false,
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
