package com.zzupocket.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zzupocket.app.AppGraph
import com.zzupocket.app.core.runCatchingCancellable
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
)

/**
 * 本地版本化备份/恢复（P2-A）。
 *
 * 流程：导出 → 生成 JSON 文本交给界面用 SAF 保存；
 * 导入 → 解析校验 → 展示「N 条记录、M 个科目」让用户确认 → 写入前先存当前快照 →
 * 事务内整体替换 → 保留可回滚的当前快照文本。
 */
class FocusBackupViewModel(
    private val repo: FocusRepository = AppGraph.focusRepository,
    private val now: () -> Long = System::currentTimeMillis,
    private val appVersion: String = AppGraph.localVersionName(),
    private val zoneId: String = ZoneId.systemDefault().id,
) : ViewModel() {

    private val _ui = MutableStateFlow(FocusBackupUi())
    val ui: StateFlow<FocusBackupUi> = _ui.asStateFlow()

    /** 最近一次恢复前自动保留的当前数据快照（JSON 文本），用于手动回滚。 */
    var lastAutoBackup: String? = null
        private set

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

    /** 确认后执行恢复：先留当前快照，再事务替换。 */
    fun confirmRestore() {
        val data = _ui.value.pendingRestore ?: return
        if (_ui.value.busy) return
        _ui.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            val before = buildText()
            val ok = runCatchingCancellable {
                repo.restoreBackup(data)
                true
            }.getOrDefault(false)
            if (ok) {
                lastAutoBackup = before
                _ui.update {
                    it.copy(
                        busy = false,
                        pendingRestore = null,
                        message = "已恢复：${data.records.size} 条学习记录、${data.tags.size} 个科目。",
                    )
                }
            } else {
                _ui.update { it.copy(busy = false, error = "恢复失败，原有学习记录未改动。") }
            }
        }
    }

    fun cancelRestore() = _ui.update { it.copy(pendingRestore = null) }

    fun clearError() = _ui.update { it.copy(error = null) }

    fun clearMessage() = _ui.update { it.copy(message = null) }
}
