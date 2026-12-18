package com.ghadd.feature.vpn

import com.ghadd.core.dns.DnsEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The last [capacity] filter decisions, for the "Recent activity" screen (decision 0033).
 * Memory only: it is never written to disk and is gone when the process ends. Thread safe:
 * the tunnel records from its threads, the UI reads from the main thread.
 */
class DnsActivityLog(
    val capacity: Int = CAPACITY,
    recording: Boolean = true,
) {
    private val ring = arrayOfNulls<DnsEvent>(capacity)
    private var next = 0
    private var size = 0
    private var changes = 0L
    private var on = recording
    private val mutableVersion = MutableStateFlow(0L)

    /** False while the user switched "Record recent activity" off (decision 0033, amended 2026-12-18). */
    val recording: Boolean get() = synchronized(this) { on }

    /** Changes on every [record], [clear] and switch-off. Read [snapshot] again when it does. */
    val version: StateFlow<Long> = mutableVersion.asStateFlow()

    /**
     * Adds [event]. The oldest one drops out once [capacity] is reached. Never blocks for long.
     * Reverse lookups are left out: they are filtered as usual, but they name addresses, not sites.
     */
    fun record(event: DnsEvent) {
        if (isReverseLookup(event.queryName)) return
        val tick =
            synchronized(this) {
                if (!on) return
                ring[next] = event
                next = (next + 1) % capacity
                if (size < capacity) size++
                ++changes
            }
        mutableVersion.value = tick
    }

    /** The recorded events, newest first. */
    fun snapshot(): List<DnsEvent> =
        synchronized(this) {
            List(size) { i -> ring[(next - 1 - i + capacity) % capacity]!! }
        }

    fun clear() {
        val tick = synchronized(this) { empty() }
        mutableVersion.value = tick
    }

    /** Off drops every later event and clears the log at once. On records again from now. */
    fun setRecording(value: Boolean) {
        val tick =
            synchronized(this) {
                on = value
                if (value) return
                empty()
            }
        mutableVersion.value = tick
    }

    private fun empty(): Long {
        ring.fill(null)
        next = 0
        size = 0
        return ++changes
    }

    companion object {
        /** Enough for a few minutes of browsing, small enough to stay a few tens of kilobytes. */
        const val CAPACITY = 500

        /**
         * PTR names such as `4.3.2.1.in-addr.arpa`. Tools like ping ask them for an IP address;
         * in the log they were noise (emulator report 2026-12-16, finding C).
         */
        fun isReverseLookup(name: String): Boolean {
            val n = name.trimEnd('.').lowercase()
            return n == "in-addr.arpa" || n == "ip6.arpa" || n.endsWith(".in-addr.arpa") || n.endsWith(".ip6.arpa")
        }
    }
}
