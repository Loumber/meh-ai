package com.meh.ai.tools

import android.Manifest
import android.app.Application
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import com.meh.ai.tool_registry.ToolDescriptor
import com.meh.ai.tool_registry.ToolExecutionResult
import com.meh.ai.tool_registry.TypedAgentTool
import com.meh.ai.tool_registry.schema.SchemaGenerator
import com.meh.ai.tool_registry.schema.ToolParamDescription
import com.meh.ai.tools.di.ToolsContainer
import com.meh.ai.tools.security.ui.ToolSecurityHost
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@Serializable
private data class TestSmsArgs(
    @ToolParamDescription("Номер телефона получателя")
    val phone: String,
    @ToolParamDescription("Текст сообщения")
    val text: String,
)

@Serializable
private data class TestSmsResult(
    val sent: Boolean,
    val to: String,
)

private class TestSmsTool(
    private val onExecute: () -> Unit = {},
) : TypedAgentTool<TestSmsArgs, TestSmsResult> {
    override val argsSerializer = TestSmsArgs.serializer()
    override val resultSerializer = TestSmsResult.serializer()

    override val descriptor = ToolDescriptor(
        name = "send_sms",
        description = "Отправляет SMS на указанный номер",
        parametersSchema = SchemaGenerator.generateParametersSchema(argsSerializer.descriptor),
        requiredPermissions = listOf(Manifest.permission.SEND_SMS),
        isSensitive = true,
    )

    override suspend fun execute(args: TestSmsArgs): TestSmsResult {
        onExecute()
        return TestSmsResult(sent = true, to = args.phone)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24])
class ToolsSystemIntegrationTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `container registers GetCurrentTimeTool in schema by default`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val container = ToolsContainer(app)

        val schemas = container.toolRegistry.getToolsJsonSchema()
        assertEquals(1, schemas.size)
        assertTrue(schemas.toString().contains("get_current_time"))
    }

    @Test
    fun `full flow grants permission, confirms in UI dialog, and dispatches Success`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val container = ToolsContainer(app)

        var toolExecuted = false
        container.toolRegistry.register(TestSmsTool { toolExecuted = true })

        val grantPermissionRegistryOwner = createPermissionRegistryOwner(app, granted = true)

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalActivityResultRegistryOwner provides grantPermissionRegistryOwner
            ) {
                ToolSecurityHost(
                    permissionChecker = container.permissionChecker,
                    confirmationBridge = container.confirmationBridge,
                )
            }
        }

        val rawArgs = buildJsonObject {
            put("phone", "+79991234567")
            put("text", "Привет!")
        }

        val dispatchDeferred = async {
            container.toolRegistry.dispatch(
                callId = "call_1",
                toolName = "send_sms",
                rawArguments = rawArgs,
            )
        }
        runCurrent()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Подтвердите действие").assertIsDisplayed()
        composeTestRule.onNodeWithText("Отправляет SMS на указанный номер").assertIsDisplayed()
        composeTestRule.onNodeWithText("send_sms").assertIsDisplayed()
        assertFalse(toolExecuted)

        composeTestRule.onNodeWithText("Разрешить").performClick()
        composeTestRule.waitForIdle()

        val result = dispatchDeferred.await()
        assertTrue(toolExecuted)
        assertTrue(result is ToolExecutionResult.Success)

        val payload = (result as ToolExecutionResult.Success).payload.jsonObject
        assertEquals("true", payload["sent"]?.jsonPrimitive?.content)
        assertEquals("+79991234567", payload["to"]?.jsonPrimitive?.content)
    }

    @Test
    fun `full flow returns USER_REJECTED when user declines confirmation dialog`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val container = ToolsContainer(app)

        var toolExecuted = false
        container.toolRegistry.register(TestSmsTool { toolExecuted = true })

        val grantPermissionRegistryOwner = createPermissionRegistryOwner(app, granted = true)

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalActivityResultRegistryOwner provides grantPermissionRegistryOwner
            ) {
                ToolSecurityHost(
                    permissionChecker = container.permissionChecker,
                    confirmationBridge = container.confirmationBridge,
                )
            }
        }

        val rawArgs = buildJsonObject {
            put("phone", "+79991234567")
            put("text", "Привет!")
        }

        val dispatchDeferred = async {
            container.toolRegistry.dispatch("call_2", "send_sms", rawArgs)
        }
        runCurrent()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Отмена").performClick()
        composeTestRule.waitForIdle()

        val result = dispatchDeferred.await()
        assertFalse(toolExecuted)
        assertTrue(result is ToolExecutionResult.Failure)
        assertEquals(
            ToolExecutionResult.ErrorCode.USER_REJECTED,
            (result as ToolExecutionResult.Failure).code,
        )
    }

    @Test
    fun `full flow returns PERMISSION_DENIED without showing confirmation dialog when permission denied`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val container = ToolsContainer(app)

        var toolExecuted = false
        container.toolRegistry.register(TestSmsTool { toolExecuted = true })

        val denyPermissionRegistryOwner = createPermissionRegistryOwner(app, granted = false)

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalActivityResultRegistryOwner provides denyPermissionRegistryOwner
            ) {
                ToolSecurityHost(
                    permissionChecker = container.permissionChecker,
                    confirmationBridge = container.confirmationBridge,
                )
            }
        }

        val rawArgs = buildJsonObject {
            put("phone", "+79991234567")
            put("text", "Привет!")
        }

        val dispatchDeferred = async {
            container.toolRegistry.dispatch("call_3", "send_sms", rawArgs)
        }
        runCurrent()
        composeTestRule.waitForIdle()

        val result = dispatchDeferred.await()
        assertFalse(toolExecuted)
        assertTrue(result is ToolExecutionResult.Failure)
        assertEquals(
            ToolExecutionResult.ErrorCode.PERMISSION_DENIED,
            (result as ToolExecutionResult.Failure).code,
        )
    }

    private fun createPermissionRegistryOwner(
        app: Application,
        granted: Boolean,
    ): ActivityResultRegistryOwner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                if (granted) {
                    shadowOf(app).grantPermissions(Manifest.permission.SEND_SMS)
                }
                dispatchResult(
                    requestCode,
                    mapOf(Manifest.permission.SEND_SMS to granted),
                )
            }
        }
    }
}