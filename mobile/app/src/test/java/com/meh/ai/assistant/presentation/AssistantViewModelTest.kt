package com.meh.ai.assistant.presentation

import com.meh.ai.assistant.domain.AssistantEvent
import com.meh.ai.assistant.domain.ChatItem
import com.meh.ai.assistant.domain.ObservationStatus
import com.meh.ai.assistant.domain.RunPhase
import com.mehmat.assistant.agent.AgentOrchestrator
import com.mehmat.assistant.agent.AgentToolRegistry
import com.mehmat.assistant.agent.FakeLlmService
import com.mehmat.assistant.agent.ToolResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonElement
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24])
class AssistantViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun sendPromptRunsReactLoopAndShowsAnswer() = runTest(dispatcher) {
        val viewModel = AssistantViewModel(
            reactLoop = AgentOrchestrator(
                llmService = FakeLlmService(),
                toolRegistry = InstantToolRegistry(),
            ),
        )

        viewModel.onEvent(AssistantEvent.SendPrompt("Сколько заряда?"))
        advanceUntilIdle()

        val state = viewModel.uiState.value
        val turn = state.items.filterIsInstance<ChatItem.AgentTurn>().single()
        assertEquals(RunPhase.COMPLETED, state.runPhase)
        val answer = turn.finalAnswer.orEmpty()
        assertTrue(answer.contains("Сколько заряда?"))
        assertTrue(answer.contains("85%"))
        assertEquals("get_battery", turn.steps.first().action)
        assertEquals(ObservationStatus.Success, turn.steps.first().observationStatus)
    }

    @Test
    fun cancelRunStopsTheLoop() = runTest(dispatcher) {
        val viewModel = AssistantViewModel(
            reactLoop = AgentOrchestrator(
                llmService = FakeLlmService(),
                toolRegistry = InstantToolRegistry(),
            ),
        )

        viewModel.onEvent(AssistantEvent.SendPrompt("Сколько заряда?"))
        viewModel.onEvent(AssistantEvent.CancelRun)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(RunPhase.FAILED, state.runPhase)
        assertTrue(state.items.filterIsInstance<ChatItem.AgentTurn>().single().finalAnswer.isNullOrBlank())
    }
}

private class InstantToolRegistry : AgentToolRegistry {
    override suspend fun execute(action: String?, actionInput: JsonElement?): ToolResult {
        return ToolResult(status = "SUCCESS", output = "85%")
    }
}
