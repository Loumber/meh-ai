package com.meh.ai.assistant.presentation

import com.meh.ai.assistant.domain.ObservationStatus
import com.meh.ai.assistant.domain.ReActStep
import com.mehmat.assistant.agent.AgentObservationStatus
import com.mehmat.assistant.agent.AgentTraceStep

internal fun AgentTraceStep.toUiStep(): ReActStep {
    return ReActStep(
        index = index,
        thought = thought,
        action = action,
        actionInput = actionInput,
        observation = observation,
        observationStatus = observationStatus.toUiStatus(),
        requiresApproval = false,
    )
}

private fun AgentObservationStatus.toUiStatus(): ObservationStatus = when (this) {
    AgentObservationStatus.Pending -> ObservationStatus.Pending
    AgentObservationStatus.Success -> ObservationStatus.Success
    AgentObservationStatus.Error -> ObservationStatus.Error
}
