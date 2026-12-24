package com.meh.ai.assistant.data

import com.meh.ai.inference.ChatMessage
import com.meh.ai.inference.ChatRole
import com.meh.ai.inference.InferenceEngine
import com.mehmat.assistant.agent.AgentLlmService
import com.mehmat.assistant.agent.AgentStep
import com.mehmat.assistant.agent.AgentToolRegistry
import kotlinx.serialization.json.Json

internal class InferenceLlmService(
    private val engine: InferenceEngine,
    private val tools: AgentToolRegistry,
    private val conversation: List<ChatMessage>,
) : AgentLlmService {
    override suspend fun generateNextStep(history: List<AgentStep>, userGoal: String): String {
        val instructions = """
            You are an Android assistant. Reply with exactly one JSON object.
            For an ordinary question, reply {"final_answer":"your answer"}.
            If the question needs an available tool, reply {"action":"tool_name","action_input":{}}.
            For the device's current time, call get_current_time if available.
            After an Observation, use its result to answer. Do not repeat a successful call.
            Available tools: ${tools.getToolsJsonSchema()}
        """.trimIndent()
        val messages = buildList {
            add(ChatMessage(ChatRole.SYSTEM, instructions))
            addAll(conversation)
            add(ChatMessage(ChatRole.USER, userGoal))
            for (step in history) {
                val action = Json.encodeToString(AgentStep.serializer(), step.copy(observation = null))
                add(ChatMessage(ChatRole.ASSISTANT, action))
                step.observation?.let { add(ChatMessage(ChatRole.USER, "Observation: $it")) }
            }
        }
        return engine.generate(messages)
    }
}
