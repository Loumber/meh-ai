package com.mehmat.assistant.agent.models

import kotlinx.serialization.Serializable

/**
 * Результат выполнения инструмента.
 * Возвращается из ToolRegistry (модуль Никиты) в AgentOrchestrator (твой модуль).
 *
 * Это технический объект для Kotlin-кода. LLM его не видит.
 */
@Serializable
data class ToolResult(
    val status: String,          // "SUCCESS" или "ERROR"
    val output: String? = null,  // Полезная нагрузка (например, текст SMS или заряд)
    val errorCode: String? = null, // Код ошибки (INVALID_ARGUMENT, TIMEOUT и т.д.)
    val executionTimeMs: Long = 0  // Время выполнения (для метрик и логов)
)