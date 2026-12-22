package com.mehmat.assistant.agent

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentOrchestratorTest {
    @Test
    fun runEmitsToolStepThenFinalAnswer() = runTest {
        val events = AgentOrchestrator(
            llmService = FakeLlmService(),
            toolRegistry = InstantToolRegistry(),
        ).runAgent("Который час?").toList()

        val steps = events.filterIsInstance<AgentRunEvent.Step>().map { it.step }
        assertEquals(3, steps.size)
        assertEquals("get_current_time", steps[0].action)
        assertEquals(AgentObservationStatus.Pending, steps[0].observationStatus)
        assertEquals(AgentObservationStatus.Success, steps[1].observationStatus)
        assertTrue(steps[1].observation!!.contains("2026-12-22T21:16:00+03:00"))
        assertEquals("Данные получены, можно ответить пользователю.", steps[2].thought)

        val completed = events.filterIsInstance<AgentRunEvent.Completed>().single()
        assertTrue(completed.answer.contains("Который час?"))
        assertTrue(completed.answer.contains("2026-12-22T21:16:00+03:00"))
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
            """{"thought":"ещё раз","action":"get_current_time","action_input":{},"final_answer":null}"""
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
    override suspend fun dispatch(
        callId: String,
        toolName: String,
        rawArguments: JsonObject,
    ): AgentToolResult {
        return if (toolName == "get_current_time") {
            AgentToolResult.Success(
                callId = callId,
                toolName = toolName,
                payload = buildJsonObject {
                    put("isoDateTime", "2026-12-22T21:16:00+03:00")
                    put("timeZone", "Europe/Moscow")
                    put("dayOfWeek", "TUESDAY")
                },
            )
        } else {
            AgentToolResult.Failure(
                callId = callId,
                toolName = toolName,
                code = AgentToolResult.ErrorCode.TOOL_NOT_FOUND,
                message = "Инструмент не найден",
            )
        }
    }
}
