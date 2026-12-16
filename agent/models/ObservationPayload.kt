package com.mehmat.assistant.agent.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Полезная нагрузка для поля observation в главном JSON-контракте.
 *
 * Зачем это нужно:
 * Мы не передаем LLM сырой ToolResult (ей не нужны executionTimeMs и системные статусы).
 * Вместо этого мы конвертируем ToolResult в ObservationPayload, добавляя поле "hint"
 * (подсказку), чтобы модель понимала, как исправить ошибку.
 *
 * Этот объект сериализуется в строку и кладется в AgentStep.observation.
 */
@Serializable
data class ObservationPayload(
    val status: String,             // "SUCCESS" или "ERROR"

    // Поля для успешного выполнения
    val data: String? = null,       // Результат работы (например, "Батарея: 85%")

    // Поля для ошибок
    @SerialName("error_code")
    val errorCode: String? = null,  // "INVALID_ARGUMENT", "USER_REJECTED" и т.д.

    val message: String? = null,    // Текстовое описание ошибки для LLM

    val hint: String? = null        // ПОДСКАЗКА модели, что делать на следующем шаге
)