package com.meh.ai.tools.security.presentation

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.meh.ai.tool_registry.security.PermissionChecker
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

data class PermissionUIRequest(
    val id: String = UUID.randomUUID().toString(),
    val permissions: List<String>,
    val deferred: CompletableDeferred<List<String>>,
)

class AndroidPermissionChecker(
    private val appContext: Context
) : PermissionChecker {
    private val mutex = Mutex()
    private val _pendingRequest = MutableStateFlow<PermissionUIRequest?>(null)
    val pendingRequest: StateFlow<PermissionUIRequest?> = _pendingRequest.asStateFlow()

    override suspend fun getMissingPermissions(permissions: List<String>): List<String> =
        mutex.withLock {
            val initiallyMissing = permissions.filter { permission ->
                ContextCompat.checkSelfPermission(
                    appContext,
                    permission
                ) != PackageManager.PERMISSION_GRANTED
            }

            if (initiallyMissing.isEmpty()) return@withLock emptyList()

            val request = PermissionUIRequest(
                permissions = initiallyMissing,
                deferred = CompletableDeferred()
            )
            _pendingRequest.value = request

            try {
                request.deferred.await()
            } finally {
                if (_pendingRequest.value?.id == request.id) {
                    _pendingRequest.value = null
                }
            }
        }

    fun onPermissionsResult(requestId: String, grantResults: Map<String, Boolean>) {
        val current = _pendingRequest.value ?: return
        if (current.id != requestId) return

        val stillMissing = current.permissions.filter { permission ->
            grantResults[permission] != true &&
                    ContextCompat.checkSelfPermission(
                        appContext,
                        permission
                    ) != PackageManager.PERMISSION_GRANTED
        }
        current.deferred.complete(stillMissing)
    }
}