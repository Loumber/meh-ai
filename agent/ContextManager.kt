package com.mehmat.assistant.agent

import kotlinx.serialization.json.Json

/**
 * ContextManager отвечает за формирование контекста для LLM.
 *
 * Основные задачи:
 * 1. Хранение истории шагов агента (AgentStep).
 * 2. Усечение контекста (Sliding Window), чтобы не переполнить окно модели.
 * 3. Формирование финального текста промпта (системный промпт + цель + история).
 */
class ContextManager(
    // Базовый системный промпт (манифест агента).
    // В будущем (Модуль 6) сюда будут подмешиваться выученные правила-запреты.
    private val baseSystemPrompt: String = DEFAULT_SYSTEM_PROMPT,

    // Максимальное количество шагов в истории, которые мы храним в памяти.
    // Для MVP ставим 10 шагов. Обычно этого хватает для 90% задач.
    private val maxHistorySteps: Int = 10,

    // Максимальный лимит символов для контекста (грубая оценка токенов: 1 токен ≈ 4 символа).
    // Если контекст превышает это значение, мы удаляем самые старые шаги.
    private val maxContextChars: Int = 15000
) {
    // Внутреннее хранилище истории. Изолировано от Orchestrator'а.
    private val history = mutableListOf<AgentStep>()

    private val json = Json { prettyPrint = false; encodeDefaults = true }

    /**
     * Добавление нового шага в историю.
     * Вызывается из AgentOrchestrator после получения ответа от LLM и выполнения инструмента.
     */
    fun addStep(step: AgentStep) {
        history.add(step)
        // Сразу применяем усечение, чтобы память не раздувалась
        applySlidingWindow()
    }

    /**
     * Формирование финального текста промпта для отправки в LLM.
     * @param userGoal Текущая цель пользователя.
     * @return Строка, готовая к отправке в InferenceEngine.
     */
    fun buildPrompt(userGoal: String): String {
        val sb = StringBuilder()

        // 1. Системный промпт (Манифест)
        sb.append(baseSystemPrompt).append("\n\n")

        // 2. Цель пользователя
        sb.append("### ЦЕЛЬ ПОЛЬЗОВАТЕЛЯ:\n")
        sb.append(userGoal).append("\n\n")

        // 3. История шагов (если она есть)
        if (history.isNotEmpty()) {
            sb.append("### ИСТОРИЯ ДЕЙСТВИЙ:\n")
            history.forEachIndexed { index, step ->
                sb.append("Шаг ${index + 1}:\n")
                // Сериализуем шаг в JSON, чтобы модель видела точную структуру
                sb.append(json.encodeToString(AgentStep.serializer(), step))
                sb.append("\n\n")
            }
        }

        // 4. Инструкция для следующего шага
        sb.append("### ТВОЙ СЛЕДУЮЩИЙ ШАГ:\n")
        sb.append("Верни ответ строго в формате JSON, описанном в системном промпте.\n")

        return sb.toString()
    }

    /**
     * Очистка истории при завершении задачи или сбросе сессии.
     */
    fun clear() {
        history.clear()
    }

    /**
     * Геттер для получения копии истории (например, для сохранения в Room DB).
     */
    fun getHistorySnapshot(): List<AgentStep> {
        return history.toList()
    }

    /**
     * УСЕЧЕНИЕ КОНТЕКСТА (Sliding Window).
     * Если история слишком длинная или контекст превышает лимит символов,
     * удаляем самые старые шаги (оставляем только последние N шагов).
     */
    private fun applySlidingWindow() {
        // 1. Проверка по количеству шагов
        while (history.size > maxHistorySteps) {
            history.removeAt(0) // Удаляем самый старый шаг
        }

        // 2. Проверка по размеру символов (грубая оценка токенов)
        // Если размер всех JSON-строк превышает лимит, удаляем старые шаги
        var currentLength = history.sumOf { json.encodeToString(AgentStep.serializer(), it).length }
        while (currentLength > maxContextChars && history.size > 1) {
            val removed = history.removeAt(0)
            currentLength -= json.encodeToString(AgentStep.serializer(), removed).length
        }
    }

    companion object {
        /**
         * Базовый системный промпт (Манифест).
         * В идеале его нужно вынести в отдельный ресурс, но для наглядности оставим здесь.
         */
        val DEFAULT_SYSTEM_PROMPT = """
            Ты — автономный ИИ-ассистент для Android.
            Твоя задача — решать задачи пользователя шаг за шагом, используя доступные инструменты.
            
            ТЫ ДОЛЖЕН ОТВЕЧАТЬ СТРОГО В ФОРМАТЕ JSON. Никакого текста до или после JSON.
            
            Схема ответа:
            {
              "thought": "Твои рассуждения о том, что делать дальше",
              "action": "Имя инструмента или null",
              "action_input": {"аргумент": "значение"} или null,
              "final_answer": "Итоговый ответ пользователю" или null
            }
            
            ПРАВИЛА:
            1. Если тебе нужно выполнить действие, заполни "action" и "action_input". "final_answer" оставь null.
            2. Если ты готов дать ответ пользователю, заполни "final_answer", а "action" и "action_input" оставь null.
            3. Внимательно читай поле "observation" из истории. Если там ошибка — проанализируй её и попробуй другой подход.
            4. Не повторяй одно и то же действие дважды с теми же аргументами.
        """.trimIndent()
    }
}