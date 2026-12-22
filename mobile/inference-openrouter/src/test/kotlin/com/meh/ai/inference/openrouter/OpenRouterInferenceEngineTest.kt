package com.meh.ai.inference.openrouter

import com.meh.ai.inference.ChatMessage
import com.meh.ai.inference.ChatRole
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Test

class OpenRouterInferenceEngineTest {
    @Test
    fun sendsOrderedMessagesAndReturnsRawModelText() = runTest {
        val answer = """{"final_answer":"Париж"}"""
        lateinit var request: Request
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            request = chain.request()
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(
                    """{"choices":[{"message":{"content":"{\"final_answer\":\"Париж\"}"},"finish_reason":"stop"}]}"""
                        .toResponseBody("application/json".toMediaType()),
                )
                .build()
        }.build()
        val engine = OpenRouterInferenceEngine("test-key", "openrouter/free", client)
        val messages = listOf(
            ChatMessage(ChatRole.SYSTEM, "Ответь в JSON."),
            ChatMessage(ChatRole.USER, "Столица Франции?"),
            ChatMessage(ChatRole.ASSISTANT, "Предыдущий шаг"),
            ChatMessage(ChatRole.USER, "Observation: результат"),
        )

        assertEquals(answer, engine.generate(messages))
        assertEquals("https://openrouter.ai/api/v1/chat/completions", request.url.toString())
        assertEquals("POST", request.method)
        assertEquals("Bearer test-key", request.header("Authorization"))
        val body = Buffer()
        checkNotNull(request.body).writeTo(body)
        assertEquals(
            Json.parseToJsonElement(
                """
                {"model":"openrouter/free","messages":[
                  {"role":"system","content":"Ответь в JSON."},
                  {"role":"user","content":"Столица Франции?"},
                  {"role":"assistant","content":"Предыдущий шаг"},
                  {"role":"user","content":"Observation: результат"}
                ],"stream":false}
                """,
            ),
            Json.parseToJsonElement(body.readUtf8()),
        )
    }
}
