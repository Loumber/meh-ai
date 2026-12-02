package com.meh.ai.assistant.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.meh.ai.assistant.domain.AssistantEvent
import com.meh.ai.assistant.domain.AssistantUiState
import com.meh.ai.assistant.domain.RunPhase
import com.meh.ai.assistant.domain.chatTitle

@Composable
internal fun ChatDrawer(
    state: AssistantUiState,
    onEvent: (AssistantEvent) -> Unit,
    onOpenSettings: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Text(
            text = "Чаты",
            style = MaterialTheme.typography.titleMedium,
            color = colors.onBackground,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
        )
        DrawerRow(
            label = "Новый чат",
            icon = {
                Icon(Icons.Outlined.Add, contentDescription = null, tint = colors.onSurface)
            },
            onClick = {
                onEvent(AssistantEvent.StartChat)
                onClose()
            },
        )
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(vertical = 4.dp),
        ) {
            items(items = state.sessions, key = { it.id }) { session ->
                val active = session.id == state.activeSessionId
                val title = if (active) chatTitle(state.items) else session.title
                val phase = if (active) state.runPhase else session.runPhase
                ChatRow(
                    title = title,
                    phase = phase,
                    selected = active,
                    onOpen = {
                        onEvent(AssistantEvent.OpenChat(session.id))
                        onClose()
                    },
                    onDelete = { onEvent(AssistantEvent.DeleteChat(session.id)) },
                )
            }
        }
        HorizontalDivider(thickness = 1.dp, color = colors.outlineVariant)
        DrawerRow(
            label = "Настройки",
            icon = {
                Icon(Icons.Outlined.Settings, contentDescription = null, tint = colors.onSurface)
            },
            onClick = onOpenSettings,
        )
    }
}

@Composable
private fun ChatRow(
    title: String,
    phase: RunPhase,
    selected: Boolean,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val phaseLabel = when (phase) {
        RunPhase.INFERRING -> "идёт вывод"
        RunPhase.WAITING_FOR_USER_APPROVAL -> "ожидает подтверждения"
        else -> null
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .clip(MehShapes.control)
            .background(if (selected) colors.surfaceContainerHigh else colors.background)
            .clickable(onClick = onOpen)
            .semantics {
                role = Role.Button
                this.selected = selected
            }
            .padding(start = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (phaseLabel != null) {
                Text(
                    text = phaseLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        IconButton(onClick = onDelete) {
            Icon(
                imageVector = Icons.Outlined.Delete,
                contentDescription = "Удалить чат",
                tint = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DrawerRow(
    label: String,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .semantics { role = Role.Button }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        icon()
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurface,
        )
    }
}
