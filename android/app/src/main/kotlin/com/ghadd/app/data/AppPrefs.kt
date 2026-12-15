package com.ghadd.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** App-level flags that are not filter settings. */
data class AppPrefsState(
    val vpnDisclosureAccepted: Boolean = false,
    val shieldDisclosureAccepted: Boolean = false,
    val onboardingCompleted: Boolean = false,
)

interface AppPrefs {
    val state: StateFlow<AppPrefsState>

    fun update(transform: (AppPrefsState) -> AppPrefsState)
}

class SharedPreferencesAppPrefs(
    context: Context,
) : AppPrefs {
    private val prefs = context.getSharedPreferences("ghadd_app", Context.MODE_PRIVATE)
    private val flow =
        MutableStateFlow(
            AppPrefsState(
                vpnDisclosureAccepted = prefs.getBoolean(VPN_DISCLOSURE, false),
                shieldDisclosureAccepted = prefs.getBoolean(SHIELD_DISCLOSURE, false),
                onboardingCompleted = prefs.getBoolean(ONBOARDING_DONE, false),
            ),
        )
    override val state: StateFlow<AppPrefsState> = flow

    override fun update(transform: (AppPrefsState) -> AppPrefsState) {
        val next = transform(flow.value)
        prefs
            .edit()
            .putBoolean(VPN_DISCLOSURE, next.vpnDisclosureAccepted)
            .putBoolean(SHIELD_DISCLOSURE, next.shieldDisclosureAccepted)
            .putBoolean(ONBOARDING_DONE, next.onboardingCompleted)
            .apply()
        flow.value = next
    }

    private companion object {
        const val VPN_DISCLOSURE = "vpn_disclosure_accepted"
        const val SHIELD_DISCLOSURE = "shield_disclosure_accepted"
        const val ONBOARDING_DONE = "onboarding_completed"
    }
}
