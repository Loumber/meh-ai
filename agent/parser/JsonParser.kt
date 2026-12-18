package com.mehmat.assistant.agent.parser

import com.mehmat.assistant.agent.models.AgentStep
import kotlinx.serialization.json.Json

/**
 * Парсер ответов от LLM.
 *
 * Задача: Десериализовать сырой текст от нейросети в объект AgentStep.
 * Если модель выдала "грязный" ответ (например, обернула в Markdown-блок ```json),
 * парсер должен это вычистить.
 */
class JsonParser {
    // ignoreUnknownKeys = true позволяет модели добавлять лишние поля без падения парсера
    // isLenient = true позволяет парсить JSON с незначительными отклонениями (например, без кавычек)
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    /**
     * Парсинг ответа от LLM.
     * @param rawResponse Сырая строка от LLM.
     * @return Result<AgentStep> (успех или ошибка с логом).
     */
    fun parse(rawResponse: String): Result<AgentStep> {
        // 1. Очистка от возможных Markdown-оберток (```json ... ```)
        val cleanedResponse = cleanMarkdown(rawResponse)

        // 2. Попытка десериализации
        return try {
            val step = json.decodeFromString<AgentStep>(cleanedResponse)

            // Дополнительная валидация: либо action, либо final_answer
            if (step.action != null && step.finalAnswer != null) {
                return Result.failure(IllegalArgumentException("Контракт нарушен: action и final_answer не могут быть заполнены одновременно."))
            }

            Result.success(step)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Утилита для вычищения Markdown-блоков.
     * Некоторые модели (особенно облачные) любят отвечать так: ```json { ... } ```
     */
    private fun cleanMarkdown(raw: String): String {
        var cleaned = raw.trim()

        // Удаляем начальный ```json или ```
        if (cleaned.startsWith("```json")) {
            cleaned = cleaned.removePrefix("```json").trim()
        } else if (cleaned.startsWith("```")) {
            cleaned = cleaned.removePrefix("```").trim()
        }

        // Удаляем закрывающий ```
        if (cleaned.endsWith("```")) {
            cleaned = cleaned.removeSuffix("```").trim()
        }

        return cleaned
    }
}