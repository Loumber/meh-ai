package com.meh.ai.assistant.presentation

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.meh.ai.assistant.data.InferenceLlmService
import com.meh.ai.assistant.data.InvalidGgufException
import com.meh.ai.assistant.data.LocalModelStore
import com.meh.ai.assistant.domain.AssistantBanner
import com.meh.ai.assistant.domain.AssistantEvent
import com.meh.ai.assistant.domain.AssistantReducer
import com.meh.ai.assistant.domain.AssistantUiState
import com.meh.ai.assistant.domain.RunPhase
import com.meh.ai.assistant.domain.ChatItem
import com.meh.ai.assistant.domain.InferenceMode
import com.meh.ai.connectivity.domain.ConnectivityObserver
import com.mehmat.assistant.agent.AgentOrchestrator
import com.mehmat.assistant.agent.AgentRunEvent
import com.mehmat.assistant.agent.AgentToolRegistry
import com.meh.ai.inference.ChatMessage
import com.meh.ai.inference.ChatRole
import com.meh.ai.inference.InferenceEngine
import com.meh.ai.inference.local.LocalInferenceEngine
import com.meh.ai.inference.local.LocalInferenceException
import com.meh.ai.inference.openrouter.OpenRouterException
import com.meh.ai.inference.openrouter.OpenRouterInferenceEngine
import com.mehmat.assistant.agent.FakeToolRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class AssistantViewModel @JvmOverloads constructor(
    private val reducer: AssistantReducer = AssistantReducer(),
    connectivity: ConnectivityObserver? = null,
    private val toolRegistry: AgentToolRegistry = FakeToolRegistry(),
    private val reactLoop: AgentOrchestrator? = null,
    private val localModelStore: LocalModelStore? = null,
    private val createCloudEngine: (String, String) -> InferenceEngine = ::OpenRouterInferenceEngine,
) : ViewModel() {
    private val _uiState = MutableStateFlow(AssistantUiState())
    val uiState: StateFlow<AssistantUiState> = _uiState.asStateFlow()
    private val runJobs = mutableMapOf<String, Job>()

    private var localEngine: LocalInferenceEngine? = null

    init {
        localModelStore?.displayName()?.let { dispatch(AssistantEvent.UpdateLocalModel(it)) }
        connectivity?.let { source ->
            viewModelScope.launch {
                source.observe().collect { link ->
                    _uiState.value = reducer.reduce(
                        _uiState.value,
                        AssistantEvent.ConnectivityChanged(link),
                    )
                }
            }
        }
    }

    fun onEvent(event: AssistantEvent) {
        when (event) {
            AssistantEvent.CancelRun -> cancelRun(_uiState.value.activeSessionId)
            is AssistantEvent.DeleteChat -> cancelRun(event.id)
            else -> Unit
        }
        val before = _uiState.value
        val mode = when (event) {
            is AssistantEvent.SendPrompt -> before.mode
            AssistantEvent.Retry -> before.retryMode
            else -> null
        }
        if (mode != null && reactLoop == null) {
            if (before.importBlocks(mode)) return
            val blocker = when {
                mode == InferenceMode.LOCAL && !before.hasLocalModel -> AssistantBanner.LocalUnavailable
                mode == InferenceMode.CLOUD && !before.hasApiKey -> AssistantBanner.MissingApiKey
                mode == InferenceMode.CLOUD && before.cloudOffline -> AssistantBanner.CloudOffline
                else -> null
            }
            if (blocker != null) {
                dispatch(AssistantEvent.ShowBanner(blocker))
                return
            }
        }
        dispatch(event)
        val state = _uiState.value
        if (mode != null && state.runPhase == RunPhase.INFERRING && state.items.size > before.items.size) {
            val user = state.items[state.items.lastIndex - 1] as ChatItem.UserMessage
            startRun(state, user.text, mode, before.items)
        }
    }

    fun importLocalModel(uri: Uri) {
        val store = localModelStore ?: return
        if (_uiState.value.localModelImporting) return
        if (runJobs.isNotEmpty()) {
            dispatch(AssistantEvent.LocalModelImportFailed("Дождитесь завершения текущего запроса."))
            return
        }
        dispatch(AssistantEvent.LocalModelImportStarted)
        localEngine?.close()
        localEngine = null
        viewModelScope.launch {
            try {
                dispatch(AssistantEvent.UpdateLocalModel(store.import(uri)))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: InvalidGgufException) {
                dispatch(AssistantEvent.LocalModelImportFailed("Выбранный файл не похож на GGUF."))
            } catch (_: LocalInferenceException) {
                dispatch(AssistantEvent.LocalModelImportFailed("Не удалось загрузить выбранную GGUF-модель."))
            } catch (_: IOException) {
                dispatch(AssistantEvent.LocalModelImportFailed("Не удалось скопировать GGUF. Проверьте свободное место."))
            } catch (_: SecurityException) {
                dispatch(AssistantEvent.LocalModelImportFailed("Нет доступа к выбранному файлу."))
            }
        }
    }

    override fun onCleared() {
        runJobs.values.forEach { it.cancel() }
        runJobs.clear()
        localEngine?.close()
    }

    private fun startRun(state: AssistantUiState, prompt: String, mode: InferenceMode, previous: List<ChatItem>) {
        val sessionId = state.activeSessionId
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val loop = reactLoop ?: AgentOrchestrator(
                    llmService = InferenceLlmService(engineFor(state, mode), toolRegistry, conversation(previous, mode)),
                    toolRegistry = toolRegistry,
                )
                var finished = false
                loop.runAgent(prompt).collect { event ->
                    when (event) {
                        is AgentRunEvent.Step -> dispatch(
                            AssistantEvent.ApplyStep(event.step.toUiStep(), sessionId),
                        )
                        is AgentRunEvent.Completed -> {
                            finished = true
                            dispatch(AssistantEvent.FinishRun(event.answer, sessionId))
                        }
                        is AgentRunEvent.Failed -> {
                            finished = true
                            dispatch(AssistantEvent.FailRun(event.reason, sessionId))
                        }
                    }
                }
                if (!finished) {
                    dispatch(
                        AssistantEvent.FailRun(
                            reason = "Прогон завершился без ответа.",
                            sessionId = sessionId,
                        ),
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                ensureActive()
                dispatch(
                    AssistantEvent.FailRun(
                        reason = failureMessage(error),
                        sessionId = sessionId,
                    ),
                )
            } finally {
                if (runJobs[sessionId] === coroutineContext.job) runJobs.remove(sessionId)
            }
        }
        runJobs[sessionId] = job
        job.start()
    }

    private fun engineFor(state: AssistantUiState, mode: InferenceMode): InferenceEngine = when (mode) {
        InferenceMode.CLOUD -> createCloudEngine(state.apiKey.trim(), state.modelLabel)
        InferenceMode.LOCAL -> localEngine ?: LocalInferenceEngine(
            checkNotNull(localModelStore).file,
        ).also { localEngine = it }
    }

    private fun conversation(items: List<ChatItem>, mode: InferenceMode): List<ChatMessage> =
        items.zipWithNext().mapNotNull { (first, second) ->
            val user = first as? ChatItem.UserMessage ?: return@mapNotNull null
            val turn = second as? ChatItem.AgentTurn ?: return@mapNotNull null
            if (mode == InferenceMode.CLOUD && turn.mode == InferenceMode.LOCAL) return@mapNotNull null
            val answer = turn.finalAnswer ?: return@mapNotNull null
            listOf(ChatMessage(ChatRole.USER, user.text), ChatMessage(ChatRole.ASSISTANT, answer))
        }.takeLast(10).flatten()

    private fun failureMessage(error: Exception): String = when (error) {
        is OpenRouterException -> when (error.statusCode) {
            401, 403 -> "Проверьте ключ OpenRouter и доступ к модели."
            429 -> "OpenRouter ограничил частоту запросов. Повторите позже."
            else -> error.message ?: "Ошибка OpenRouter."
        }
        is LocalInferenceException -> "Локальный инференс завершился ошибкой (${error.message})."
        is IOException -> "Не удалось связаться с OpenRouter."
        else -> "Ошибка цикла агента."
    }

    private fun dispatch(event: AssistantEvent) {
        _uiState.value = reducer.reduce(_uiState.value, event)
    }

    private fun cancelRun(sessionId: String) {
        runJobs.remove(sessionId)?.cancel()
    }
}
