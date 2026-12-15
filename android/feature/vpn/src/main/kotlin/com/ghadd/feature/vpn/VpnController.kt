package com.ghadd.feature.vpn

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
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

    @Volatile private var intentStore: FilterIntentStore? = null

    fun configure(dependencies: VpnDependencies) {
        this.dependencies = dependencies
    }

    /** What the user last asked of the filter, kept on disk (decision 0038). One store per process. */
    fun intentStore(context: Context): FilterIntentStore =
        intentStore ?: synchronized(this) {
            intentStore ?: SharedPreferencesFilterIntentStore(context.applicationContext).also { intentStore = it }
        }

    /** Tests only. */
    internal fun useIntentStore(store: FilterIntentStore?) {
        intentStore = store
    }

    /**
     * Brings the filter back when the user had it on and Android stopped it (decision 0038): call
     * it at process start, from a periodic check, after boot or an update, and when the user opens
     * the app. Any thread: a second start is harmless, the service ignores it.
     */
    fun restore(
        context: Context,
        trigger: RestoreTrigger,
    ): RestoreAction {
        val app = context.applicationContext
        // Running in this process, or a restore start is on its way.
        if (service != null) return RestoreAction.NOTHING
        val store = intentStore(app)
        val intent = store.state.value
        val action =
            FilterRestore.decide(trigger, intent, otherVpnActive = intent.wanted && otherVpnActive(app)) {
                prepare(app) == null
            }
        Log.i(TAG, "restore $trigger: $action")
        when (action) {
            RestoreAction.NOTHING -> Unit
            RestoreAction.FORGET -> {
                store.update { FilterIntent() }
                VpnNotifications(app).cancelStopped()
            }
            RestoreAction.START ->
                if (startService(app, GhaddVpnService.ACTION_RESTORE)) {
                    setState(VpnState.Starting)
                } else if (trigger != RestoreTrigger.APP_OPENED) {
                    tellStopped(app, clearStale = true)
                }
            RestoreAction.TELL_STOPPED -> tellStopped(app, clearStale = true)
        }
        return action
    }

    /**
     * The filter is off although the user wants it on. A killed service leaves its record and its
     * "Filter is on" notification behind (emulator report 2026-12-16, finding A); stopping the
     * service removes both. Then the calm "Filter stopped" notice goes up, once per stop.
     */
    internal fun tellStopped(
        context: Context,
        clearStale: Boolean,
    ) {
        if (clearStale) context.stopService(Intent(context, GhaddVpnService::class.java))
        val store = intentStore(context)
        if (FilterRestore.postsStoppedNotice(store.state.value)) VpnNotifications(context).showStopped()
        store.update { it.copy(told = true) }
        setState(VpnState.Stopped)
    }

    /** Android's VPN consent screen, or null when the user already agreed. Launch it before [start]. */
    fun prepare(context: Context): Intent? = VpnService.prepare(context)

    /** Starts the filter. Returns false without consent; launch [prepare]'s intent first. */
    fun start(context: Context): Boolean {
        if (prepare(context) != null) return false
        return startService(context, GhaddVpnService.ACTION_START)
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

    /**
     * False when Android refuses a foreground service start from the background
     * (`ForegroundServiceStartNotAllowedException`, Android 12+).
     */
    private fun startService(
        context: Context,
        action: String,
    ): Boolean =
        try {
            ContextCompat.startForegroundService(context, GhaddVpnService.intent(context, action))
            true
        } catch (e: IllegalStateException) {
            Log.w(TAG, "foreground service start refused: $action", e)
            false
        } catch (e: SecurityException) {
            Log.w(TAG, "foreground service start refused: $action", e)
            false
        }

    /**
     * True when a VPN of another app is up. Ghadd excludes itself from its own tunnel, and Android
     * shows a VPN's owner only to that owner, so a VPN network not owned by us is someone else's.
     */
    private fun otherVpnActive(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val me = Process.myUid()

        @Suppress("DEPRECATION") // No replacement lists every network at once.
        val networks = cm.allNetworks
        return networks.any { network ->
            val caps = cm.getNetworkCapabilities(network) ?: return@any false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && caps.ownerUid != me
        }
    }

    private const val TAG = "GhaddVpn"
}
