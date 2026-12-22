package com.mehmat.assistant.agent

/**
 * События одного прогона ReAct-цикла.
 * UI подписывается на них и рисует цепочку, финальный ответ или ошибку.
 */
sealed interface AgentRunEvent {
    data class Step(val step: AgentTraceStep) : AgentRunEvent
    data class Completed(val answer: String) : AgentRunEvent
    data class Failed(val reason: String) : AgentRunEvent
}

enum class AgentObservationStatus {
    Pending,
    Success,
    Error,
}

data class AgentTraceStep(
    val index: Int,
    val thought: String,
    val action: String?,
    val actionInput: String?,
    val observation: String?,
    val observationStatus: AgentObservationStatus,
)
