package com.ghadd.feature.vpn

import com.ghadd.core.dns.DnsEvent
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * In-process stream of filter decisions, one [DnsEvent] per query. `feature:shield` collects the
 * [DnsEvent.isAd] events as early ad warnings (blocks in `apk`, observe matches in `play`).
 *
 * No replay: a late collector only sees new events. A slow collector loses the oldest events
 * first, so the tunnel never waits for it.
 */
object DnsEventBus {
    const val BUFFER = 64

    private val flow =
        MutableSharedFlow<DnsEvent>(replay = 0, extraBufferCapacity = BUFFER, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val events: SharedFlow<DnsEvent> = flow.asSharedFlow()

    /** Never suspends. With no collector the event is dropped. */
    fun emit(event: DnsEvent) {
        flow.tryEmit(event)
    }
}
