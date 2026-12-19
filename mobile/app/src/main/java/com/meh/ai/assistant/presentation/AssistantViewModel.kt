package com.meh.ai.assistant.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mehmat.assistant.agent.FakeLlmService
import com.mehmat.assistant.agent.FakeToolRegistry
import com.meh.ai.assistant.domain.AssistantEvent
import com.meh.ai.assistant.domain.AssistantReducer
import com.meh.ai.assistant.domain.AssistantUiState
import com.meh.ai.assistant.domain.RunPhase
import com.meh.ai.connectivity.domain.ConnectivityObserver
import com.mehmat.assistant.agent.AgentOrchestrator
import com.mehmat.assistant.agent.AgentToolRegistry
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class AssistantViewModel @JvmOverloads constructor(
    private val reducer: AssistantReducer = AssistantReducer(),
    connectivity: ConnectivityObserver? = null,
    toolRegistry: AgentToolRegistry = FakeToolRegistry(),
) : ViewModel() {
    // Kept with the assistant lifecycle so production LLM/tool adapters can be
    // supplied here without coupling the UI reducer to the agent core.
    private val reactLoop = AgentOrchestrator(
        llmService = FakeLlmService(),
        toolRegistry = toolRegistry,
    )

    private val _uiState = MutableStateFlow(AssistantUiState())
    val uiState: StateFlow<AssistantUiState> = _uiState.asStateFlow()
    private val mockJobs = mutableMapOf<String, Job>()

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
            AssistantEvent.CancelRun -> cancelMock(_uiState.value.activeSessionId)
            is AssistantEvent.DeleteChat -> cancelMock(event.id)
            else -> Unit
        }
        _uiState.value = reducer.reduce(_uiState.value, event)
        if (event is AssistantEvent.SendPrompt && _uiState.value.runPhase == RunPhase.INFERRING) {
            val sessionId = _uiState.value.activeSessionId
            cancelMock(sessionId)
            mockJobs[sessionId] = viewModelScope.launch {
                val answer = reactLoop.runAgent(userGoal = event.text)
                _uiState.value = reducer.reduce(
                    _uiState.value,
                    AssistantEvent.FinishRun(answer, sessionId),
                )
                mockJobs.remove(sessionId)
            }
        }
    }

    override fun onCleared() {
        mockJobs.values.forEach { it.cancel() }
        mockJobs.clear()
    }

    private fun cancelMock(sessionId: String) {
        mockJobs.remove(sessionId)?.cancel()
    }

    private companion object {
        const val MOCK_THINKING_MS = 1_500L
        const val MOCK_ANSWER =
            "Идут три помидора по рельсам и один кричит: Поезд! - шмяк\n- А? - шмяк\n- Чё? - шмяк"
    }
}
