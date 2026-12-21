package com.mehmat.assistant.agent

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull

// 1. МОДЕЛИ ДАННЫХ (Контракты)

/**
 * Главный JSON-контракт шага агента (то, что возвращает LLM).
 */
@Serializable
data class AgentStep(
    val thought: String = "",
    val action: String? = null,
    @SerialName("action_input") val actionInput: JsonElement? = null,
    val observation: String? = null,
    @SerialName("final_answer") val finalAnswer: String? = null
)

/**
 * Внутренний контракт ответа от ToolRegistry (то, что возвращает Никита).
 */
@Serializable
data class ToolResult(
    val status: String, // "SUCCESS" или "ERROR"
    val output: String? = null,
    val errorCode: String? = null,
    val executionTimeMs: Long = 0
)

fun interface AgentLlmService {
    suspend fun generateNextStep(history: List<AgentStep>, userGoal: String): String
}

fun interface AgentToolRegistry {
    suspend fun execute(action: String?, actionInput: JsonElement?): ToolResult
}

// 2. ФОРМАТТЕР OBSERVATION (Твоя логика упаковки)

class ObservationFormatter {
    fun formatToolResult(result: ToolResult): String {
        return if (result.status == "SUCCESS") {
            """{"status":"SUCCESS","data":"${result.output ?: ""}"}"""
        } else {
            val hint = when (result.errorCode) {
                "INVALID_ARGUMENT" -> "Проверь схему инструмента и передай корректные аргументы."
                "USER_REJECTED" -> "Не пытайся выполнить это действие снова. Предложи пользователю альтернативу."
                "TOOL_NOT_FOUND" -> "Такого инструмента нет. Используй только доступные инструменты."
                "TIMEOUT" -> "Инструмент завис. Попробуй другой подход."
                else -> "Неизвестная ошибка. Попробуй другой инструмент."
            }
            """{"status":"ERROR","error_code":"${result.errorCode}","message":"${result.output}","hint":"$hint"}"""
        }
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

            val toolResult = toolRegistry.execute(currentStep.action, currentStep.actionInput)
            val observationJson = formatter.formatToolResult(toolResult)
            val status = if (toolResult.status == "SUCCESS") {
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

    /**
     * GUARD: Логика проверки на зацикливание.
     * Сравниваем текущий action и action_input с предыдущим шагом.
     */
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

// 4. ЗАГЛУШКИ (Stubs) ДЛЯ ТЕСТИРОВАНИЯ ЦИКЛА

class FakeLlmService : AgentLlmService {
    private val json = Json { encodeDefaults = true }

    override suspend fun generateNextStep(history: List<AgentStep>, userGoal: String): String {
        if (history.isEmpty()) {
            return """
                {"thought": "Чтобы ответить на вопрос, сначала узнаю заряд батареи.", "action": "get_battery", "action_input": {}, "final_answer": null}
            """.trimIndent()
        }

        val observation = history.last().observation.orEmpty()
        val answer = "По запросу «${userGoal.trim()}» заряд батареи: ${batteryLevel(observation)}."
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

    private fun batteryLevel(observation: String): String {
        val marker = "\"data\":\""
        val start = observation.indexOf(marker)
        if (start < 0) return observation.ifBlank { "неизвестен" }
        val from = start + marker.length
        val end = observation.indexOf('"', from)
        return if (end > from) observation.substring(from, end) else observation
    }
}

class FakeToolRegistry : AgentToolRegistry {
    override suspend fun execute(action: String?, actionInput: JsonElement?): ToolResult {
        delay(100)

        return when (action) {
            "get_battery" -> ToolResult(
                status = "SUCCESS",
                output = "85%",
                executionTimeMs = 100
            )
            "send_sms" -> ToolResult(
                status = "ERROR",
                output = "Пользователь отклонил диалог подтверждения",
                errorCode = "USER_REJECTED",
                executionTimeMs = 100
            )
            else -> ToolResult(
                status = "ERROR",
                output = "Инструмент не найден",
                errorCode = "TOOL_NOT_FOUND"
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

    orchestrator.runAgent("Узнай заряд батареи").collect { event ->
        println(event)
    }
}
*/
