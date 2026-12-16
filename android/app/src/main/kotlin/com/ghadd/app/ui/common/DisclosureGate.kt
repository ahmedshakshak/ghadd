package com.ghadd.app.ui.common

import com.ghadd.app.data.AppPrefs
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow

/** The two prominent disclosures (decision 0026). Each guards one system step. */
enum class Disclosure {
    /** Guards the system VPN prompt (`VpnService.prepare`). */
    VPN,

    /** Guards opening Android's accessibility settings. */
    SHIELD,
}

/**
 * Holds a system step until the user agreed to its disclosure (decisions 0026, 0040).
 *
 * [request] passes the step on at once when the stored flag is set. Otherwise it shows the
 * disclosure, and only [agree] stores the flag and passes the step on. The screen collects
 * [steps] and runs each one: the VPN prompt or the accessibility settings.
 */
class DisclosureGate(
    private val prefs: AppPrefs,
) {
    private val shown = MutableStateFlow<Disclosure?>(null)
    private val approved = Channel<Disclosure>(Channel.UNLIMITED)

    /** The disclosure on screen, or null. */
    val pending: StateFlow<Disclosure?> = shown.asStateFlow()

    /** Steps the user agreed to, each delivered once. */
    val steps: Flow<Disclosure> = approved.receiveAsFlow()

    fun request(step: Disclosure) {
        if (accepted(step)) approved.trySend(step) else shown.value = step
    }

    /** The user pressed Agree on the disclosure on screen. */
    fun agree() {
        agree(shown.value ?: return)
    }

    /**
     * The user pressed Agree on the disclosure for [step], shown as a first-run screen: stores the
     * flag, then passes the step on. The only way, besides [request] after an earlier Agree, that
     * a system step starts.
     */
    fun agree(step: Disclosure) {
        prefs.update {
            when (step) {
                Disclosure.VPN -> it.copy(vpnDisclosureAccepted = true)
                Disclosure.SHIELD -> it.copy(shieldDisclosureAccepted = true)
            }
        }
        shown.value = null
        approved.trySend(step)
    }

    /** The user pressed Not now or Back: no system step. */
    fun decline() {
        shown.value = null
    }

    fun accepted(step: Disclosure): Boolean =
        prefs.state.value.let {
            when (step) {
                Disclosure.VPN -> it.vpnDisclosureAccepted
                Disclosure.SHIELD -> it.shieldDisclosureAccepted
            }
        }
}
