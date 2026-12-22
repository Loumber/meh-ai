package com.meh.ai.assistant.presentation

import com.meh.ai.assistant.domain.AssistantEvent
import com.meh.ai.assistant.domain.ChatItem
import com.meh.ai.assistant.domain.ObservationStatus
import com.meh.ai.assistant.domain.RunPhase
import com.mehmat.assistant.agent.AgentOrchestrator
import com.mehmat.assistant.agent.AgentToolRegistry
import com.mehmat.assistant.agent.AgentToolResult
import com.mehmat.assistant.agent.FakeLlmService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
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

        viewModel.onEvent(AssistantEvent.SendPrompt("Который час?"))
        advanceUntilIdle()

        val state = viewModel.uiState.value
        val turn = state.items.filterIsInstance<ChatItem.AgentTurn>().single()
        assertEquals(RunPhase.COMPLETED, state.runPhase)
        val answer = turn.finalAnswer.orEmpty()
        assertTrue(answer.contains("Который час?"))
        assertTrue(answer.contains("2026-12-22T21:16:00+03:00"))
        assertEquals("get_current_time", turn.steps.first().action)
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

        viewModel.onEvent(AssistantEvent.SendPrompt("Который час?"))
        viewModel.onEvent(AssistantEvent.CancelRun)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(RunPhase.FAILED, state.runPhase)
        assertTrue(state.items.filterIsInstance<ChatItem.AgentTurn>().single().finalAnswer.isNullOrBlank())
    }
}

private class InstantToolRegistry : AgentToolRegistry {
    override suspend fun dispatch(
        callId: String,
        toolName: String,
        rawArguments: JsonObject,
    ): AgentToolResult {
        return AgentToolResult.Success(
            callId = callId,
            toolName = toolName,
            payload = buildJsonObject {
                put("isoDateTime", "2026-12-22T21:16:00+03:00")
                put("timeZone", "Europe/Moscow")
                put("dayOfWeek", "TUESDAY")
            },
        )
    }
}
