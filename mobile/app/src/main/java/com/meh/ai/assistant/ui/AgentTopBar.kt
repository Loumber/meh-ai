package com.meh.ai.assistant.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.meh.ai.assistant.domain.InferenceMode

@Composable
internal fun AgentTopBar(
    agentName: String,
    subtitle: String,
    subtitleIsError: Boolean,
    mode: InferenceMode,
    modeEnabled: Boolean,
    cloudEnabled: Boolean,
    onMode: (InferenceMode) -> Unit,
    onOpenMenu: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .background(colors.background)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onOpenMenu) {
                Icon(
                    imageVector = Icons.Outlined.Menu,
                    contentDescription = "Чаты",
                    tint = colors.onSurface,
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
            ) {
                Text(
                    text = agentName,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotEmpty()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (subtitleIsError) colors.error else colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            ModeToggle(
                mode = mode,
                enabled = modeEnabled,
                cloudEnabled = cloudEnabled,
                onMode = onMode,
            )
        }
        HorizontalDivider(thickness = 1.dp, color = colors.outlineVariant)
    }
}

@Composable
private fun ModeToggle(
    mode: InferenceMode,
    enabled: Boolean,
    cloudEnabled: Boolean,
    onMode: (InferenceMode) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .alpha(if (enabled) 1f else 0.45f)
            .clip(MehShapes.control)
            .background(colors.surfaceContainer)
            .padding(2.dp)
            .selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ModeOption(
            label = InferenceMode.LOCAL.label(),
            selected = mode == InferenceMode.LOCAL,
            enabled = enabled,
            onClick = { onMode(InferenceMode.LOCAL) },
        )
        ModeOption(
            label = InferenceMode.CLOUD.label(),
            selected = mode == InferenceMode.CLOUD,
            enabled = enabled && cloudEnabled,
            faded = enabled && !cloudEnabled,
            onClick = { onMode(InferenceMode.CLOUD) },
        )
    }
}

@Composable
private fun ModeOption(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    faded: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val background by animateColorAsState(
        targetValue = if (selected) colors.onSurface else Color.Transparent,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "mode-option",
    )
    Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
        color = if (selected) colors.background else colors.onSurfaceVariant,
        modifier = Modifier
            .alpha(if (faded) 0.45f else 1f)
            .clip(MehShapes.control)
            .background(background)
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}
