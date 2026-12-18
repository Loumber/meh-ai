package com.meh.ai.connectivity.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.meh.ai.connectivity.domain.ConnectivityObserver
import com.meh.ai.connectivity.domain.InternetLink
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged

class NetworkCallbackConnectivityObserver(
    context: Context,
) : ConnectivityObserver {
    private val appContext = context.applicationContext

    override fun observe(): Flow<InternetLink> = callbackFlow {
        val manager = checkNotNull(appContext.getSystemService(ConnectivityManager::class.java))
        fun publish() {
            trySend(manager.currentLink())
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = publish()
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = publish()
            override fun onLost(network: Network) = publish()
            override fun onUnavailable() = publish()
        }
        trySend(manager.currentLink())
        manager.registerDefaultNetworkCallback(callback)
        awaitClose { manager.unregisterNetworkCallback(callback) }
    }
        .distinctUntilChanged()
        .debounce(LINK_SETTLE_MS)

    private fun ConnectivityManager.currentLink(): InternetLink {
        val capabilities = activeNetwork?.let(::getNetworkCapabilities) ?: return InternetLink.Unavailable
        return InternetLink.of(
            hasInternet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
            validated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
        )
    }

    private companion object {
        const val LINK_SETTLE_MS = 300L
    }
}
