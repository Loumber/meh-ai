package com.meh.ai.assistant.data

import com.meh.ai.tool_registry.ToolExecutionResult
import com.meh.ai.tool_registry.ToolRegistry
import com.mehmat.assistant.agent.AgentToolRegistry
import com.mehmat.assistant.agent.AgentToolResult
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

class ToolRegistryAdapter(
    private val delegate: ToolRegistry,
) : AgentToolRegistry {

    override fun getToolsJsonSchema(): JsonArray = delegate.getToolsJsonSchema()

    override suspend fun dispatch(
        callId: String,
        toolName: String,
        rawArguments: JsonObject
    ): AgentToolResult {
        return when (val result = delegate.dispatch(callId, toolName, rawArguments)) {
            is ToolExecutionResult.Success -> AgentToolResult.Success(
                callId = result.callId,
                toolName = result.toolName,
                payload = result.payload
            )

            is ToolExecutionResult.Failure -> AgentToolResult.Failure(
                callId = result.callId,
                toolName = result.toolName,
                code = AgentToolResult.ErrorCode.valueOf(result.code.name),
                message = result.message
            )
        }
    }
}