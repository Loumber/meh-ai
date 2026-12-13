package com.meh.ai.inference

enum class ChatRole {
    SYSTEM,
    USER,
    ASSISTANT
}

data class ChatMessage(val role: ChatRole, val content: String)

interface InferenceEngine {
    suspend fun generate(messages: List<ChatMessage>): String
}
