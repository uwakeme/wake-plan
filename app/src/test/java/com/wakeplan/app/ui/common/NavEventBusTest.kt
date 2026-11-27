package com.wakeplan.app.ui.common

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class NavEventBusTest {

    @AfterEach
    fun tearDown() {
        NavEventBus.events.value?.let(NavEventBus::consume)
    }

    @Test
    fun `导航图就绪前发出的事件仍可被读取`() {
        val event = NavEventBus.Event.NavToToday

        NavEventBus.emit(event)

        assertEquals(event, NavEventBus.events.value)
        NavEventBus.consume(event)
        assertNull(NavEventBus.events.value)
    }

    @Test
    fun `消费旧事件不会清掉更新的导航指令`() {
        val old = NavEventBus.Event.NavToToday
        val latest = NavEventBus.Event.NavToFocus("comp-1")
        NavEventBus.emit(old)
        NavEventBus.emit(latest)

        NavEventBus.consume(old)

        assertEquals(latest, NavEventBus.events.value)
    }
}
