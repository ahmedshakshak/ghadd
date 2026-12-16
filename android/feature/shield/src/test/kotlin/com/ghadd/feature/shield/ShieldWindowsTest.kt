package com.ghadd.feature.shield

import android.view.accessibility.AccessibilityWindowInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShieldWindowsTest {
    private val own = "com.ghadd.app"
    private val ime = "com.google.android.inputmethod.latin"

    private fun isApp(
        pkg: String,
        type: Int?,
    ) = ShieldWindows.isAppWindow(pkg, type, own, ime)

    @Test
    fun `a listed window is an app window only by its type`() {
        assertTrue(isApp("com.example.feed", AccessibilityWindowInfo.TYPE_APPLICATION))
        assertFalse(isApp("com.example.feed", AccessibilityWindowInfo.TYPE_SYSTEM))
        assertFalse(isApp(ime, AccessibilityWindowInfo.TYPE_INPUT_METHOD))
    }

    @Test
    fun `a window not listed yet is an app window, unless it is ours, the keyboard or system UI`() {
        // Review 2026-12-16: a keyboard event before the window list updated took the front app.
        assertTrue(isApp("com.example.feed", null))
        assertFalse(isApp(own, null))
        assertFalse(isApp(ime, null))
        assertFalse(isApp("com.android.systemui", null))
    }

    @Test
    fun `the keyboard package comes from the default input method setting`() {
        assertEquals(ime, ShieldWindows.imePackage("$ime/com.android.inputmethod.latin.LatinIME"))
        assertNull(ShieldWindows.imePackage(null))
        assertNull(ShieldWindows.imePackage(""))
    }

    @Test
    fun `any error but a fatal VM error while opening the models means no models`() {
        // Review 2026-12-16: only RuntimeException was caught, so an UnsatisfiedLinkError left
        // the shield "loading models" for good instead of failing closed (decision 0036).
        val warned = ArrayList<Throwable>()
        assertNull(ShieldModels.openOrNull({ warned += it }) { throw UnsatisfiedLinkError("no litert") })
        assertNull(ShieldModels.openOrNull({ warned += it }) { throw IllegalStateException("bad model") })
        assertNull(ShieldModels.openOrNull({ warned += it }) { throw ExceptionInInitializerError("static init") })
        assertEquals(3, warned.size)
        assertEquals("ok", ShieldModels.openOrNull({ warned += it }) { "ok" })
        var rethrown = false
        try {
            ShieldModels.openOrNull({ warned += it }) { throw StackOverflowError() }
        } catch (_: StackOverflowError) {
            rethrown = true
        }
        assertTrue(rethrown)
    }
}
