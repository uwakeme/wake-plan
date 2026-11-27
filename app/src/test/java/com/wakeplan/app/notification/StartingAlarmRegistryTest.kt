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
    fun `并发整批替换不会写出混合状态`() {
        val store = FakePrefs()
        val registry = StartingAlarmRegistry(store.context())
        val start = CountDownLatch(1)

        val workers = (0 until 10).map { i ->
            thread {
                start.await()
                registry.replaceAll((0..i).map { 2000 + it }.toSet())
            }
        }
        start.countDown()
        workers.forEach { it.join() }

        // 最终状态必须是某一次整批写入的完整结果，不能是两次写拼起来的
        val written = (0 until 10).map { i -> (0..i).map { 2000 + it }.toSet() }
        assertTrue(
            registry.snapshot() in written,
            "并发整批替换后应等于其中某一批，实际 " + registry.snapshot(),
        )
    }

    @Test
    fun `注册记录可跨实例读取并逐项清除`() {
        val store = FakePrefs()
        StartingAlarmRegistry(store.context()).replaceAll(setOf(2001, 2002))
        val restored = StartingAlarmRegistry(store.context())

        assertEquals(setOf(2001, 2002), restored.snapshot())
        restored.remove(2001)
        assertEquals(setOf(2002), restored.snapshot())
        restored.clear()
        assertTrue(restored.snapshot().isEmpty())
    }

    @Test
    fun `整批替换只落盘一次`() {
        val store = FakePrefs()
        val registry = StartingAlarmRegistry(store.context())

        registry.replaceAll(setOf(2001, 2002, 2003))

        assertEquals(setOf(2001, 2002, 2003), registry.snapshot())
        assertEquals(1, store.commits, "整批替换只应落盘一次，而不是每条一次")
    }

    /** 迷你 SharedPreferences 替身：把写集合存内存，记 commit 次数 */
    private class FakePrefs {
        var stored: Set<String>? = null
        var commits = 0

        val preferences: SharedPreferences = mockk(relaxed = true)
        private val editor: SharedPreferences.Editor = mockk(relaxed = true)

        init {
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
            every { editor.commit() } answers {
                commits++
                true
            }
        }

        fun context(): Context = mockk<Context>().also {
            every { it.getSharedPreferences(any(), any()) } returns preferences
        }
    }
}
