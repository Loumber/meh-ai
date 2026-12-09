package com.meh.ai.tools.impl

import com.meh.ai.tool_registry.ToolDescriptor
import com.meh.ai.tool_registry.TypedAgentTool
import com.meh.ai.tool_registry.schema.SchemaGenerator
import kotlinx.serialization.Serializable
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

@Serializable
class GetCurrentTimeArgs

@Serializable
data class GetCurrentTimeResult(
    val isoDateTime: String,
    val timeZone: String,
    val dayOfWeek: String,
)

class GetCurrentTimeTool : TypedAgentTool<GetCurrentTimeArgs, GetCurrentTimeResult> {
    override val argsSerializer = GetCurrentTimeArgs.serializer()
    override val resultSerializer = GetCurrentTimeResult.serializer()

    override val descriptor = ToolDescriptor(
        name = "get_current_time",
        description = "Возвращает текущую дату, время, день недели и часовой пояс устройства.",
        parametersSchema = SchemaGenerator.generateParametersSchema(argsSerializer.descriptor),
        requiredPermissions = emptyList(),
        isSensitive = false,
    )

    override suspend fun execute(args: GetCurrentTimeArgs): GetCurrentTimeResult {
        val timeZone = TimeZone.getDefault()
        val now = Date()

        val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).apply {
            this.timeZone = timeZone
        }
        val dayFormat = SimpleDateFormat("EEEE", Locale.US).apply {
            this.timeZone = timeZone
        }

        return GetCurrentTimeResult(
            isoDateTime = isoFormat.format(now),
            timeZone = timeZone.id,
            dayOfWeek = dayFormat.format(now).uppercase(Locale.US),
        )
    }
}