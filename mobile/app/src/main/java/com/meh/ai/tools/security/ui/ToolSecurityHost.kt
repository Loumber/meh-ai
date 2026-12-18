package com.meh.ai.tools.security.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.meh.ai.tools.security.presentation.AndroidPermissionChecker
import com.meh.ai.tools.security.presentation.UIConfirmationBridge
import com.meh.ai.ui.theme.MehTheme

@Composable
fun ToolSecurityHost(
    permissionChecker: AndroidPermissionChecker,
    confirmationBridge: UIConfirmationBridge,
) {
    val permissionRequest by permissionChecker.pendingRequest.collectAsState()
    val currentRequest by rememberUpdatedState(permissionRequest)

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        currentRequest?.let { req ->
            permissionChecker.onPermissionsResult(req.id, results)
        }
    }

    LaunchedEffect(permissionRequest?.id) {
        permissionRequest?.let { req ->
            permissionLauncher.launch(req.permissions.toTypedArray())
        }
    }

    val confirmationRequest by confirmationBridge.pendingRequest.collectAsState()
    confirmationRequest?.let { req ->
        ToolConfirmationDialog(
            description = req.description,
            toolName = req.toolName,
            arguments = req.arguments.toString(),
            onConfirm = { confirmationBridge.resolve(req.id, true) },
            onDismiss = { confirmationBridge.resolve(req.id, false) },
        )
    }
}

@Composable
private fun ToolConfirmationDialog(
    description: String,
    toolName: String,
    arguments: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val blockShape = RoundedCornerShape(8.dp)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceContainer,
        titleContentColor = colors.onSurface,
        textContentColor = colors.onSurfaceVariant,
        title = {
            Text(
                text = "Подтвердите действие",
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column {
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurface,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(blockShape)
                        .background(colors.surfaceContainerLowest)
                        .border(1.dp, colors.outline, blockShape)
                        .padding(10.dp),
                ) {
                    Text(
                        text = toolName,
                        style = MehTheme.mono.label,
                        color = colors.tertiary,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = arguments,
                        style = MehTheme.mono.body,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            DialogActionButton(
                text = "Разрешить",
                color = colors.primary,
                onClick = onConfirm,
            )
        },
        dismissButton = {
            DialogActionButton(
                text = "Отмена",
                color = colors.error,
                onClick = onDismiss,
            )
        },
    )
}

@Composable
private fun DialogActionButton(
    text: String,
    color: Color,
    onClick: () -> Unit,
) {
    TextButton(onClick = onClick) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = color,
        )
    }
}
