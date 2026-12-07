package com.wakeplan.app.ui.plan

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wakeplan.app.domain.model.Plan
import com.wakeplan.app.domain.model.Task
import com.wakeplan.app.domain.model.TaskStatus
import com.wakeplan.app.domain.repository.PlanRepository
import com.wakeplan.app.domain.repository.TaskCompletionRepository
import com.wakeplan.app.domain.repository.TaskRepository
import com.wakeplan.app.domain.usecase.ConflictDetector
import com.wakeplan.app.domain.usecase.TaskConflict
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import javax.inject.Inject

data class PlanDetailStats(
    val todayCompleted: Int = 0,
    val weekCompleted: Int = 0,
    val totalCompleted: Int = 0,
)

@HiltViewModel
class PlanDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val planRepository: PlanRepository,
    private val taskRepository: TaskRepository,
    private val completionRepository: TaskCompletionRepository,
    private val conflictDetector: ConflictDetector,
    minuteTicker: com.wakeplan.app.domain.time.MinuteTicker,
    private val clock: java.time.Clock,
    private val scheduleRefresher: com.wakeplan.app.notification.ScheduleRefresher,
) : ViewModel() {

    val planId: String = checkNotNull(savedStateHandle.get<String>(ARG_PLAN_ID)) {
        "PlanDetailViewModel requires '$ARG_PLAN_ID' nav arg"
    }

    val plan: StateFlow<Plan?> = planRepository.observeById(planId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val planLoadState: StateFlow<PlanLoadState> = planRepository.observeById(planId)
        .map { if (it == null) PlanLoadState.MISSING else PlanLoadState.LOADED }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PlanLoadState.LOADING)

    val tasks: StateFlow<List<Task>> = taskRepository.observeByPlan(planId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * 今天本计划任务参与的时间冲突（taskId → 首个冲突）— v0.4 内联冲突标注
     * 跨 plan 检测（拿全天 completion 合并算），只保留涉及本计划的。
     * v0.4.1：数据源含昨天跨午夜尾巴 + 日期随时间翻页（之前构造时固化 LocalDate.now()）
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val todayConflicts: StateFlow<Map<String, TaskConflict>> = minuteTicker.now
        .map { it.toLocalDate() }
        .distinctUntilChanged()
        .flatMapLatest { today ->
            combine(
                taskRepository.observeByPlan(planId),
                completionRepository.observeByDateRangeInclusive(today.minusDays(1), today),
                planRepository.observeAll(),
            ) { planTasks, rangeCompletions, plans ->
                val effectivePlanIds = plans
                    .filter { it.isEffectiveOn(today) }
                    .mapTo(mutableSetOf()) { it.id }
                val todayStart = today.atStartOfDay()
                val todayCompletions = rangeCompletions.filter {
                    it.planId in effectivePlanIds &&
                        (it.scheduledDate == today || it.plannedEnd.isAfter(todayStart))
                }
                if (planTasks.isEmpty()) return@combine emptyMap<String, TaskConflict>()
                val planTaskIds = planTasks.map { it.id }.toSet()
                val result = linkedMapOf<String, TaskConflict>()
                conflictDetector(todayCompletions, today).forEach { c ->
                    if (c.taskA.taskId in planTaskIds) result.putIfAbsent(c.taskA.taskId, c)
                    if (c.taskB.taskId in planTaskIds) result.putIfAbsent(c.taskB.taskId, c)
                }
                result
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /**
     * 今天该计划各任务的实例状态（taskId → status）。
     * 【审查修复】计划详情列表原先用 `val isCompleted = false` 死常量，
     * 完成态的半透明与删除线永远不会出现。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val todayTaskStatuses: StateFlow<Map<String, TaskStatus>> = minuteTicker.now
        .map { it.toLocalDate() }
        .distinctUntilChanged()
        .flatMapLatest { today ->
            completionRepository.observeByPlanAndDate(planId, today)
                .map { list -> list.associate { it.taskId to it.status } }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val _stats = MutableStateFlow(PlanDetailStats())
    val stats: StateFlow<PlanDetailStats> = _stats.asStateFlow()

    init {
        viewModelScope.launch {
            // 每次发射时取当前日期（跨午夜后周/总统计跟着走）
            val today = LocalDate.now(clock)
            val weekStart = today.with(DayOfWeek.MONDAY)

            completionRepository.observeByPlanAndDate(planId, today).collect { todayCompletions ->
                val currentPlan = plan.value
                val todayCompleted = todayCompletions.count { it.status == TaskStatus.COMPLETED }

                var weekCompleted = todayCompleted
                var totalCompleted = todayCompleted

                if (currentPlan != null) {
                    // 【审查修复】改用聚合查询：原先每次发射都把「计划创建日 → 今天」的
                    // 全部行读进内存再 count，随时间无界增长。
                    weekCompleted = completionRepository.countCompletedByPlanAndDateRange(
                        planId, weekStart, today,
                    )
                    totalCompleted = completionRepository.countCompletedByPlanAndDateRange(
                        planId, currentPlan.startDate, today,
                    )
                }

                _stats.value = PlanDetailStats(
                    todayCompleted = todayCompleted,
                    weekCompleted = weekCompleted,
                    totalCompleted = totalCompleted,
                )
            }
        }
    }

    fun deletePlan(onDone: () -> Unit) {
        viewModelScope.launch {
            planRepository.delete(planId)
            scheduleRefresher.refresh(java.time.LocalDate.now(clock))
            onDone()
        }
    }

    /**
     * 归档 / 取消归档（v0.4）
     * 归档成功后回调 onDone（调用方一般用来返回列表页）
     */
    fun setArchived(archived: Boolean, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            val current = plan.value ?: planRepository.getById(planId) ?: return@launch
            if (archived) releaseRunningTasks()
            planRepository.update(current.copy(archived = archived))
            scheduleRefresher.refresh(java.time.LocalDate.now(clock))
            if (archived) onDone()
        }
    }

    /**
     * 归档前把该计划当天「进行中」的实例退回「待开始」。
     *
     * 【审查修复】归档后计划不再进 Today 聚合，进行中的实例会「看不见但仍占着
     * 「同时只允许一个进行中」的名额」—— 之后任何任务点开始都被守门拒绝，
     * 而计划详情页与任务编辑页都没有完成 / 跳过入口，用户无路可走。
     */
    private suspend fun releaseRunningTasks() {
        val today = java.time.LocalDate.now(clock)
        completionRepository.observeByPlanAndDate(planId, today).first()
            .filter { it.status == TaskStatus.IN_PROGRESS }
            .forEach { c ->
                completionRepository.upsert(
                    c.copy(status = TaskStatus.PENDING, actualStart = null)
                )
            }
    }

    fun deleteTask(taskId: String) {
        viewModelScope.launch {
            taskRepository.delete(taskId)
            // 【审查修复】与删除计划 / 归档对称：删任务后重排闹钟，
            // 否则已挂的 starting 闹钟会一直留到下一次任意 refresh。
            scheduleRefresher.refresh(java.time.LocalDate.now(clock))
        }
    }

    companion object {
        const val ARG_PLAN_ID = "planId"
    }

    enum class PlanLoadState { LOADING, LOADED, MISSING }
}
