package com.meh.ai.tools.di

import android.content.Context
import com.meh.ai.tool_registry.ToolRegistry
import com.meh.ai.tool_registry.interceptors.PermissionInterceptor
import com.meh.ai.tool_registry.interceptors.TimeoutInterceptor
import com.meh.ai.tool_registry.interceptors.UserConfirmationInterceptor
import com.meh.ai.tools.impl.GetCurrentTimeTool
import com.meh.ai.tools.security.presentation.AndroidPermissionChecker
import com.meh.ai.tools.security.presentation.UIConfirmationBridge

class ToolsContainer(appContext: Context) {
    val permissionChecker = AndroidPermissionChecker(appContext.applicationContext)
    val confirmationBridge = UIConfirmationBridge()

    val toolRegistry: ToolRegistry = ToolRegistry(
        interceptors = listOf(
            PermissionInterceptor(permissionChecker),
            UserConfirmationInterceptor(confirmationBridge),
            TimeoutInterceptor(timeoutMs = 15_000L),
        )
    ).apply {
        register(GetCurrentTimeTool())
    }
}