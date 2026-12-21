package com.meh.ai.assistant.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantReducerTest {
    private val reducer = AssistantReducer()

    @Test
    fun applyStepWritesTraceWhileInferring() {
        val started = reducer.reduce(AssistantUiState(), AssistantEvent.SendPrompt("Сколько заряда?"))
        val pending = reducer.reduce(
            started,
            AssistantEvent.ApplyStep(
                ReActStep(
                    index = 1,
                    thought = "Узнаю заряд.",
                    action = "get_battery",
                    actionInput = "{}",
                    observation = null,
                    observationStatus = ObservationStatus.Pending,
                    requiresApproval = false,
                ),
            ),
        )
        val observed = reducer.reduce(
            pending,
            AssistantEvent.ApplyStep(
                ReActStep(
                    index = 1,
                    thought = "Узнаю заряд.",
                    action = "get_battery",
                    actionInput = "{}",
                    observation = """{"status":"SUCCESS","data":"85%"}""",
                    observationStatus = ObservationStatus.Success,
                    requiresApproval = false,
                ),
            ),
        )

        val turn = observed.items.filterIsInstance<ChatItem.AgentTurn>().single()
        assertEquals(RunPhase.INFERRING, observed.runPhase)
        assertEquals(1, turn.steps.size)
        assertEquals(ObservationStatus.Success, turn.steps.single().observationStatus)
        assertTrue(turn.traceExpanded)
    }

    @Test
    fun finishRunShowsAnswerAndCollapsesTrace() {
        val started = reducer.reduce(AssistantUiState(), AssistantEvent.SendPrompt("Сколько заряда?"))
        val finished = reducer.reduce(started, AssistantEvent.FinishRun("Заряд 85%."))
        val turn = finished.items.filterIsInstance<ChatItem.AgentTurn>().single()

        assertEquals(RunPhase.COMPLETED, finished.runPhase)
        assertEquals("Заряд 85%.", turn.finalAnswer)
        assertFalse(turn.traceExpanded)
    }

    @Test
    fun failRunKeepsTraceAndShowsBanner() {
        val started = reducer.reduce(AssistantUiState(), AssistantEvent.SendPrompt("Сколько заряда?"))
        val failed = reducer.reduce(started, AssistantEvent.FailRun("Модель вернула невалидный JSON"))
        val turn = failed.items.filterIsInstance<ChatItem.AgentTurn>().single()

        assertEquals(RunPhase.FAILED, failed.runPhase)
        assertEquals(AssistantBanner.RunFailed, failed.banner)
        assertEquals("Модель вернула невалидный JSON", turn.steps.single().observation)
        assertEquals(ObservationStatus.Error, turn.steps.single().observationStatus)
        assertTrue(turn.traceExpanded)
        assertNull(turn.finalAnswer)
    }

    @Test
    fun backgroundSessionReceivesFinishedAnswer() {
        val started = reducer.reduce(AssistantUiState(), AssistantEvent.SendPrompt("Сколько заряда?"))
        val sessionId = started.activeSessionId
        val switched = reducer.reduce(started, AssistantEvent.StartChat)
        val finished = reducer.reduce(switched, AssistantEvent.FinishRun("Заряд 85%.", sessionId))
        val saved = finished.sessions.first { it.id == sessionId }
        val turn = saved.items.filterIsInstance<ChatItem.AgentTurn>().single()

        assertEquals(RunPhase.IDLE, finished.runPhase)
        assertEquals(RunPhase.COMPLETED, saved.runPhase)
        assertEquals("Заряд 85%.", turn.finalAnswer)
    }
}
