package com.wakeplan.app.data.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.wakeplan.app.focus.FocusConfig
import com.wakeplan.app.focus.FocusPhase
import com.wakeplan.app.focus.FocusState
import java.io.File
import java.nio.file.Files
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class FocusStateStoreTest {

    private lateinit var tempDir: File
    private lateinit var scope: CoroutineScope
    private lateinit var store: FocusStateStore

    @BeforeEach
    fun setUp() {
        tempDir = Files.createTempDirectory("wp_focus_state_").toFile()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { File(tempDir, "focus.preferences_pb") },
        )
        store = FocusStateStore(dataStore)
    }

    @AfterEach
    fun tearDown() {
        scope.cancel()
        tempDir.deleteRecursively()
    }

    @Test
    fun `专注状态写入后可完整读回`() = runTest {
        val state = FocusState(
            completionId = "comp-1",
            taskId = "task-1",
            planId = "plan-1",
            taskTitle = "写回归测试",
            phase = FocusPhase.SHORT_BREAK,
            phaseEndsAt = Instant.parse("2026-11-27T12:05:00Z"),
            currentRoundStartedAt = Instant.parse("2026-11-27T11:40:00Z"),
            completedFocusRounds = 1,
            running = false,
            config = FocusConfig(focusMinutes = 45, shortBreakMinutes = 10, autoStartNext = true),
        )

        store.save(state)

        assertEquals(state, store.read())
    }

    @Test
    fun `过期快照不能覆盖或清除新场次`() = runTest {
        val old = FocusState(
            completionId = "comp-1",
            taskId = "task-1",
            planId = "plan-1",
            taskTitle = "写作",
            phase = FocusPhase.FOCUS,
            phaseEndsAt = Instant.parse("2026-11-27T12:25:00Z"),
            currentRoundStartedAt = Instant.parse("2026-11-27T12:00:00Z"),
            completedFocusRounds = 0,
            running = true,
            config = FocusConfig(),
        )
        val current = old.copy(
            phase = FocusPhase.SHORT_BREAK,
            phaseEndsAt = Instant.parse("2026-11-27T12:30:00Z"),
            running = false,
        )
        store.save(old)

        store.saveIfUnchanged(old, current)
        store.saveIfUnchanged(old, old.copy(taskTitle = "过期写入"))
        store.clearIfMatches(old)

        assertEquals(current, store.read())
        store.clearIfMatches(current)
        assertNull(store.read())
    }

    @Test
    fun `只清除匹配的专注场次`() = runTest {
        val state = FocusState(
            completionId = "comp-1",
            taskId = "task-1",
            planId = "plan-1",
            taskTitle = "写回归测试",
            phase = FocusPhase.FOCUS,
            phaseEndsAt = Instant.parse("2026-11-27T12:25:00Z"),
            currentRoundStartedAt = Instant.parse("2026-11-27T12:00:00Z"),
            completedFocusRounds = 0,
            running = true,
            config = FocusConfig(),
        )
        store.save(state)

        store.clearIfMatches(state.copy(completionId = "comp-other"))
        assertEquals(state, store.read())

        store.clearIfMatches(state)
        assertNull(store.read())
    }
}
