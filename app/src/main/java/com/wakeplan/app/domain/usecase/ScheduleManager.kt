package com.wakeplan.app.domain.usecase

import com.wakeplan.app.domain.model.Task
import com.wakeplan.app.domain.model.TaskCompletion
import com.wakeplan.app.domain.model.TaskStatus
import java.time.LocalDateTime
import javax.inject.Inject

/**
 * 调度计划 — ScheduleManager 输出，StartingAlarmScheduler / OverdueWorkScheduler 消费
 *
 * 注意：v0.1 overdue 简化处理：OverdueCheckWorker 自己查 plannedEnd < now 的 completion，
 * 不依赖 SchedulePlan.overdueIds。overdueIds 留作 v0.2 精细化（指定 completion 提醒）
 */
data class SchedulePlan(
    /** 待调度 starting alarm 的 (completionId, triggerAt) 列表（triggerAt 已是绝对 LocalDateTime） */
    val startingTriggers: List<StartingTrigger>,
)

data class StartingTrigger(
    val completionId: String,
    val triggerAt: LocalDateTime,
)

/**
 * 调度计算 — Phase 3.2 核心 UseCase
 *
 * 输入：当日所有 completion + 任务定义 + 当前时间 + lead minutes
 * 输出：SchedulePlan
 *
 * 规则：
 * - 只调度 status=PENDING 的 completion（IN_PROGRESS/COMPLETED/SKIPPED 不再调度）
 * - triggerAt = plannedStart - leadMinutes
 * - plannedStart 已经过去的历史任务不补发，避免撤销历史操作时立即弹出 starting 通知
 * - triggerAt 已过但任务尚未开始时仍立即调度，保留提前量边界行为
 * - 如果 triggerAt > now + 48h — 跳过（后天再 schedule）
 *
 * 【审查修复 v0.6.1】支持跨日 schedule：ScheduleRefresher 会预建明天实例，
 * 明天的触发点现在就挂上 AlarmManager（不再依赖「用户第二天打开 App」）
 */
class ScheduleManager @Inject constructor() {

    operator fun invoke(
        completions: List<TaskCompletion>,
        tasks: List<Task>,
        now: LocalDateTime,
        leadMinutes: Int,
        startingEnabled: Boolean = true,
    ): SchedulePlan {
        if (!startingEnabled) return SchedulePlan(emptyList())
        val taskById = tasks.associateBy { it.id }

        val triggers = completions
            .asSequence()
            .filter { it.status == TaskStatus.PENDING }
            .mapNotNull { c ->
                val task = taskById[c.taskId] ?: return@mapNotNull null
                if (c.plannedStart.isBefore(now)) return@mapNotNull null
                // 段当前日期 plannedStart - lead
                val triggerAt = c.plannedStart.minusMinutes(leadMinutes.toLong())
                // 调度窗口：今天 + 明天的实例都会预建预挂（ScheduleRefresher），
                // 所以窗口放宽到 48h —— 超过的部分（后天）明天再排。
                if (triggerAt.isAfter(now.plusHours(48))) return@mapNotNull null
                StartingTrigger(c.id, triggerAt)
            }
            .sortedBy { it.triggerAt }
            .toList()
        return SchedulePlan(triggers)
    }
}
