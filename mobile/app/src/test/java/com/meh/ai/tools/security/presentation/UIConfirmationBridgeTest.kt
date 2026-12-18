package com.meh.ai.tools.security.presentation

import com.meh.ai.tool_registry.ToolDescriptor
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UIConfirmationBridgeTest {

    private val testDescriptor = ToolDescriptor(
        name = "send_email",
        description = "Отправить электронное письмо",
        parametersSchema = buildJsonObject {}
    )

    @Test
    fun `requestConfirmation suspends until resolve is called and clears state`() = runTest {
        val bridge = UIConfirmationBridge()
        val args = buildJsonObject { put("to", "user@example.com") }

        val deferredResult = async {
            bridge.requestConfirmation(testDescriptor, args)
        }
        runCurrent()

        val pending = bridge.pendingRequest.value
        assertNotNull(pending)
        assertEquals("send_email", pending?.toolName)
        assertEquals("Отправить электронное письмо", pending?.description)
        assertEquals(args, pending?.arguments)

        bridge.resolve(pending!!.id, approved = true)
        assertTrue(deferredResult.await())
        assertNull(bridge.pendingRequest.value)
    }

    @Test
    fun `resolve with false returns false`() = runTest {
        val bridge = UIConfirmationBridge()

        val deferredResult = async {
            bridge.requestConfirmation(testDescriptor, JsonObject(emptyMap()))
        }
        runCurrent()

        val pending = bridge.pendingRequest.value!!
        bridge.resolve(pending.id, approved = false)

        assertFalse(deferredResult.await())
        assertNull(bridge.pendingRequest.value)
    }

    @Test
    fun `resolve with mismatched id is ignored`() = runTest {
        val bridge = UIConfirmationBridge()

        val deferredResult = async {
            bridge.requestConfirmation(testDescriptor, JsonObject(emptyMap()))
        }
        runCurrent()

        val pending = bridge.pendingRequest.value!!
        bridge.resolve("wrong-request-id", approved = true)
        runCurrent()

        assertFalse(deferredResult.isCompleted)
        assertEquals(pending.id, bridge.pendingRequest.value?.id)

        bridge.resolve(pending.id, approved = true)
        assertTrue(deferredResult.await())
    }

    @Test
    fun `concurrent requests are serialized by mutex`() = runTest {
        val bridge = UIConfirmationBridge()

        val first = async { bridge.requestConfirmation(testDescriptor, JsonObject(emptyMap())) }
        val second = async {
            bridge.requestConfirmation(
                testDescriptor.copy(name = "delete_file"),
                JsonObject(emptyMap())
            )
        }
        runCurrent()

        val firstPending = bridge.pendingRequest.value!!
        assertEquals("send_email", firstPending.toolName)

        bridge.resolve(firstPending.id, approved = false)
        assertFalse(first.await())
        runCurrent()

        val secondPending = bridge.pendingRequest.value!!
        assertEquals("delete_file", secondPending.toolName)

        bridge.resolve(secondPending.id, approved = true)
        assertTrue(second.await())
        assertNull(bridge.pendingRequest.value)
    }

    @Test
    fun `cancelling waiting coroutine clears pendingRequest`() = runTest {
        val bridge = UIConfirmationBridge()

        val job = async {
            bridge.requestConfirmation(testDescriptor, JsonObject(emptyMap()))
        }
        runCurrent()
        assertNotNull(bridge.pendingRequest.value)

        job.cancelAndJoin()
        assertNull(bridge.pendingRequest.value)
    }
}