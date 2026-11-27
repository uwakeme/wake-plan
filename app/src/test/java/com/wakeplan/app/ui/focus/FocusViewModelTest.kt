package com.wakeplan.app.ui.focus

import androidx.lifecycle.SavedStateHandle
import com.wakeplan.app.data.prefs.UserPreferences
import com.wakeplan.app.domain.model.RepeatRule
import com.wakeplan.app.domain.model.Task
import com.wakeplan.app.domain.model.TaskCompletion
import com.wakeplan.app.domain.repository.TaskCompletionRepository
import com.wakeplan.app.domain.repository.TaskRepository
import com.wakeplan.app.focus.FocusTimerController
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FocusViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val completionRepository: TaskCompletionRepository = mockk(relaxed = true)
    private val taskRepository: TaskRepository = mockk(relaxed = true)
    private val preferences: UserPreferences = mockk(relaxed = true)
    private val controller: FocusTimerController = mockk(relaxed = true)
    private val date = LocalDate.of(2026, 11, 27)

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        every { controller.state } returns MutableStateFlow(null)
        every { preferences.focusMinutes } returns flowOf(25)
        every { preferences.focusShortBreakMinutes } returns flowOf(5)
        every { preferences.focusLongBreakMinutes } returns flowOf(15)
        every { preferences.focusAutoStartNext } returns flowOf(false)
    }

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `目标已加载但不存在时不再停留在加载态`() = runTest(dispatcher) {
        coEvery { completionRepository.getById("missing") } returns null

        val viewModel = viewModel("missing")
        assertFalse(viewModel.loaded.value)
        advanceUntilIdle()

        assertTrue(viewModel.loaded.value)
        assertNull(viewModel.target.value)
    }

    @Test
    fun `有效目标加载后填充专注页数据`() = runTest(dispatcher) {
        val completion = TaskCompletion(
            id = "c1", taskId = "t1", planId = "p1", scheduledDate = date,
            plannedStart = LocalDateTime.of(2026, 11, 27, 9, 0),
            plannedEnd = LocalDateTime.of(2026, 11, 27, 9, 30),
        )
        val task = Task(
            id = "t1", planId = "p1", title = "写作", startMinutes = 540, endMinutes = 570,
            repeatRule = RepeatRule.DAILY, orderInPlan = 0,
        )
        coEvery { completionRepository.getById("c1") } returns completion
        coEvery { taskRepository.getById("t1") } returns task

        val viewModel = viewModel("c1")
        advanceUntilIdle()

        assertTrue(viewModel.loaded.value)
        assertNotNull(viewModel.target.value)
        assertEquals(completion, viewModel.target.value?.completion)
        assertEquals(task, viewModel.target.value?.task)
    }

    private fun viewModel(completionId: String) = FocusViewModel(
        savedStateHandle = SavedStateHandle(mapOf(FocusViewModel.ARG_COMPLETION_ID to completionId)),
        taskCompletionRepository = completionRepository,
        taskRepository = taskRepository,
        focusTimerController = controller,
        preferences = preferences,
    )
}
