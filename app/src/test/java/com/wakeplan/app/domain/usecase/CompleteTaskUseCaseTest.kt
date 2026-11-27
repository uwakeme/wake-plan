package com.wakeplan.app.domain.usecase

import com.wakeplan.app.domain.model.RepeatRule
import com.wakeplan.app.domain.model.Task
import com.wakeplan.app.domain.model.TaskCompletion
import com.wakeplan.app.domain.model.TaskStatus
import com.wakeplan.app.domain.repository.TaskCompletionRepository
import com.wakeplan.app.domain.repository.TaskRepository
import com.wakeplan.app.notification.CompletionNotifier
import com.wakeplan.app.notification.ScheduleRefresher
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

/**
 * CompleteTaskUseCase — 打卡后的链式延期落库与闹钟重排
 *
 * 锁定的口径：starting alarm 注册表是全局的，按历史日期刷新会连带取消今天的闹钟；
 * 链式延期落库后统一按「今天」重排（与 TodayViewModel.undo 同一口径）。
 */
@DisplayName("CompleteTaskUseCase")
class CompleteTaskUseCaseTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val today: LocalDate = LocalDate.of(2026, 11, 27)
    private val yesterday: LocalDate = today.minusDays(1)
    private val clock: Clock = Clock.fixed(today.atTime(0, 45).atZone(zone).toInstant(), zone)

    private val taskCompletionRepository: TaskCompletionRepository = mockk()
    private val taskRepository: TaskRepository = mockk()
    private val scheduleRefresher: ScheduleRefresher = mockk(relaxed = true)
    private val completionNotifier: CompletionNotifier = mockk(relaxed = true)

    @Test
    fun `完成跨午夜任务后按今天重排闹钟而不是历史日期`() = runTest {
        // 昨天排期、跨午夜到今天的任务：Today 会把它带进今天的列表并允许打卡
        val running = completion(
            id = "c-1",
            taskId = "t-1",
            scheduledDate = yesterday,
            plannedStart = yesterday.atTime(23, 30),
            plannedEnd = today.atTime(0, 30),
            actualStart = yesterday.atTime(23, 30),
            status = TaskStatus.IN_PROGRESS,
        )
        val downstream = completion(
            id = "c-2",
            taskId = "t-2",
            scheduledDate = yesterday,
            plannedStart = yesterday.atTime(23, 45),
            plannedEnd = today.atTime(0, 15),
            status = TaskStatus.PENDING,
        )
        coEvery { taskCompletionRepository.getById("c-1") } returns running
        coEvery { taskCompletionRepository.observeByDate(yesterday) } returns flowOf(listOf(running, downstream))
        coEvery { taskCompletionRepository.upsert(any()) } returns Unit
        coEvery { taskRepository.observeAll() } returns flowOf(listOf(task("t-1"), task("t-2")))
        coEvery { taskRepository.getById("t-1") } returns task("t-1")

        val result = useCase()("c-1")

        assertNotNull(result)
        // 链式延期确实落库了（否则本用例不会走到 refresh）
        coVerify(atLeast = 1) { taskCompletionRepository.upsert(any()) }
        coVerify(exactly = 1) { scheduleRefresher.refresh(today) }
        coVerify(exactly = 0) { scheduleRefresher.refresh(yesterday) }
    }

    @Test
    fun `当天任务完成同样按今天重排`() = runTest {
        val running = completion(
            id = "c-1",
            taskId = "t-1",
            scheduledDate = today,
            plannedStart = today.atTime(9, 0),
            plannedEnd = today.atTime(9, 30),
            actualStart = today.atTime(9, 0),
            status = TaskStatus.IN_PROGRESS,
        )
        val downstream = completion(
            id = "c-2",
            taskId = "t-2",
            scheduledDate = today,
            plannedStart = today.atTime(9, 15),
            plannedEnd = today.atTime(9, 45),
            status = TaskStatus.PENDING,
        )
        coEvery { taskCompletionRepository.getById("c-1") } returns running
        coEvery { taskCompletionRepository.observeByDate(today) } returns flowOf(listOf(running, downstream))
        coEvery { taskCompletionRepository.upsert(any()) } returns Unit
        coEvery { taskRepository.observeAll() } returns flowOf(listOf(task("t-1"), task("t-2")))
        coEvery { taskRepository.getById("t-1") } returns task("t-1")

        useCase()("c-1")

        coVerify(exactly = 1) { scheduleRefresher.refresh(today) }
    }

    private fun useCase() = CompleteTaskUseCase(
        taskCompletionRepository = taskCompletionRepository,
        taskRepository = taskRepository,
        cascadeDelayCalculator = CascadeDelayCalculator(),
        scheduleRefresher = scheduleRefresher,
        completionNotifier = completionNotifier,
        clock = clock,
    )

    private fun completion(
        id: String,
        taskId: String,
        scheduledDate: LocalDate,
        plannedStart: LocalDateTime,
        plannedEnd: LocalDateTime,
        actualStart: LocalDateTime? = null,
        status: TaskStatus,
    ) = TaskCompletion(
        id = id,
        taskId = taskId,
        planId = "plan-1",
        scheduledDate = scheduledDate,
        plannedStart = plannedStart,
        plannedEnd = plannedEnd,
        actualStart = actualStart,
        status = status,
    )

    private fun task(id: String) = Task(
        id = id,
        planId = "plan-1",
        title = "任务-$id",
        startMinutes = 0,
        endMinutes = 30,
        repeatRule = RepeatRule.DAILY,
        orderInPlan = 0,
    )
}
