package com.meh.ai.assistant.domain

object InferenceRoute {
    fun effective(preferred: InferenceMode, offline: Boolean, cloudAllowed: Boolean): InferenceMode {
        val cloudReachable = preferred == InferenceMode.CLOUD && cloudAllowed && !offline
        return if (cloudReachable) InferenceMode.CLOUD else InferenceMode.LOCAL
    }
}
