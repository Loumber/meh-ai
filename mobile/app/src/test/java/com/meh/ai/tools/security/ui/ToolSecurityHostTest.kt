package com.meh.ai.tools.security.ui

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
import com.meh.ai.tools.security.presentation.AndroidPermissionChecker
import com.meh.ai.tools.security.presentation.UIConfirmationBridge
import com.meh.ai.ui.theme.MehAITheme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24])
class ToolSecurityHostTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `displays confirmation dialog and resolves true when Allow clicked`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val checker = AndroidPermissionChecker(app)
        val bridge = UIConfirmationBridge()

        composeTestRule.setContent {
            MehAITheme {
                ToolSecurityHost(
                    permissionChecker = checker,
                    confirmationBridge = bridge,
                )
            }
        }

        val descriptor = ToolDescriptor(
            name = "create_note",
            description = "Создать новую заметку",
            parametersSchema = buildJsonObject {}
        )
        val args = buildJsonObject { put("title", "Список покупок") }

        val approval = async { bridge.requestConfirmation(descriptor, args) }
        runCurrent()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Подтвердите действие").assertIsDisplayed()
        composeTestRule.onNodeWithText("Создать новую заметку").assertIsDisplayed()
        composeTestRule.onNodeWithText("create_note").assertIsDisplayed()
        composeTestRule.onNodeWithText("""{"title":"Список покупок"}""").assertIsDisplayed()

        composeTestRule.onNodeWithText("Разрешить").performClick()
        composeTestRule.waitForIdle()

        assertTrue(approval.await())
    }

    @Test
    fun `resolves false when Cancel clicked`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val checker = AndroidPermissionChecker(app)
        val bridge = UIConfirmationBridge()

        composeTestRule.setContent {
            MehAITheme {
                ToolSecurityHost(
                    permissionChecker = checker,
                    confirmationBridge = bridge,
                )
            }
        }

        val descriptor = ToolDescriptor(
            name = "delete_note",
            description = "Удалить заметку",
            parametersSchema = buildJsonObject {}
        )

        val approval = async {
            bridge.requestConfirmation(descriptor, buildJsonObject {})
        }
        runCurrent()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Отмена").performClick()
        composeTestRule.waitForIdle()

        assertFalse(approval.await())
    }

    @Test
    fun `launches system permission request and forwards result to checker`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val checker = AndroidPermissionChecker(app)
        val bridge = UIConfirmationBridge()

        val fakeRegistryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?
                ) {
                    // Имитируем ответ ОС Android на запрос разрешений
                    shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
                    dispatchResult(
                        requestCode,
                        mapOf(Manifest.permission.CAMERA to true)
                    )
                }
            }
        }

        composeTestRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakeRegistryOwner) {
                MehAITheme {
                    ToolSecurityHost(
                        permissionChecker = checker,
                        confirmationBridge = bridge,
                    )
                }
            }
        }

        val missing = async {
            checker.getMissingPermissions(listOf(Manifest.permission.CAMERA))
        }
        runCurrent()
        composeTestRule.waitForIdle()

        assertEquals(emptyList<String>(), missing.await())
    }
}