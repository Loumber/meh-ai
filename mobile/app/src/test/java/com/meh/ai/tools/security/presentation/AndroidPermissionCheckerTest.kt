package com.meh.ai.tools.security.presentation

import android.Manifest
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24])
class AndroidPermissionCheckerTest {

    private lateinit var app: Application
    private lateinit var checker: AndroidPermissionChecker

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        checker = AndroidPermissionChecker(app)
    }

    @Test
    fun `returns empty list immediately when all permissions are already granted`() = runTest {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)

        val missing = checker.getMissingPermissions(listOf(Manifest.permission.CAMERA))

        assertTrue(missing.isEmpty())
        assertNull(checker.pendingRequest.value)
    }

    @Test
    fun `requests only missing permissions and returns those still denied`() = runTest {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)

        val deferredMissing = async {
            checker.getMissingPermissions(
                listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
            )
        }
        runCurrent()

        val pending = checker.pendingRequest.value
        assertNotNull(pending)
        assertEquals(listOf(Manifest.permission.RECORD_AUDIO), pending?.permissions)

        checker.onPermissionsResult(
            requestId = pending!!.id,
            grantResults = mapOf(Manifest.permission.RECORD_AUDIO to false)
        )

        val result = deferredMissing.await()
        assertEquals(listOf(Manifest.permission.RECORD_AUDIO), result)
        assertNull(checker.pendingRequest.value)
    }

    @Test
    fun `returns empty list when user grants missing permissions`() = runTest {
        val deferredMissing = async {
            checker.getMissingPermissions(listOf(Manifest.permission.CAMERA))
        }
        runCurrent()

        val pending = checker.pendingRequest.value!!
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        checker.onPermissionsResult(
            requestId = pending.id,
            grantResults = mapOf(Manifest.permission.CAMERA to true)
        )

        assertTrue(deferredMissing.await().isEmpty())
        assertNull(checker.pendingRequest.value)
    }

    @Test
    fun `cancelling coroutine clears pendingRequest`() = runTest {
        val job = async {
            checker.getMissingPermissions(listOf(Manifest.permission.CAMERA))
        }
        runCurrent()
        assertNotNull(checker.pendingRequest.value)

        job.cancelAndJoin()
        assertNull(checker.pendingRequest.value)
    }
}