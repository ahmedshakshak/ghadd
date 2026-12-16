package com.ghadd.app.ui.filter

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghadd.app.data.ActivitySource
import com.ghadd.app.data.ListCatalog
import com.ghadd.app.data.SettingsStore
import com.ghadd.app.integration.VpnState
import com.ghadd.core.blocklist.Manifest
import com.ghadd.core.dns.DecisionKind
import com.ghadd.core.dns.DnsEvent
import com.ghadd.core.dns.UserAllow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.launch

enum class ActivityStatus { BLOCKED, ALLOWED, REWRITTEN }

data class ActivityRow(
    val name: String,
    val status: ActivityStatus,
    /**
     * The block list, the allow list ([UserAllow.LIST_ID] for the user's own), the observe list or
     * the safe-search rule behind the decision. Null for a name no list knows.
     */
    val listId: String?,
    /** The list's attribution from the installed manifest, when it has one. */
    val attribution: String?,
    val timeMillis: Long,
    /** A list blocked it (not a built-in protection) and the user has not allowed it yet. */
    val canAllow: Boolean,
)

/** Why the list is empty, so the screen can say the right thing (emulator report 2026-12-16, finding B). */
enum class ActivityEmpty { FILTER_OFF, FILTER_PAUSED, NOTHING_YET, NOTHING_BLOCKED, CLEARED }

data class ActivityUiState(
    val rows: List<ActivityRow> = emptyList(),
    val blockedOnly: Boolean = true,
    /** The user's always-allowed sites, sorted. */
    val allowedDomains: List<String> = emptyList(),
    /** Why [rows] is empty. Null while there are rows. */
    val empty: ActivityEmpty? = null,
)

/** The "Recent activity" screen (decision 0033). Reads the in-memory log; writes only settings. */
class ActivityViewModel(
    private val store: SettingsStore,
    private val source: ActivitySource,
    private val catalog: ListCatalog,
    /** The filter's state, for the empty-list text. */
    private val vpnState: Flow<VpnState> = flowOf(VpnState.RUNNING),
    /** At most one log re-read per this many milliseconds, so a burst of lookups does not redraw each time. */
    private val throttleMillis: Long = THROTTLE_MILLIS,
) : ViewModel() {
    private val manifest = MutableStateFlow<Manifest?>(null)

    // Opens on blocked sites only (item 7, decision 0045).
    private val blockedOnly = MutableStateFlow(true)

    /** The user cleared the log on this screen. */
    private val cleared = MutableStateFlow(false)

    private val events: Flow<List<DnsEvent>> =
        source.version.conflate().transform {
            emit(source.snapshot())
            if (throttleMillis > 0) delay(throttleMillis)
        }

    val state: StateFlow<ActivityUiState> =
        combine(
            events,
            store.settings,
            manifest,
            combine(blockedOnly, cleared, ::Pair),
            vpnState,
        ) { log, settings, m, (onlyBlocked, wasCleared), vpn ->
            val allowed = settings?.allowedDomains.orEmpty()
            val rows = log.map { row(it, allowed, m) }.filter { !onlyBlocked || it.status == ActivityStatus.BLOCKED }
            ActivityUiState(
                rows = rows,
                blockedOnly = onlyBlocked,
                allowedDomains = allowed.sorted(),
                empty = if (rows.isEmpty()) emptyReason(vpn, onlyBlocked, log.isNotEmpty(), wasCleared) else null,
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, ActivityUiState())

    init {
        viewModelScope.launch { manifest.value = catalog.manifest() }
    }

    fun setBlockedOnly(value: Boolean) {
        blockedOnly.value = value
    }

    /** Adds [name] and its subdomains to the user's allowed sites. */
    fun allow(name: String) {
        val domain = UserAllow.normalize(name) ?: return
        viewModelScope.launch { store.update { it.copy(allowedDomains = it.allowedDomains + domain) } }
    }

    fun removeAllowed(domain: String) {
        viewModelScope.launch { store.update { it.copy(allowedDomains = it.allowedDomains - domain) } }
    }

    fun clear() {
        source.clear()
        cleared.value = true
    }

    private fun row(
        event: DnsEvent,
        allowed: Set<String>,
        m: Manifest?,
    ): ActivityRow {
        val status =
            when (event.kind) {
                DecisionKind.BLOCK -> ActivityStatus.BLOCKED
                DecisionKind.REWRITE -> ActivityStatus.REWRITTEN
                DecisionKind.FORWARD -> ActivityStatus.ALLOWED
            }
        val listId = event.allowedBy ?: event.listId
        val builtIn = listId?.startsWith(BUILT_IN_PREFIX) == true
        return ActivityRow(
            name = event.queryName,
            status = status,
            listId = listId,
            attribution = listId?.let { id -> m?.lists?.firstOrNull { it.id == id }?.attribution },
            timeMillis = event.timestampMillis,
            canAllow = status == ActivityStatus.BLOCKED && !builtIn && !UserAllow.matches(allowed, event.queryName),
        )
    }

    companion object {
        const val THROTTLE_MILLIS = 500L

        /** A paused or stopped filter logs nothing, so it is the reason first. */
        fun emptyReason(
            vpn: VpnState,
            blockedOnly: Boolean,
            logHasRows: Boolean,
            cleared: Boolean,
        ): ActivityEmpty =
            when {
                vpn == VpnState.PAUSED -> ActivityEmpty.FILTER_PAUSED
                vpn != VpnState.RUNNING && vpn != VpnState.STARTING -> ActivityEmpty.FILTER_OFF
                blockedOnly && logHasRows -> ActivityEmpty.NOTHING_BLOCKED
                cleared -> ActivityEmpty.CLEARED
                blockedOnly -> ActivityEmpty.NOTHING_BLOCKED
                else -> ActivityEmpty.NOTHING_YET
            }

        /** Built-in protections (decision 0022) are not lists; the user cannot allow past them. */
        const val BUILT_IN_PREFIX = "builtin-"
    }
}
