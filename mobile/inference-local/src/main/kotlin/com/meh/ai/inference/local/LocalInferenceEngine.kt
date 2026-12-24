package com.meh.ai.inference.local

import com.meh.ai.inference.ChatMessage
import com.meh.ai.inference.InferenceEngine
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.concurrent.Executors

class LocalInferenceEngine(private val modelFile: File) : InferenceEngine, AutoCloseable {
    private val worker = Executors.newSingleThreadExecutor()
    private var closed = false
    // Only the worker accesses the model. Each call owns its native context and sampler.
    private var model = 0L

    override suspend fun generate(messages: List<ChatMessage>): String {
        val input = messages.flatMap { message ->
            listOf(message.role.name.lowercase().encodeToByteArray(), message.content.encodeToByteArray())
        }.toTypedArray()

        return withModel { handle ->
            LlamaJni.generate(model, input, handle).decodeToString(throwOnInvalidSequence = true)
        }
    }

    suspend fun prepare() {
        withModel { }
    }

    private suspend fun <T> withModel(useModel: (request: Long) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val request = NativeRequest()
            continuation.invokeOnCancellation { request.cancel() }
            synchronized(this) {
                if (closed) throw LocalInferenceException("closed")
                worker.execute {
                    if (!continuation.isActive) return@execute
                    val result = runCatching {
                        try {
                            val handle = request.open()
                            if (model == 0L) {
                                model = LlamaJni.load(modelFile.absolutePath.encodeToByteArray(), handle)
                            }
                            useModel(handle)
                        } catch (_: LinkageError) {
                            throw LocalInferenceException("runtime-unavailable")
                        } finally {
                            request.close()
                        }
                    }
                    continuation.resumeWith(result)
                }
            }
        }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        worker.execute {
            if (model != 0L) LlamaJni.freeModel(model)
        }
        worker.shutdown()
    }
}

class LocalInferenceException(message: String) : Exception(message)

private class NativeRequest {
    private var handle = 0L
    private var cancelled = false

    @Synchronized
    fun open(): Long {
        handle = LlamaJni.newRequest()
        if (cancelled) LlamaJni.cancelRequest(handle)
        return handle
    }

    @Synchronized
    fun cancel() {
        cancelled = true
        if (handle != 0L) LlamaJni.cancelRequest(handle)
    }

    @Synchronized
    fun close() {
        if (handle != 0L) {
            LlamaJni.freeRequest(handle)
            handle = 0
        }
    }
}

internal object LlamaJni {
    init {
        System.loadLibrary("meh_llama")
    }

    external fun newRequest(): Long
    external fun cancelRequest(request: Long)
    external fun freeRequest(request: Long)
    external fun load(path: ByteArray, request: Long): Long
    external fun freeModel(model: Long)
    external fun generate(model: Long, messages: Array<ByteArray>, request: Long): ByteArray
}
