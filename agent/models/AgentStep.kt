package com.mehmat.assistant.agent.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * Главный контракт шага агента (ReAct-цикл).
 *
 * Это объект, который возвращает LLM (через GBNF или OpenRouter).
 * Он десериализуется из JSON парсером и используется оркестратором.
 */
@Serializable
data class AgentStep(
    val thought: String = "",
    val action: String? = null,

    // Используем JsonElement, так как структура аргументов зависит от конкретного инструмента
    @SerialName("action_input")
    val actionInput: JsonElement? = null,

    // Это строка, содержащая JSON-представление ObservationPayload
    val observation: String? = null,

    @SerialName("final_answer")
    val finalAnswer: String? = null
)