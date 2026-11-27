package com.wakeplan.app.notification

import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StartingAlarmRegistryTest {

    @Test
    fun `并发登记不会丢失 requestCode`() {
        var stored: Set<String>? = null
        val preferences = mockk<SharedPreferences>()
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        val context = mockk<Context>()
        every { context.getSharedPreferences(any(), any()) } returns preferences
        every { preferences.getStringSet(any(), any()) } answers { stored }
        every { preferences.edit() } returns editor
        every { editor.putStringSet(any(), any()) } answers {
            stored = secondArg()
            editor
        }
        every { editor.commit() } returns true
        val registry = StartingAlarmRegistry(context)
        val start = CountDownLatch(1)

        val workers = (2001..2010).map { code ->
            thread {
                start.await()
                registry.add(code)
            }
        }
        start.countDown()
        workers.forEach { it.join() }

        assertEquals((2001..2010).toSet(), registry.snapshot())
    }

    @Test
    fun `注册记录可跨实例读取并逐项清除`() {
        var stored: Set<String>? = null
        val preferences = mockk<SharedPreferences>()
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        val context = mockk<Context>()
        every { context.getSharedPreferences(any(), any()) } returns preferences
        every { preferences.getStringSet(any(), any()) } answers { stored }
        every { preferences.edit() } returns editor
        every { editor.putStringSet(any(), any()) } answers {
            stored = secondArg()
            editor
        }
        every { editor.remove(any()) } answers {
            stored = null
            editor
        }
        every { editor.commit() } returns true

        StartingAlarmRegistry(context).add(2001)
        StartingAlarmRegistry(context).add(2002)
        val restored = StartingAlarmRegistry(context)

        assertEquals(setOf(2001, 2002), restored.snapshot())
        restored.remove(2001)
        assertEquals(setOf(2002), restored.snapshot())
        restored.clear()
        assertTrue(restored.snapshot().isEmpty())
    }

    @Test
    fun `整批替换只落盘一次`() {
        var commits = 0
        var stored: Set<String>? = null
        val preferences = mockk<SharedPreferences>()
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        val context = mockk<Context>()
        every { context.getSharedPreferences(any(), any()) } returns preferences
        every { preferences.getStringSet(any(), any()) } answers { stored }
        every { preferences.edit() } returns editor
        every { editor.putStringSet(any(), any()) } answers {
            stored = secondArg()
            editor
        }
        every { editor.commit() } answers {
            commits++
            true
        }
        val registry = StartingAlarmRegistry(context)

        registry.replaceAll(setOf(2001, 2002, 2003))

        assertEquals(setOf(2001, 2002, 2003), registry.snapshot())
        assertEquals(1, commits, "整批替换只应落盘一次，而不是每条一次")
    }
}
