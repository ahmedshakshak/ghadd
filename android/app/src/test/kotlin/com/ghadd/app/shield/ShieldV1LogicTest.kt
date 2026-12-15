package com.ghadd.app.shield

import com.ghadd.core.model.ShieldMode
import com.ghadd.feature.shield.GhaddAccessibilityService
import com.ghadd.feature.shield.ShieldState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShieldV1LogicTest {
    @Test
    fun `phone makers map to their steps, sub-brands included`() {
        assertEquals(OemBrand.XIAOMI, OemBrand.from("Xiaomi", "Redmi"))
        assertEquals(OemBrand.XIAOMI, OemBrand.from("Xiaomi", "POCO"))
        assertEquals(OemBrand.SAMSUNG, OemBrand.from("samsung", "samsung"))
        assertEquals(OemBrand.HUAWEI, OemBrand.from("HONOR", "HONOR"))
        assertEquals(OemBrand.OPPO, OemBrand.from("realme", "realme"))
        assertEquals(OemBrand.VIVO, OemBrand.from("vivo", "iQOO"))
        assertEquals(OemBrand.ONEPLUS, OemBrand.from("OnePlus", "OnePlus"))
        assertEquals(OemBrand.OTHER, OemBrand.from("Google", "google"))
        assertEquals("https://dontkillmyapp.com/xiaomi", OemBrand.XIAOMI.helpUrl)
        assertEquals("https://dontkillmyapp.com", OemBrand.OTHER.helpUrl)
    }

    @Test
    fun `the enabled-services setting is matched by package and class`() {
        val pkg = "com.ghadd.app"
        val cls = GhaddAccessibilityService::class.java.name
        assertTrue(AccessibilityServiceSettings.isEnabled("com.other/.A:$pkg/$cls", pkg, cls))
        assertFalse(AccessibilityServiceSettings.isEnabled("com.other/.A", pkg, cls))
        assertFalse(AccessibilityServiceSettings.isEnabled(null, pkg, cls))
        assertFalse(AccessibilityServiceSettings.isEnabled("$pkg.debug/$cls", pkg, cls))
        assertTrue(
            AccessibilityServiceSettings.isEnabled(
                "com.ghadd/.feature.shield.GhaddAccessibilityService",
                "com.ghadd",
                "com.ghadd.feature.shield.GhaddAccessibilityService",
            ),
        )
    }

    @Test
    fun `wrong covers count per app`() {
        val log = InMemoryWrongCoverLog()
        log.record("a")
        log.record("a")
        log.record("b")
        assertEquals(mapOf("a" to 2, "b" to 1), log.counts.value)
        log.clear()
        assertTrue(log.counts.value.isEmpty())
    }

    private class FakeNotifier : ShieldStoppedNotifier {
        var shown = 0
        var cancelled = 0

        override fun show() {
            shown++
        }

        override fun cancel() {
            cancelled++
        }
    }

    private val running = ShieldState.Running(ShieldMode.SMART_STRICT, modelsReady = true)

    @Test
    fun `a service on in settings but not connected for the grace time gets a notice`() =
        runTest {
            val state = MutableStateFlow<ShieldState>(ShieldState.Disabled)
            val notifier = FakeNotifier()
            val job = ShieldWatchdog(state, { true }, notifier, graceMillis = 30_000).start(this)
            advanceTimeBy(29_000)
            assertEquals(0, notifier.shown)
            advanceTimeBy(2_000)
            assertEquals(1, notifier.shown)
            state.value = running
            runCurrent()
            assertEquals(1, notifier.cancelled)
            job.cancel()
        }

    @Test
    fun `a quick reconnect or a user who switched it off gets no notice`() =
        runTest {
            val state = MutableStateFlow<ShieldState>(running)
            var enabled = true
            val notifier = FakeNotifier()
            val job = ShieldWatchdog(state, { enabled }, notifier, graceMillis = 30_000).start(this)
            runCurrent()
            // Process restart or rebind: back within the grace time.
            state.value = ShieldState.Disabled
            advanceTimeBy(10_000)
            state.value = running
            advanceTimeBy(60_000)
            assertEquals(0, notifier.shown)
            // The user switched it off in Accessibility settings.
            enabled = false
            state.value = ShieldState.Disabled
            advanceTimeBy(60_000)
            assertEquals(0, notifier.shown)
            job.cancel()
        }

    @Test
    fun `a user pause is not a stop`() =
        runTest {
            val state = MutableStateFlow<ShieldState>(ShieldState.PausedByUser(null))
            val notifier = FakeNotifier()
            val job = ShieldWatchdog(state, { true }, notifier).start(this)
            advanceTimeBy(5 * ShieldWatchdog.GRACE_MILLIS)
            assertEquals(0, notifier.shown)
            job.cancel()
        }
}
