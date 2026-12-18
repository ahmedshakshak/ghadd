package com.ghadd.feature.vpn

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.ghadd.core.data.LatinDigits
import com.ghadd.core.dns.SafeSearchFormatException
import com.ghadd.core.dns.SafeSearchRules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.IOException
import kotlin.concurrent.thread
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * The DNS-only VPN (decisions 0004, 0028). Routes only the virtual DNS servers and known public
 * resolvers into the tunnel, answers DNS there, and forwards allowed queries over DoH.
 *
 * Started by [VpnController.start], by [VpnController.restore] after Android killed the process
 * (decision 0038), or by Android for an always-on VPN. All methods run on the main thread; the
 * tunnel reads packets on its own thread and calls upstream on [Dispatchers.IO]. A pause closes
 * the tunnel and keeps the service and its notification ([FilterPause]).
 *
 * It never calls `VpnService.prepare`: for an app the user once consented to, that takes the VPN
 * from whichever app holds it (decision 0041). Only a start by the user may replace another VPN.
 */
class GhaddVpnService : VpnService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val main by lazy { Handler(mainLooper) }
    private lateinit var notifications: VpnNotifications

    private var session: Session? = null
    private var latest: FilterSnapshot? = null
    private var extraAction: NotificationAction? = null
    private var refreshJob: Job? = null

    /** Waits to try a failed forced download again ([ListFetchPolicy.onDownloadFailed]). */
    private var retryJob: Job? = null

    private var fetchPolicy = ListFetchPolicy()

    /** Arabic keeps Latin digits in the notification (decision 0050). */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(LatinDigits.wrap(base))
    }

    private val intentStore: FilterIntentStore get() = VpnController.intentStore(this)

    /** Who asked for a start. Only the user's own Start ends a pause that outlived the process. */
    private enum class StartSource { USER, RESTORE, SYSTEM }

    /** Everything that lives from start to stop. A pause closes only [tunnel] (Bug B). */
    private inner class Session(
        val holder: FilterHolder,
        val handler: DnsQueryHandler,
        val upstream: UpstreamSelector,
        val io: CoroutineScope,
        val privateDns: PrivateDnsMonitor,
    ) : PausableTunnel {
        val pause = FilterPause(scope, System::currentTimeMillis, this, ::onPauseChanged)
        val jobs = mutableListOf<Job>()

        /**
         * The pause timer counts uptime only; screen on and unlock catch a pause that ended in sleep.
         * They also warm the DoH connections, so the first lookups after a wake skip the handshake.
         */
        private val wake =
            object : BroadcastReceiver() {
                override fun onReceive(
                    context: Context,
                    intent: Intent,
                ) {
                    pause.checkEnd()
                    warmUp(force = false)
                }
            }
        private var wakeRegistered = false
        private var tunnel: TunDevice? = null
        private var reader: Thread? = null

        /** Apps the filter leaves alone (decision 0032). Each new tunnel excludes them. */
        private var bypassApps: Set<String> = emptySet()

        override val lockdown: Boolean get() = isLockdownEnabled

        override fun open(): Boolean {
            // The last reader closes its device right after a wake; wait so the old network is gone first.
            reader?.join(READER_JOIN_MILLIS)
            start(TunDevice(establish(bypassApps) ?: return false))
            return true
        }

        /**
         * Applies a new bypass set. A running tunnel is rebuilt: the new one comes up before the old
         * one closes, so DNS never leaves the filter in between. A closed (paused) tunnel picks the
         * set up when it opens again.
         */
        fun setBypassApps(apps: Set<String>) {
            if (apps == bypassApps) return
            bypassApps = apps
            val old = tunnel ?: return
            // If Android refuses, the old tunnel keeps running; onRevoke handles a lost consent.
            start(TunDevice(establish(apps) ?: return))
            old.wake()
        }

        /**
         * Sets up a new tunnel after the block lists changed, so Android starts a new DNS cache and
         * a just-blocked app cannot use answers it cached before (decision 0044). As in a resume
         * (decision 0031) the old tunnel closes first: a new one built beside it with the same
         * settings keeps the old network and its cache. Skipped under always-on lockdown, where
         * closing cuts the network, and while paused: the resume builds a new tunnel anyway.
         * False when Android refuses the new tunnel.
         */
        fun renewNetwork(): Boolean {
            if (lockdown || tunnel == null) return true
            close()
            return open()
        }

        /** Opens the DoH connections ahead of the next lookups (item 26). Only while a tunnel is up. */
        fun warmUp(force: Boolean) {
            if (tunnel == null) return
            io.launch { upstream.warmUp(force) }
        }

        /**
         * Applies the user's DNS server choice to the next query, without a new tunnel (decision
         * 0048). A change clears the answer cache and opens the new connection.
         */
        fun useDnsServer(url: String?) {
            if (upstream.use(url)) warmUp(force = true)
        }

        /**
         * The default network changed: drop idle DoH connections of the old one and open new ones.
         * Runs on [io]: closing TLS sockets is network I/O, and this is called on the main thread.
         */
        fun onNetworkChanged() {
            io.launch {
                upstream.onNetworkChanged()
                if (tunnel != null) upstream.warmUp(force = true)
            }
        }

        private fun start(device: TunDevice) {
            val loop = TunnelLoop(device, handler, io, stats = VpnController.dnsStats)
            tunnel = device
            reader =
                thread(name = "ghadd-tunnel") {
                    loop.run()
                    device.close()
                }
        }

        /** The reader thread closes the device once it wakes. */
        override fun close() {
            tunnel?.wake()
            tunnel = null
        }

        override fun passThrough(on: Boolean) {
            holder.paused = on
        }

        fun watchWake() {
            val filter = IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_USER_PRESENT) }
            ContextCompat.registerReceiver(this@GhaddVpnService, wake, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            wakeRegistered = true
        }

        fun stop() {
            pause.cancel()
            jobs.forEach { it.cancel() }
            upstream.close()
            privateDns.stop()
            if (wakeRegistered) unregisterReceiver(wake)
            wakeRegistered = false
            close()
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
            ACTION_START -> startVpn(StartSource.USER)
            ACTION_RESTORE -> startVpn(StartSource.RESTORE)
            // SERVICE_INTERFACE for always-on, or a sticky restart without an intent.
            else -> startVpn(StartSource.SYSTEM)
        }
        // An action from an old notification must not leave an idle service behind. By start id:
        // a restore start queued behind it must still reach startForeground.
        if (session == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        // Android 16 did not restart it after a kill (emulator report 2026-12-16); restore() does.
        return START_STICKY
    }

    override fun onRevoke() {
        // Android may call this on a binder thread; everything it touches is main-thread only.
        main.post { revoked() }
    }

    private fun revoked() {
        // Another VPN took over, or the user turned us off in Android's settings. Never ask prepare
        // which: it would take the VPN back from the app that just took it (decision 0041).
        val byOtherVpn = VpnEnvironment.otherVpnActive(this)
        // Either way it was a choice in Android's settings: do not bring the filter back.
        intentStore.update { FilterIntent() }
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
        // The user's Stop: the only way, besides a revoke, to clear the intent (decision 0038).
        intentStore.update { FilterIntent() }
        notifications.cancelStopped()
        teardown()
        VpnController.setState(VpnState.Stopped)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Turns filtering off for [duration], or until [resume] when null. The tunnel closes, except under always-on lockdown. */
    internal fun pause(duration: Duration?) {
        session?.pause?.pause(duration)
    }

    internal fun resume() {
        session?.pause?.resume()
    }

    /** Ends a pause whose wall-clock end has passed, for example during deep sleep (decision 0041). */
    internal fun checkPauseEnd() {
        session?.pause?.checkEnd()
    }

    internal fun onPauseChanged(ok: Boolean) {
        if (ok) {
            val pause = session?.pause
            val paused = pause?.paused == true
            // Kept on disk, so a restore after a kill keeps the pause until its end, or until the user resumes.
            intentStore.update { it.copy(pausedUntil = if (paused) pause?.until ?: FilterIntent.UNTIL_RESUMED else null) }
            session?.holder?.pausedUntil = pause?.until ?: Long.MAX_VALUE
            return publish()
        }
        tunnelLost()
    }

    /** A new tunnel was refused, after a resume or a list change. */
    private fun tunnelLost() {
        // Never ask prepare why: for a Ghadd the user once consented to, it takes the VPN from the
        // app that has it now (decision 0041).
        teardown()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (VpnEnvironment.otherVpnActive(this)) {
            VpnController.tellOtherVpn(this, notify = true)
        } else {
            intentStore.update { it.copy(pausedUntil = null) }
            VpnController.setState(VpnState.Stopped)
            VpnController.tellStopped(this, clearStale = false)
        }
        stopSelf()
    }

    private fun startVpn(source: StartSource) {
        // startForeground must come first, on every start: Android stops a foreground-started service that skips it.
        val foreground = goForeground()
        // Already running or paused: keep it as it is, unless the pause ended in deep sleep.
        session?.let {
            it.pause.checkEnd()
            return publish()
        }
        if (!foreground) return fail(source)
        // A restore, always-on or sticky start never replaces another app's VPN. The user's own
        // Start already chose Ghadd over it (decision 0041).
        if (source != StartSource.USER && VpnEnvironment.otherVpnActive(this)) return otherVpn()
        val dependencies = VpnController.dependencies
        if (dependencies == null || !VpnEnvironment.consentHeld(this)) return fail(source)
        VpnController.setState(VpnState.Starting)
        val keepPauseUntil = FilterRestore.pauseToKeep(intentStore.state.value, source == StartSource.USER, System.currentTimeMillis())

        val bundled = bundledSafeSearch()
        val holder = FilterHolder(FilterSnapshot.empty(bundled))
        val stats = VpnController.dnsStats
        val cache = AnswerCache(clock = System::currentTimeMillis)
        val http = dependencies.httpClient
        // The user's server name resolves over the default servers; its own stats stay out of Diagnostics.
        val bootstrap = DohUpstream.create(http, dependencies.upstreams, DnsStats())
        val upstream =
            UpstreamSelector(
                DohUpstream.create(http, dependencies.upstreams, stats),
                cache,
                stats,
                { UpstreamSelector.serverFor(http, bootstrap, it, dependencies.upstreams) },
                VpnController::setDnsServerFailing,
            )
        val handler =
            DnsQueryHandler(
                holder,
                upstream,
                cache,
                { event ->
                    DnsEventBus.emit(event)
                    VpnController.activityLog.record(event)
                },
                onPauseOver = { main.post(::checkPauseEnd) },
                stats = stats,
            )
        val privateDns =
            PrivateDnsMonitor(this, { publish() }) {
                checkPauseEnd()
                session?.onNetworkChanged()
                // A new network may make a failed download work now.
                fetchPolicy.onNetworkAvailable()
                latest?.let(::fetchListsIfNeeded)
            }
        val started = Session(holder, handler, upstream, TunnelLoop.newScope(), privateDns)
        // A pause that outlived the process stays: no tunnel until it ends. Under lockdown the
        // pause needs the tunnel up, to forward unfiltered (decision 0031).
        val startClosed = keepPauseUntil != null && !started.lockdown
        if (!startClosed && !started.open()) {
            started.stop()
            return fail(source)
        }
        session = started
        intentStore.update {
            FilterIntent(wanted = true, pausedUntil = keepPauseUntil, alwaysOn = isAlwaysOn, told = false)
        }
        notifications.cancelStopped()
        if (keepPauseUntil != null) started.pause.pauseUntil(keepPauseUntil)
        started.watchWake()

        val reloader =
            FilterReloader(
                dependencies.settings.settings,
                VpnController.reloadRequests,
                FilterLoader(dependencies.blocklistStore::load, bundled),
                holder,
            ) {
                val previous = latest
                latest = it
                started.setBypassApps(it.settings.filterBypassApps)
                if (it.blocksChangedFrom(previous) && !started.renewNetwork()) return@FilterReloader tunnelLost()
                publish()
                fetchListsIfNeeded(it)
            }
        started.jobs += scope.launch { reloader.run() }
        // Straight from the store, not after the lists load, so the first lookups use the chosen server.
        started.jobs +=
            scope.launch {
                dependencies.settings.settings
                    .map { it?.dnsServer }
                    .catch { emit(null) }
                    .distinctUntilChanged()
                    .collect(started::useDnsServer)
            }
        // Unreadable settings leave the log as it is: off after a restart, so nothing is recorded by mistake.
        started.jobs +=
            scope.launch {
                dependencies.settings.settings
                    .map { it?.recordActivity != false }
                    .catch { }
                    .distinctUntilChanged()
                    .collect(VpnController.activityLog::setRecording)
            }
        started.jobs +=
            scope.launch {
                // A broken extra button must not take the filter down.
                dependencies.notificationAction.catch { emit(null) }.collect {
                    extraAction = it
                    publish()
                }
            }
        privateDns.start()
    }

    private fun establish(bypassApps: Set<String>): ParcelFileDescriptor? {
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
        // Per-app bypass (decision 0032). Under always-on lockdown Android blocks these apps instead.
        for (app in bypassApps) {
            if (app == packageName) continue
            try {
                builder.addDisallowedApplication(app)
            } catch (_: PackageManager.NameNotFoundException) {
                // Uninstalled since it was chosen.
            }
        }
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

    /**
     * Downloads lists on first run, since Android starts the VPN before WorkManager may have run.
     * Also fetches lists the user just turned on, which a refresh skips until then (decision 0034).
     */
    private fun fetchListsIfNeeded(snapshot: FilterSnapshot) {
        // A running download reloads the lists when it ends; this check then runs again.
        if (refreshJob?.isActive == true) return
        when (fetchPolicy.afterLoad(snapshot)) {
            ListFetch.IF_DUE -> refreshLists(force = false)
            ListFetch.NOW -> refreshLists(force = true)
            null -> Unit
        }
    }

    private fun refreshLists(force: Boolean) {
        val store = VpnController.dependencies?.blocklistStore ?: return
        if (refreshJob?.isActive == true) return
        refreshJob =
            scope.launch {
                val result = if (force) store.refresh() else store.refreshIfDue()
                result?.onSuccess { VpnController.reloadLists() }
                result?.onFailure { e ->
                    Log.w(TAG, "list download failed (forced: $force)", e)
                    if (force) scheduleRetry()
                }
            }
    }

    /** A list the user turned on could not be downloaded: try again soon, a few times (decision 0044). */
    private fun scheduleRetry() {
        val wait = fetchPolicy.onDownloadFailed() ?: return
        retryJob?.cancel()
        retryJob =
            scope.launch {
                delay(wait)
                latest?.let(::fetchListsIfNeeded)
            }
    }

    private fun publish() {
        val current = session ?: return
        val loaded = latest
        val pause = current.pause
        val alwaysOn = isAlwaysOn
        // The user can make Ghadd always-on while it runs; Android then starts it once more.
        intentStore.update { it.copy(alwaysOn = alwaysOn) }
        val state =
            when {
                pause.paused -> VpnState.Paused(pause.until)
                loaded == null -> VpnState.Starting
                else -> VpnState.Running(loaded.listsLoaded, current.privateDns.hostname, alwaysOn)
            }
        VpnController.setState(state)
        notifications.update(state, extraAction)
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

    /** Another app's VPN is up: stay off, leave it alone and say so (decision 0041). */
    private fun otherVpn() {
        teardown()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
        VpnController.tellOtherVpn(this, notify = true)
    }

    private fun fail(source: StartSource) {
        teardown()
        VpnController.setState(VpnState.Stopped)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
        // The user saw their own Start fail on Home. Any other start failing means the filter they
        // want is off without a word, so say so (decision 0038).
        if (source != StartSource.USER && intentStore.state.value.wanted) VpnController.tellStopped(this, clearStale = false)
    }

    private fun teardown() {
        VpnController.setDnsServerFailing(false)
        refreshJob?.cancel()
        retryJob?.cancel()
        session?.stop()
        session = null
        latest = null
        extraAction = null
        fetchPolicy = ListFetchPolicy()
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
        const val ACTION_RESTORE = "com.ghadd.feature.vpn.RESTORE"
        const val ACTION_STOP = "com.ghadd.feature.vpn.STOP"
        const val ACTION_PAUSE = "com.ghadd.feature.vpn.PAUSE"
        const val ACTION_RESUME = "com.ghadd.feature.vpn.RESUME"

        /** Pause length of the notification's Pause action. */
        val NOTIFICATION_PAUSE: Duration = 15.minutes

        private const val BUNDLED_SAFE_SEARCH = "safesearch-fallback.json"
        private const val TAG = "GhaddVpn"

        /** How long a resume waits for the last tunnel's reader to close it. It needs only a moment. */
        private const val READER_JOIN_MILLIS = 1_000L

        internal fun intent(
            context: Context,
            action: String,
        ): Intent = Intent(context, GhaddVpnService::class.java).setAction(action)
    }
}
