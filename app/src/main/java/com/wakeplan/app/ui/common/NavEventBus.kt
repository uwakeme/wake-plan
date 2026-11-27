package com.wakeplan.app.ui.common

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * App-level navigation event bus — Phase 5.6
 *
 * 用途：跨 Activity-bound 边界的导航指令
 * - TodayWidgetProvider 点击 → MainActivity 启动 → 跳 Today tab
 * - 未来 Quick Settings Tile (5.7) 类似
 *
 * 用 StateFlow 保留一个待处理事件，导航图就绪后消费；冷启动和引导页期间不会丢失。
 */
object NavEventBus {
    sealed interface Event {
        /** 跳到 Today tab（v0.2 widget + 5.7 Tile 都走这个） */
        data object NavToToday : Event

        /** 跳到专注页（v0.6：专注通知点击回来） */
        data class NavToFocus(val completionId: String) : Event
    }

    private val _event = MutableStateFlow<Event?>(null)
    val events: StateFlow<Event?> = _event.asStateFlow()

    fun emit(event: Event) {
        _event.value = event
    }

    fun consume(event: Event) {
        _event.compareAndSet(event, null)
    }
}
