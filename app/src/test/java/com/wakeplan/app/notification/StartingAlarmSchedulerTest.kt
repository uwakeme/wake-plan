package com.wakeplan.app.notification

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.wakeplan.app.domain.usecase.SchedulePlan
import com.wakeplan.app.domain.usecase.StartingTrigger
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import java.time.LocalDateTime
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

/**
 * StartingAlarmScheduler.scheduleAll — 闹钟挂载与注册表落盘
 *
 * 锁定的口径：整批重排只写一次注册表（逐条 add() 会把 N 条 trigger 变成 N 次主线程磁盘写）。
 */
@DisplayName("StartingAlarmScheduler 批量调度")
class StartingAlarmSchedulerTest {

    private val context: Context = mockk(relaxed = true)
    private val alarmManager: AlarmManager = mockk(relaxed = true)
    private val registry: StartingAlarmRegistry = mockk(relaxed = true)

    @BeforeEach
    fun setUp() {
        mockkConstructor(Intent::class)
        every { anyConstructed<Intent>().setAction(any()) } answers { self as Intent }
        every { anyConstructed<Intent>().putExtra(any<String>(), any<String>()) } answers { self as Intent }
        mockkStatic(PendingIntent::class)
        every { PendingIntent.getBroadcast(any(), any(), any(), any()) } returns mockk(relaxed = true)
        // ContextCompat.getSystemService 在单测里 SDK_INT=0，会走按类名取服务的旧分支，
        // 所以 Class 与 String 两个重载都要打桩。
        every { context.getSystemService(AlarmManager::class.java) } returns alarmManager
        every { context.getSystemService(any<String>()) } returns alarmManager
    }

    @AfterEach
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `整批调度只写一次注册表且登记全部 requestCode`() {
        val triggerAt = LocalDateTime.of(2026, 11, 27, 9, 0)
        val plan = SchedulePlan(
            startingTriggers = listOf(
                StartingTrigger("comp-1", triggerAt),
                StartingTrigger("comp-2", triggerAt),
                StartingTrigger("comp-3", triggerAt),
            ),
        )

        scheduler().scheduleAll(plan)

        verify(exactly = 1) {
            registry.replaceAll(
                setOf(
                    StartingAlarmScheduler.requestCodeFor("comp-1"),
                    StartingAlarmScheduler.requestCodeFor("comp-2"),
                    StartingAlarmScheduler.requestCodeFor("comp-3"),
                ),
            )
        }
        verify(exactly = 0) { registry.add(any()) }
    }

    @Test
    fun `每条 trigger 都挂上闹钟`() {
        val triggerAt = LocalDateTime.of(2026, 11, 27, 9, 0)
        val plan = SchedulePlan(
            startingTriggers = listOf(
                StartingTrigger("comp-1", triggerAt),
                StartingTrigger("comp-2", triggerAt),
            ),
        )

        scheduler().scheduleAll(plan)

        verify(exactly = 2) { alarmManager.setExactAndAllowWhileIdle(any(), any(), any()) }
    }

    @Test
    fun `空计划会清空注册表`() {
        scheduler().scheduleAll(SchedulePlan(emptyList()))

        verify(exactly = 1) { registry.replaceAll(emptySet()) }
    }

    private fun scheduler() = StartingAlarmScheduler(context = context, registry = registry)
}
