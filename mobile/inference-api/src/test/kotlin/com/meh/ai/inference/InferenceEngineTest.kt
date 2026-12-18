package com.meh.ai.inference

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class InferenceEngineTest {
    @Test
    fun secondStepUsesToolObservationAndReturnsRawModelText() = runTest {
        val action = """{"action":"get_current_time","action_input":{}}"""
        val answer = """{"final_answer":"15:42"}"""
        val firstStep = listOf(
            ChatMessage(ChatRole.SYSTEM, "Верни шаг агента в JSON."),
            ChatMessage(ChatRole.USER, "Который час?"),
        )
        val observation = ChatMessage(ChatRole.USER, """Observation: {"time":"15:42"}""")
        val engine: InferenceEngine = object : InferenceEngine {
            override suspend fun generate(messages: List<ChatMessage>): String =
                when (messages) {
                    firstStep -> action
                    firstStep + ChatMessage(ChatRole.ASSISTANT, action) + observation -> answer
                    else -> error("Неожиданный контекст шага")
                }
        }

        val modelStep = engine.generate(firstStep)
        val secondStep = firstStep + ChatMessage(ChatRole.ASSISTANT, modelStep) + observation
        assertEquals(answer, engine.generate(secondStep))
    }
}
