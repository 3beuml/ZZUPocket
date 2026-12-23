package com.zzupocket.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zzupocket.app.AppGraph
import com.zzupocket.app.core.runCatchingCancellable
import com.zzupocket.app.data.prefs.FocusAutoBackupStore
import com.zzupocket.app.data.repo.FocusRepository
import com.zzupocket.app.domain.FocusBackup
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.ZoneId

/** 备份页的界面状态。 */
data class FocusBackupUi(
    val busy: Boolean = false,
    val message: String? = null,
    /** 已解析、校验通过、等待用户确认的备份（确认前不写库）。 */
    val pendingRestore: FocusBackup.FocusBackupData? = null,
    /** 解析失败等错误提示。 */
    val error: String? = null,
    /** 本机「恢复前自动快照」列表，新的在前。 */
    val autoSnapshots: List<FocusAutoBackupStore.Snapshot> = emptyList(),
    /** 刚写完自动快照后给界面显示的名称；恢复完成后仍保留，用于提示可回滚。 */
    val lastAutoSnapshotName: String? = null,
    /** 刚恢复完的备份名称/来源，用于界面提示。 */
    val lastRestoreLabel: String? = null,
)

/**
 * 本地版本化备份/恢复（P2-A）。
 *
 * 流程：导出 → 生成 JSON 文本交给界面用 SAF 保存；
 * 导入 → 解析校验 → 展示「N 条记录、M 个科目」让用户确认 → 写入前先把当前数据快照
 * **落盘**（[FocusAutoBackupStore]，最多保留 5 份）→ 事务内整体替换。
 * 落盘失败时中止恢复（不写库），因为那意味着「回滚点」不存在。
 */
class FocusBackupViewModel(
    private val repo: FocusRepository = AppGraph.focusRepository,
    private val autoBackup: FocusAutoBackupStore = AppGraph.focusAutoBackupStore,
    private val now: () -> Long = System::currentTimeMillis,
    private val appVersion: String = AppGraph.localVersionName(),
    private val zoneId: String = ZoneId.systemDefault().id,
) : ViewModel() {

    private val _ui = MutableStateFlow(FocusBackupUi())
    val ui: StateFlow<FocusBackupUi> = _ui.asStateFlow()

    init {
        refreshAutoSnapshots()
    }

    /** 刷新本机自动快照列表。 */
    fun refreshAutoSnapshots() {
        _ui.update { it.copy(autoSnapshots = autoBackup.list()) }
    }

    /** 生成当前全部学习记录的备份文本；失败返回 null 并写错误提示。 */
    suspend fun exportText(): String? {
        val text = buildText()
        if (text == null) {
            _ui.update { it.copy(error = "读取学习记录失败，未生成备份。") }
        }
        return text
    }

    /** 生成备份文本但不改界面状态（供恢复前自动留快照用）。 */
    private suspend fun buildText(): String? = runCatchingCancellable {
        FocusBackup.encode(repo.exportBackup(now(), appVersion, zoneId))
    }.getOrNull()

    /** 解析并校验用户选择的备份文本；通过后进入待确认状态，不写库。 */
    fun parseForRestore(text: String) {
        val data = FocusBackup.decode(text)
        if (data == null || !FocusBackup.validate(data)) {
            _ui.update { it.copy(error = "这不是有效的 ZZUPocket 学习记录备份，或版本不受支持。") }
            return
        }
        _ui.update { it.copy(error = null, message = null, pendingRestore = data) }
    }

    /**
     * 选择一份本机自动快照回滚：读文件 → 走与普通备份相同的校验/确认流程。
     * 读不到（文件被清理/损坏）时给错误提示，不写库。
     */
    fun parseAutoSnapshotForRestore(name: String) {
        val text = autoBackup.read(name)
        if (text == null) {
            _ui.update { it.copy(error = "这份自动快照读不到了，可能已被清理。") }
            return
        }
        parseForRestore(text)
        if (_ui.value.pendingRestore != null) {
            _ui.update { it.copy(lastRestoreLabel = name) }
        }
    }

    /** 确认后执行恢复：先落盘当前快照，再事务替换。 */
    fun confirmRestore() {
        val data = _ui.value.pendingRestore ?: return
        if (_ui.value.busy) return
        _ui.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            val before = buildText()
            if (before == null) {
                _ui.update { it.copy(busy = false, error = "读取当前学习记录失败，未执行恢复。") }
                return@launch
            }
            val saved = autoBackup.save(before, now())
            if (saved == null) {
                _ui.update { it.copy(busy = false, error = "无法写入恢复前快照，已取消恢复，原数据未改动。") }
                return@launch
            }
            val ok = runCatchingCancellable {
                repo.restoreBackup(data)
                true
            }.getOrDefault(false)
            if (ok) {
                _ui.update {
                    it.copy(
                        busy = false,
                        pendingRestore = null,
                        autoSnapshots = autoBackup.list(),
                        lastAutoSnapshotName = saved.name,
                        lastRestoreLabel = null,
                        message = "已恢复：${data.records.size} 条学习记录、${data.tags.size} 个科目。恢复前快照已保存：${saved.name}",
                    )
                }
            } else {
                _ui.update {
                    it.copy(
                        busy = false,
                        error = "恢复失败，原有学习记录未改动。恢复前快照仍保留：${saved.name}",
                        autoSnapshots = autoBackup.list(),
                    )
                }
            }
        }
    }

    fun cancelRestore() = _ui.update { it.copy(pendingRestore = null, lastRestoreLabel = null) }

    fun clearError() = _ui.update { it.copy(error = null) }

    fun clearMessage() = _ui.update { it.copy(message = null) }
}
