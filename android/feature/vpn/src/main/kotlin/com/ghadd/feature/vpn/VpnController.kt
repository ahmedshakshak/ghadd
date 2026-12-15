package com.ghadd.feature.vpn

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.ghadd.core.data.BlocklistStore
import com.ghadd.core.data.SettingsRepository
import com.ghadd.core.dns.DnsEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import okhttp3.OkHttpClient
import kotlin.time.Duration

/** What the VPN service needs from the app. Pass it to [VpnController.configure] in `Application.onCreate`. */
class VpnDependencies(
    val blocklistStore: BlocklistStore,
    val settings: SettingsRepository,
    /** Base client; the DoH upstream adds its own DNS, timeouts and dispatcher. */
    val httpClient: OkHttpClient = OkHttpClient(),
    val upstreams: List<DohEndpoint> = DohEndpoints.DEFAULT,
    /** One extra button for the filter's notification, such as the shield's pause. Null shows none. */
    val notificationAction: Flow<NotificationAction?> = flowOf(null),
)

/** A button on the filter's notification that the app supplies. [title] is already localized. */
data class NotificationAction(
    val title: String,
    val intent: PendingIntent,
)

/**
 * The app's handle on the domain filter. Call [configure] once in `Application.onCreate`, so an
 * always-on VPN started by Android at boot finds its dependencies.
 */
object VpnController {
    private val mutableState = MutableStateFlow<VpnState>(VpnState.Stopped)
    private val main by lazy { Handler(Looper.getMainLooper()) }

    val state: StateFlow<VpnState> = mutableState.asStateFlow()

    /** One event per filtered query. Same as [DnsEventBus.events]. */
    val events: SharedFlow<DnsEvent> get() = DnsEventBus.events

    /** The last 500 decisions, in memory only, for the "Recent activity" screen (decision 0033). */
    val activityLog = DnsActivityLog()

    @Volatile internal var dependencies: VpnDependencies? = null
        private set

    /** Ticks when the installed lists change, so the running service reloads them. */
    internal val reloadRequests = MutableStateFlow(0)

    /** The running service, set and cleared on the main thread. */
    @Volatile internal var service: GhaddVpnService? = null

    fun configure(dependencies: VpnDependencies) {
        this.dependencies = dependencies
    }

    /** Android's VPN consent screen, or null when the user already agreed. Launch it before [start]. */
    fun prepare(context: Context): Intent? = VpnService.prepare(context)

    /** Starts the filter. Returns false without consent; launch [prepare]'s intent first. */
    fun start(context: Context): Boolean {
        if (prepare(context) != null) return false
        ContextCompat.startForegroundService(context, GhaddVpnService.intent(context, GhaddVpnService.ACTION_START))
        return true
    }

    /** Stops the filter and the service. */
    fun stop() = onService { it.stopVpn() }

    /**
     * Turns filtering off for [duration], then on again. The tunnel closes during the pause, so
     * Android forgets the answers it cached on it. Under always-on lockdown it stays up and forwards
     * unfiltered with short TTLs.
     */
    fun pause(duration: Duration) = onService { it.pause(duration) }

    fun resume() = onService { it.resume() }

    /** Call after `BlocklistStore.refresh` installs new lists, so a running filter loads them. */
    fun reloadLists() {
        reloadRequests.update { it + 1 }
    }

    internal fun setState(state: VpnState) {
        mutableState.value = state
    }

    private fun onService(action: (GhaddVpnService) -> Unit) {
        main.post { service?.let(action) }
    }
}
