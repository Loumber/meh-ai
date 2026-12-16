package com.mehmat.assistant.agent.parser

import com.mehmat.assistant.agent.models.ObservationPayload
import com.mehmat.assistant.agent.models.ToolResult
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Форматтер для поля observation.
 *
 * Задача: Превратить технический ToolResult в понятную для LLM строку JSON.
 * Добавить поле "hint", чтобы модель знала, как исправить ошибку на следующем шаге.
 */
class ObservationFormatter {
    // Настраиваем Json для кодирования. encodeDefaults = false, чтобы не тащить null-поля в промпт.
    private val json = Json { encodeDefaults = false }

    /**
     * Главный метод: принимает ToolResult, возвращает String (JSON).
     */
    fun format(toolResult: ToolResult): String {
        return if (toolResult.status == "SUCCESS") {
            formatSuccess(toolResult.output ?: "")
        } else {
            formatError(
                errorCode = toolResult.errorCode ?: "INTERNAL_ERROR",
                message = toolResult.output ?: "Неизвестная ошибка"
            )
        }
    }

    private fun formatSuccess(data: String): String {
        val payload = ObservationPayload(
            status = "SUCCESS",
            data = data
        )
        return json.encodeToString(payload)
    }

    private fun formatError(errorCode: String, message: String): String {
        // Генерируем умную подсказку для LLM на основе кода ошибки
        val hint = when (errorCode) {
            "INVALID_ARGUMENT" ->
                "Проверь схему инструмента. Возможно, ты забыл обязательное поле или передал неверный тип данных."
            "TOOL_NOT_FOUND" ->
                "Такого инструмента не существует. Используй только инструменты из списка доступных."
            "PERMISSION_DENIED" ->
                "Нет прав на выполнение действия. Попроси пользователя выдать разрешения или используй другой инструмент."
            "USER_REJECTED" ->
                "Пользователь отклонил действие. Не пытайся выполнить его снова. Предложи альтернативу."
            "TIMEOUT" ->
                "Инструмент завис и не ответил вовремя. Попробуй использовать другой подход."
            else ->
                "Внутренняя ошибка. Попробуй переформулировать действие."
        }

        val payload = ObservationPayload(
            status = "ERROR",
            errorCode = errorCode,
            message = message,
            hint = hint
        )
        return json.encodeToString(payload)
    }
}