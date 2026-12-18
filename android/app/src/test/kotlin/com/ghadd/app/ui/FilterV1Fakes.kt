package com.ghadd.app.ui

import com.ghadd.app.data.ActivitySource
import com.ghadd.app.data.AppEntry
import com.ghadd.app.data.BypassCandidates
import com.ghadd.core.dns.DecisionKind
import com.ghadd.core.dns.DnsEvent
import com.ghadd.core.dns.UserAllow
import kotlinx.coroutines.flow.MutableStateFlow

class FakeActivitySource(
    initial: List<DnsEvent> = emptyList(),
) : ActivitySource {
    private var events = initial
    override val version = MutableStateFlow(0L)
    var cleared = 0
    var recordingOn = true

    override fun snapshot(): List<DnsEvent> = events

    override fun clear() {
        cleared++
        events = emptyList()
        version.value++
    }

    override fun setRecording(on: Boolean) {
        recordingOn = on
        if (!on) clear()
    }

    fun record(event: DnsEvent) {
        if (!recordingOn) return
        events = listOf(event) + events
        version.value++
    }
}

class FakeBypassCandidates(
    private val apps: List<AppEntry>,
) : BypassCandidates {
    override suspend fun apps(): List<AppEntry> = apps
}

/** Newest first, like the real log. */
object SampleActivity {
    val blocked = DnsEvent(3_000, "www.bad.example", 1, DecisionKind.BLOCK, "hagezi-nsfw", "adult")
    val canary = DnsEvent(2_500, "use-application-dns.net", 1, DecisionKind.BLOCK, "builtin-doh-canary", "bypass")
    val rewritten = DnsEvent(2_000, "www.google.com", 1, DecisionKind.REWRITE, "google", null)
    val neverBlocked = DnsEvent(1_500, "connectivitycheck.gstatic.com", 1, DecisionKind.FORWARD, null, null, "never-block")
    val mine = DnsEvent(1_200, "cdn.mine.example", 1, DecisionKind.FORWARD, null, null, UserAllow.LIST_ID)
    val plain = DnsEvent(1_000, "example.org", 1, DecisionKind.FORWARD, null, null)

    val all = listOf(blocked, canary, rewritten, neverBlocked, mine, plain)
}
