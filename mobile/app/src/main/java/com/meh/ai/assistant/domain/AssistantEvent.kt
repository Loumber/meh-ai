package com.meh.ai.assistant.domain
import com.meh.ai.connectivity.domain.InternetLink

sealed interface AssistantEvent {
    data class UpdateDraft(val text: String) : AssistantEvent
    data class SendPrompt(val text: String) : AssistantEvent
    data object Retry : AssistantEvent
    data class ShowBanner(val banner: AssistantBanner) : AssistantEvent
    data object LocalModelImportStarted : AssistantEvent
    data class LocalModelImportFailed(val message: String) : AssistantEvent
    data object CancelRun : AssistantEvent
    data class ToggleTrace(val turnId: String) : AssistantEvent
    data object ApprovePending : AssistantEvent
    data object RejectPending : AssistantEvent
    data object DismissApprovalDialog : AssistantEvent
    data object ShowApprovalDialog : AssistantEvent
    data class SwitchMode(val mode: InferenceMode) : AssistantEvent
    data class ConnectivityChanged(val link: InternetLink) : AssistantEvent
    data class UpdateLocalModel(val label: String) : AssistantEvent
    data class UpdateCloudModel(val label: String) : AssistantEvent
    data class UpdateApiKey(val key: String) : AssistantEvent
    data object StartChat : AssistantEvent
    data class OpenChat(val id: String) : AssistantEvent
    data class DeleteChat(val id: String) : AssistantEvent
    data object ConsumeError : AssistantEvent
    data class ApplyStep(val step: ReActStep, val sessionId: String? = null) : AssistantEvent
    data class FinishRun(val answer: String, val sessionId: String? = null) : AssistantEvent
    data class FailRun(val reason: String, val sessionId: String? = null) : AssistantEvent
}
