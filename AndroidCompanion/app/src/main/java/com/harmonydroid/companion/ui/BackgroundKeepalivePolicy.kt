package com.harmonydroid.companion.ui

enum class KeepaliveState {
    RESTRICTED,
    SYSTEM_ALLOWED,
    USER_CONFIRMED,
    NEEDS_SETUP,
}

object BackgroundKeepalivePolicy {
    const val PREFS_NAME = "harmonydroid_companion_prefs"
    const val KEY_KEEPALIVE_CONFIRMED = "keepalive_confirmed"

    fun evaluate(
        isIgnoringBatteryOptimizations: Boolean,
        isBackgroundRestricted: Boolean,
        userConfirmed: Boolean,
    ): KeepaliveState {
        return when {
            isBackgroundRestricted -> KeepaliveState.RESTRICTED
            isIgnoringBatteryOptimizations -> KeepaliveState.SYSTEM_ALLOWED
            userConfirmed -> KeepaliveState.USER_CONFIRMED
            else -> KeepaliveState.NEEDS_SETUP
        }
    }

    fun shouldPromptUser(state: KeepaliveState): Boolean =
        state == KeepaliveState.RESTRICTED || state == KeepaliveState.NEEDS_SETUP

    fun isSatisfied(state: KeepaliveState): Boolean = !shouldPromptUser(state)
}
