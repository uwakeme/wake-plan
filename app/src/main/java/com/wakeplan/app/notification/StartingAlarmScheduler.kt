package com.wakeplan.app.notification

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.getSystemService
import com.wakeplan.app.domain.usecase.SchedulePlan
import com.wakeplan.app.domain.usecase.StartingTrigger
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 任务 starting alarm 调度 — Phase 3.2
 *
 * 调 AlarmManager.setExactAndAllowWhileIdle（精确闹钟，绕过 Doze）
 * Android 12+ 需要 SCHEDULE_EXACT_ALARM 权限，调用方应先用 [NotificationPermissionChecker.canScheduleExactAlarms] 检查
 *
 * trigger 走 Intent action ACTION_TASK_STARTING（StartingAlarmReceiver 接收）
 */
@Singleton
class StartingAlarmScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val registry: StartingAlarmRegistry,
) {
    private val alarmManager: AlarmManager? = context.getSystemService()

    /**
     * 【审查修复 v0.6.1】调度是「快照 → 全量取消 → replaceAll → 逐条注册」四步，
     * 跨步不是原子的；而 refresh 有多个并发入口（进屏 / 打卡 / 撤销 / 导入 / 开机），
     * 交错执行会留下「AlarmManager 里有、注册表里没有」的孤儿闹钟 ——
     * 注册表是唯一取消依据，之后再也清不掉。整个复合操作加锁。
     */
    private val lock = Any()

    /**
     * 调度所有 starting trigger
     * 先全量取消本进程挂过的闹钟再挂新的——偏好关闭 / 计划变化后旧闹钟不会残留
     */
    fun scheduleAll(plan: SchedulePlan) = synchronized(lock) {
        val mgr = alarmManager ?: return@synchronized
        // 先反注册本进程此前挂过的闹钟（偏好关闭 / 计划变化后旧闹钟不残留），
        // 再整批登记新的 requestCode——一次落盘，避免每条 trigger 一次同步写。
        // 顺序上先写注册表再挂闹钟：进程若中途退出，注册表仍覆盖已挂的闹钟，
        // 不会留下"有闹钟但没登记"的孤儿。
        registry.snapshot().forEach { cancelPendingIntent(it) }
        registry.replaceAll(plan.startingTriggers.map { requestCodeFor(it.completionId) }.toSet())
        plan.startingTriggers.forEach { trigger ->
            val pi = buildPendingIntent(trigger)
            val triggerAtMillis = trigger.triggerAt
                .atZone(java.time.ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    if (mgr.canScheduleExactAlarms()) {
                        mgr.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
                    } else {
                        // 用户没授权精确闹钟，降级到 inexact（保底）
                        mgr.set(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
                    }
                } else {
                    mgr.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
                }
            } catch (e: SecurityException) {
                // Android 12+ 偶尔 throw（用户授权 race condition）— 降级
                mgr.set(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            }
        }
    }

    /** 取消某个 completion 的 starting alarm（用户点了"开始" / "跳过" / 任务已 COMPLETED） */
    fun cancelStartingAlarm(completionId: String) = synchronized(lock) {
        cancelPendingIntent(requestCodeFor(completionId))
        registry.remove(requestCodeFor(completionId))
    }

    /**
     * 全量取消（重新 schedule / 用户关闭 starting 偏好时调用）。
     * v0.4.1 实装：之前是空实现，关闭提醒开关后已挂闹钟照响。
     * 进程重启后从持久化注册表读取 requestCode，仍能精确反注册。
     */
    fun cancelAllStartingAlarms() = synchronized(lock) {
        registry.snapshot().forEach { cancelPendingIntent(it) }
        registry.clear()
    }

    /** 按 requestCode 取消闹钟——extras 不参与 Intent 匹配，action+component 相同即可 */
    private fun cancelPendingIntent(requestCode: Int) {
        val mgr = alarmManager ?: return
        val intent = Intent(context, StartingAlarmReceiver::class.java).apply {
            action = ACTION_TASK_STARTING
        }
        val pi = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )
        if (pi != null) mgr.cancel(pi)
    }

    private fun buildPendingIntent(trigger: StartingTrigger): PendingIntent {
        val intent = Intent(context, StartingAlarmReceiver::class.java).apply {
            action = ACTION_TASK_STARTING
            putExtra(EXTRA_COMPLETION_ID, trigger.completionId)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCodeFor(trigger.completionId),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val ACTION_TASK_STARTING = "com.wakeplan.app.ACTION_TASK_STARTING"
        const val EXTRA_COMPLETION_ID = "extra_completion_id"
        private const val REQUEST_CODE_BASE = 2000

        /**
         * completionId → requestCode。
         *
         * `hashCode()` 返回 Int，取值域含负数；负 requestCode 在部分 ROM 上行为不一致，
         * 这里用 `and 0x7FFFFFFF` 压到非负区间（碰撞概率本就存在且已被接受）。
         */
        fun requestCodeFor(completionId: String): Int =
            (REQUEST_CODE_BASE + completionId.hashCode()) and 0x7FFFFFFF
    }
}
