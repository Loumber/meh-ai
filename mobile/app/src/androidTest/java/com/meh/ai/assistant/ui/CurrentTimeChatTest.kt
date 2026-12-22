package com.meh.ai.assistant.ui

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.meh.ai.assistant.domain.AssistantEvent
import com.meh.ai.assistant.domain.ChatItem
import com.meh.ai.assistant.domain.InferenceMode
import com.meh.ai.assistant.presentation.AssistantViewModel
import com.meh.ai.inference.ChatMessage
import com.meh.ai.inference.InferenceEngine
import com.meh.ai.tools.di.ToolsContainer
import com.meh.ai.assistant.data.ToolRegistryAdapter
import com.meh.ai.ui.theme.MehAITheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale

class CurrentTimeChatTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun chatDisplaysDeviceTimeAndTheToolTrace() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = object : InferenceEngine {
            override suspend fun generate(messages: List<ChatMessage>): String {
                val latest = messages.last().content
                if (!latest.startsWith("Observation: ")) {
                    check(messages.first().content.contains("get_current_time"))
                    return """{"action":"get_current_time","action_input":{}}"""
                }
                val observation = Json.parseToJsonElement(latest.removePrefix("Observation: ")).jsonObject
                check(observation.getValue("status").jsonPrimitive.content == "SUCCESS")
                val time = observation.getValue("data").jsonObject.getValue("isoDateTime").jsonPrimitive.content
                return """{"final_answer":${JsonPrimitive("Device time: $time")}}"""
            }
        }
        val viewModel = AssistantViewModel(
            createCloudEngine = { _, _ -> engine },
            toolRegistry = ToolRegistryAdapter(ToolsContainer(context).toolRegistry),
        )
        compose.setContent {
            MehAITheme { AssistantScreen(viewModel) }
        }
        compose.runOnIdle {
            viewModel.onEvent(AssistantEvent.UpdateApiKey("test-key"))
            viewModel.onEvent(AssistantEvent.SwitchMode(InferenceMode.CLOUD))
            viewModel.onEvent(AssistantEvent.UpdateDraft("What time is it?"))
        }

        compose.onNodeWithContentDescription("Отправить").performClick()
        val answer = hasText("Device time:", substring = true)
        compose.waitUntil(5_000) { compose.onAllNodes(answer).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Цепочка", substring = true).performClick()
        compose.onNodeWithText("Action").assertExists()
        compose.onNodeWithText("get_current_time").assertExists()
        compose.onNodeWithText("Observation").assertExists()
        compose.onNodeWithText("isoDateTime", substring = true).assertExists()

        val result = viewModel.uiState.value.items.filterIsInstance<ChatItem.AgentTurn>()
            .single().finalAnswer.orEmpty().removePrefix("Device time: ")
        val date = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).parse(result)
        assertTrue(kotlin.math.abs(System.currentTimeMillis() - checkNotNull(date).time) < 60_000)
    }
}
