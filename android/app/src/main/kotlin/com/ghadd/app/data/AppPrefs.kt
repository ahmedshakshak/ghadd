package com.ghadd.app.data

import android.content.Context
import com.ghadd.app.ui.theme.ThemeChoice
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** App-level flags that are not filter settings. */
data class AppPrefsState(
    val vpnDisclosureAccepted: Boolean = false,
    val shieldDisclosureAccepted: Boolean = false,
    val onboardingCompleted: Boolean = false,
    /** The site filter ran at least once. Before that, Home says "Not set up" (decision 0045). */
    val filterSetUp: Boolean = false,
    /** The screen shield was on at least once. Before that, Home says "Not set up" (decision 0045). */
    val shieldSetUp: Boolean = false,
    /** Dark, light or the phone's setting. Old installs read as the phone's setting. */
    val themeChoice: ThemeChoice = ThemeChoice.SYSTEM,
)

interface AppPrefs {
    val state: StateFlow<AppPrefsState>

    fun update(transform: (AppPrefsState) -> AppPrefsState)
}

/**
 * The Appearance choice for Ghadd's views outside its screens (decision 0058): true is Dark, false
 * is Light, null follows the phone. A change in Settings reaches them at once.
 */
fun AppPrefs.darkAppearance(): Flow<Boolean?> = state.map { it.themeChoice.dark }.distinctUntilChanged()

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
                filterSetUp = prefs.getBoolean(FILTER_SET_UP, false),
                shieldSetUp = prefs.getBoolean(SHIELD_SET_UP, false),
                themeChoice = ThemeChoice.fromStored(prefs.getString(THEME_CHOICE, null)),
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
            .putBoolean(FILTER_SET_UP, next.filterSetUp)
            .putBoolean(SHIELD_SET_UP, next.shieldSetUp)
            .putString(THEME_CHOICE, next.themeChoice.name)
            .apply()
        flow.value = next
    }

    private companion object {
        const val VPN_DISCLOSURE = "vpn_disclosure_accepted"
        const val SHIELD_DISCLOSURE = "shield_disclosure_accepted"
        const val ONBOARDING_DONE = "onboarding_completed"
        const val FILTER_SET_UP = "filter_set_up"
        const val SHIELD_SET_UP = "shield_set_up"
        const val THEME_CHOICE = "theme_choice"
    }
}
