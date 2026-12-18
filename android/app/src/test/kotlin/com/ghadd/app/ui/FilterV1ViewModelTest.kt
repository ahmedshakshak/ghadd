package com.ghadd.app.ui

import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.data.AppEntry
import com.ghadd.app.fakes.FakeListCatalog
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.fakes.SampleData
import com.ghadd.app.integration.VpnState
import com.ghadd.app.ui.filter.ActivityEmpty
import com.ghadd.app.ui.filter.ActivityStatus
import com.ghadd.app.ui.filter.ActivityViewModel
import com.ghadd.app.ui.filter.FilterBypassViewModel
import com.ghadd.core.dns.DecisionKind
import com.ghadd.core.dns.DnsEvent
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class FilterV1ViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val store = FakeSettingsStore(FilterSettings(GenderTarget.WOMEN, allowedDomains = setOf("mine.example")))
    private val source = FakeActivitySource(SampleActivity.all)

    private val vpn = MutableStateFlow(VpnState.RUNNING)

    /** The log with every decision, not only blocks. */
    private fun activity() =
        ActivityViewModel(store, source, FakeListCatalog(SampleData.manifest()), vpn, throttleMillis = 0).also { it.setBlockedOnly(false) }

    @Test
    fun `recent activity opens on blocked sites only`() {
        val vm = ActivityViewModel(store, source, FakeListCatalog(SampleData.manifest()), vpn, throttleMillis = 0)
        assertTrue(vm.state.value.blockedOnly)
        assertTrue(
            vm.state.value.rows
                .all { it.status == com.ghadd.app.ui.filter.ActivityStatus.BLOCKED },
        )
    }

    @Test
    fun `rows show status, list and attribution, newest first`() {
        val rows = activity().state.value.rows
        assertEquals(SampleActivity.all.map { it.queryName }, rows.map { it.name })
        val blocked = rows.first()
        assertEquals(ActivityStatus.BLOCKED, blocked.status)
        assertEquals("hagezi-nsfw", blocked.listId)
        assertEquals("HaGeZi DNS Blocklists (https://github.com/hagezi/dns-blocklists)", blocked.attribution)
        assertTrue(blocked.canAllow)
        assertEquals(ActivityStatus.REWRITTEN, rows[2].status)
        assertEquals("google", rows[2].listId)
        assertEquals(ActivityStatus.ALLOWED, rows[3].status)
        assertEquals("never-block", rows[3].listId)
        assertEquals("user-allow", rows[4].listId)
        assertNull(rows[5].listId)
    }

    @Test
    fun `built-in protections cannot be allowed`() {
        val canary = activity().state.value.rows[1]
        assertEquals(ActivityStatus.BLOCKED, canary.status)
        assertFalse(canary.canAllow)
    }

    @Test
    fun `always allow stores the site and hides the button`() {
        val vm = activity()
        vm.allow("www.bad.example")
        assertEquals(setOf("mine.example", "www.bad.example"), store.state.value!!.allowedDomains)
        assertFalse(
            vm.state.value.rows
                .first()
                .canAllow,
        )
        assertEquals(listOf("mine.example", "www.bad.example"), vm.state.value.allowedDomains)
        vm.removeAllowed("mine.example")
        assertEquals(setOf("www.bad.example"), store.state.value!!.allowedDomains)
    }

    @Test
    fun `an allowed parent domain covers a blocked subdomain`() {
        source.record(DnsEvent(4_000, "ads.mine.example", 1, DecisionKind.BLOCK, "hagezi-nsfw", "adult"))
        assertFalse(
            activity()
                .state.value.rows
                .first()
                .canAllow,
        )
    }

    @Test
    fun `blocked only hides the rest and new events show up`() {
        val vm = activity()
        vm.setBlockedOnly(true)
        assertEquals(
            listOf("www.bad.example", "use-application-dns.net"),
            vm.state.value.rows
                .map { it.name },
        )
        source.record(DnsEvent(5_000, "new.bad.example", 1, DecisionKind.BLOCK, "hagezi-nsfw", "adult"))
        assertEquals(
            "new.bad.example",
            vm.state.value.rows
                .first()
                .name,
        )
    }

    @Test
    fun `clear empties the log`() {
        val vm = activity()
        assertNull(vm.state.value.empty)
        vm.clear()
        assertEquals(1, source.cleared)
        assertTrue(
            vm.state.value.rows
                .isEmpty(),
        )
        assertEquals(ActivityEmpty.CLEARED, vm.state.value.empty)
    }

    @Test
    fun `an empty list says why`() {
        val empty = FakeActivitySource()
        val vm = ActivityViewModel(store, empty, FakeListCatalog(SampleData.manifest()), vpn, throttleMillis = 0)
        vm.setBlockedOnly(false)
        assertEquals(ActivityEmpty.NOTHING_YET, vm.state.value.empty)
        vm.setBlockedOnly(true)
        assertEquals(ActivityEmpty.NOTHING_BLOCKED, vm.state.value.empty)
        empty.record(SampleActivity.plain)
        assertEquals("allowed rows are hidden, nothing was blocked", ActivityEmpty.NOTHING_BLOCKED, vm.state.value.empty)
        vpn.value = VpnState.PAUSED
        assertEquals(ActivityEmpty.FILTER_PAUSED, vm.state.value.empty)
        vpn.value = VpnState.STOPPED
        assertEquals(ActivityEmpty.FILTER_OFF, vm.state.value.empty)
        vm.setBlockedOnly(false)
        assertNull(vm.state.value.empty)
    }

    @Test
    fun `a cleared log while blocked only waits for a block`() {
        val vm = activity()
        vm.setBlockedOnly(true)
        vm.clear()
        assertEquals(ActivityEmpty.CLEARED, vm.state.value.empty)
        source.record(SampleActivity.plain)
        assertEquals(ActivityEmpty.NOTHING_BLOCKED, vm.state.value.empty)
    }

    @Test
    fun `recording off clears the log, stores the choice and says so`() {
        val vm = activity()
        assertTrue(vm.state.value.recording)
        vm.setRecording(false)
        assertFalse(source.recordingOn)
        assertEquals(1, source.cleared)
        assertEquals(false, store.state.value!!.recordActivity)
        assertFalse(vm.state.value.recording)
        assertTrue(
            vm.state.value.rows
                .isEmpty(),
        )
        assertEquals(ActivityEmpty.RECORDING_OFF, vm.state.value.empty)
    }

    @Test
    fun `while recording is off nothing is added, and on records again`() {
        val vm = activity()
        vm.setRecording(false)
        source.record(SampleActivity.blocked)
        assertTrue(source.snapshot().isEmpty())
        assertEquals(ActivityEmpty.RECORDING_OFF, vm.state.value.empty)
        vm.setRecording(true)
        assertTrue(source.recordingOn)
        assertEquals(true, store.state.value!!.recordActivity)
        assertEquals(ActivityEmpty.NOTHING_YET, vm.state.value.empty)
        source.record(SampleActivity.blocked)
        assertEquals(
            listOf("www.bad.example"),
            vm.state.value.rows
                .map { it.name },
        )
    }

    @Test
    fun `recording switched off in settings hides rows even before the log is cleared`() {
        store.state.value = store.state.value!!.copy(recordActivity = false)
        val vm = activity()
        assertTrue(
            vm.state.value.rows
                .isEmpty(),
        )
        assertEquals(ActivityEmpty.RECORDING_OFF, vm.state.value.empty)
    }

    @Test
    fun `bypass lists launcher apps and Android Auto and toggles packages`() {
        val apps = SampleData.apps + AppEntry("com.google.android.projection.gearhead", "Android Auto")
        val vm = FilterBypassViewModel(store, FakeBypassCandidates(apps))
        assertFalse(vm.state.value.loading)
        assertTrue(
            vm.state.value.ignored
                .isEmpty(),
        )
        assertEquals(3, vm.state.value.others.size)
        vm.setBypassed("com.google.android.projection.gearhead", true)
        vm.setBypassed("com.example.bank", true)
        assertEquals(setOf("com.google.android.projection.gearhead", "com.example.bank"), store.state.value!!.filterBypassApps)
        vm.setBypassed("com.example.bank", false)
        assertEquals(setOf("com.google.android.projection.gearhead"), store.state.value!!.filterBypassApps)
        assertEquals(
            "ignored apps on top",
            listOf("Android Auto"),
            vm.state.value.ignored
                .map { it.label },
        )
        vm.setQuery("bank")
        assertEquals(
            listOf("Bank"),
            vm.state.value.others
                .map { it.label },
        )
    }
}
