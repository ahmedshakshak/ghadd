package com.ghadd.feature.vpn

import android.util.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/** A packet device such as the VPN's TUN interface. One read or write is one IP packet. */
interface PacketDevice {
    /** Blocks until a packet arrives and copies it into [buffer]. Returns its length, or -1 once the device is closed. */
    fun read(buffer: ByteArray): Int

    /** Writes one whole packet. */
    fun write(packet: ByteArray)
}

/**
 * The tunnel I/O loop. Reads packets on the calling thread, which blocks on the device between
 * packets (no polling, no wake lock). Answers that need the upstream run in [scope], at most
 * [maxInFlight] at a time; beyond that a query gets SERVFAIL at once, so memory stays bounded.
 * Background refreshes of stale answers share that bound and are skipped when it is reached.
 */
internal class TunnelLoop(
    private val device: PacketDevice,
    private val handler: DnsQueryHandler,
    private val scope: CoroutineScope,
    maxInFlight: Int = DohUpstream.MAX_IN_FLIGHT,
    private val stats: DnsStats = DnsStats(),
) {
    private val permits = Semaphore(maxInFlight)
    private val inFlight = AtomicInteger()
    private val writeLock = Any()

    /** Runs until the device closes or fails. */
    fun run() {
        val buffer = ByteArray(MAX_PACKET)
        while (true) {
            val length =
                try {
                    device.read(buffer)
                } catch (_: IOException) {
                    return
                }
            if (length < 0) return
            if (length > 0) dispatch(buffer, length)
        }
    }

    private fun dispatch(
        buffer: ByteArray,
        length: Int,
    ) {
        val step =
            try {
                handler.handle(buffer, length)
            } catch (_: RuntimeException) {
                // A packet our codecs cannot handle must not stop the tunnel.
                Step.Drop
            }
        when (step) {
            Step.Drop -> Unit
            is Step.Reply -> {
                write(step.packet)
                // Busy: skip it. The stale entry asks again after its 30 s TTL.
                step.refresh?.let { refresh -> launchWithPermit { handler.refresh(refresh) } }
            }
            is Step.Pending -> if (!launchWithPermit { write(handler.resolve(step)) }) write(handler.overloaded(step))
        }
    }

    /** Runs [work] in [scope] if fewer than the bound are in flight. False when the bound is reached. */
    private fun launchWithPermit(work: suspend () -> Unit): Boolean {
        if (!permits.tryAcquire()) return false
        stats.onInFlight(inFlight.incrementAndGet())
        scope.launch {
            try {
                work()
            } finally {
                inFlight.decrementAndGet()
                permits.release()
            }
        }
        return true
    }

    private fun write(packet: ByteArray) {
        synchronized(writeLock) {
            try {
                device.write(packet)
            } catch (_: IOException) {
                // The device closed while an answer was in flight.
            }
        }
    }

    companion object {
        /** Largest IP packet. The TUN MTU is smaller, so one buffer always fits a packet. */
        const val MAX_PACKET = 65_535

        /**
         * The scope for the upstream work of one tunnel session. A task that fails is logged with
         * [onError]; the scope and the process keep running (review 2026-12-16).
         */
        fun newScope(
            dispatcher: CoroutineDispatcher = Dispatchers.IO,
            onError: (Throwable) -> Unit = { Log.e(TAG, "tunnel task failed", it) },
        ): CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher + CoroutineExceptionHandler { _, e -> onError(e) })

        private const val TAG = "GhaddVpn"
    }
}
