package com.zzupocket.app.ui.schedule

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zzupocket.app.data.calendar.CALENDAR_PERMISSIONS
import com.zzupocket.app.data.calendar.DeviceCalendar

/**
 * 「日历与导出」面板：把当前学期的课程与日程写入系统日历。
 *
 * 数据流：CalendarExportViewModel 持有全部状态；本组合函数只负责
 * 权限申请（rememberLauncherForActivityResult 必须在 Composable 里）与渲染。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarExportSheet(
    viewModel: CalendarExportViewModel,
    onDismiss: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { viewModel.refreshPermission() }

    LaunchedEffect(Unit) { viewModel.refreshPermission() }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("日历与导出", style = MaterialTheme.typography.titleMedium)

            val granted = CALENDAR_PERMISSIONS.all {
                ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
            }
            if (!granted) {
                Text(
                    "需要「日历」读写权限：用于写入和更新课程日程；只读写本 App 自己创建的课程日程，" +
                        "不会读取或修改你的个人日程。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = { permissionLauncher.launch(CALENDAR_PERMISSIONS) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("授予权限并继续") }
                return@Column
            }

            state.synced?.let { synced ->
                Text(
                    "已同步至「${synced.calendarName}」· ${synced.eventCount} 节课",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            Text("目标日历", style = MaterialTheme.typography.labelLarge)
            CalendarTargetPicker(
                calendars = state.deviceCalendars,
                selectedId = state.prefs.targetCalendarId,
                onSelect = viewModel::setTargetCalendar,
                onPickLocal = { viewModel.setTargetCalendar(null) },
                localName = "自定义日历（本机，不参与账号同步）",
            )

            Text("课前提醒", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(null to "不提醒", 10 to "10 分钟", 15 to "15 分钟", 30 to "30 分钟").forEach { (minutes, label) ->
                    FilterChip(
                        selected = state.prefs.reminderMinutes == minutes,
                        onClick = { viewModel.setReminderMinutes(minutes) },
                        label = { Text(label) },
                    )
                }
            }

            state.message?.let { message ->
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.isError) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                )
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = viewModel::syncNow,
                    enabled = !state.working,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (state.synced == null) "导入系统日历" else "更新日历日程")
                }
                if (state.synced != null) {
                    OutlinedButton(
                        onClick = viewModel::removeImported,
                        enabled = !state.working,
                    ) { Text("移除已导入") }
                }
            }
        }
    }
}

@Composable
private fun CalendarTargetPicker(
    calendars: List<DeviceCalendar>,
    selectedId: Long?,
    onSelect: (DeviceCalendar) -> Unit,
    onPickLocal: () -> Unit,
    localName: String,
) {
    Column {
        // 自定义日历：不依赖任何云账号，总是可选
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onPickLocal)
                .padding(vertical = 6.dp),
        ) {
            RadioButton(selected = selectedId == null, onClick = onPickLocal)
            Column(Modifier.padding(start = 4.dp)) {
                Text("自定义日历", style = MaterialTheme.typography.bodyLarge)
                Text(
                    localName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        calendars.forEach { calendar ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(calendar) }
                    .padding(vertical = 6.dp),
            ) {
                RadioButton(
                    selected = selectedId == calendar.id,
                    onClick = { onSelect(calendar) },
                )
                Column(Modifier.padding(start = 4.dp)) {
                    Text(calendar.displayName, style = MaterialTheme.typography.bodyLarge)
                    if (calendar.accountName.isNotBlank()) {
                        Text(
                            calendar.accountName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        if (calendars.isEmpty()) {
            Text(
                "设备上没有其他可写的日历（未登录云账号时属正常）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
