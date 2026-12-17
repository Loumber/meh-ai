package com.meh.ai.connectivity.domain

import kotlinx.coroutines.flow.Flow

/**
 * Порт наружу: приложение узнаёт о сети, не зная ConnectivityManager.
 */
interface ConnectivityObserver {
    fun observe(): Flow<InternetLink>
}
