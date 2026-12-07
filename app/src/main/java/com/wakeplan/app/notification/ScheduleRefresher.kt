package com.wakeplan.app.notification

import androidx.room.withTransaction
import com.wakeplan.app.data.db.WakePlanDatabase
import com.wakeplan.app.data.prefs.UserPreferences
import com.wakeplan.app.domain.repository.PlanRepository
import com.wakeplan.app.domain.repository.TaskCompletionRepository
import com.wakeplan.app.domain.repository.TaskRepository
import com.wakeplan.app.domain.usecase.ScheduleManager
import com.wakeplan.app.domain.usecase.TaskCompletionInstantiator
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * 当天调度刷新 — v0.4 从 TodayViewModel.ensureTodayCompletions 抽出，v0.4.1 收敛职责
 *
 * 只做两件事（事务内补实例 + 重排闹钟）：
 * 1. 给当天缺 PENDING 实例的任务补建（insertIfAbsent，不覆盖已有行）
 * 2. 按当前偏好重排 starting 闹钟（scheduleAll 内部先全量取消再挂）
 *
 * 「任务定义变更后的窗口同步」不在这里做（v0.4 的时长漂移同步已移到
 * TaskRepositoryImpl.update）——刷新可能由链式延期落库触发，若每次都把窗口
 * 重置回任务定义，会把持久化的延期结果抹掉。
 *
 * 入口：
 * - TodayViewModel：打开 App / 跨天翻日 / 完成任务后
 * - BootReceiver：系统重启 / 时间或时区变更 / App 更新后
 * - SettingsViewModel：通知偏好（lead / 开关）变更后
 */
@Singleton
class ScheduleRefresher @Inject constructor(
    private val db: WakePlanDatabase,
    private val planRepository: PlanRepository,
    private val taskRepository: TaskRepository,
    private val taskCompletionRepository: TaskCompletionRepository,
    private val taskCompletionInstantiator: TaskCompletionInstantiator,
    private val scheduleManager: ScheduleManager,
    private val startingAlarmScheduler: StartingAlarmScheduler,
    private val userPreferences: UserPreferences,
    private val clock: Clock,
    @com.wakeplan.app.di.IoDispatcher private val ioDispatcher: kotlinx.coroutines.CoroutineDispatcher,
) {

    /**
     * 刷新 [date]（一般是今天）的 completion 与 starting 闹钟
     */
    suspend fun refresh(date: LocalDate = LocalDate.now(clock)) = withContext(ioDispatcher) {
        // 【审查修复】必须同时铺「明天」的实例并预挂明天的闹钟：
        // 进程被杀过夜时没有分钟 tick、也没人打开 App，
        // 明天那天的 completion 行压根不存在 —— 到点不会有任何提醒。
        val buildDates = listOf(date, date.plusDays(1))

        // 【审查修复】plans / tasks 只读一次：原先事务内外各读一遍全表，
        // 事务只改 completions，不会让这份快照过期。
        val plans = planRepository.observeAll().first()
        val tasks = taskRepository.observeAll().first()

        // 事务内补实例：BootReceiver 与 TodayViewModel 并发 refresh 时
        // 不会对同一 (task_id, scheduled_date) 双插换 id（换 id 会让已挂闹钟失效）
        db.withTransaction {
            buildDates.forEach { day ->
                val existingTaskIds = taskCompletionRepository.observeByDate(day).first()
                    .map { it.taskId }.toSet()
                plans.filter { it.isEffectiveOn(day) }.forEach { plan ->
                    taskCompletionInstantiator(
                        plan = plan,
                        tasks = tasks.filter { it.planId == plan.id },
                        date = day,
                    )
                        .filter { it.taskId !in existingTaskIds }
                        .forEach { taskCompletionRepository.insertIfAbsent(it) }
                }
            }
        }

        val now = LocalDateTime.now(clock)
        val leadMinutes = userPreferences.taskStartingLeadMinutes.first()
        val startingEnabled = userPreferences.taskStartingEnabled.first()
        // 调度范围覆盖今天 + 明天（明天的触发点现在就挂上）
        val completionsToSchedule = buildDates.flatMap { day ->
            val effectivePlanIds = plans.filter { it.isEffectiveOn(day) }.map { it.id }.toSet()
            taskCompletionRepository.observeByDate(day).first()
                .filter { it.planId in effectivePlanIds }
        }
        val plan = scheduleManager(
            completions = completionsToSchedule,
            tasks = tasks,
            now = now,
            leadMinutes = leadMinutes,
            startingEnabled = startingEnabled,
        )
        startingAlarmScheduler.scheduleAll(plan)
    }
}
