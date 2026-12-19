// 1. МОДЕЛИ ДАННЫХ И ПОРТЫ (Контракты модуля :agent)

@Serializable
data class AgentStep(
    val thought: String = "",
    val action: String? = null,
    @SerialName("action_input") val actionInput: JsonElement? = null,
    val observation: String? = null,
    @SerialName("final_answer") val finalAnswer: String? = null
)

/**
 * Контракт результата инструмента, согласованный 1-в-1 с ToolExecutionResult из :tool-registry.
 */
sealed interface AgentToolResult {
    val callId: String
    val toolName: String

    data class Success(
        override val callId: String,
        override val toolName: String,
        val payload: JsonElement
    ) : AgentToolResult

    data class Failure(
        override val callId: String,
        override val toolName: String,
        val code: ErrorCode,
        val message: String
    ) : AgentToolResult

    enum class ErrorCode {
        TOOL_NOT_FOUND,
        INVALID_ARGUMENTS,
        PERMISSION_DENIED,
        USER_REJECTED,
        EXECUTION_TIMEOUT,
        INTERNAL_ERROR
    }
}

/**
 * Порт реестра инструментов для оркестратора.
 * Повторяет API ToolRegistry, но не тянет зависимость на модуль :tool-registry.
 */
interface AgentToolRegistry {
    fun getToolsJsonSchema(): JsonArray = JsonArray(emptyList())

    suspend fun dispatch(
        callId: String,
        toolName: String,
        rawArguments: JsonObject
    ): AgentToolResult
}

// 2. ФОРМАТТЕР OBSERVATION

class ObservationFormatter {
    fun formatToolResult(result: AgentToolResult): String {
        val jsonObject = when (result) {
            is AgentToolResult.Success -> buildJsonObject {
                put("status", "SUCCESS")
                put("data", result.payload)
            }

            is AgentToolResult.Failure -> {
                val hint = when (result.code) {
                    AgentToolResult.ErrorCode.INVALID_ARGUMENTS ->
                        "Проверь схему инструмента и передай корректные аргументы."
                    AgentToolResult.ErrorCode.USER_REJECTED ->
                        "Не пытайся выполнить это действие снова. Предложи пользователю альтернативу."
                    AgentToolResult.ErrorCode.PERMISSION_DENIED ->
                        "У приложения нет системного разрешения. Сообщи пользователю, какое право нужно выдать."
                    AgentToolResult.ErrorCode.TOOL_NOT_FOUND ->
                        "Такого инструмента нет. Используй только доступные инструменты."
                    AgentToolResult.ErrorCode.EXECUTION_TIMEOUT ->
                        "Инструмент завис. Попробуй другой подход."
                    AgentToolResult.ErrorCode.INTERNAL_ERROR ->
                        "Внутренняя ошибка инструмента. Попробуй другой подход или сообщи пользователю."
                }
                buildJsonObject {
                    put("status", "ERROR")
                    put("error_code", result.code.name)
                    put("message", result.message)
                    put("hint", hint)
                }
            }
        }
        return jsonObject.toString()
    }
}

// 3. ОРКЕСТРАТОР ЦИКЛА (Agent Core)

class AgentOrchestrator(
    private val llmService: FakeLlmService,
    private val toolRegistry: AgentToolRegistry,
    private val formatter: ObservationFormatter = ObservationFormatter()
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val maxIterations = 6

    suspend fun runAgent(userGoal: String) {
        val history = mutableListOf<AgentStep>()
        var iterations = 0

        println("🚀 [AGENT START] Цель: $userGoal\n")

        while (iterations < maxIterations) {
            iterations++
            println("--- Итерация $iterations ---")

            // 1. Получаем ответ от LLM
            val rawJsonResponse = llmService.generateNextStep(history, userGoal)
            println("📥 [LLM RAW]: $rawJsonResponse")

            // 2. Десериализация (Parser)
            val currentStep = try {
                json.decodeFromString<AgentStep>(rawJsonResponse)
            } catch (e: Exception) {
                println("❌ [PARSER ERROR] Модель вернула невалидный JSON: ${e.message}")
                break
            }

            // 3. GUARD: Финальный ответ
            if (currentStep.finalAnswer != null) {
                println("✅ [AGENT FINISH] Финальный ответ: ${currentStep.finalAnswer}")
                break
            }

            // 4. GUARD: Детектор зацикливания
            if (isLoopDetected(history, currentStep)) {
                println("🛑 [GUARD ALERT] Обнаружено зацикливание! Модель повторяет действие дважды.")
                println("🔄 Передача лога в модуль Self-Reflection...")
                break
            }

            // 5. Вызов инструмента через единый контракт dispatch()
            println("🔧 [TOOL EXECUTE] Вызов: ${currentStep.action}")
            val callId = UUID.randomUUID().toString()
            val toolResult = executeStepTool(callId, currentStep)
            println("📦 [TOOL RESULT] $toolResult")

            // 6. Формирование Observation и добавление в историю
            val observationJson = formatter.formatToolResult(toolResult)
            println("👁️ [OBSERVATION]: $observationJson\n")

            history.add(currentStep.copy(observation = observationJson))
            delay(500)
        }

        if (iterations >= maxIterations) {
            println("🛑 [GUARD ALERT] Достигнут лимит итераций ($maxIterations). Аварийная остановка.")
        }
    }

    private suspend fun executeStepTool(callId: String, step: AgentStep): AgentToolResult {
        val action = step.action?.takeIf { it.isNotBlank() }
            ?: return AgentToolResult.Failure(
                callId = callId,
                toolName = "",
                code = AgentToolResult.ErrorCode.TOOL_NOT_FOUND,
                message = "Модель не указала имя инструмента (action == null)."
            )

        val arguments: JsonObject = when (val input = step.actionInput) {
            null, is JsonNull -> JsonObject(emptyMap())
            is JsonObject -> input
            else -> return AgentToolResult.Failure(
                callId = callId,
                toolName = action,
                code = AgentToolResult.ErrorCode.INVALID_ARGUMENTS,
                message = "Ожидался JSON-объект в action_input, получено: $input"
            )
        }

        return toolRegistry.dispatch(
            callId = callId,
            toolName = action,
            rawArguments = arguments
        )
    }

    private fun isLoopDetected(history: List<AgentStep>, currentStep: AgentStep): Boolean {
        if (history.isEmpty()) return false
        val lastStep = history.last()
        return lastStep.action == currentStep.action &&
                lastStep.actionInput == currentStep.actionInput
    }
}

// 4. ЗАГЛУШКИ ДЛЯ ТЕСТИРОВАНИЯ

class FakeLlmService {
    private var callCount = 0

    suspend fun generateNextStep(history: List<AgentStep>, userGoal: String): String {
        callCount++
        return when (callCount) {
            1 -> """{"thought": "Мне нужно узнать заряд батареи.", "action": "get_battery", "action_input": {}, "final_answer": null}"""
            2 -> """{"thought": "Теперь надо отправить SMS.", "action": "send_sms", "action_input": {"text": "Привет"}, "final_answer": null}"""
            3 -> """{"thought": "Почему не отправилось? Попробую еще раз.", "action": "send_sms", "action_input": {"text": "Привет"}, "final_answer": null}"""
            else -> """{"thought": "Задача выполнена.", "action": null, "action_input": null, "final_answer": "Я узнал заряд и попытался отправить SMS, но не вышло."}"""
        }
    }
}

class FakeToolRegistry : AgentToolRegistry {
    override suspend fun dispatch(
        callId: String,
        toolName: String,
        rawArguments: JsonObject
    ): AgentToolResult {
        delay(100)
        return when (toolName) {
            "get_battery" -> AgentToolResult.Success(
                callId = callId,
                toolName = toolName,
                payload = JsonPrimitive("85%")
            )
            "send_sms" -> AgentToolResult.Failure(
                callId = callId,
                toolName = toolName,
                code = AgentToolResult.ErrorCode.USER_REJECTED,
                message = "Пользователь отклонил диалог подтверждения"
            )
            else -> AgentToolResult.Failure(
                callId = callId,
                toolName = toolName,
                code = AgentToolResult.ErrorCode.TOOL_NOT_FOUND,
                message = "Инструмент '$toolName' не найден"
            )
        }
    }
}