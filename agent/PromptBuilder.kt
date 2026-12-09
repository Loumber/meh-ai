package com.mehmat.assistant.agent

/**
 * PromptBuilder (Конструктор промпта).
 * Отвечает за динамическую сборку системного промпта перед каждым запросом к LLM.
 *
 * Основные задачи (согласно ТЗ, пункт 6):
 * 1. Хранение базового манифеста (заводские настройки).
 * 2. Накопление выученных правил-запретов (после Self-Reflection).
 * 3. Подстановка Few-Shot примеров успешных траекторий (In-Context Learning).
 * 4. Механизм сброса (Rollback) до заводских настроек в случае деградации.
 */
class PromptBuilder(
    // Базовый манифест (заводские настройки)
    private val baseManifest: String = DEFAULT_MANIFEST
) {
    // Список выученных правил (например: "Никогда не вызывай send_sms без номера телефона")
    private val learnedRules = mutableListOf<String>()

    // Список примеров успешных решений (Few-Shot)
    private val fewShotExamples = mutableListOf<String>()

    /**
     * Динамическая сборка системного промпта.
     * Вызывается перед каждым шагом (или в начале сессии).
     */
    fun buildSystemPrompt(): String {
        val sb = StringBuilder()

        // 1. Базовый манифест (Role & Output format)
        sb.append(baseManifest).append("\n\n")

        // 2. Выученные правила-запреты (Self-Reflection)
        if (learnedRules.isNotEmpty()) {
            sb.append("### ВЫУЧЕННЫЕ ПРАВИЛА (СТРОГО СОБЛЮДАТЬ):\n")
            learnedRules.forEachIndexed { index, rule ->
                sb.append("${index + 1}. $rule\n")
            }
            sb.append("\n")
        }

        // 3. Few-Shot примеры (In-Context Learning)
        if (fewShotExamples.isNotEmpty()) {
            sb.append("### ПРИМЕРЫ УСПЕШНЫХ РЕШЕНИЙ (ИСПОЛЬЗУЙ КАК ШАБЛОН):\n")
            fewShotExamples.forEach { example ->
                sb.append("---\n")
                sb.append(example).append("\n")
            }
            sb.append("---\n\n")
        }

        return sb.toString()
    }

    /**
     * Добавление нового выученного правила (вызывается из модуля Self-Reflection).
     * Например, после того как модель зациклилась.
     */
    fun addLearnedRule(rule: String) {
        // Защита от дубликатов
        if (!learnedRules.contains(rule)) {
            learnedRules.add(rule)
        }
    }

    /**
     * Добавление успешного примера (вызывается из БД при нахождении похожей задачи).
     * @param example Обычно это JSON-строка успешной траектории ReAct.
     */
    fun addFewShotExample(example: String) {
        // Ограничиваем количество примеров, чтобы не переполнить контекст (максимум 2-3)
        if (fewShotExamples.size < 3 && !fewShotExamples.contains(example)) {
            fewShotExamples.add(example)
        }
    }

    /**
     * СБРОС (Rollback) до заводских настроек.
     * Используется, если агент начал деградировать из-за выученных правил.
     */
    fun rollbackToFactorySettings() {
        learnedRules.clear()
        fewShotExamples.clear()
        // В реальном приложении здесь также будет вызов DAO для очистки таблицы правил в Room DB
        println("🔄 [PROMPT BUILDER] Выполнен сброс к заводским настройкам.")
    }

    companion object {
        /**
         * Заводской манифест агента. Задает роль, правила безопасности и формат JSON.
         */
        val DEFAULT_MANIFEST = """
            # РОЛЬ
            Ты — автономный ИИ-ассистент для Android. 
            Твоя цель — решать задачи пользователя шаг за шагом, используя доступные инструменты.
            
            # ФОРМАТ ОТВЕТА
            Ты ДОЛЖЕН отвечать СТРОГО в формате JSON. Никакого текста до или после JSON.
            Схема:
            {
              "thought": "Твои рассуждения о следующем шаге",
              "action": "Имя инструмента или null",
              "action_input": {"аргумент": "значение"} или null,
              "final_answer": "Итоговый ответ пользователю" или null
            }
            
            # БАЗОВЫЕ ПРАВИЛА БЕЗОПАСНОСТИ
            1. Если нужно действие — заполни "action" и "action_input". "final_answer" оставь null.
            2. Если готов дать ответ — заполни "final_answer", а "action" оставь null.
            3. Внимательно читай поле "observation". Если там ошибка, проанализируй её и исправь действие.
            4. Не повторяй одно и то же действие с теми же аргументами дважды подряд.
            5. Критичные действия (SMS, звонки) будут требовать подтверждения пользователя.
        """.trimIndent()
    }
}