package com.ghadd.feature.vpn

import com.ghadd.core.dns.DecisionKind
import com.ghadd.core.dns.DnsEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class DnsEventBusTest {
    private fun event(i: Int) = DnsEvent(i.toLong(), "n$i.example", 1, DecisionKind.FORWARD, null, null)

    @Test
    fun emitWithoutCollectorsDoesNothing() {
        repeat(DnsEventBus.BUFFER * 2) { DnsEventBus.emit(event(it)) }
    }

    @Test
    fun slowCollectorLosesTheOldestEventsNotTheNewest() =
        runBlocking {
            val started = CompletableDeferred<Unit>()
            val gate = CompletableDeferred<Unit>()
            val received = mutableListOf<DnsEvent>()
            val collector =
                launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
                    DnsEventBus.events.take(DnsEventBus.BUFFER + 1).collect {
                        received += it
                        if (received.size == 1) {
                            started.complete(Unit)
                            gate.await()
                        }
                    }
                }
            // The collector holds event 0 and waits, so later events pile up in the buffer.
            DnsEventBus.emit(event(0))
            withTimeout(5_000) { started.await() }
            val emitted = 3 * DnsEventBus.BUFFER
            for (i in 1..emitted) DnsEventBus.emit(event(i))
            gate.complete(Unit)
            withTimeout(5_000) { collector.join() }
            val expected = listOf(0L) + (emitted - DnsEventBus.BUFFER + 1..emitted).map { it.toLong() }
            assertEquals(expected, received.map { it.timestampMillis })
        }

    @Test
    fun collectorsSeeOnlyNewEvents() =
        runBlocking {
            DnsEventBus.emit(event(-1))
            val result =
                launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
                    assertEquals(
                        listOf(1L, 2L),
                        DnsEventBus.events
                            .take(2)
                            .toList()
                            .map { it.timestampMillis },
                    )
                }
            DnsEventBus.emit(event(1))
            DnsEventBus.emit(event(2))
            withTimeout(5_000) { result.join() }
        }
}
