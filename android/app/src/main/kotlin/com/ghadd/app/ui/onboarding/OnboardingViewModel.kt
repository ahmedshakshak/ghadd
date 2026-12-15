package com.ghadd.app.ui.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghadd.app.data.AppPrefs
import com.ghadd.app.data.SettingsStore
import com.ghadd.app.integration.ProtectionController
import com.ghadd.app.integration.ShieldStatus
import com.ghadd.app.integration.VpnState
import com.ghadd.app.ui.common.HideChoice
import com.ghadd.app.ui.common.withChoice
import com.ghadd.core.model.FilterSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Onboarding order (decision 0026). */
enum class OnboardingStep {
    WELCOME,
    VPN_DISCLOSURE,
    SHIELD_DISCLOSURE,
    TARGET,
    VPN_START,
    SHIELD_ENABLE,
    DONE,
}

data class OnboardingUiState(
    val step: OnboardingStep = OnboardingStep.WELCOME,
    val choice: HideChoice? = null,
    val vpnAgreed: Boolean = false,
    val shieldAgreed: Boolean = false,
    val vpnState: VpnState = VpnState.STOPPED,
    val shieldEnabled: Boolean = false,
    /** True after the user denied the system VPN prompt. */
    val vpnPermissionDenied: Boolean = false,
    val finished: Boolean = false,
)

class OnboardingViewModel(
    private val settings: SettingsStore,
    private val prefs: AppPrefs,
    private val protection: ProtectionController,
    shield: ShieldStatus,
) : ViewModel() {
    private val local = MutableStateFlow(OnboardingUiState())

    val state: StateFlow<OnboardingUiState> =
        combine(local, protection.vpnState, shield.accessibilityEnabled) { s, vpn, shieldOn ->
            s.copy(vpnState = vpn, shieldEnabled = shieldOn)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, local.value)

    init {
        viewModelScope.launch {
            shield.accessibilityEnabled.collect { on ->
                if (on && local.value.step == OnboardingStep.SHIELD_ENABLE) goTo(OnboardingStep.DONE)
            }
        }
    }

    fun next() {
        val s = local.value
        when (s.step) {
            OnboardingStep.WELCOME -> goTo(OnboardingStep.VPN_DISCLOSURE)
            OnboardingStep.VPN_DISCLOSURE -> goTo(OnboardingStep.SHIELD_DISCLOSURE)
            OnboardingStep.SHIELD_DISCLOSURE -> goTo(OnboardingStep.TARGET)
            OnboardingStep.TARGET -> confirmChoice()
            OnboardingStep.VPN_START -> goTo(afterVpn())
            OnboardingStep.SHIELD_ENABLE -> goTo(OnboardingStep.DONE)
            OnboardingStep.DONE -> Unit
        }
    }

    fun back() {
        val previous =
            when (local.value.step) {
                OnboardingStep.WELCOME -> return
                OnboardingStep.VPN_DISCLOSURE -> OnboardingStep.WELCOME
                OnboardingStep.SHIELD_DISCLOSURE -> OnboardingStep.VPN_DISCLOSURE
                OnboardingStep.TARGET -> OnboardingStep.SHIELD_DISCLOSURE
                OnboardingStep.VPN_START -> OnboardingStep.TARGET
                OnboardingStep.SHIELD_ENABLE -> if (local.value.vpnAgreed) OnboardingStep.VPN_START else OnboardingStep.TARGET
                OnboardingStep.DONE -> return
            }
        goTo(previous)
    }

    /** The user pressed Agree on the VPN disclosure. */
    fun agreeVpnDisclosure() {
        prefs.update { it.copy(vpnDisclosureAccepted = true) }
        local.update { it.copy(vpnAgreed = true) }
        goTo(OnboardingStep.SHIELD_DISCLOSURE)
    }

    fun declineVpnDisclosure() {
        local.update { it.copy(vpnAgreed = false) }
        goTo(OnboardingStep.SHIELD_DISCLOSURE)
    }

    fun agreeShieldDisclosure() {
        prefs.update { it.copy(shieldDisclosureAccepted = true) }
        local.update { it.copy(shieldAgreed = true) }
        goTo(OnboardingStep.TARGET)
    }

    fun declineShieldDisclosure() {
        local.update { it.copy(shieldAgreed = false) }
        goTo(OnboardingStep.TARGET)
    }

    fun selectChoice(choice: HideChoice) {
        local.update { it.copy(choice = choice) }
    }

    /** Saves the choice, then moves to the first system prompt the user agreed to. */
    private fun confirmChoice() {
        val choice = local.value.choice ?: return
        viewModelScope.launch {
            val existing = settings.settings.first()
            settings.set(existing?.withChoice(choice) ?: FilterSettings(genderTarget = choice.target, hideAllPeople = choice.hideAllPeople))
            goTo(
                when {
                    local.value.vpnAgreed -> OnboardingStep.VPN_START
                    local.value.shieldAgreed -> OnboardingStep.SHIELD_ENABLE
                    else -> OnboardingStep.DONE
                },
            )
        }
    }

    /** Call with the result of the system VPN permission prompt. */
    fun onVpnPermissionResult(granted: Boolean) {
        if (granted) {
            protection.startVpn()
            local.update { it.copy(vpnPermissionDenied = false) }
            goTo(afterVpn())
        } else {
            local.update { it.copy(vpnPermissionDenied = true) }
        }
    }

    /** Called when the user returns from the accessibility settings. */
    fun finish() {
        prefs.update { it.copy(onboardingCompleted = true) }
        local.update { it.copy(finished = true) }
    }

    private fun afterVpn() = if (local.value.shieldAgreed) OnboardingStep.SHIELD_ENABLE else OnboardingStep.DONE

    private fun goTo(step: OnboardingStep) {
        local.update { it.copy(step = step) }
    }
}
