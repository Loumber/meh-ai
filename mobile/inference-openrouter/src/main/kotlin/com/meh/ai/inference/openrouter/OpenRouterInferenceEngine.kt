package com.meh.ai.inference.openrouter

import com.meh.ai.inference.ChatMessage
import com.meh.ai.inference.InferenceEngine
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

class OpenRouterInferenceEngine internal constructor(
    private val apiKey: String,
    private val model: String,
    private val client: OkHttpClient,
) : InferenceEngine {
    constructor(apiKey: String, model: String) : this(apiKey, model, sharedClient)

    override suspend fun generate(messages: List<ChatMessage>): String {
        val payload = CompletionRequest(
            model = model,
            messages = messages.map { Message(it.role.name.lowercase(), it.content) },
            stream = false,
        )
        val request = Request.Builder()
            .url(ENDPOINT)
            .header("Authorization", "Bearer $apiKey")
            .post(json.encodeToString(CompletionRequest.serializer(), payload).toRequestBody(jsonType))
            .build()

        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    continuation.resumeWith(runCatching { response.use { readCompletion(it) } })
                }
            })
        }
    }

    private fun readCompletion(response: Response): String {
        if (!response.isSuccessful) throw OpenRouterException("OpenRouter вернул HTTP ${response.code}.", response.code)
        val body = response.body?.string().orEmpty()
        val completion = try {
            json.decodeFromString(CompletionResponse.serializer(), body)
        } catch (_: SerializationException) {
            throw OpenRouterException("OpenRouter вернул ответ в неизвестном формате.")
        }
        val choice = completion.choices.firstOrNull()
        if (completion.error != null || choice?.error != null) {
            throw OpenRouterException("OpenRouter не смог завершить генерацию.")
        }
        if (choice?.finishReason == "length") {
            throw OpenRouterException("OpenRouter вернул обрезанный ответ.")
        }
        return choice?.message?.content?.takeIf { it.isNotBlank() }
            ?: throw OpenRouterException("Модель вернула пустой ответ.")
    }

    private companion object {
        const val ENDPOINT = "https://openrouter.ai/api/v1/chat/completions"
        val jsonType = "application/json".toMediaType()
        val json = Json { ignoreUnknownKeys = true }
        val sharedClient = OkHttpClient.Builder()
            .callTimeout(60, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
    }
}

class OpenRouterException internal constructor(
    message: String,
    val statusCode: Int? = null,
) : IOException(message)

@Serializable
private data class CompletionRequest(val model: String, val messages: List<Message>, val stream: Boolean)

@Serializable
private data class Message(val role: String, val content: String)

@Serializable
private data class CompletionResponse(
    val choices: List<Choice> = emptyList(),
    val error: JsonElement? = null,
)

@Serializable
private data class Choice(
    val message: ResponseMessage? = null,
    @SerialName("finish_reason") val finishReason: String? = null,
    val error: JsonElement? = null,
)

@Serializable
private data class ResponseMessage(val content: String? = null)
