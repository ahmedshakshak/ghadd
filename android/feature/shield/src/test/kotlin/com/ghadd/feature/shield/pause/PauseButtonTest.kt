package com.ghadd.feature.shield.pause

import android.app.Application
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.ShieldMode
import com.ghadd.feature.shield.R
import com.ghadd.feature.shield.ShieldState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowWindowManagerImpl
import java.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration as KotlinDuration

/** Decision 0058: the floating pause button's windows, taps, drags and the X. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-420dpi")
class PauseButtonTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val windowManager = app.getSystemService(WindowManager::class.java)
    private val settings = MutableStateFlow<FilterSettings?>(FilterSettings(GenderTarget.WOMEN))
    private val state = MutableStateFlow<ShieldState>(RUNNING)
    private val appearance = MutableStateFlow<Boolean?>(null)
    private val pauses = ArrayList<KotlinDuration>()
    private var resumes = 0
    private var opens = 0
    private var now = 1_000_000L
    private val prefs = PauseButtonPrefs(app.getSharedPreferences("pause_button_test", Context.MODE_PRIVATE))

    private fun newButton() =
        PauseButton(
            context = app,
            settings = settings,
            update = { transform -> settings.value = settings.value?.let(transform) },
            appearance = appearance,
            state = state,
            actions = PauseButtonActions(pause = { pauses.add(it) }, resume = { resumes++ }, openGhadd = { opens++ }),
            prefs = prefs,
            clock = { now },
        )

    private val button = newButton()

    @After
    fun tearDown() = button.stop()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun windows(): List<View> = Shadow.extract<ShadowWindowManagerImpl>(windowManager).views

    private fun buttonView(): PauseButtonView? = windows().filterIsInstance<PauseButtonView>().singleOrNull()

    private fun layer(): PauseDragLayer? = windows().filterIsInstance<PauseDragLayer>().singleOrNull()

    private fun params(view: View) = view.layoutParams as WindowManager.LayoutParams

    private fun touch(
        view: View,
        action: Int,
        x: Float,
        y: Float,
    ) {
        val time = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(time, time, action, x, y, 0)
        view.dispatchTouchEvent(event)
        event.recycle()
    }

    private fun start(): PauseButtonView {
        button.start()
        idle()
        return buttonView()!!
    }

    @Test
    fun `it is one small accessibility overlay that is not focusable`() {
        val view = start()
        val p = params(view)
        assertEquals(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, p.type)
        assertTrue(p.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
        assertTrue(p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL != 0)
        assertEquals(0, p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        // 56 dp: over the 48 dp touch target.
        val dp = app.resources.displayMetrics.density
        assertEquals((56 * dp).toInt(), p.width)
        assertEquals(p.width, p.height)
        assertTrue(p.width >= 48 * dp)
        assertEquals(1, windows().size)
        assertEquals(1, button.boxes.size)
    }

    @Test
    fun `it shows in every state of the shield, with its own words`() {
        val view = start()
        val looks =
            listOf(
                RUNNING to R.string.pause_button_on,
                ShieldState.Running(ShieldMode.BLUR, modelsReady = false) to R.string.pause_button_on,
                // Resting: the home screen, an ignored app or Ghadd in front.
                ShieldState.Paused to R.string.pause_button_on,
                ShieldState.PausedByUser(now + 15 * 60_000L) to R.string.pause_button_paused,
                ShieldState.PausedByUser(null) to R.string.pause_button_paused,
                ShieldState.ModelsMissing to R.string.pause_button_not_working,
            )
        assertEquals("Ghadd screen shield cannot find people", app.getString(R.string.pause_button_not_working))
        for ((shield, words) in looks) {
            state.value = shield
            idle()
            assertTrue("gone in $shield", buttonView() === view)
            assertEquals(app.getString(words), view.contentDescription.toString())
        }
    }

    @Test
    fun `the words for a screen reader and the hidden message, in English`() {
        assertEquals("Ghadd screen shield is on", app.getString(R.string.pause_button_on))
        assertEquals("Ghadd screen shield is paused", app.getString(R.string.pause_button_paused))
        assertEquals("Ghadd screen shield cannot find people", app.getString(R.string.pause_button_not_working))
        assertEquals("pause it for 15 minutes", app.getString(R.string.pause_button_action_pause))
        assertEquals("turn it back on", app.getString(R.string.pause_button_action_resume))
        assertEquals("open Ghadd for the fix", app.getString(R.string.pause_button_action_open))
        assertEquals("Pause button hidden. Open Ghadd to show it again.", app.getString(R.string.pause_button_hidden))
    }

    @Test
    fun `the look follows the state at once and counts the minutes down`() {
        val view = start()
        assertEquals(PauseButtonLook.On, view.look)
        state.value = ShieldState.PausedByUser(now + 15 * 60_000L)
        assertEquals(PauseButtonLook.Paused(15), view.look)
        now += 61_000L
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61))
        assertEquals(PauseButtonLook.Paused(14), view.look)
        // The pause ends by itself.
        state.value = RUNNING
        assertEquals(PauseButtonLook.On, view.look)
        state.value = ShieldState.PausedByUser(null)
        assertEquals(PauseButtonLook.Paused(null), view.look)
        state.value = ShieldState.ModelsMissing
        assertEquals(PauseButtonLook.NotWorking, view.look)
    }

    @Test
    fun `the switch decides, and no settings means no button`() {
        start()
        settings.value = settings.value!!.withPauseButton(false)
        idle()
        assertNull(buttonView())
        assertTrue(button.boxes.isEmpty())
        // Opening Ghadd does not bring back a button that is switched off.
        settings.value = settings.value!!.withPauseButtonBack()
        idle()
        assertNull(buttonView())
        settings.value = settings.value!!.withPauseButton(true)
        idle()
        assertNotNull(buttonView())
        settings.value = null
        idle()
        assertNull(buttonView())
    }

    @Test
    fun `it goes with the screen and never shows on the lock screen`() {
        start()
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        idle()
        assertNull(buttonView())
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
        idle()
        assertNull(buttonView())
        app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        idle()
        assertNotNull(buttonView())
    }

    @Test
    fun `it comes back after an unlock even when no broadcast says so`() {
        val keyguard = shadowOf(app.getSystemService(KeyguardManager::class.java))
        keyguard.setKeyguardLocked(true)
        button.start()
        idle()
        assertNull(buttonView())
        keyguard.setKeyguardLocked(false)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertNotNull(buttonView())
    }

    @Test
    fun `a tap pauses for 15 minutes, and a tap on a paused shield resumes`() {
        val view = start()
        touch(view, MotionEvent.ACTION_DOWN, 60f, 60f)
        // A finger that trembles inside the touch slop still taps.
        touch(view, MotionEvent.ACTION_MOVE, 63f, 58f)
        touch(view, MotionEvent.ACTION_UP, 63f, 58f)
        assertEquals(listOf(15.minutes), pauses)
        assertEquals(0, resumes)
        assertNull(layer())
        state.value = ShieldState.PausedByUser(null)
        touch(view, MotionEvent.ACTION_DOWN, 60f, 60f)
        touch(view, MotionEvent.ACTION_UP, 60f, 60f)
        assertEquals(1, resumes)
        assertEquals(1, pauses.size)
        // A screen reader's double-tap is a click.
        view.performClick()
        assertEquals(2, resumes)
    }

    @Test
    fun `with no models a tap opens Ghadd and pauses nothing, also while paused`() {
        val view = start()
        state.value = ShieldState.ModelsMissing
        button.setModelsMissing(true)
        assertEquals(PauseButtonLook.NotWorking, view.look)
        assertEquals(app.getString(R.string.pause_button_not_working), view.contentDescription.toString())
        touch(view, MotionEvent.ACTION_DOWN, 60f, 60f)
        touch(view, MotionEvent.ACTION_UP, 60f, 60f)
        assertEquals(1, opens)
        assertTrue(pauses.isEmpty())
        assertEquals(0, resumes)
        // Paused from Home or the notification: the state says "paused", the models are still missing.
        state.value = ShieldState.PausedByUser(now + 15 * 60_000L)
        assertEquals(PauseButtonLook.NotWorking, view.look)
        view.performClick()
        assertEquals(2, opens)
        assertEquals(0, resumes)
        // The models load in a new try: the button pauses and resumes again.
        button.setModelsMissing(false)
        assertEquals(PauseButtonLook.Paused(15), view.look)
        view.performClick()
        assertEquals(1, resumes)
        assertEquals(2, opens)
    }

    @Test
    fun `the button follows Ghadd's Appearance choice at once, without a restart`() {
        val view = start()
        val light = app.getColor(R.color.pause_button_alert_fill)
        assertEquals(LIGHT_AMBER, light)
        // The phone is in light mode, and the choice follows the phone.
        assertEquals(LIGHT_AMBER, button.painter.alertFill)
        assertEquals(LIGHT_SURFACE, button.painter.quietFill)
        appearance.value = true
        assertTrue(buttonView() === view)
        assertEquals(DARK_AMBER, button.painter.alertFill)
        assertEquals(DARK_SURFACE, button.painter.quietFill)
        // The X target and the message read the same colours.
        assertEquals(DARK_X, button.painter.xFill)
        assertEquals(DARK_X, button.painter.messageFill)
        appearance.value = false
        assertEquals(LIGHT_AMBER, button.painter.alertFill)
        assertEquals(LIGHT_X, button.painter.xFill)
        appearance.value = null
        assertEquals(LIGHT_AMBER, button.painter.alertFill)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w411dp-h914dp-night-420dpi")
    fun `a light Appearance choice holds on a phone in dark mode`() {
        start()
        // Follow the phone: dark.
        assertEquals(DARK_AMBER, button.painter.alertFill)
        appearance.value = false
        assertEquals(LIGHT_AMBER, button.painter.alertFill)
        assertEquals(LIGHT_SURFACE, button.painter.quietFill)
        assertEquals(LIGHT_X, button.painter.messageFill)
        appearance.value = true
        assertEquals(DARK_AMBER, button.painter.alertFill)
        appearance.value = null
        assertEquals(DARK_AMBER, button.painter.alertFill)
    }

    @Test
    fun `opening Ghadd is a fresh start of its launcher screen`() {
        // A library has no launcher screen: nothing to open, and no crash.
        assertNull(GhaddScreen.intent(app))
        GhaddScreen.open(app)
        assertNull(shadowOf(app).nextStartedActivity)
        val home = ComponentName(app, "com.ghadd.app.MainActivity")
        val launcher = IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
        shadowOf(app.packageManager).addActivityIfNotPresent(home)
        shadowOf(app.packageManager).addIntentFilterForActivity(home, launcher)
        GhaddScreen.open(app)
        val started = shadowOf(app).nextStartedActivity
        assertEquals(home, started.component)
        assertEquals(Intent.ACTION_MAIN, started.action)
        val wanted = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        assertEquals(wanted, started.flags and wanted)
    }

    @Test
    fun `a drag moves the button, saves its place and pauses nothing`() {
        val view = start()
        val before = params(view).x to params(view).y
        touch(view, MotionEvent.ACTION_DOWN, 70f, 70f)
        touch(view, MotionEvent.ACTION_MOVE, 300f, 900f)
        // The X target shows only during the drag, in a window that takes no touches.
        val drag = layer()!!
        assertTrue(params(drag).flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0)
        assertEquals(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, params(drag).type)
        assertNotNull(drag.target)
        assertFalse(drag.hover)
        touch(view, MotionEvent.ACTION_MOVE, 400f, 1000f)
        touch(view, MotionEvent.ACTION_UP, 400f, 1000f)
        assertEquals(330 to 930, params(view).x to params(view).y)
        assertTrue(before != params(view).x to params(view).y)
        assertTrue(pauses.isEmpty())
        assertEquals(true, settings.value!!.pauseButtonShown)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        assertNull(layer())
        assertNotNull(prefs.position)
        // A new service finds the button where the user left it.
        button.stop()
        assertTrue(windows().isEmpty())
        val again = newButton()
        again.start()
        idle()
        val restored = buttonView()!!
        assertEquals(330 to 930, params(restored).x to params(restored).y)
        again.stop()
    }

    @Test
    fun `a drag past the edge stays inside the screen`() {
        val view = start()
        touch(view, MotionEvent.ACTION_DOWN, 70f, 70f)
        touch(view, MotionEvent.ACTION_MOVE, 5_000f, -500f)
        touch(view, MotionEvent.ACTION_UP, 5_000f, -500f)
        val p = params(view)
        val screen = windowManager.maximumWindowMetrics.bounds
        assertEquals(screen.width() - p.width, p.x)
        assertEquals(0, p.y)
    }

    @Test
    fun `a drop on the X hides the button until Ghadd is opened, and says so`() {
        val view = start()
        state.value = ShieldState.PausedByUser(null)
        touch(view, MotionEvent.ACTION_DOWN, 70f, 70f)
        touch(view, MotionEvent.ACTION_MOVE, 300f, 900f)
        val drag = layer()!!
        val target = drag.target!!
        val onX = PauseButtonLayout.centredOn(target, params(view).width.toFloat())
        touch(view, MotionEvent.ACTION_MOVE, onX.left + 70f, onX.top + 70f)
        assertTrue(drag.hover)
        touch(view, MotionEvent.ACTION_UP, onX.left + 70f, onX.top + 70f)
        idle()
        // The flag is set; the switch stays on. The pause goes on.
        assertEquals(true, settings.value!!.pauseButton)
        assertEquals(true, settings.value!!.pauseButtonHidden)
        assertNull(buttonView())
        assertEquals(0, resumes)
        assertTrue(pauses.isEmpty())
        assertNull(prefs.position)
        // The message stays a few seconds, for the eye and for a screen reader.
        assertEquals(app.getString(R.string.pause_button_hidden), layer()!!.contentDescription.toString())
        assertNotNull(layer()!!.messageBox)
        assertNull(layer()!!.target)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
        assertTrue(windows().isEmpty())
        assertTrue(button.boxes.isEmpty())
        // Opening Ghadd clears the flag: the button is back.
        settings.value = settings.value!!.withPauseButtonBack()
        idle()
        assertNotNull(buttonView())
    }

    @Test
    fun `a cancelled drag leaves the button where it was`() {
        val view = start()
        val before = params(view).x to params(view).y
        touch(view, MotionEvent.ACTION_DOWN, 70f, 70f)
        touch(view, MotionEvent.ACTION_MOVE, 300f, 900f)
        assertNotNull(layer())
        touch(view, MotionEvent.ACTION_CANCEL, 300f, 900f)
        assertNull(layer())
        assertEquals(before, params(view).x to params(view).y)
        assertNull(prefs.position)
        assertTrue(pauses.isEmpty())
    }

    @Test
    fun `raising it keeps one button, at the same place`() {
        val view = start()
        val before = params(view).x to params(view).y
        button.raise()
        assertTrue(buttonView() === view)
        assertEquals(before, params(view).x to params(view).y)
        assertEquals(1, windows().size)
    }

    private companion object {
        val RUNNING = ShieldState.Running(ShieldMode.SMART_STRICT, modelsReady = true)

        // The app's fixed palette (decision 0045), as in colors_pause_button.xml.
        const val LIGHT_AMBER = 0xFF8A6100.toInt()
        const val DARK_AMBER = 0xFFEBC248.toInt()
        const val LIGHT_SURFACE = 0xFFFFFFFF.toInt()
        const val DARK_SURFACE = 0xFF1B2524.toInt()
        const val LIGHT_X = 0xFF2B3231.toInt()
        const val DARK_X = 0xFFDDE4E2.toInt()
    }
}
