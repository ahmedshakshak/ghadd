package com.ghadd.feature.vpn

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** What [FilterPause] needs from the service's tunnel. Main thread only. */
internal interface PausableTunnel {
    /**
     * True under always-on with "Block connections without VPN". Closing the tunnel would then cut
     * the network for the whole pause, so the tunnel stays up and forwards unfiltered instead.
     */
    val lockdown: Boolean

    /** Closes the TUN interface. Android removes the VPN network, and its DNS cache with it. */
    fun close()

    /** Sets up a new TUN interface. False when Android refuses, for example after another VPN took over. */
    fun open(): Boolean

    /** Lockdown only: forward every query unfiltered while [on] is true. */
    fun passThrough(on: Boolean)
}

/**
 * The filter's pause. Android caches DNS answers per network. If the tunnel stayed up, names
 * resolved during a pause would stay unblocked for minutes after it (emulator report 2026-12-16,
 * Bug B). So a pause closes the tunnel, and a resume sets up a new one: a new network with an
 * empty cache.
 *
 * Main thread only. The timer is a plain delay, with no alarm or wake lock, so in deep sleep it
 * fires late (decision 0028). [checkEnd] catches up when the phone wakes (decision 0041).
 */
internal class FilterPause(
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    private val tunnel: PausableTunnel,
    /** Called after every pause and resume. False when the tunnel could not come back. */
    private val onChange: (ok: Boolean) -> Unit,
) {
    private enum class Mode { CLOSED, PASS_THROUGH }

    private var mode: Mode? = null
    private var timer: Job? = null

    /** Wall-clock end of the pause. Null while filtering, and during a pause until [resume]. */
    var until: Long? = null
        private set

    val paused: Boolean get() = mode != null

    /**
     * Starts a pause, or moves the end of the current one. A null [duration] pauses until [resume]
     * (decision 0045): no timer runs, and the tunnel stays as it is during any pause.
     */
    fun pause(duration: Duration?) {
        if (mode == null) {
            if (tunnel.lockdown) {
                mode = Mode.PASS_THROUGH
                tunnel.passThrough(true)
            } else {
                mode = Mode.CLOSED
                tunnel.close()
            }
        }
        timer?.cancel()
        timer = null
        until = duration?.let { clock() + it.inWholeMilliseconds }
        if (duration != null) {
            timer =
                scope.launch {
                    delay(duration)
                    timer = null
                    resume()
                }
        }
        onChange(true)
    }

    /**
     * Pauses until [untilMillis] (wall clock), or until [resume] for [FilterIntent.UNTIL_RESUMED].
     * For a pause that outlived the process (decision 0038).
     */
    fun pauseUntil(untilMillis: Long) =
        pause(if (untilMillis == FilterIntent.UNTIL_RESUMED) null else (untilMillis - clock()).coerceAtLeast(0L).milliseconds)

    /**
     * Ends the pause if its wall-clock end has passed. The timer counts uptime only, so after deep
     * sleep it fires late (review 2026-12-16). Call it on screen on, on user present, and on any
     * tunnel or network event. Does nothing while filtering or before the end.
     */
    fun checkEnd() {
        val end = until ?: return
        if (clock() >= end) resume()
    }

    /** Ends the pause at once. Does nothing while filtering. */
    fun resume() {
        val current = mode ?: return
        cancel()
        val ok =
            when (current) {
                Mode.PASS_THROUGH -> {
                    tunnel.passThrough(false)
                    true
                }
                Mode.CLOSED -> tunnel.open()
            }
        onChange(ok)
    }

    /** Forgets the pause and leaves the tunnel as it is. For stop and revoke. */
    fun cancel() {
        timer?.cancel()
        timer = null
        mode = null
        until = null
    }
}
