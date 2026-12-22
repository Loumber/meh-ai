package com.mehmat.assistant.agent

import kotlinx.coroutines.delay
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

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

    suspend fun runAgent(userGoal: String): String {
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
                return "Ошибка парсинга ответа модели: ${e.message}"
            }

            // 3. GUARD: Финальный ответ
            if (currentStep.finalAnswer != null) {
                return currentStep.finalAnswer
            }

            // 4. GUARD: Детектор зацикливания
            if (isLoopDetected(history, currentStep)) {
                return "Обнаружено зацикливание агента."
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

        return "Достигнут лимит итераций ($maxIterations)."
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
    fun generateNextStep(history: List<AgentStep>, userGoal: String): String {
        return if (history.isEmpty()) {
            """
            {
              "thought": "Пользователь спрашивает время, вызову get_current_time.",
              "action": "get_current_time",
              "action_input": {},
              "final_answer": null
            }
            """.trimIndent()
        } else {
            val observation = history.last().observation ?: "нет данных"
            buildJsonObject {
                put("thought", "Инструмент вернул результат, отдаю пользователю.")
                put("action", JsonNull)
                put("action_input", JsonNull)
                put("final_answer", "Ответ инструмента: $observation")
            }.toString()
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