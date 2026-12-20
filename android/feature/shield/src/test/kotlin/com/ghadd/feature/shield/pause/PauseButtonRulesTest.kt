package com.ghadd.feature.shield.pause

import android.content.res.Configuration
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.ShieldMode
import com.ghadd.feature.shield.ShieldState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** Decision 0058: the floating pause button's rules, without Android. */
class PauseButtonRulesTest {
    private val on = FilterSettings(GenderTarget.WOMEN)
    private val now = 1_000_000L
    private val minute = 60_000L

    private val running = ShieldState.Running(ShieldMode.SMART_STRICT, modelsReady = true)
    private val loading = ShieldState.Running(ShieldMode.BLUR, modelsReady = false)

    // Pixel 7 emulator, portrait: status bar 136 px, 3 buttons 126 px. The button's window is 56 dp = 147 px.
    private val portrait = BoundingBox(0f, 136f, 1080f, 2274f)
    private val landscape = BoundingBox(136f, 0f, 2274f, 1080f)
    private val size = 147f

    @Test
    fun `it shows while the switch is on, the screen is on and the phone is unlocked`() {
        assertTrue(PauseButtonRules.shows(on, screenOn = true, locked = false))
        assertFalse(PauseButtonRules.shows(on, screenOn = false, locked = false))
        // Never on the lock screen.
        assertFalse(PauseButtonRules.shows(on, screenOn = true, locked = true))
        // No settings yet: first run is not done.
        assertFalse(PauseButtonRules.shows(null, screenOn = true, locked = false))
    }

    @Test
    fun `the switch off always wins, and the X hides it only while the switch is on`() {
        val off = on.withPauseButton(false)
        assertFalse(PauseButtonRules.shows(off, screenOn = true, locked = false))
        assertFalse(PauseButtonRules.shows(off.copy(pauseButtonHidden = true), screenOn = true, locked = false))
        assertFalse(PauseButtonRules.shows(off.withPauseButtonBack(), screenOn = true, locked = false))
        val onX = on.withPauseButtonOnX()
        assertFalse(PauseButtonRules.shows(onX, screenOn = true, locked = false))
        // Opening Ghadd, or the switch, brings it back.
        assertTrue(PauseButtonRules.shows(onX.withPauseButtonBack(), screenOn = true, locked = false))
        assertTrue(PauseButtonRules.shows(onX.withPauseButton(true), screenOn = true, locked = false))
    }

    @Test
    fun `the shield on gives the quiet look, also while it rests or loads`() {
        assertEquals(PauseButtonLook.On, PauseButtonLook.of(running, now))
        assertEquals(PauseButtonLook.On, PauseButtonLook.of(loading, now))
        // The home screen, an ignored app or Ghadd in front.
        assertEquals(PauseButtonLook.On, PauseButtonLook.of(ShieldState.Paused, now))
    }

    @Test
    fun `a timed pause shows the minutes left, rounded up`() {
        assertEquals(PauseButtonLook.Paused(15), PauseButtonLook.of(ShieldState.PausedByUser(now + 15 * minute), now))
        assertEquals(PauseButtonLook.Paused(15), PauseButtonLook.of(ShieldState.PausedByUser(now + 14 * minute + 1), now))
        assertEquals(PauseButtonLook.Paused(14), PauseButtonLook.of(ShieldState.PausedByUser(now + 14 * minute), now))
        assertEquals(PauseButtonLook.Paused(1), PauseButtonLook.of(ShieldState.PausedByUser(now + 1), now))
        assertEquals(PauseButtonLook.Paused(60), PauseButtonLook.of(ShieldState.PausedByUser(now + 60 * minute), now))
        assertEquals(PauseButtonLook.Paused(99), PauseButtonLook.of(ShieldState.PausedByUser(now + 99 * minute), now))
    }

    @Test
    fun `a pause until resumed, or a long one, shows the pause mark alone`() {
        assertEquals(PauseButtonLook.Paused(null), PauseButtonLook.of(ShieldState.PausedByUser(null), now))
        assertEquals(PauseButtonLook.Paused(null), PauseButtonLook.of(ShieldState.PausedByUser(now + 99 * minute + 1), now))
        assertEquals(PauseButtonLook.Paused(null), PauseButtonLook.of(ShieldState.PausedByUser(now + 23 * 60 * minute), now))
    }

    @Test
    fun `a pause whose time is up looks on again`() {
        assertEquals(PauseButtonLook.On, PauseButtonLook.of(ShieldState.PausedByUser(now), now))
        assertEquals(PauseButtonLook.On, PauseButtonLook.of(ShieldState.PausedByUser(now - 1), now))
    }

    @Test
    fun `no models gives the attention look, also while the shield is paused`() {
        assertEquals(PauseButtonLook.NotWorking, PauseButtonLook.of(ShieldState.ModelsMissing, now))
        assertEquals(PauseButtonLook.NotWorking, PauseButtonLook.of(ShieldState.Disabled, now))
        // A paused shield does not say "no models" in its state. The runtime tells the button.
        val paused = ShieldState.PausedByUser(now + 15 * minute)
        assertEquals(PauseButtonLook.NotWorking, PauseButtonLook.of(paused, now, modelsMissing = true))
        assertEquals(PauseButtonLook.NotWorking, PauseButtonLook.of(ShieldState.PausedByUser(null), now, modelsMissing = true))
        assertEquals(PauseButtonLook.NotWorking, PauseButtonLook.of(running, now, modelsMissing = true))
        assertEquals(PauseButtonLook.Paused(15), PauseButtonLook.of(paused, now, modelsMissing = false))
    }

    @Test
    fun `a tap resumes any pause and pauses every other state that has models`() {
        assertEquals(PauseButtonTap.RESUME, PauseButtonTap.of(ShieldState.PausedByUser(now + minute)))
        assertEquals(PauseButtonTap.RESUME, PauseButtonTap.of(ShieldState.PausedByUser(null)))
        assertEquals(PauseButtonTap.PAUSE, PauseButtonTap.of(running))
        assertEquals(PauseButtonTap.PAUSE, PauseButtonTap.of(loading))
        assertEquals(PauseButtonTap.PAUSE, PauseButtonTap.of(ShieldState.Paused))
    }

    @Test
    fun `with no models a tap opens Ghadd, also while the shield is paused`() {
        assertEquals(PauseButtonTap.OPEN_GHADD, PauseButtonTap.of(ShieldState.ModelsMissing))
        assertEquals(PauseButtonTap.OPEN_GHADD, PauseButtonTap.of(ShieldState.PausedByUser(now + minute), modelsMissing = true))
        assertEquals(PauseButtonTap.OPEN_GHADD, PauseButtonTap.of(ShieldState.PausedByUser(null), modelsMissing = true))
        assertEquals(PauseButtonTap.OPEN_GHADD, PauseButtonTap.of(running, modelsMissing = true))
    }

    @Test
    fun `a tap pauses for 15 minutes or resumes, through the given pause path`() {
        val pauses = ArrayList<Duration>()
        var resumes = 0
        var opens = 0
        val actions = PauseButtonActions(pause = { pauses.add(it) }, resume = { resumes++ }, openGhadd = { opens++ })
        assertEquals(15.minutes, QuickPause.DURATION)
        assertEquals(PauseButtonTap.PAUSE, actions.onTap(running))
        assertEquals(listOf(15.minutes), pauses)
        assertEquals(0, resumes)
        assertEquals(PauseButtonTap.RESUME, actions.onTap(ShieldState.PausedByUser(now + 15 * minute)))
        assertEquals(PauseButtonTap.RESUME, actions.onTap(ShieldState.PausedByUser(null)))
        assertEquals(listOf(15.minutes), pauses)
        assertEquals(2, resumes)
        assertEquals(0, opens)
        // No models: Ghadd opens. Nothing is paused or resumed.
        assertEquals(PauseButtonTap.OPEN_GHADD, actions.onTap(ShieldState.ModelsMissing))
        assertEquals(PauseButtonTap.OPEN_GHADD, actions.onTap(ShieldState.PausedByUser(null), modelsMissing = true))
        assertEquals(2, opens)
        assertEquals(listOf(15.minutes), pauses)
        assertEquals(2, resumes)
    }

    /** Ghadd's Appearance choice decides the look. Only "follow the phone" leaves it to the phone. */
    @Test
    fun `the Appearance choice wins over the phone's dark mode`() {
        assertEquals(true, PauseButtonTheme.isDark(choice = true, phoneNight = false))
        assertEquals(false, PauseButtonTheme.isDark(choice = false, phoneNight = true))
        assertEquals(true, PauseButtonTheme.isDark(choice = null, phoneNight = true))
        assertEquals(false, PauseButtonTheme.isDark(choice = null, phoneNight = false))
        val night = Configuration.UI_MODE_NIGHT_YES
        val day = Configuration.UI_MODE_NIGHT_NO
        val car = Configuration.UI_MODE_TYPE_CAR
        // Only the night bits change. The type bits stay.
        assertEquals(car or night, PauseButtonTheme.uiMode(car or day, choice = true))
        assertEquals(car or day, PauseButtonTheme.uiMode(car or night, choice = false))
        assertEquals(car or night, PauseButtonTheme.uiMode(car or night, choice = null))
        assertEquals(car or day, PauseButtonTheme.uiMode(car or day, choice = null))
        assertEquals(night, PauseButtonTheme.uiMode(Configuration.UI_MODE_NIGHT_UNDEFINED, choice = true))
    }

    @Test
    fun `a finger inside the touch slop taps, and one that leaves it drags`() {
        val gesture = TapOrDrag(slop = 21f)
        gesture.down(500f, 500f)
        assertFalse(gesture.move(510f, 510f))
        assertFalse(gesture.move(500f, 521f))
        assertFalse(gesture.dragging)
        assertTrue(gesture.move(500f, 522f))
        // Back at the start: still a drag.
        assertTrue(gesture.move(500f, 500f))
        assertTrue(gesture.dragging)
        // A new gesture starts as a tap.
        gesture.down(100f, 100f)
        assertFalse(gesture.dragging)
        assertTrue(gesture.move(85f, 85f))
    }

    @Test
    fun `the button stays inside the app area, off the status bar and the navigation bar`() {
        assertEquals(PauseButtonSpot(400f, 900f), PauseButtonLayout.clamp(400f, 900f, size, portrait))
        assertEquals(PauseButtonSpot(0f, 136f), PauseButtonLayout.clamp(-50f, 0f, size, portrait))
        assertEquals(PauseButtonSpot(933f, 2127f), PauseButtonLayout.clamp(2000f, 2390f, size, portrait))
        // Landscape: the bars are at the sides.
        assertEquals(PauseButtonSpot(136f, 933f), PauseButtonLayout.clamp(0f, 2000f, size, landscape))
        assertEquals(PauseButtonSpot(2127f, 0f), PauseButtonLayout.clamp(2400f, -10f, size, landscape))
        // An area smaller than the button pins it to the area's start.
        assertEquals(PauseButtonSpot(10f, 20f), PauseButtonLayout.clamp(500f, 500f, size, BoundingBox(10f, 20f, 60f, 70f)))
    }

    @Test
    fun `a new button sits at the end edge, which is the left one in Arabic`() {
        val ltr = PauseButtonLayout.place(null, size, portrait, rtl = false)
        assertEquals(933f, ltr.left, 0.01f)
        assertEquals(136f + 0.3f * (2138f - size), ltr.top, 0.01f)
        val rtl = PauseButtonLayout.place(null, size, portrait, rtl = true)
        assertEquals(0f, rtl.left, 0.01f)
        assertEquals(ltr.top, rtl.top, 0.01f)
    }

    @Test
    fun `a saved position keeps its edge after a rotation and stays inside the new area`() {
        val spot = PauseButtonSpot(933f, 2127f)
        val saved = PauseButtonLayout.position(spot, size, portrait)
        assertEquals(PauseButtonPosition(1f, 1f), saved)
        assertEquals(spot, PauseButtonLayout.place(saved, size, portrait, rtl = false))
        // After a rotation the bottom-right button is still at the bottom right, inside the bars.
        assertEquals(PauseButtonSpot(2127f, 933f), PauseButtonLayout.place(saved, size, landscape, rtl = false))
        val middle = PauseButtonLayout.position(PauseButtonSpot(400f, 900f), size, portrait)
        val rotated = PauseButtonLayout.place(middle, size, landscape, rtl = false)
        assertEquals(rotated, PauseButtonLayout.clamp(rotated.left, rotated.top, size, landscape))
        assertEquals(PauseButtonSpot(400f, 900f).left, PauseButtonLayout.place(middle, size, portrait, rtl = true).left, 0.01f)
    }

    @Test
    fun `a broken saved position is pulled into the area`() {
        assertEquals(PauseButtonSpot(933f, 136f), PauseButtonLayout.place(PauseButtonPosition(7f, -3f), size, portrait, rtl = false))
        assertEquals(
            PauseButtonSpot(0f, 136f),
            PauseButtonLayout.place(PauseButtonPosition(Float.NaN, Float.NaN), size, portrait, rtl = false),
        )
        assertEquals(
            PauseButtonPosition(0f, 0f),
            PauseButtonLayout.position(PauseButtonSpot(5f, 5f), size, BoundingBox(0f, 0f, 100f, 100f)),
        )
    }

    @Test
    fun `the X target sits at the bottom centre of the app area`() {
        val target = PauseButtonLayout.xTarget(portrait, size = 147f, margin = 105f)
        assertEquals(BoundingBox(466.5f, 2022f, 613.5f, 2169f), target)
        // Landscape: above the bottom edge, in the middle of the area between the bars.
        assertEquals(BoundingBox(1131.5f, 828f, 1278.5f, 975f), PauseButtonLayout.xTarget(landscape, 147f, 105f))
    }

    @Test
    fun `a button whose centre is near the centre of the X is on it`() {
        val target = PauseButtonLayout.xTarget(portrait, size = 147f, margin = 105f)
        val reach = 136f
        // Dead on it.
        assertTrue(PauseButtonLayout.onX(PauseButtonLayout.box(PauseButtonLayout.centredOn(target, size), size), target, reach))
        assertEquals(PauseButtonSpot(466.5f, 2022f), PauseButtonLayout.centredOn(target, size))
        // Just inside the reach, straight above and to the side.
        assertTrue(PauseButtonLayout.onX(PauseButtonLayout.box(PauseButtonSpot(466.5f, 2022f - 136f), size), target, reach))
        assertTrue(PauseButtonLayout.onX(PauseButtonLayout.box(PauseButtonSpot(466.5f + 136f, 2022f), size), target, reach))
        // Just outside it: a drop there only places the button.
        assertFalse(PauseButtonLayout.onX(PauseButtonLayout.box(PauseButtonSpot(466.5f, 2022f - 137f), size), target, reach))
        assertFalse(PauseButtonLayout.onX(PauseButtonLayout.box(PauseButtonSpot(466.5f + 100f, 2022f - 100f), size), target, reach))
        // The lowest place a button can reach still hits the X.
        val lowest = PauseButtonLayout.clamp(466.5f, 9_999f, size, portrait)
        assertTrue(PauseButtonLayout.onX(PauseButtonLayout.box(lowest, size), target, reach))
        // Far away.
        assertFalse(PauseButtonLayout.onX(PauseButtonLayout.box(PauseButtonSpot(933f, 733f), size), target, reach))
    }
}
