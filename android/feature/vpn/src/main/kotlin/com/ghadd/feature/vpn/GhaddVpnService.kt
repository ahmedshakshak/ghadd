package com.ghadd.feature.vpn

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.ServiceCompat
import com.ghadd.core.dns.SafeSearchFormatException
import com.ghadd.core.dns.SafeSearchRules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException
import kotlin.concurrent.thread
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * The DNS-only VPN (decisions 0004, 0028). Routes only the virtual DNS servers and known public
 * resolvers into the tunnel, answers DNS there, and forwards allowed queries over DoH.
 *
 * Started by [VpnController.start], or by Android for an always-on VPN. All methods run on the
 * main thread; the tunnel reads packets on its own thread and calls upstream on [Dispatchers.IO].
 */
class GhaddVpnService : VpnService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var notifications: VpnNotifications

    private var session: Session? = null
    private var latest: FilterSnapshot? = null
    private var pausedUntil = 0L
    private var resumeJob: Job? = null
    private var refreshJob: Job? = null

    /** One running tunnel and everything that lives exactly as long as it. */
    private class Session(
        val device: TunDevice,
        val holder: FilterHolder,
        val io: CoroutineScope,
        val jobs: List<Job>,
        val privateDns: PrivateDnsMonitor,
    ) {
        fun close() {
            jobs.forEach { it.cancel() }
            privateDns.stop()
            device.wake()
            io.cancel()
        }
    }

    override fun onCreate() {
        super.onCreate()
        notifications = VpnNotifications(this).also { it.createChannel() }
        VpnController.service = this
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        when (intent?.action) {
            ACTION_PAUSE -> pause(NOTIFICATION_PAUSE)
            ACTION_RESUME -> resume()
            ACTION_STOP -> stopVpn()
            // ACTION_START, SERVICE_INTERFACE for always-on, or a sticky restart without an intent.
            else -> startVpn()
        }
        // An action from an old notification must not leave an idle service behind.
        if (session == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onRevoke() {
        // Another app holding the consent now means another VPN took over, or the user revoked us.
        val byOtherVpn = prepare(this) != null
        teardown()
        VpnController.setState(VpnState.Revoked(byOtherVpn))
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onRevoke()
    }

    override fun onDestroy() {
        teardown()
        scope.cancel()
        if (VpnController.state.value !is VpnState.Revoked) VpnController.setState(VpnState.Stopped)
        if (VpnController.service === this) VpnController.service = null
        super.onDestroy()
    }

    internal fun stopVpn() {
        teardown()
        VpnController.setState(VpnState.Stopped)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    internal fun pause(duration: Duration) {
        val current = session ?: return
        current.holder.paused = true
        pausedUntil = System.currentTimeMillis() + duration.inWholeMilliseconds
        resumeJob?.cancel()
        // A plain delay: no alarm or wake lock. In deep sleep the resume may come late.
        resumeJob =
            scope.launch {
                delay(duration)
                resume()
            }
        publish()
    }

    internal fun resume() {
        val current = session ?: return
        resumeJob?.cancel()
        resumeJob = null
        current.holder.paused = false
        publish()
    }

    private fun startVpn() {
        // startForeground must come first, on every start: Android stops a foreground-started service that skips it.
        if (!goForeground()) return fail()
        if (session != null) return publish()
        val dependencies = VpnController.dependencies
        if (dependencies == null || prepare(this) != null) return fail()
        VpnController.setState(VpnState.Starting)

        val bundled = bundledSafeSearch()
        val holder = FilterHolder(FilterSnapshot.empty(bundled))
        val tun = establish() ?: return fail()
        val device = TunDevice(tun)
        val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val handler =
            DnsQueryHandler(
                holder,
                DohUpstream.create(dependencies.httpClient, dependencies.upstreams),
                AnswerCache(clock = System::currentTimeMillis),
                DnsEventBus::emit,
            )
        val loop = TunnelLoop(device, handler, io)
        thread(name = "ghadd-tunnel") {
            loop.run()
            device.close()
        }

        val reloader =
            FilterReloader(
                dependencies.settings.settings,
                VpnController.reloadRequests,
                FilterLoader(dependencies.blocklistStore::load, bundled),
                holder,
            ) {
                latest = it
                publish()
                if (it.isFirstRun) refreshLists()
            }
        val privateDns = PrivateDnsMonitor(this, { publish() }, { if (latest?.isFirstRun == true) refreshLists() })
        session = Session(device, holder, io, listOf(scope.launch { reloader.run() }), privateDns)
        privateDns.start()
    }

    private fun establish(): ParcelFileDescriptor? {
        val builder =
            Builder()
                .setSession(getString(R.string.ghadd_vpn_session))
                .setMtu(TunnelConfig.MTU)
                .addAddress(TunnelConfig.IPV4_ADDRESS, 32)
                .addAddress(TunnelConfig.IPV6_ADDRESS, 128)
                .addDnsServer(TunnelConfig.IPV4_DNS)
                .addDnsServer(TunnelConfig.IPV6_DNS)
                .addRoute(TunnelConfig.IPV4_DNS, 32)
                .addRoute(TunnelConfig.IPV6_DNS, 128)
                .setBlocking(true)
                // Not metered itself: Android uses the metered state of the real network.
                .setMetered(false)
        for (ip in TunnelConfig.DOH_RESOLVER_IPS) builder.addRoute(ip, TunnelConfig.hostPrefix(ip))
        // Our DoH upstream and list downloads must not enter our own tunnel (decision 0028).
        builder.addDisallowedApplication(packageName)
        packageManager.getLaunchIntentForPackage(packageName)?.let {
            builder.setConfigureIntent(PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE))
        }
        return try {
            builder.establish()
        } catch (_: IllegalStateException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    /** Downloads lists on first run. Android starts the VPN before WorkManager may have run. */
    private fun refreshLists() {
        val store = VpnController.dependencies?.blocklistStore ?: return
        if (refreshJob?.isActive == true) return
        refreshJob =
            scope.launch {
                store.refreshIfDue()?.onSuccess { VpnController.reloadLists() }
            }
    }

    private fun publish() {
        val current = session ?: return
        val loaded = latest
        val state =
            when {
                current.holder.paused -> VpnState.Paused(pausedUntil)
                loaded == null -> VpnState.Starting
                else -> VpnState.Running(loaded.listsLoaded, current.privateDns.hostname)
            }
        VpnController.setState(state)
        notifications.update(state)
    }

    private fun goForeground(): Boolean {
        val notification = notifications.build(VpnState.Starting)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(VpnNotifications.NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
            } else {
                startForeground(VpnNotifications.NOTIFICATION_ID, notification)
            }
            true
        } catch (_: RuntimeException) {
            // systemExempted is refused unless the user gave VPN consent.
            false
        }
    }

    private fun fail() {
        teardown()
        VpnController.setState(VpnState.Stopped)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun teardown() {
        resumeJob?.cancel()
        refreshJob?.cancel()
        session?.close()
        session = null
        latest = null
    }

    private fun bundledSafeSearch(): SafeSearchRules =
        try {
            SafeSearchRules.parse(assets.open(BUNDLED_SAFE_SEARCH).bufferedReader().use { it.readText() })
        } catch (_: IOException) {
            SafeSearchRules.EMPTY
        } catch (_: SafeSearchFormatException) {
            SafeSearchRules.EMPTY
        }

    companion object {
        const val ACTION_START = "com.ghadd.feature.vpn.START"
        const val ACTION_STOP = "com.ghadd.feature.vpn.STOP"
        const val ACTION_PAUSE = "com.ghadd.feature.vpn.PAUSE"
        const val ACTION_RESUME = "com.ghadd.feature.vpn.RESUME"

        /** Pause length of the notification's Pause action. */
        val NOTIFICATION_PAUSE: Duration = 15.minutes

        private const val BUNDLED_SAFE_SEARCH = "safesearch-fallback.json"

        internal fun intent(
            context: Context,
            action: String,
        ): Intent = Intent(context, GhaddVpnService::class.java).setAction(action)
    }
}
