package com.meh.ai.connectivity.domain

/**
 * Есть ли у устройства рабочий интернет.
 * Валидация сети — забота адаптера: сюда доходит уже ответ, а не сырые capability.
 */
enum class InternetLink {
    Available,
    Unavailable,
    ;

    companion object {
        fun of(hasInternet: Boolean, validated: Boolean): InternetLink {
            return if (hasInternet && validated) Available else Unavailable
        }
    }
}
