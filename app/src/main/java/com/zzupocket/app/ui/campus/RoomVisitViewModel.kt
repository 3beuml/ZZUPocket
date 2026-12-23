package com.zzupocket.app.ui.campus

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zzupocket.app.AppGraph
import com.zzupocket.app.core.log.AppLog
import com.zzupocket.app.core.runCatchingCancellable
import com.zzupocket.app.data.prefs.RoomVisitStore
import com.zzupocket.app.data.repo.ScheduleRepository
import com.zzupocket.app.domain.RoomVisit
import com.zzupocket.app.domain.RoomVisitDraft
import com.zzupocket.app.domain.RoomVisitInsights
import com.zzupocket.app.domain.RoomVisitNames
import com.zzupocket.app.domain.RoomVisitRoomOption
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 到访记录弹窗的目标：修改已有记录（id 非空） */
data class RoomVisitEditorState(
    /** 正在修改的记录 id */
    val editingId: Long,
    /** 弹窗里预填的日期 */
    val date: LocalDate,
    /** 预填的教室 id */
    val roomId: Long,
    val label: String = "",
    val building: String = "",
)

/** 撤销动作的类型：撤销「新增」（把刚记的那条删掉）/ 撤销「删除」（把删掉的那条放回） */
enum class RoomVisitUndoKind { ADD, DELETE }

/** 修改弹窗的用户动作（打包成对象，避免 composable 参数超过静态检查阈值）。 */
data class RoomVisitEditorActions(
    val onDismiss: () -> Unit,
    val onPickDate: (LocalDate) -> Unit,
    val onPickRoom: (RoomVisitRoomOption) -> Unit,
    val onSave: () -> Unit,
)

/** 到访操作的撤销提示：哪一条 + 撤销时该做什么 + 文案 */
data class RoomVisitUndo(val visit: RoomVisit, val message: String, val kind: RoomVisitUndoKind)

data class RoomVisitUiState(
    val visits: List<RoomVisit> = emptyList(),
    /** 修改弹窗状态；null = 不显示 */
    val editor: RoomVisitEditorState? = null,
    /** 修改弹窗里可选的教室（来自本地快照，不用手打地址）；加载中/无快照时为空 */
    val roomOptions: List<RoomVisitRoomOption> = emptyList(),
    /** 正在加载教室候选 */
    val loadingRooms: Boolean = false,
)

/**
 * 空教室到访的界面状态：到访列表、统计（页面直接算）、撤销、修改弹窗。
 *
 * 刻意独立于 [RoomViewModel]：到访是用户自报的轻量记录，和查询/筛选/缓存互不影响；
 * 单独一个 VM 也让 RoomViewModel 不必再长胖（它已经有 47 个函数）。
 */
class RoomVisitViewModel(
    private val store: RoomVisitStore = AppGraph.roomVisitStore,
    private val scheduleRepoProvider: () -> ScheduleRepository = { AppGraph.scheduleRepository },
) : ViewModel() {

    private val _state = MutableStateFlow(RoomVisitUiState())
    val state: StateFlow<RoomVisitUiState> = _state.asStateFlow()

    private val _undo = MutableSharedFlow<RoomVisitUndo>(extraBufferCapacity = 1)
    val undo: SharedFlow<RoomVisitUndo> = _undo.asSharedFlow()

    /** 提示文案（失败原因等，给 Snackbar 用） */
    private val _message = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val message: SharedFlow<String> = _message.asSharedFlow()

    init {
        viewModelScope.launch {
            runCatchingCancellable { store.flow.collect { list -> _state.update { it.copy(visits = list) } } }
                .onFailure { e -> AppLog.w(TAG, "读取空教室到访失败", e) }
        }
    }

    /** 记一次到访（点教室号）。date 是空教室页当前正在看的那天；未来日期不允许。 */
    fun record(date: LocalDate, roomId: Long, label: String, building: String) {
        if (date.isAfter(LocalDate.now())) {
            viewModelScope.launch { _message.emit("未来日期不能记到访") }
            return
        }
        viewModelScope.launch {
            runCatchingCancellable {
                val visit = store.add(RoomVisitDraft(date, roomId, label, building))
                _undo.emit(
                    RoomVisitUndo(
                        visit = visit,
                        message = "已记下 $label · ${date.monthValue}月${date.dayOfMonth}日",
                        kind = RoomVisitUndoKind.ADD,
                    ),
                )
            }.onFailure { e ->
                AppLog.w(TAG, "记录空教室到访失败", e)
                _message.emit("没记上，请再试一次")
            }
        }
    }

    /** 打开修改弹窗，并从本地快照加载可选教室 */
    fun openEditor(visit: RoomVisit) {
        _state.update {
            it.copy(
                editor = RoomVisitEditorState(
                    editingId = visit.id,
                    date = RoomVisitInsights.parseDate(visit.date) ?: LocalDate.now(),
                    roomId = visit.roomId,
                    label = visit.label,
                    building = visit.building,
                ),
            )
        }
        loadRoomOptions()
    }

    /** 关闭弹窗 */
    fun closeEditor() = _state.update { it.copy(editor = null) }

    /** 弹窗里改了日期/教室后更新预填状态（不落盘，点保存才写） */
    fun updateEditor(transform: (RoomVisitEditorState) -> RoomVisitEditorState) =
        _state.update { s -> s.copy(editor = s.editor?.let(transform)) }

    /** 保存修改：日期/教室都可以改；没变化时也关掉弹窗。 */
    fun saveEditor() {
        val editor = _state.value.editor ?: return
        val roomId = editor.roomId
        viewModelScope.launch {
            runCatchingCancellable {
                store.update(editor.editingId, RoomVisitDraft(editor.date, roomId, editor.label, editor.building))
            }.onSuccess {
                _state.update { it.copy(editor = null) }
            }.onFailure { e ->
                AppLog.w(TAG, "修改空教室到访失败", e)
                _message.emit("没改成，请再试一次")
            }
        }
    }

    /** 删除一条（带撤销） */
    fun remove(visit: RoomVisit) {
        viewModelScope.launch {
            runCatchingCancellable { store.remove(visit.id) }
                .onSuccess { removed ->
                    if (removed != null) {
                        _undo.emit(
                            RoomVisitUndo(
                                visit = removed,
                                message = "已删除 ${removed.label} · ${monthDay(removed.date)}",
                                kind = RoomVisitUndoKind.DELETE,
                            ),
                        )
                    }
                }
                .onFailure { e ->
                    AppLog.w(TAG, "删除空教室到访失败", e)
                    _message.emit("没删掉，请再试一次")
                }
        }
    }

    /**
     * 执行撤销（Snackbar 点「撤销」时调用）：
     *  - 撤销「新增」→ 把刚记下的那条删掉；
     *  - 撤销「删除」→ 把删掉的那条放回去。
     */
    fun applyUndo(undo: RoomVisitUndo) {
        viewModelScope.launch {
            runCatchingCancellable {
                when (undo.kind) {
                    RoomVisitUndoKind.ADD -> store.remove(undo.visit.id)
                    RoomVisitUndoKind.DELETE -> store.restore(undo.visit)
                }
            }.onFailure { e ->
                AppLog.w(TAG, "撤销到访操作失败", e)
                _message.emit("没撤销成功")
            }
        }
    }

    /**
     * 加载可选教室：取本地空教室快照里最近的一天（优先今天/过去），按楼栋 + 教室号排序。
     * 只是给修改弹窗的候选列表用——读不到快照就显示「暂无候选」，仍保留原教室不丢。
     */
    private fun loadRoomOptions() {
        if (_state.value.loadingRooms) return
        viewModelScope.launch {
            _state.update { it.copy(loadingRooms = true) }
            val options = runCatchingCancellable {
                val repo = scheduleRepoProvider()
                val today = LocalDate.now().toString()
                val summaries = repo.roomSnapshotSummary()
                // 优先今天；没有就取不晚于今天的最新一天；再没有就取任意最新
                val date = summaries.map { it.date }.filter { it <= today }.maxOrNull()
                    ?: summaries.map { it.date }.maxOrNull()
                val snap = date?.let { repo.cachedRoomSnapshotAnyCampus(it) }
                snap?.rows.orEmpty()
                    .map { row ->
                        RoomVisitRoomOption(
                            roomId = row.roomId,
                            label = RoomVisitNames.label(row.buildingName, row.code),
                        )
                    }
                    .distinctBy { it.roomId }
                    .sortedWith(compareBy({ it.label }, { it.roomId }))
            }.getOrElse { e ->
                AppLog.w(TAG, "读取空教室候选失败", e)
                emptyList()
            }
            _state.update { it.copy(roomOptions = options, loadingRooms = false) }
        }
    }

    private fun monthDay(date: String): String {
        val d = RoomVisitInsights.parseDate(date) ?: return date
        return "${d.monthValue}月${d.dayOfMonth}日"
    }

    private companion object {
        const val TAG = "RoomVisit"
    }
}
