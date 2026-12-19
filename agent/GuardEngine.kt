package com.mehmat.assistant.agent

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json

/**
 * GuardEngine (Движок предохранителей).
 * Отвечает за безопасность, ограничения и обработку критических ситуаций в ReAct-цикле.
 *
 * Основные задачи:
 * 1. Детекция зацикливания (повторение одинаковых действий).
 * 2. Проверка на лимит итераций.
 * 3. Таймауты выполнения инструментов.
 * 4. Определение критичных инструментов (требующих подтверждения пользователя).
 */
class GuardEngine(
    // Жесткий лимит шагов, чтобы не сжечь батарею и не потратить все токены API
    private val maxIterations: Int = 15,

    // Таймаут на выполнение одного инструмента (в миллисекундах)
    private val toolTimeoutMs: Long = 5000L,

    // Список критичных инструментов (например, отправка SMS, звонок, удаление файлов).
    // Если агент попытается их вызвать, сработает Approval-диалог.
    private val criticalTools: Set<String> = setOf("send_sms", "make_call", "delete_file")
) {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Главный метод проверки перед выполнением шага.
     * Вызывается в цикле ПЕРЕД тем, как выполнить действие инструмента.
     *
     * @param iterations Текущий номер итерации.
     * @param history История выполненных шагов.
     * @param currentStep Текущий шаг, сгенерированный LLM.
     * @return GuardResult (Proceed, Stop, RequiresApproval).
     */
    fun checkState(
        iterations: Int,
        history: List<AgentStep>,
        currentStep: AgentStep
    ): GuardResult {

        // GUARD 1: Превышен лимит итераций
        if (iterations > maxIterations) {
            return GuardResult.Stop(
                reason = "Превышен лимит шагов ($maxIterations). Агент не смог решить задачу.",
                isCriticalError = true
            )
        }

        // GUARD 2: Детектор зацикливания
        if (isLoopDetected(history, currentStep)) {
            return GuardResult.Stop(
                reason = "Обнаружено зацикливание: модель повторяет действие '${currentStep.action}' с теми же аргументами.",
                isCriticalError = true
            )
        }

        // GUARD 3: Проверка на критичный инструмент (Approval Dialog)
        if (isCriticalTool(currentStep.action)) {
            return GuardResult.RequiresApproval(
                action = currentStep.action!!,
                actionInput = currentStep.actionInput?.toString() ?: "{}"
            )
        }

        return GuardResult.Proceed
    }

    /**
     * Безопасное выполнение инструмента с таймаутом.
     * Оборачивает вызов ToolRegistry в withTimeoutOrNull.
     *
     * @param action Функция выполнения (suspend).
     * @return ToolResult. Если сработал таймаут, возвращает ошибку TIMEOUT.
     */
    suspend fun executeWithTimeout(
        action: suspend () -> AgentToolResult
    ): AgentToolResult {
        val result = withTimeoutOrNull(toolTimeoutMs) {
            action()
        }

        return result ?: AgentToolResult.Failure(
            callId = "",
            toolName = "",
            code = AgentToolResult.ErrorCode.EXECUTION_TIMEOUT,
            message = "Инструмент слишком долго выполняется."
        )
    }

    /**
     * Логика проверки на зацикливание (Loop Detection).
     * Сравниваем текущее действие и аргументы с предыдущим шагом в истории.
     */
    private fun isLoopDetected(history: List<AgentStep>, currentStep: AgentStep): Boolean {
        if (history.isEmpty()) return false

        // Берем самый последний выполненный шаг
        val lastStep = history.last()

        // Если action и action_input идентичны предыдущему шагу — это цикл
        return lastStep.action == currentStep.action &&
                lastStep.actionInput == currentStep.actionInput
    }

    /**
     * Проверка, является ли инструмент критичным.
     * Для таких инструментов оркестратор должен приостановить цикл и запросить подтверждение у UI.
     */
    private fun isCriticalTool(action: String?): Boolean {
        if (action == null) return false
        return criticalTools.contains(action)
    }
}

/**
 * Результат работы GuardEngine.
 * Позволяет AgentOrchestrator четко понимать, что делать дальше.
 */
sealed class GuardResult {
    /**
     * Все проверки пройдены, можно вызывать инструмент.
     */
    object Proceed : GuardResult()

    /**
     * Сработал предохранитель. Нужно немедленно остановить цикл.
     * @param reason Причина остановки (для лога и передачи пользователю).
     * @param isCriticalError Если true — лог отправляется в модуль Self-Reflection (Рефлексия).
     */
    data class Stop(
        val reason: String,
        val isCriticalError: Boolean = false
    ) : GuardResult()

    /**
     * Инструмент требует подтверждения пользователя (Approval Dialog).
     * @param action Имя инструмента.
     * @param actionInput Аргументы (для показа в диалоге).
     */
    data class RequiresApproval(
        val action: String,
        val actionInput: String
    ) : GuardResult()
}