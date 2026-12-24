package com.meh.ai.assistant.domain
import com.meh.ai.connectivity.domain.InternetLink

class AssistantReducer {
    private var nextId = 1L

    fun reduce(state: AssistantUiState, event: AssistantEvent): AssistantUiState {
        val next = when (event) {
            is AssistantEvent.UpdateDraft -> updateDraft(state, event.text)
            is AssistantEvent.SendPrompt -> sendPrompt(state, event.text, state.mode)
            AssistantEvent.Retry -> {
                val mode = state.retryMode
                val prompt = state.retryPrompt
                if (mode == null || prompt == null) state else sendPrompt(state, prompt, mode)
            }
            is AssistantEvent.ShowBanner -> state.copy(banner = event.banner)
            AssistantEvent.LocalModelImportStarted -> state.copy(localModelImporting = true, localModelError = null)
            is AssistantEvent.LocalModelImportFailed -> state.copy(localModelImporting = false, localModelError = event.message)
            AssistantEvent.CancelRun -> cancelRun(state)
            is AssistantEvent.ToggleTrace -> toggleTrace(state, event.turnId)
            AssistantEvent.ApprovePending -> approvePending(state)
            AssistantEvent.RejectPending -> rejectPending(state)
            AssistantEvent.DismissApprovalDialog -> dismissApprovalDialog(state)
            AssistantEvent.ShowApprovalDialog -> showApprovalDialog(state)
            is AssistantEvent.SwitchMode -> switchMode(state, event.mode)
            is AssistantEvent.ConnectivityChanged -> connectivityChanged(state, event.link)
            is AssistantEvent.UpdateLocalModel -> updateLocalModel(state, event.label)
            is AssistantEvent.UpdateCloudModel -> state.copy(cloudModelLabel = event.label)
            is AssistantEvent.UpdateApiKey -> updateApiKey(state, event.key)
            AssistantEvent.StartChat -> startChat(state)
            is AssistantEvent.OpenChat -> openChat(state, event.id)
            is AssistantEvent.DeleteChat -> deleteChat(state, event.id)
            AssistantEvent.ConsumeError -> consumeError(state)
            is AssistantEvent.ApplyStep -> applyStep(state, event.step, event.sessionId)
            is AssistantEvent.FinishRun -> finishRun(state, event.answer, event.sessionId)
            is AssistantEvent.FailRun -> failRun(state, event.reason, event.sessionId)
        }
        if (next === state) return state
        return applyRoute(next).withActiveSaved()
    }

    private fun updateDraft(state: AssistantUiState, text: String): AssistantUiState {
        if (state.runPhase == RunPhase.WAITING_FOR_USER_APPROVAL) return state
        return state.copy(draft = text)
    }

    private fun sendPrompt(state: AssistantUiState, text: String, mode: InferenceMode): AssistantUiState {
        val prompt = text.trim()
        if (prompt.isEmpty() || !state.runPhase.acceptsNewPrompt) return state
        val user = ChatItem.UserMessage(id = newId(), text = prompt)
        val turn = ChatItem.AgentTurn(
            id = newId(),
            steps = emptyList(),
            finalAnswer = null,
            traceExpanded = true,
            mode = mode,
            modelLabel = state.copy(mode = mode).modelLabel,
        )
        return state.copy(
            items = state.items + user + turn,
            mode = mode,
            runPhase = RunPhase.INFERRING,
            draft = "",
            banner = null,
            retryPrompt = prompt,
            pendingApproval = null,
            approvalDialogVisible = false,
        )
    }

    private fun cancelRun(state: AssistantUiState): AssistantUiState {
        if (state.runPhase != RunPhase.INFERRING) return state
        return state.updateLatestTurn { turn ->
            val steps = if (turn.steps.isEmpty()) {
                listOf(stoppedStep(index = 1))
            } else {
                turn.steps.mapIndexed { index, step ->
                    if (index == turn.steps.lastIndex) step.observed(StoppedObservation, ObservationStatus.Error) else step
                }
            }
            turn.copy(steps = steps, traceExpanded = true)
        }.copy(
            runPhase = RunPhase.FAILED,
            banner = AssistantBanner.RunStopped,
        )
    }

    private fun toggleTrace(state: AssistantUiState, turnId: String): AssistantUiState {
        return state.copy(
            items = state.items.map { item ->
                if (item is ChatItem.AgentTurn && item.id == turnId) {
                    item.copy(traceExpanded = !item.traceExpanded)
                } else {
                    item
                }
            },
        )
    }

    private fun approvePending(state: AssistantUiState): AssistantUiState {
        if (state.pendingApproval == null || state.runPhase != RunPhase.WAITING_FOR_USER_APPROVAL) return state
        return state.updateLatestTurn { turn ->
            turn.copy(
                steps = turn.steps.map { step ->
                    if (step.observationStatus == ObservationStatus.WaitingApproval) {
                        step.observed(text = null, status = ObservationStatus.Pending)
                    } else {
                        step
                    }
                },
                traceExpanded = true,
            )
        }.copy(
            runPhase = RunPhase.INFERRING,
            pendingApproval = null,
            approvalDialogVisible = false,
        )
    }

    private fun rejectPending(state: AssistantUiState): AssistantUiState {
        val pending = state.pendingApproval ?: return state
        if (state.runPhase != RunPhase.WAITING_FOR_USER_APPROVAL) return state
        return state.updateLatestTurn { turn ->
            val steps = if (turn.steps.isEmpty()) {
                listOf(
                    ReActStep(
                        index = 1,
                        thought = "",
                        action = pending.tool,
                        actionInput = pending.actionInputJson,
                        observation = RejectedObservation,
                        observationStatus = ObservationStatus.Rejected,
                        requiresApproval = true,
                    ),
                )
            } else {
                val target = turn.steps.indexOfLast {
                    it.observationStatus == ObservationStatus.WaitingApproval
                }.let { index -> if (index >= 0) index else turn.steps.lastIndex }
                turn.steps.mapIndexed { index, step ->
                    if (index == target) step.observed(RejectedObservation, ObservationStatus.Rejected) else step
                }
            }
            turn.copy(
                steps = steps,
                finalAnswer = RejectedAnswer,
                traceExpanded = false,
            )
        }.copy(
            runPhase = RunPhase.REJECTED_BY_USER,
            pendingApproval = null,
            approvalDialogVisible = false,
        )
    }

    private fun dismissApprovalDialog(state: AssistantUiState): AssistantUiState {
        if (state.runPhase != RunPhase.WAITING_FOR_USER_APPROVAL) return state
        return state.copy(approvalDialogVisible = false)
    }

    private fun showApprovalDialog(state: AssistantUiState): AssistantUiState {
        if (state.pendingApproval == null || state.runPhase != RunPhase.WAITING_FOR_USER_APPROVAL) return state
        return state.copy(approvalDialogVisible = true)
    }

    private fun switchMode(state: AssistantUiState, mode: InferenceMode): AssistantUiState {
        if (!state.runPhase.modeSwitchEnabled || state.preferredMode == mode) return state
        return when (mode) {
            InferenceMode.CLOUD -> if (state.hasApiKey) {
                state.copy(preferredMode = mode, banner = null)
            } else {
                state.copy(banner = AssistantBanner.MissingApiKey)
            }

            InferenceMode.LOCAL -> state.copy(preferredMode = mode, banner = null)
        }
    }

    private fun connectivityChanged(state: AssistantUiState, link: InternetLink): AssistantUiState {
        val offline = link == InternetLink.Unavailable
        if (state.cloudOffline == offline) return state
        return state.copy(cloudOffline = offline)
    }

    private fun applyRoute(state: AssistantUiState): AssistantUiState {
        if (!state.runPhase.modeSwitchEnabled) return state
        val resolved = InferenceRoute.effective(
            preferred = state.preferredMode,
            offline = state.cloudOffline,
            cloudAllowed = state.hasApiKey,
        )
        return if (resolved == state.mode) state else state.copy(mode = resolved)
    }

    private fun updateLocalModel(state: AssistantUiState, label: String): AssistantUiState {
        return state.copy(localModelLabel = label, hasLocalModel = label.isNotBlank(),
            localModelImporting = false, localModelError = null,
            banner = state.banner.takeUnless { it == AssistantBanner.LocalUnavailable })
    }

    private fun updateApiKey(state: AssistantUiState, key: String): AssistantUiState {
        val hasKey = key.isNotBlank()
        val droppedCloud = !hasKey &&
            (state.mode == InferenceMode.CLOUD || state.preferredMode == InferenceMode.CLOUD)
        val banner = when {
            hasKey && state.banner == AssistantBanner.MissingApiKey -> null
            droppedCloud -> AssistantBanner.MissingApiKey
            else -> state.banner
        }
        return state.copy(
            apiKey = key,
            hasApiKey = hasKey,
            preferredMode = if (droppedCloud) InferenceMode.LOCAL else state.preferredMode,
            mode = if (droppedCloud) InferenceMode.LOCAL else state.mode,
            banner = banner,
        )
    }

    private fun startChat(state: AssistantUiState): AssistantUiState {
        val current = state.toSession()
        val alreadyFresh = current.items.isEmpty() &&
            current.draft.isBlank() &&
            current.pendingApproval == null &&
            current.banner == null &&
            current.runPhase.acceptsNewPrompt
        if (alreadyFresh) return state
        val saved = state.sessions.replaced(state.activeSessionId, current)
        val created = ChatSession(id = newChatId())
        return state.showing(created).copy(sessions = listOf(created) + saved)
    }

    private fun openChat(state: AssistantUiState, id: String): AssistantUiState {
        if (id == state.activeSessionId) return state
        val saved = state.sessions.replaced(state.activeSessionId, state.toSession())
        val target = saved.find { it.id == id } ?: return state
        return state.showing(target).copy(sessions = saved)
    }

    private fun deleteChat(state: AssistantUiState, id: String): AssistantUiState {
        val saved = state.sessions.replaced(state.activeSessionId, state.toSession())
        if (saved.none { it.id == id }) return state
        if (saved.size == 1) {
            val cleared = ChatSession(id = saved.single().id)
            return state.showing(cleared).copy(sessions = listOf(cleared))
        }
        val remaining = saved.filter { it.id != id }
        if (id != state.activeSessionId) return state.copy(sessions = remaining)
        return state.showing(remaining.first()).copy(sessions = remaining)
    }

    private fun applyStep(state: AssistantUiState, step: ReActStep, sessionId: String?): AssistantUiState {
        return updateRunningSession(state, sessionId) { session ->
            session.updateLatestTurn { turn ->
                turn.copy(steps = turn.steps.upsert(step), traceExpanded = true)
            }
        }
    }

    private fun finishRun(state: AssistantUiState, answer: String, sessionId: String?): AssistantUiState {
        return updateRunningSession(state, sessionId) { session ->
            session.withAnswer(answer)
        }
    }

    private fun failRun(state: AssistantUiState, reason: String, sessionId: String?): AssistantUiState {
        return updateRunningSession(state, sessionId) { session ->
            session.updateLatestTurn { turn ->
                turn.copy(steps = turn.steps.withFailure(reason), traceExpanded = true)
            }.copy(
                runPhase = RunPhase.FAILED,
                banner = AssistantBanner.RunFailed,
            )
        }
    }

    private fun updateRunningSession(
        state: AssistantUiState,
        sessionId: String?,
        transform: (ChatSession) -> ChatSession,
    ): AssistantUiState {
        val targetId = sessionId ?: state.activeSessionId
        if (targetId == state.activeSessionId) {
            if (state.runPhase != RunPhase.INFERRING) return state
            return state.showing(transform(state.toSession()))
        }
        val sessions = state.sessions.map { session ->
            if (session.id == targetId && session.runPhase == RunPhase.INFERRING) {
                transform(session)
            } else {
                session
            }
        }
        if (sessions == state.sessions) return state
        return state.copy(sessions = sessions)
    }

    private fun consumeError(state: AssistantUiState): AssistantUiState {
        val phase = if (state.runPhase == RunPhase.FAILED) RunPhase.IDLE else state.runPhase
        return state.copy(banner = null, runPhase = phase)
    }

    private fun newId(): String = (nextId++).toString()

    private fun newChatId(): String = "chat-${newId()}"

    private fun stoppedStep(index: Int) = ReActStep(
        index = index,
        thought = "",
        action = null,
        actionInput = null,
        observation = StoppedObservation,
        observationStatus = ObservationStatus.Error,
        requiresApproval = false,
    )

    private companion object {
        const val StoppedObservation = "Остановлено"
        const val RejectedObservation = "Пользователь отклонил вызов"
        const val RejectedAnswer = "Остановился: действие отклонено"
    }
}

private fun ReActStep.observed(text: String?, status: ObservationStatus): ReActStep {
    return copy(observation = text, observationStatus = status)
}

private fun AssistantUiState.toSession(): ChatSession {
    return ChatSession(
        id = activeSessionId,
        title = chatTitle(items),
        items = items,
        draft = draft,
        runPhase = runPhase,
        pendingApproval = pendingApproval,
        approvalDialogVisible = approvalDialogVisible,
        banner = banner,
        retryPrompt = retryPrompt,
    )
}

private fun AssistantUiState.withActiveSaved(): AssistantUiState {
    val snapshot = toSession()
    val updated = if (sessions.any { it.id == activeSessionId }) {
        sessions.replaced(activeSessionId, snapshot)
    } else {
        listOf(snapshot) + sessions
    }
    return if (updated == sessions) this else copy(sessions = updated)
}

private fun AssistantUiState.showing(session: ChatSession): AssistantUiState {
    return copy(
        activeSessionId = session.id,
        items = session.items,
        draft = session.draft,
        runPhase = session.runPhase,
        pendingApproval = session.pendingApproval,
        approvalDialogVisible = session.approvalDialogVisible,
        banner = session.banner,
        retryPrompt = session.retryPrompt,
    )
}

private fun List<ChatSession>.replaced(id: String, session: ChatSession): List<ChatSession> {
    if (none { it.id == id }) return listOf(session) + this
    return map { if (it.id == id) session else it }
}

private fun ChatSession.withAnswer(answer: String): ChatSession {
    val index = items.indexOfLast { it is ChatItem.AgentTurn }
    if (index < 0) return copy(runPhase = RunPhase.COMPLETED, title = chatTitle(items), banner = null)
    val updated = items.toMutableList()
    val turn = updated[index] as ChatItem.AgentTurn
    updated[index] = turn.copy(finalAnswer = answer, traceExpanded = false)
    return copy(
        items = updated,
        runPhase = RunPhase.COMPLETED,
        title = chatTitle(updated),
        banner = null,
    )
}

private fun ChatSession.updateLatestTurn(
    transform: (ChatItem.AgentTurn) -> ChatItem.AgentTurn,
): ChatSession {
    val index = items.indexOfLast { it is ChatItem.AgentTurn }
    if (index < 0) return this
    val updated = items.toMutableList()
    updated[index] = transform(items[index] as ChatItem.AgentTurn)
    return copy(items = updated, title = chatTitle(updated))
}

private fun List<ReActStep>.upsert(step: ReActStep): List<ReActStep> {
    val index = indexOfLast { it.index == step.index }
    if (index < 0) return this + step
    return mapIndexed { current, existing -> if (current == index) step else existing }
}

private fun List<ReActStep>.withFailure(reason: String): List<ReActStep> {
    val last = lastOrNull()
    if (last == null) {
        return listOf(failureStep(index = 1, reason = reason))
    }
    if (last.observationStatus == ObservationStatus.Pending) {
        return dropLast(1) + last.observed(reason, ObservationStatus.Error)
    }
    return this + failureStep(index = last.index + 1, reason = reason)
}

private fun failureStep(index: Int, reason: String) = ReActStep(
    index = index,
    thought = "",
    action = null,
    actionInput = null,
    observation = reason,
    observationStatus = ObservationStatus.Error,
    requiresApproval = false,
)

private fun AssistantUiState.updateLatestTurn(
    transform: (ChatItem.AgentTurn) -> ChatItem.AgentTurn,
): AssistantUiState {
    val index = items.indexOfLast { it is ChatItem.AgentTurn }
    if (index < 0) return this
    val updated = items.toMutableList()
    updated[index] = transform(items[index] as ChatItem.AgentTurn)
    return copy(items = updated)
}
