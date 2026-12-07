package com.wakeplan.app.domain.time

import java.time.Clock
import java.time.LocalDateTime
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.shareIn

/**
 * 每分钟心跳流 — v0.4.1
 *
 * Today / PlanList / PlanDetail 这类长存 ViewModel 需要感知"现在"（时钟、跨午夜翻日）。
 * 之前各自在 VM 里 flow{delay(60s)} 内联，无法在单测里替换——虚拟时间下
 * advanceUntilIdle 会被无限 delay 循环挂死。抽成可注入组件后测试传有限流即可。
 *
 * 【审查修复 v0.6.1】内部共享：原先是冷流，TodayViewModel 同时 collect 了两次
 * （跨午夜检测 + uiState），等于起了两个独立的 while(true){delay(60s)} 定时器。
 * 现在用 shareIn 共享同一个上游；对外类型仍是 Flow，单测的 mock 不受影响。
 */
@Singleton
class MinuteTicker @Inject constructor(
    private val clock: Clock,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val now: Flow<LocalDateTime> = flow {
        while (true) {
            emit(LocalDateTime.now(clock))
            delay(TICK_INTERVAL_MS)
        }
    }.shareIn(scope, SharingStarted.WhileSubscribed(5_000), replay = 1)

    companion object {
        const val TICK_INTERVAL_MS = 60_000L
    }
}
