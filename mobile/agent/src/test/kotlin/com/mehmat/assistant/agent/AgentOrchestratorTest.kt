package com.mehmat.assistant.agent

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentOrchestratorTest {
    @Test
    fun runEmitsToolStepThenFinalAnswer() = runTest {
        val events = AgentOrchestrator(
            llmService = FakeLlmService(),
            toolRegistry = InstantToolRegistry(),
        ).runAgent("Сколько заряда?").toList()

        val steps = events.filterIsInstance<AgentRunEvent.Step>().map { it.step }
        assertEquals(3, steps.size)
        assertEquals("get_battery", steps[0].action)
        assertEquals(AgentObservationStatus.Pending, steps[0].observationStatus)
        assertEquals(AgentObservationStatus.Success, steps[1].observationStatus)
        assertTrue(steps[1].observation!!.contains("85%"))
        assertEquals("Данные получены, можно ответить пользователю.", steps[2].thought)

        val completed = events.filterIsInstance<AgentRunEvent.Completed>().single()
        assertTrue(completed.answer.contains("Сколько заряда?"))
        assertTrue(completed.answer.contains("85%"))
        assertTrue(events.none { it is AgentRunEvent.Failed })
    }

    @Test
    fun invalidJsonFailsTheRun() = runTest {
        val events = AgentOrchestrator(
            llmService = AgentLlmService { _, _ -> "not-json" },
            toolRegistry = InstantToolRegistry(),
        ).runAgent("вопрос").toList()

        val failed = events.filterIsInstance<AgentRunEvent.Failed>().single()
        assertTrue(failed.reason.contains("невалидный JSON"))
    }

    @Test
    fun repeatedActionFailsTheRun() = runTest {
        val llm = AgentLlmService { _, _ ->
            """{"thought":"ещё раз","action":"get_battery","action_input":{},"final_answer":null}"""
        }
        val events = AgentOrchestrator(
            llmService = llm,
            toolRegistry = InstantToolRegistry(),
        ).runAgent("вопрос").toList()

        val failed = events.filterIsInstance<AgentRunEvent.Failed>().single()
        assertTrue(failed.reason.contains("зацикливание"))
        assertEquals(2, events.filterIsInstance<AgentRunEvent.Step>().size)
    }
}

private class InstantToolRegistry : AgentToolRegistry {
    override suspend fun execute(action: String?, actionInput: JsonElement?): ToolResult {
        return if (action == "get_battery") {
            ToolResult(status = "SUCCESS", output = "85%")
        } else {
            ToolResult(status = "ERROR", output = "Инструмент не найден", errorCode = "TOOL_NOT_FOUND")
        }
    }
}
