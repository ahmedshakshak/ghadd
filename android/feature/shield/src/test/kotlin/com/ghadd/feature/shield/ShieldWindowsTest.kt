package com.ghadd.feature.shield

import android.view.accessibility.AccessibilityWindowInfo
import com.ghadd.core.model.BoundingBox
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

    /** Item 21: the share sheet and the "Open with" picker are system UI, not the app in front. */
    @Test
    fun `the share sheet and the open-with picker are system pickers, never app windows`() {
        assertTrue(ShieldWindows.isSystemPicker("com.android.intentresolver", "com.android.intentresolver.ChooserActivity"))
        assertTrue(ShieldWindows.isSystemPicker("com.android.intentresolver"))
        // A maker's copy of IntentResolver, and the framework's pickers before Android 13.
        assertTrue(ShieldWindows.isSystemPicker("com.samsung.android.intentresolver"))
        assertTrue(ShieldWindows.isSystemPicker("android", "com.android.internal.app.ChooserActivity"))
        assertTrue(ShieldWindows.isSystemPicker("android", "com.android.internal.app.ResolverActivity"))
        assertTrue(ShieldWindows.isSystemPicker("com.oem.share", "com.android.internal.app.ChooserActivity"))
        // An app's own share screen can show people: it is checked as usual.
        assertFalse(ShieldWindows.isSystemPicker("com.whatsapp", "com.whatsapp.contact.picker.ContactPicker"))
        assertFalse(ShieldWindows.isSystemPicker("com.example.feed", "com.example.feed.ShareChooserActivity"))
        assertFalse(ShieldWindows.isSystemPicker(null))

        val chooser = "com.android.intentresolver"
        assertFalse(isApp(chooser, AccessibilityWindowInfo.TYPE_APPLICATION))
        assertFalse(isApp(chooser, null))
        assertFalse(
            ShieldWindows.isAppWindow(
                "android",
                AccessibilityWindowInfo.TYPE_APPLICATION,
                own,
                ime,
                "com.android.internal.app.ResolverActivity",
            ),
        )
        // A picker seen once by its window event is known by its window id afterwards.
        assertFalse(ShieldWindows.isAppWindow("com.oem.share", AccessibilityWindowInfo.TYPE_APPLICATION, own, ime, knownPicker = true))
        assertTrue(ShieldWindows.isAppWindow("com.oem.share", AccessibilityWindowInfo.TYPE_APPLICATION, own, ime))
    }

    @Test
    fun `the home screen is the default launcher, or every home app when none is chosen`() {
        val handlers = listOf("com.sec.android.app.launcher", "com.android.settings", "android")
        assertEquals(setOf("com.sec.android.app.launcher"), ShieldWindows.homePackages("com.sec.android.app.launcher", handlers))
        // No default yet: Android resolves HOME to its chooser in the "android" package.
        assertEquals(setOf("com.sec.android.app.launcher", "com.android.settings"), ShieldWindows.homePackages("android", handlers))
        assertEquals(setOf("com.sec.android.app.launcher", "com.android.settings"), ShieldWindows.homePackages(null, handlers))
    }

    @Test
    fun `the launcher, recents and system UI are no app in front`() {
        val home = setOf("com.google.android.apps.nexuslauncher")
        // Recents is drawn by the launcher on Pixel and Samsung, by System UI on some other phones.
        assertTrue(ShieldWindows.isNoAppInFront("com.google.android.apps.nexuslauncher", home))
        assertTrue(ShieldWindows.isNoAppInFront(ShieldWindows.SYSTEM_UI, home))
        assertFalse(ShieldWindows.isNoAppInFront("com.example.feed", home))
    }

    private val screen = BoundingBox(0f, 0f, 1080f, 2400f)
    private val statusBar = window(AccessibilityWindowInfo.TYPE_SYSTEM, 2, BoundingBox(0f, 0f, 1080f, 74f))
    private val chrome = window(AccessibilityWindowInfo.TYPE_APPLICATION, 0, BoundingBox(0f, 136f, 1080f, 2400f), "com.android.chrome")

    private fun window(
        type: Int,
        layer: Int,
        bounds: BoundingBox = screen,
        pkg: String? = ShieldWindows.SYSTEM_UI,
    ) = WindowLayer(type, layer, bounds) { pkg }

    private fun systemUiInFront(vararg windows: WindowLayer) = ShieldWindows.systemUiInFront(windows.toList(), screen)

    @Test
    fun `the notification shade, quick settings and the lock screen cover the app`() {
        // Emulator 2026-12-16 (bug A): with the shade down, Android lists only System UI's
        // full-screen window. The Chrome cover stayed on top of it and hid its buttons.
        assertTrue(systemUiInFront(window(AccessibilityWindowInfo.TYPE_SYSTEM, 0)))
        assertFalse(systemUiInFront(statusBar, chrome))
    }

    @Test
    fun `a keyboard covers the app only over most of the screen`() {
        // Emulator: Gboard under Chrome's address bar is 0,1517 to 1080,2400, 37% of the screen.
        val keyboard = window(AccessibilityWindowInfo.TYPE_INPUT_METHOD, 1, BoundingBox(0f, 1517f, 1080f, 2400f), "ime")
        assertFalse(systemUiInFront(statusBar, keyboard, chrome))
        val fullKeyboard = window(AccessibilityWindowInfo.TYPE_INPUT_METHOD, 1, BoundingBox(0f, 600f, 1080f, 2400f), "ime")
        assertTrue(systemUiInFront(statusBar, fullKeyboard, chrome))
    }

    @Test
    fun `only the windows above the top app window count`() {
        // An app shown over the lock screen, such as the camera.
        val keyguard = window(AccessibilityWindowInfo.TYPE_SYSTEM, 0)
        val camera = window(AccessibilityWindowInfo.TYPE_APPLICATION, 1, pkg = "com.example.camera")
        assertFalse(systemUiInFront(keyguard, camera))
        // Android sorts by layer, but the rule does not rely on the order.
        assertTrue(systemUiInFront(chrome, window(AccessibilityWindowInfo.TYPE_SYSTEM, 3)))
    }

    @Test
    fun `another app's full-screen overlay and accessibility overlays do not switch the shield off`() {
        val dimmer = window(AccessibilityWindowInfo.TYPE_SYSTEM, 3, pkg = "com.example.dimmer")
        assertFalse(systemUiInFront(dimmer, chrome))
        val overlay = window(AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY, 4, pkg = "com.ghadd.app")
        assertFalse(systemUiInFront(overlay, chrome))
        assertTrue(systemUiInFront(overlay, window(AccessibilityWindowInfo.TYPE_SYSTEM, 0)))
        assertFalse(systemUiInFront())
    }

    /** Item 21 (release smoke 4, shot 35): two stray covers sat over the share sheet until it closed. */
    @Test
    fun `a share sheet over the app counts as a system window over it`() {
        val sheet = WindowLayer(AccessibilityWindowInfo.TYPE_APPLICATION, 1, screen, { true }) { "com.android.intentresolver" }
        val app = window(AccessibilityWindowInfo.TYPE_APPLICATION, 0, pkg = "com.example.gallery")
        assertEquals(OverApp.CHOOSER, ShieldWindows.overApp(listOf(statusBar, sheet, app), screen))
        assertEquals(null, ShieldWindows.overApp(listOf(statusBar, app), screen))
        assertEquals(OverApp.SYSTEM_UI, ShieldWindows.overApp(listOf(window(AccessibilityWindowInfo.TYPE_SYSTEM, 3), sheet), screen))
        val fullKeyboard = window(AccessibilityWindowInfo.TYPE_INPUT_METHOD, 2, BoundingBox(0f, 600f, 1080f, 2400f), "ime")
        assertEquals(OverApp.KEYBOARD, ShieldWindows.overApp(listOf(fullKeyboard, app), screen))
    }

    /** Item 25: the app the user is in, read from Android's window list when the shield connects. */
    @Test
    fun `the front app is the active app window, else the top one, never a picker`() {
        fun app(
            id: Int,
            pkg: String?,
            active: Boolean = false,
            known: Boolean = false,
        ) = AppWindow(id, active, known) { pkg }
        assertEquals(
            FrontApp("com.facebook.katana", 7),
            ShieldWindows.frontApp(listOf(app(9, "com.whatsapp"), app(7, "com.facebook.katana", active = true))),
        )
        assertEquals(FrontApp("com.whatsapp", 9), ShieldWindows.frontApp(listOf(app(9, "com.whatsapp"), app(7, "com.facebook.katana"))))
        // The share sheet is active: the app below it is the one the user is in.
        val pickers = ArrayList<Int>()
        assertEquals(
            FrontApp("com.example.gallery", 4),
            ShieldWindows.frontApp(
                listOf(app(8, "com.android.intentresolver", active = true), app(4, "com.example.gallery")),
                pickers::add,
            ),
        )
        assertEquals(listOf(8), pickers)
        assertEquals(
            FrontApp("com.example.gallery", 4),
            ShieldWindows.frontApp(listOf(app(8, "com.oem.share", active = true, known = true), app(4, "com.example.gallery"))),
        )
        // Our own app is a front app like any other: the shield then rests.
        assertEquals(FrontApp(own, 3), ShieldWindows.frontApp(listOf(app(3, own, active = true))))
        // Not readable yet, or system UI in front, or no window: try again later.
        assertNull(ShieldWindows.frontApp(listOf(app(7, null, active = true), app(9, "com.whatsapp"))))
        assertNull(ShieldWindows.frontApp(listOf(app(2, ShieldWindows.SYSTEM_UI, active = true))))
        assertNull(ShieldWindows.frontApp(emptyList()))
    }

    @Test
    fun `a window's package is read only for a large system window`() {
        var reads = 0
        val counted = { type: Int, bounds: BoundingBox -> WindowLayer(type, 1, bounds) { reads++.let { "com.example" } } }
        systemUiInFront(counted(AccessibilityWindowInfo.TYPE_SYSTEM, BoundingBox(0f, 0f, 1080f, 74f)), chrome)
        systemUiInFront(counted(AccessibilityWindowInfo.TYPE_INPUT_METHOD, screen), chrome)
        assertEquals(0, reads)
        systemUiInFront(counted(AccessibilityWindowInfo.TYPE_SYSTEM, screen), chrome)
        assertEquals(1, reads)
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
