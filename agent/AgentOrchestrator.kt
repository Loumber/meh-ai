package com.mehmat.assistant.agent

import kotlinx.coroutines.delay
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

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

// 2. ФОРМАТТЕР OBSERVATION (Твоя логика упаковки)

class ObservationFormatter {
    private val json = Json { encodeDefaults = false }

    fun formatToolResult(result: ToolResult): String {
        return if (result.status == "SUCCESS") {
            // Успех: просто отдаем данные
            """{"status":"SUCCESS","data":"${result.output ?: ""}"}"""
        } else {
            // Ошибка: подбираем подсказку (hint) для нейросети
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
    private val llmService: FakeLlmService,
    private val toolRegistry: FakeToolRegistry,
    private val formatter: ObservationFormatter = ObservationFormatter()
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    // GUARD: Жесткий лимит итераций (защита от бесконечного цикла)
    private val maxIterations = 6

    suspend fun runAgent(userGoal: String) {
        val history = mutableListOf<AgentStep>()
        var iterations = 0

        println("🚀 [AGENT START] Цель: $userGoal\n")

        while (iterations < maxIterations) {
            iterations++
            println("--- Итерация $iterations ---")

            // 1. Получаем ответ от LLM (в реальности тут вызов InferenceSelector)
            val rawJsonResponse = llmService.generateNextStep(history, userGoal)
            println("📥 [LLM RAW]: $rawJsonResponse")

            // 2. Десериализация (Parser)
            val currentStep = try {
                json.decodeFromString<AgentStep>(rawJsonResponse)
            } catch (e: Exception) {
                println("❌ [PARSER ERROR] Модель вернула невалидный JSON: ${e.message}")
                // GUARD: Если JSON битый, можно сделать ретрай, но для скелета просто прерываем
                break
            }

            // 3. GUARD: Проверка на финальный ответ (Успешное завершение)
            if (currentStep.finalAnswer != null) {
                println("✅ [AGENT FINISH] Финальный ответ: ${currentStep.finalAnswer}")
                break
            }

            // 4. GUARD: Детектор зацикливания (Loop Detection)
            if (isLoopDetected(history, currentStep)) {
                println("🛑 [GUARD ALERT] Обнаружено зацикливание! Модель повторяет действие дважды.")
                println("🔄 Передача лога в модуль Self-Reflection...")
                break
            }

            // 5. Вызов инструмента (ToolRegistry)
            println("🔧 [TOOL EXECUTE] Вызов: ${currentStep.action}")
            val toolResult = toolRegistry.execute(currentStep.action, currentStep.actionInput)
            println("📦 [TOOL RESULT] Status: ${toolResult.status}, Output: ${toolResult.output}, Error: ${toolResult.errorCode}")

            // 6. Формирование Observation и добавление в историю
            val observationJson = formatter.formatToolResult(toolResult)
            println("👁️ [OBSERVATION]: $observationJson\n")

            val stepWithObservation = currentStep.copy(observation = observationJson)
            history.add(stepWithObservation)

            delay(500) // Имитация задержки сети/инференса
        }

        if (iterations >= maxIterations) {
            println("🛑 [GUARD ALERT] Достигнут лимит итераций ($maxIterations). Аварийная остановка.")
        }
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
}

// 4. ЗАГЛУШКИ (Stubs) ДЛЯ ТЕСТИРОВАНИЯ ЦИКЛА

class FakeLlmService {
    private var callCount = 0

    suspend fun generateNextStep(history: List<AgentStep>, userGoal: String): String {
        callCount++
        return when (callCount) {
            // Шаг 1: Модель просит заряд батареи
            1 -> """
                {"thought": "Мне нужно узнать заряд батареи.", "action": "get_battery", "action_input": {}, "final_answer": null}
            """.trimIndent()

            // Шаг 2: Модель просит отправить SMS (допустим, нет прав)
            2 -> """
                {"thought": "Теперь надо отправить SMS.", "action": "send_sms", "action_input": {"text": "Привет"}, "final_answer": null}
            """.trimIndent()

            // Шаг 3: МОДЕЛЬ ЗАЦИКЛИВАЕТСЯ (повторяет то же самое SMS и те же аргументы)
            3 -> """
                {"thought": "Почему не отправилось? Попробую еще раз.", "action": "send_sms", "action_input": {"text": "Привет"}, "final_answer": null}
            """.trimIndent()

            // Шаг 4: (Если бы не сработал Guard) Модель дает финальный ответ
            else -> """
                {"thought": "Задача выполнена.", "action": null, "action_input": null, "final_answer": "Я узнал заряд и попытался отправить SMS, но не вышло."}
            """.trimIndent()
        }
    }
}

class FakeToolRegistry {
    suspend fun execute(action: String?, actionInput: JsonElement?): ToolResult {
        // Имитируем задержку работы Android API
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
import kotlinx.coroutines.runBlocking

fun main() = runBlocking {
    val orchestrator = AgentOrchestrator(
        llmService = FakeLlmService(),
        toolRegistry = FakeToolRegistry()
    )

    orchestrator.runAgent("Узнай заряд батареи и отправь смс маме")
}
*/