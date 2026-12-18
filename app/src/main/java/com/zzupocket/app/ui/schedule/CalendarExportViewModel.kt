package com.zzupocket.app.ui.schedule

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zzupocket.app.AppGraph
import com.zzupocket.app.data.calendar.CalendarExportPrefs
import com.zzupocket.app.data.calendar.CalendarExportPrefsStore
import com.zzupocket.app.data.calendar.CalendarSyncRepository
import com.zzupocket.app.data.calendar.DeviceCalendar
import com.zzupocket.app.data.calendar.SyncedStatus
import com.zzupocket.app.data.repo.ScheduleRepository
import com.zzupocket.app.core.WeekSettings
import com.zzupocket.app.core.toUserMessage
import com.zzupocket.app.domain.CalendarEvent
import com.zzupocket.app.domain.Semester
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableStateOf

/** 面板的 UI 状态。 */
data class CalendarExportUiState(
    val prefs: CalendarExportPrefs = CalendarExportPrefs(),
    val deviceCalendars: List<DeviceCalendar> = emptyList(),
    /** 当前学期的已同步状态；null = 还没导入过 */
    val synced: SyncedStatus? = null,
    val working: Boolean = false,
    /** 操作结果的一句话反馈；null = 无 */
    val message: String? = null,
    /** true = 上一步失败了（message 是错误文案） */
    val isError: Boolean = false,
)

/**
 * 日历导出面板的状态与操作。
 *
 * 课程/日程的展开（周次 → 日期）在 domain.CalendarExport 里，这里只负责：
 * 权限 → 选日历 → 调用同步 → 展示结果。导入的目标数据由调用方传入
 * （当前学期的 Session/Plan 全量 + 周次参数），本类不关心课表细节。
 */
class CalendarExportViewModel(
    private val semester: Semester,
    private val weekSettings: WeekSettings,
    /** 当前学期应导出的全部记录（教务 + 研究生 + 补录课程 + 日程），由课表 VM 提供 */
    private val exportSessions: suspend () -> List<com.zzupocket.app.domain.Session>,
    private val syncRepository: CalendarSyncRepository,
    private val prefsStore: CalendarExportPrefsStore,
) : ViewModel() {

    private val _state = MutableStateFlow(CalendarExportUiState())
    val state: StateFlow<CalendarExportUiState> = _state.asStateFlow()

    /** 是否已授予日历权限（面板打开时查一次，授权回调后再查） */
    private val _hasPermission = mutableStateOf(false)
    val hasPermission: Boolean get() = _hasPermission.value

    fun refreshPermission() {
        _hasPermission.value = AppGraph.appContextOrNull()?.let { ctx ->
            com.zzupocket.app.data.calendar.hasCalendarPermissions(ctx)
        } ?: false
        if (_hasPermission.value) reload()
    }

    init {
        refreshPermission()
    }

    fun setTargetCalendar(calendar: DeviceCalendar?) {
        viewModelScope.launch {
            val id = calendar?.id ?: syncRepository.ensureLocalCalendar(semester.displayName)
            val name = calendar?.displayName ?: semester.displayName
            prefsStore.save(CalendarExportPrefs(targetCalendarId = id, targetCalendarName = name, reminderMinutes = _state.value.prefs.reminderMinutes))
            reload()
        }
    }

    fun setReminderMinutes(minutes: Int?) {
        viewModelScope.launch {
            prefsStore.save(_state.value.prefs.copy(reminderMinutes = minutes))
            reload()
        }
    }

    /** 「导入/更新系统日历」：展开当前学期全部记录并写入。 */
    fun syncNow() {
        viewModelScope.launch {
            _state.update { it.copy(working = true, message = null, isError = false) }
            try {
                val sessions = exportSessions()
                val ctx = AppGraph.appContextOrNull() ?: error("App 尚未初始化完成")
                val prefs = prefsStore.current()
                val calendarId = prefs.targetCalendarId
                    ?: syncRepository.ensureLocalCalendar(semester.displayName)
                val events = com.zzupocket.app.domain.buildCalendarEvents(
                    semester = semester,
                    weekSettings = weekSettings,
                    sessions = sessions,
                    periods = exportPeriods(),
                )
                if (events.events.isEmpty()) {
                    _state.update {
                        it.copy(
                            working = false,
                            isError = true,
                            message = "没有可导出的课程：${events.skipped.size} 条记录缺少日期或时间",
                        )
                    }
                    return@launch
                }
                val skippedNote = if (events.skipped.isEmpty()) "" else "；${events.skipped.size} 条因缺日期/时间跳过"
                val count = syncRepository.syncEvents(
                    semesterId = semester.id,
                    calendarId = calendarId,
                    events = events.events,
                    reminderMinutes = prefs.reminderMinutes,
                )
                _state.update {
                    it.copy(working = false, message = "已写入 $count 条课程日程$skippedNote", isError = false)
                }
                reload()
            } catch (cause: CancellationException) {
                // 取消不是「导出失败」：不能把 working 写回 false 并弹错误文案，原样上抛
                throw cause
            } catch (cause: Throwable) {
                _state.update {
                    it.copy(working = false, isError = true, message = cause.toUserMessage())
                }
            }
        }
    }

    /** 「移除已导入」：只删本学期本 App 写入的事件。 */
    fun removeImported() {
        viewModelScope.launch {
            _state.update { it.copy(working = true, message = null, isError = false) }
            try {
                val removed = syncRepository.removeSemesterEvents(semester.id)
                _state.update {
                    it.copy(working = false, message = "已移除 $removed 条课程日程", isError = false)
                }
                reload()
            } catch (cause: CancellationException) {
                throw cause
            } catch (cause: Throwable) {
                _state.update {
                    it.copy(working = false, isError = true, message = cause.toUserMessage())
                }
            }
        }
    }

    private fun reload() {
        viewModelScope.launch {
            val ctx = AppGraph.appContextOrNull() ?: return@launch
            val prefs = prefsStore.current()
            val deviceCalendars = syncRepository.listWritableCalendars()
            val synced = syncRepository.syncedStatus(semester.id)
            _state.update {
                it.copy(prefs = prefs, deviceCalendars = deviceCalendars, synced = synced)
            }
        }
    }

    private suspend fun exportPeriods(): List<com.zzupocket.app.domain.Period> =
        AppGraph.scheduleRepository.periods()
}
