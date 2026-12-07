package com.wakeplan.app.ui.stats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wakeplan.app.domain.model.Plan
import com.wakeplan.app.domain.model.TaskCompletion
import com.wakeplan.app.domain.repository.PlanRepository
import com.wakeplan.app.domain.repository.TaskCompletionRepository
import com.wakeplan.app.domain.usecase.StatsUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject

/**
 * 统计屏 ViewModel — Phase 5.2.1
 *
 * 一次性拉数据：planRepo.observeAll().first() + taskCompletionRepo.getByDateRange
 * Range 切换时重新拉 + 重算
 */
@HiltViewModel
class StatsViewModel @Inject constructor(
    private val planRepo: PlanRepository,
    private val taskRepo: com.wakeplan.app.domain.repository.TaskRepository,
    private val taskCompletionRepo: TaskCompletionRepository,
    private val focusSessionRepo: com.wakeplan.app.domain.repository.FocusSessionRepository,
    private val statsUseCase: StatsUseCase,
    private val clock: Clock,
) : ViewModel() {

    data class StatsUiState(
        val range: StatsUseCase.Range = StatsUseCase.Range.LAST_7_DAYS,
        val result: StatsUseCase.StatsResult? = null,
        val isLoading: Boolean = true,
    )

    private val _uiState = MutableStateFlow(StatsUiState())
    val uiState: StateFlow<StatsUiState> = _uiState.asStateFlow()

    /** 【审查修复】重算任务句柄 —— 快速切换区间时取消上一次，
     * 否则旧结果后到会覆盖成上一个区间的数据 */
    private var recomputeJob: kotlinx.coroutines.Job? = null

    init {
        recompute(_uiState.value.range)
    }

    fun selectRange(range: StatsUseCase.Range) {
        if (range == _uiState.value.range) return
        _uiState.update { it.copy(range = range, isLoading = true) }
        recompute(range)
    }

    private fun recompute(range: StatsUseCase.Range) {
        recomputeJob?.cancel()
        recomputeJob = viewModelScope.launch {
            val today = LocalDate.now(clock)  // 每次重算取当前日期，不固化在构造时
            val window = range.window(today)
            val start = window.start
            val end = today.plusDays(1)  // 半开区间到明天 00:00（覆盖今天的全天）
            val completions: List<TaskCompletion> = taskCompletionRepo.getByDateRange(start, end)
            val plans: List<Plan> = planRepo.observeAll().first()
            val tasks = taskRepo.observeAll().first()
            // 专注轮按"开始时刻的本地日期"归档（v0.6）
            val zone = clock.zone
            val focusSessions = focusSessionRepo
                .getByStartedAtRange(start.atStartOfDay(zone).toInstant(), end.plusDays(1).atStartOfDay(zone).toInstant())
                .map { fs ->
                    StatsUseCase.FocusEntry(
                        date = java.time.LocalDate.ofInstant(fs.startedAt, zone),
                        planId = fs.planId,
                        minutes = fs.actualMinutes,
                    )
                }
            val result = statsUseCase.compute(completions, plans, tasks, range, today, focusSessions)
            _uiState.update { it.copy(result = result, isLoading = false) }
        }
    }
}
