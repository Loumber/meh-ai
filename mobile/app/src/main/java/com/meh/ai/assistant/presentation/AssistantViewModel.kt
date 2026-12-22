package com.meh.ai.assistant.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.meh.ai.assistant.domain.AssistantEvent
import com.meh.ai.assistant.domain.AssistantReducer
import com.meh.ai.assistant.domain.AssistantUiState
import com.meh.ai.assistant.domain.RunPhase
import com.meh.ai.assistant.domain.acceptsNewPrompt
import com.meh.ai.connectivity.domain.ConnectivityObserver
import com.mehmat.assistant.agent.AgentOrchestrator
import com.mehmat.assistant.agent.AgentRunEvent
import com.mehmat.assistant.agent.AgentToolRegistry
import com.mehmat.assistant.agent.FakeLlmService
import com.mehmat.assistant.agent.FakeToolRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class AssistantViewModel @JvmOverloads constructor(
    private val reducer: AssistantReducer = AssistantReducer(),
    connectivity: ConnectivityObserver? = null,
    toolRegistry: AgentToolRegistry = FakeToolRegistry(),
    private val reactLoop: AgentOrchestrator = AgentOrchestrator(
        llmService = FakeLlmService(),
        toolRegistry = toolRegistry,
    ),
) : ViewModel() {
    private val _uiState = MutableStateFlow(AssistantUiState())
    val uiState: StateFlow<AssistantUiState> = _uiState.asStateFlow()
    private val runJobs = mutableMapOf<String, Job>()

    init {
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
        val canStartRun = event is AssistantEvent.SendPrompt &&
            _uiState.value.runPhase.acceptsNewPrompt &&
            event.text.trim().isNotEmpty()
        _uiState.value = reducer.reduce(_uiState.value, event)
        if (canStartRun && _uiState.value.runPhase == RunPhase.INFERRING) {
            startRun(
                sessionId = _uiState.value.activeSessionId,
                prompt = event.text.trim(),
            )
        }
    }

    override fun onCleared() {
        runJobs.values.forEach { it.cancel() }
        runJobs.clear()
    }

    private fun startRun(sessionId: String, prompt: String) {
        cancelRun(sessionId)
        runJobs[sessionId] = viewModelScope.launch {
            try {
                var finished = false
                reactLoop.runAgent(prompt).collect { event ->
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
                dispatch(
                    AssistantEvent.FailRun(
                        reason = error.message ?: "Ошибка цикла агента.",
                        sessionId = sessionId,
                    ),
                )
            } finally {
                runJobs.remove(sessionId)
            }
        }
    }

    private fun dispatch(event: AssistantEvent) {
        _uiState.value = reducer.reduce(_uiState.value, event)
    }

    private fun cancelRun(sessionId: String) {
        runJobs.remove(sessionId)?.cancel()
    }
}
