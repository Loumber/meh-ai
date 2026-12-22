package com.mehmat.assistant.agent

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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

fun interface AgentLlmService {
    suspend fun generateNextStep(history: List<AgentStep>, userGoal: String): String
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
    private val llmService: AgentLlmService,
    private val toolRegistry: AgentToolRegistry,
    private val formatter: ObservationFormatter = ObservationFormatter()
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val prettyJson = Json { prettyPrint = true }

    // GUARD: Жесткий лимит итераций (защита от бесконечного цикла)
    private val maxIterations = 6

    fun runAgent(userGoal: String): Flow<AgentRunEvent> = flow {
        val history = mutableListOf<AgentStep>()
        var iterations = 0

        while (iterations < maxIterations) {
            iterations++

            val rawJsonResponse = llmService.generateNextStep(history, userGoal)
            val currentStep = try {
                json.decodeFromString<AgentStep>(rawJsonResponse)
            } catch (e: Exception) {
                emit(AgentRunEvent.Failed("Модель вернула невалидный JSON: ${e.message}"))
                return@flow
            }

            if (!currentStep.finalAnswer.isNullOrBlank()) {
                if (currentStep.thought.isNotBlank()) {
                    emit(
                        AgentRunEvent.Step(
                            AgentTraceStep(
                                index = iterations,
                                thought = currentStep.thought,
                                action = null,
                                actionInput = null,
                                observation = null,
                                observationStatus = AgentObservationStatus.Success,
                            ),
                        ),
                    )
                }
                emit(AgentRunEvent.Completed(currentStep.finalAnswer))
                return@flow
            }

            if (currentStep.action.isNullOrBlank()) {
                emit(AgentRunEvent.Failed("Модель не вернула действие и финальный ответ."))
                return@flow
            }

            if (isLoopDetected(history, currentStep)) {
                emit(
                    AgentRunEvent.Failed(
                        "Обнаружено зацикливание: модель повторяет действие '${currentStep.action}' с теми же аргументами.",
                    ),
                )
                return@flow
            }

            emit(
                AgentRunEvent.Step(
                    currentStep.toTraceStep(
                        index = iterations,
                        observation = null,
                        status = AgentObservationStatus.Pending,
                    ),
                ),
            )

            val callId = UUID.randomUUID().toString()
            val toolResult = executeStepTool(callId, currentStep)
            val observationJson = formatter.formatToolResult(toolResult)
            val status = if (toolResult is AgentToolResult.Success) {
                AgentObservationStatus.Success
            } else {
                AgentObservationStatus.Error
            }
            emit(
                AgentRunEvent.Step(
                    currentStep.toTraceStep(
                        index = iterations,
                        observation = observationJson,
                        status = status,
                    ),
                ),
            )

            history.add(currentStep.copy(observation = observationJson))
        }

        emit(AgentRunEvent.Failed("Достигнут лимит итераций ($maxIterations)."))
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

    private fun AgentStep.toTraceStep(
        index: Int,
        observation: String?,
        status: AgentObservationStatus,
    ): AgentTraceStep {
        return AgentTraceStep(
            index = index,
            thought = thought,
            action = action,
            actionInput = formatActionInput(actionInput),
            observation = observation,
            observationStatus = status,
        )
    }

    private fun formatActionInput(actionInput: JsonElement?): String? {
        if (actionInput == null || actionInput is JsonNull) return null
        return prettyJson.encodeToString(JsonElement.serializer(), actionInput)
    }
}

// 4. ЗАГЛУШКИ ДЛЯ ТЕСТИРОВАНИЯ

class FakeLlmService : AgentLlmService {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    override suspend fun generateNextStep(history: List<AgentStep>, userGoal: String): String {
        if (history.isEmpty()) {
            return json.encodeToString(
                AgentStep.serializer(),
                AgentStep(
                    thought = "Пользователь спрашивает время, вызову get_current_time.",
                    action = "get_current_time",
                    actionInput = JsonObject(emptyMap()),
                    finalAnswer = null,
                ),
            )
        }

        val observation = history.last().observation.orEmpty()
        val answer = "По запросу «${userGoal.trim()}» сейчас ${currentTime(observation)}."
        return json.encodeToString(
            AgentStep.serializer(),
            AgentStep(
                thought = "Данные получены, можно ответить пользователю.",
                action = null,
                actionInput = null,
                finalAnswer = answer,
            ),
        )
    }

    private fun currentTime(observation: String): String {
        val parsed = runCatching { json.parseToJsonElement(observation).jsonObject }.getOrNull()
        val data = parsed?.get("data")
        val iso = when (data) {
            is JsonObject -> data["isoDateTime"]?.jsonPrimitive?.contentOrNull
            is JsonPrimitive -> data.contentOrNull
            else -> null
        }
        return iso?.takeIf { it.isNotBlank() } ?: observation.ifBlank { "время неизвестно" }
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
            "get_current_time" -> AgentToolResult.Success(
                callId = callId,
                toolName = toolName,
                payload = buildJsonObject {
                    put("isoDateTime", "2026-12-22T21:16:00+03:00")
                    put("timeZone", "Europe/Moscow")
                    put("dayOfWeek", "TUESDAY")
                }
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

// 5. ТОЧКА ВХОДА
/*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking

fun main() = runBlocking {
    val orchestrator = AgentOrchestrator(
        llmService = FakeLlmService(),
        toolRegistry = FakeToolRegistry()
    )

    orchestrator.runAgent("Который час?").collect { event ->
        println(event)
    }
}
*/
