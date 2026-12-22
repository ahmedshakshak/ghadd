package com.ghadd.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghadd.app.data.SettingsStore
import com.ghadd.app.integration.VpnDetails
import com.ghadd.core.model.DnsServerUrl
import com.ghadd.core.model.DnsServerUrlProblem
import com.ghadd.feature.vpn.DnsServerCheckFailure
import com.ghadd.feature.vpn.DnsServerCheckResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Checks an address before it is saved (decision 0048). Production: `DnsServerCheck` of `feature:vpn`. */
fun interface DnsServerChecker {
    suspend fun check(input: String): DnsServerCheckResult
}

/** Why an address was not saved. Each one has its own sentence. */
enum class DnsServerError { EMPTY, NOT_HTTPS, BAD_HOST, BAD_PORT, NO_PATH, INVALID, NO_ANSWER, NOT_DNS, REFUSED }

data class DnsServerUiState(
    /** False until onboarding saved the first settings. */
    val loaded: Boolean = false,
    /** The stored server address, or null for the default servers. */
    val saved: String? = null,
    /** "Your own server" is picked on this screen. It is saved only after a good check. */
    val ownSelected: Boolean = false,
    /** The address in the field. */
    val draft: String = "",
    val checking: Boolean = false,
    val error: DnsServerError? = null,
    /** The last check passed and the address was saved. */
    val justSaved: Boolean = false,
    /** The saved server keeps failing, so Cloudflare and Quad9 answer for now. */
    val failing: Boolean = false,
) {
    /** The saved server's host, for display. */
    val savedHost: String? get() = DnsServerUrl.parse(saved)?.host

    /** The field holds the saved server and it answers: nothing to check or save. */
    val nothingToSave: Boolean get() = saved != null && draft == saved && !failing && error == null

    val canSave: Boolean get() = !checking && !nothingToSave
}

/** "DNS server" in Site filter settings (decision 0048). */
class DnsServerViewModel(
    private val store: SettingsStore,
    private val checker: DnsServerChecker,
    vpnDetails: Flow<VpnDetails> = flowOf(VpnDetails()),
    /** "Checking…" shows at least this long, so the user sees the tap worked. */
    private val minCheckingMillis: Long = MIN_CHECKING_MILLIS,
) : ViewModel() {
    /** What the user did on this screen. Null fields follow the stored settings. */
    private data class Form(
        val ownSelected: Boolean? = null,
        val draft: String? = null,
        val checking: Boolean = false,
        val error: DnsServerError? = null,
        val justSaved: Boolean = false,
    )

    private val form = MutableStateFlow(Form())

    val state: StateFlow<DnsServerUiState> =
        combine(store.settings, form, vpnDetails) { s, f, details ->
            val saved = s?.dnsServer
            DnsServerUiState(
                loaded = s != null,
                saved = saved,
                ownSelected = f.ownSelected ?: (saved != null),
                draft = f.draft ?: saved.orEmpty(),
                checking = f.checking,
                error = f.error,
                justSaved = f.justSaved,
                failing = saved != null && details.dnsServerFailing,
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, DnsServerUiState())

    /** "Default" needs no check: it is saved at once. */
    fun selectDefault() {
        form.update { it.copy(ownSelected = false, error = null, justSaved = false) }
        viewModelScope.launch { store.update { it.copy(dnsServer = null) } }
    }

    /** Shows the address field. Nothing changes until a check passes. */
    fun selectOwn() {
        form.update { it.copy(ownSelected = true, justSaved = false) }
    }

    fun setDraft(text: String) {
        form.update { it.copy(draft = text.take(DnsServerUrl.MAX_LENGTH + 1), error = null, justSaved = false) }
    }

    /** Checks the address with one test lookup, then saves it. A failed check keeps the old setting. */
    fun checkAndSave() {
        if (form.value.checking || state.value.nothingToSave) return
        val input = state.value.draft
        form.update { it.copy(checking = true, error = null, justSaved = false) }
        viewModelScope.launch {
            val shown = launch { delay(minCheckingMillis) }
            val result =
                try {
                    checker.check(input)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    DnsServerCheckResult.Failed(DnsServerCheckFailure.NO_ANSWER)
                }
            shown.join()
            when (result) {
                is DnsServerCheckResult.Ok -> {
                    store.update { it.copy(dnsServer = result.url) }
                    form.update { it.copy(checking = false, draft = result.url, justSaved = true) }
                }
                is DnsServerCheckResult.BadAddress -> form.update { it.copy(checking = false, error = result.problem.error()) }
                is DnsServerCheckResult.Failed -> form.update { it.copy(checking = false, error = result.failure.error()) }
            }
        }
    }

    private fun DnsServerUrlProblem.error(): DnsServerError =
        when (this) {
            DnsServerUrlProblem.EMPTY -> DnsServerError.EMPTY
            DnsServerUrlProblem.NOT_HTTPS -> DnsServerError.NOT_HTTPS
            DnsServerUrlProblem.BAD_HOST -> DnsServerError.BAD_HOST
            DnsServerUrlProblem.BAD_PORT -> DnsServerError.BAD_PORT
            DnsServerUrlProblem.NO_PATH -> DnsServerError.NO_PATH
            DnsServerUrlProblem.INVALID -> DnsServerError.INVALID
        }

    private fun DnsServerCheckFailure.error(): DnsServerError =
        when (this) {
            DnsServerCheckFailure.NO_ANSWER -> DnsServerError.NO_ANSWER
            DnsServerCheckFailure.NOT_DNS -> DnsServerError.NOT_DNS
            DnsServerCheckFailure.REFUSED -> DnsServerError.REFUSED
        }

    companion object {
        const val MIN_CHECKING_MILLIS = 600L
    }
}
