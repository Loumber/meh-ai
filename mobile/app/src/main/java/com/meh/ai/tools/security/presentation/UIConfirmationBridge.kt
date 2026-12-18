package com.meh.ai.tools.security.presentation

import com.meh.ai.tool_registry.ToolDescriptor
import com.meh.ai.tool_registry.security.UserConfirmationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import java.util.UUID

data class ConfirmationUiRequest(
    val id: String = UUID.randomUUID().toString(),
    val toolName: String,
    val description: String,
    val arguments: JsonObject,
    val deferred: CompletableDeferred<Boolean>
)

class UIConfirmationBridge : UserConfirmationProvider {
    private val mutex = Mutex()
    private val _pendingRequest = MutableStateFlow<ConfirmationUiRequest?>(null)
    val pendingRequest: StateFlow<ConfirmationUiRequest?> = _pendingRequest.asStateFlow()

    override suspend fun requestConfirmation(
        descriptor: ToolDescriptor,
        args: JsonObject,
    ): Boolean = mutex.withLock {
        val request = ConfirmationUiRequest(
            toolName = descriptor.name,
            description = descriptor.description,
            arguments = args,
            deferred = CompletableDeferred(),
        )
        _pendingRequest.value = request

        try {
            request.deferred.await()
        } finally {
            if (_pendingRequest.value?.id == request.id) {
                _pendingRequest.value = null
            }
        }
    }

    fun resolve(requestId: String, approved: Boolean) {
        val current = _pendingRequest.value ?: return
        if (current.id == requestId) {
            current.deferred.complete(approved)
        }
    }
}