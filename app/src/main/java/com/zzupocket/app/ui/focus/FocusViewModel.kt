package com.zzupocket.app.ui.focus

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zzupocket.app.core.AppGraph
import com.zzupocket.app.data.db.FocusSessionEntity
import com.zzupocket.app.data.db.FocusTagEntity
import com.zzupocket.app.data.prefs.FocusPrefs
import com.zzupocket.app.data.prefs.FocusPrefsStore
import com.zzupocket.app.data.repo.FocusRepository
import com.zzupocket.app.domain.AfterEnd
import com.zzupocket.app.domain.Countdown
import com.zzupocket.app.domain.FocusRecord
import com.zzupocket.app.domain.FocusStats
import com.zzupocket.app.domain.FocusSummary
import com.zzupocket.app.domain.Phase
import com.zzupocket.app.focus.PomodoroEngine
import com.zzupocket.app.focus.TimerUi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class FocusUiState(
    val timer: TimerUi = TimerUi(),
    val prefs: FocusPrefs = FocusPrefs(),
    val tags: List<FocusTagEntity> = emptyList(),
    /** 本次要用的标签名；空串 = 未分类 */
    val tagName: String = "",
    val summary: FocusSummary = FocusSummary(),
    val todayRecords: List<FocusRecord> = emptyList(),
    val courseCandidates: List<String> = emptyList(),
) {
    /**
     * 空闲态显示"不限"：A1 之后专注段是正计时（`plannedSeconds = 0`、无终点），
     * 不再有"设置里配的时长"这种东西。计时中照旧读快照。
     */
    val displayTotalSeconds: Int
        get() = if (timer.idle) 0 else timer.snapshot.plannedSeconds
}

class FocusViewModel : ViewModel() {

    private val engine: PomodoroEngine = AppGraph.pomodoroEngine
    private val prefsStore: FocusPrefsStore = AppGraph.focusPrefsStore
    private val repo: FocusRepository = AppGraph.focusRepository
    private val scheduleRepo = AppGraph.scheduleRepository

    private val tagName = MutableStateFlow("")
    private val selectedTag = tagName.asStateFlow()

    /** 本学期的课名，排在候选列表最前面（其余学期的放在后面） */
    private val semesterCourseNames = MutableStateFlow<List<String>>(emptyList())

    /** 统计要往前看多久：热力图最久 53 周，多留一点余量 */
    private val recordsSince = FocusStats.dayStart(
        FocusStats.dayKey(System.currentTimeMillis()).minusDays(400),
    )

    private val records = repo.observeRecords(recordsSince)

    val state: StateFlow<FocusUiState> = combine(
        engine.state,
        prefsStore.flow,
        repo.observeTags(),
        records,
        scheduleRepo.observeCourseNames(),
    ) { timer, prefs, tags, allRecords, names ->
        val now = System.currentTimeMillis()
        FocusUiState(
            timer = timer,
            prefs = prefs,
            tags = tags.filter { !it.archived },
            summary = FocusStats.summarize(allRecords, now),
            todayRecords = FocusStats.inRange(
                allRecords,
                FocusStats.dayStart(FocusStats.dayKey(now)),
                FocusStats.dayEnd(FocusStats.dayKey(now)),
            ),
            courseCandidates = semesterCourseNames.value +
                names.filterNot { it in semesterCourseNames.value },
        )
    }.combine(selectedTag) { ui, selected -> ui.copy(tagName = selected) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FocusUiState())

    init {
        viewModelScope.launch {
            // 第一次进来把四个默认标签种好（听课/自习/背单词/写代码）
            repo.ensureDefaultTags()
            // 默认沿用上次用的标签，省一次点击；没有历史时默认「自习」——
            // 学习记录这块最常记的就是自习，比留空显示"未分类"更有用
            // （用户反馈：一开始就是"未分类"，还得手动改一次）。判定见 defaultSubjectName。
            val p = prefsStore.current()
            tagName.value = defaultSubjectName(p.lastTagName)
        }
        viewModelScope.launch {
            val names = runCatching {
                scheduleRepo.currentSemester()?.let { sem ->
                    scheduleRepo.courses(sem.id).map { it.nameZh }.distinct()
                }
            }.getOrNull()
            semesterCourseNames.value = names.orEmpty()
        }
    }

    // ── 计时操作 ────────────────────────────────────────────────────────

    /**
     * 「继续这条」：用某条既有记录的科目与地点，立刻开始一段新的。
     *
     * 时长追踪类产品的通用动作（Toggl 在既有条目上点播放继续、aTimeLogger 点活动即开始）：
     * 每天同一时段去图书馆/自习室的人，最常做的就是"跟上次一样"，
     * 却要重新选一遍科目和地点。这里直接复用。
     *
     * 只沿用**科目与地点**，不沿用备注/时间——新的一段是新的记录。
     */
    fun continueFrom(record: FocusRecord) {
        viewModelScope.launch {
            // 老记录可能没有科目（A1 之前的"未分类"），继续时也补成默认科目，
            // 免得新的一段又落回未分类。判定见 continueSubjectName。
            val name = continueSubjectName(record.tagName)
            tagName.value = name
            val tag = repo.ensureTag(name)
            engine.start(
                phase = Phase.FOCUS,
                tagId = tag?.id,
                tagName = tag?.name ?: name,
                placeKind = record.placeKind,
                placeDetail = record.placeDetail,
            )
        }
    }

    fun start() {
        val name = tagName.value.trim()
        // 空闲态快照的相位**恒为 FOCUS**（引擎负责钉住，见 PomodoroEngine.goIdle），
        // 所以这里读出来的必然是"开始一段专注"；休息只由"到点后 = 进休息"自动衔接。
        val phase = state.value.timer.phase
        viewModelScope.launch {
            val tag = if (name.isEmpty()) null else repo.ensureTag(name)
            engine.start(
                phase = phase,
                tagId = tag?.id,
                tagName = tag?.name ?: name,
            )
        }
    }

    fun pause() = engine.pause()
    fun resume() = engine.resume()
    fun skip() = engine.skip()
    fun stop() = engine.stop()
    fun extend(minutes: Int) = engine.extend(minutes)
    fun startNext() = engine.startNext()

    // ── 标签 ────────────────────────────────────────────────────────────

    fun selectTag(name: String) {
        tagName.value = name
    }

    fun toggleTag(name: String) {
        tagName.value = if (tagName.value == name) "" else name
    }

    fun createTag(name: String, colorArgb: Int = 0) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val tag = repo.ensureTag(clean, colorArgb)
            if (tag != null) tagName.value = tag.name
        }
    }

    fun renameTag(id: Long, newName: String) = viewModelScope.launch { repo.renameTag(id, newName) }
    fun archiveTag(id: Long) = viewModelScope.launch { repo.archiveTag(id) }

    // ── 设置 ────────────────────────────────────────────────────────────

    fun setVibrateOnDone(enabled: Boolean) = viewModelScope.launch {
        prefsStore.setVibrateOnDone(enabled)
    }

    /** 计时中调本次时长：null = 不限（记录模式） */
    fun setDuration(minutes: Int?) = engine.setDuration(minutes)

    /** 计时中改"到点后"（已到点不回溯，见引擎） */
    fun setAfterEnd(afterEnd: AfterEnd) = engine.setAfterEnd(afterEnd)

    /** 休息中点「继续学习」：封口休息段，无缝开新专注（D5） */
    fun resumeFromBreak() = engine.resumeFromBreak()

    /**
     * 换科目（D8）：显式动作，选中即当秒分段；课名没有标签时顺手补建。
     *
     * 同时更新 [tagName]：它是"下一段/当前段用哪个科目"的唯一界面来源——
     * 标签 chip 的选中态、计时盘副标题、空闲态「本次记录会记到…」都读它。
     * 早先这条路径不更新它，换科目后界面仍显示旧科目，与真在跑的段不一致（B2）。
     */
    fun changeSubject(name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        tagName.value = clean
        viewModelScope.launch {
            val tag = repo.ensureTag(clean)
            engine.changeSubject(tagId = tag?.id, tagName = tag?.name ?: clean)
        }
    }

    /** 本次提醒（D11）：到点是否响一声，只影响当前段 */
    fun setEndAlertSound(enabled: Boolean) = engine.setEndAlertSound(enabled)

    /** 改地点（D10 显式动作）；休息中不提供 */
    fun changePlace(kind: String, detail: String) = engine.changePlace(kind, detail)

    fun addCustomPlaceKind(name: String) = viewModelScope.launch { prefsStore.addCustomPlaceKind(name) }

    fun removeCustomPlaceKind(name: String) = viewModelScope.launch { prefsStore.removeCustomPlaceKind(name) }

    // ── 记录 ────────────────────────────────────────────────────────────

    fun deleteRecord(id: Long) = viewModelScope.launch { repo.deleteSession(id) }

    /** 手动补录（D16 改版）：日历选日期 + 填起止时刻 */
    fun addManualRecordSpan(startedAt: Long, endedAt: Long, note: String = "手动补录") {
        val minutes = ((endedAt - startedAt).coerceAtLeast(0L) / 60_000L).toInt()
        if (minutes <= 0) return
        val name = tagName.value.trim()
        viewModelScope.launch {
            val tag = if (name.isEmpty()) null else repo.ensureTag(name)
            repo.addManualSession(
                startedAt = startedAt,
                actualSeconds = minutes * 60,
                tagId = tag?.id,
                tagName = tag?.name ?: name,
                note = note,
            )
        }
    }

    // ── 倒计时（D13，批次 4） ─────────────────────────────────────────────

    val countdowns: StateFlow<List<Countdown>> = prefsStore.countdownsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val countdownsEnabled: StateFlow<Boolean> = prefsStore.countdownsEnabledFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    fun addCountdown(title: String, targetEpochMs: Long) {
        val clean = title.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val current = prefsStore.countdownsFlow.first()
            prefsStore.saveCountdowns(
                current + Countdown(id = System.currentTimeMillis(), title = clean, targetEpochMs = targetEpochMs),
            )
        }
    }

    fun removeCountdown(id: Long) = viewModelScope.launch {
        prefsStore.saveCountdowns(prefsStore.countdownsFlow.first().filterNot { it.id == id })
    }

    fun setCountdownsEnabled(enabled: Boolean) = viewModelScope.launch {
        prefsStore.setCountdownsEnabled(enabled)
    }

    // ── 编辑/拆分/合并/撤销（D15，批次 4） ────────────────────────────────

    private val _undo = MutableSharedFlow<RecordUndo>(extraBufferCapacity = 1)
    val undo: SharedFlow<RecordUndo> = _undo.asSharedFlow()

    fun updateRecordTimes(id: Long, startMs: Long, endMs: Long) = viewModelScope.launch {
        repo.updateRecordTimes(id, startMs, endMs)
    }

    fun updateRecordMeta(id: Long, name: String, placeKind: String, placeDetail: String, note: String) {
        viewModelScope.launch {
            val tag = repo.ensureTag(name)
            repo.updateRecordMeta(id, tag?.id, tag?.name ?: name.trim(), placeKind, placeDetail, note)
        }
    }

    fun splitRecord(id: Long, atMs: Long) = viewModelScope.launch { repo.splitRecord(id, atMs) }

    fun mergeRecords(keepId: Long, absorbId: Long) {
        viewModelScope.launch {
            val keepSnap = repo.entityById(keepId) ?: return@launch
            val absorbSnap = repo.entityById(absorbId) ?: return@launch
            repo.mergeSessions(keepId, absorbId)
            _undo.tryEmit(RecordUndo(listOf(keepSnap, absorbSnap), "已合并两段"))
        }
    }

    fun deleteRecordWithUndo(id: Long) {
        viewModelScope.launch {
            val snap = repo.entityById(id) ?: return@launch
            repo.deleteSession(id)
            _undo.tryEmit(RecordUndo(listOf(snap), "已删除一条记录"))
        }
    }

    fun restoreSessions(rows: List<FocusSessionEntity>) = viewModelScope.launch {
        repo.restoreSessions(rows)
    }

    fun forgotKeep() = engine.resolveForgotStopKeep()

    fun forgotEdit(endMs: Long) = engine.resolveForgotStopEdit(endMs)

    fun forgotDiscard() = engine.resolveForgotStopDiscard()
}
