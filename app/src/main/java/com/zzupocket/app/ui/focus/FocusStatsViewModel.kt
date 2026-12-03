package com.zzupocket.app.ui.focus

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zzupocket.app.AppGraph
import com.zzupocket.app.data.repo.FocusRepository
import com.zzupocket.app.domain.FocusRecord
import com.zzupocket.app.domain.FocusStats
import com.zzupocket.app.domain.FocusTag
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

/**
 * 统计页的数据源。只吐原始记录与标签表，具体怎么汇总交给纯函数 [FocusStats] ——
 * 这样统计口径能被单测覆盖，界面里不留业务逻辑。
 *
 * 构造参数带默认值，`viewModel()` 照常可用；单测可传假 [FocusRepository]。
 */
class FocusStatsViewModel(
    focusRepository: FocusRepository = AppGraph.focusRepository,
) : ViewModel() {

    private val since = FocusStats.dayStart(
        FocusStats.dayKey(System.currentTimeMillis()).minusDays(400),
    )

    val records: StateFlow<List<FocusRecord>> = focusRepository
        .observeRecords(since)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 标签表当前名：B4 口径按 tagId 聚合后，用它把显示名映射成最新名字 */
    val tags: StateFlow<List<FocusTag>> = focusRepository
        .observeTags()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}
