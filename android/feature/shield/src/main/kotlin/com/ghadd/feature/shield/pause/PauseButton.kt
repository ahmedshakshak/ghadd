package com.ghadd.feature.shield.pause

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.ghadd.core.data.SettingsRepository
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.FilterSettings
import com.ghadd.feature.shield.OverlayLayout
import com.ghadd.feature.shield.R
import com.ghadd.feature.shield.ShieldState
import com.ghadd.feature.shield.ShieldStatus
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import java.io.IOException
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Where the user left the button. Not a setting: nothing follows it, and no reset clears it. */
internal class PauseButtonPrefs(
    private val prefs: SharedPreferences,
) {
    constructor(context: Context) : this(context.getSharedPreferences(FILE, Context.MODE_PRIVATE))

    /** Null until the user drags the button. */
    var position: PauseButtonPosition?
        get() = if (prefs.contains(X) && prefs.contains(Y)) PauseButtonPosition(prefs.getFloat(X, 0f), prefs.getFloat(Y, 0f)) else null
        set(value) =
            prefs.edit {
                if (value == null) remove(X).remove(Y) else putFloat(X, value.x).putFloat(Y, value.y)
            }

    private companion object {
        const val FILE = "ghadd_pause_button"
        const val X = "x"
        const val Y = "y"
    }
}

/** Opens Ghadd's main screen from the service (decision 0058). A normal activity start, not an accessibility action. */
internal object GhaddScreen {
    private const val TAG = "GhaddPauseButton"

    /**
     * The app's launcher intent as a fresh start of its screen. So Home comes up, whatever screen was
     * open. Null when the app has no launcher screen.
     */
    fun intent(context: Context): Intent? =
        context.packageManager
            .getLaunchIntentForPackage(context.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    fun open(context: Context) {
        val intent = intent(context)
        if (intent == null) {
            Log.w(TAG, "no launcher screen to open")
            return
        }
        try {
            context.startActivity(intent)
        } catch (e: RuntimeException) {
            // Android refused a start from the background; the user opens Ghadd by hand.
            Log.w(TAG, "cannot open Ghadd", e)
        }
    }
}

/**
 * The floating pause button (decision 0058). The accessibility service draws it as its own
 * `TYPE_ACCESSIBILITY_OVERLAY` window, so it needs no "Display over other apps" permission. A tap
 * pauses the shield for [QuickPause.DURATION], or resumes it, through [ShieldStatus]. With no
 * models a tap opens Ghadd instead. A drag moves it; a drop on the X hides it until Ghadd is opened.
 *
 * It is Ghadd's own view only: it performs no accessibility action. The shield's controller never
 * hears of it, and [boxes] keeps it out of display screenshots.
 *
 * Main thread only, except [boxes]. [context] must be the accessibility service.
 */
internal class PauseButton(
    private val context: Context,
    private val settings: Flow<FilterSettings?>,
    private val update: suspend ((FilterSettings) -> FilterSettings) -> Unit,
    /** Ghadd's Appearance choice: true is Dark, false is Light, null follows the phone. */
    private val appearance: Flow<Boolean?> = flowOf(null),
    private val state: StateFlow<ShieldState> = ShieldStatus.state,
    private val actions: PauseButtonActions = PauseButtonActions(openGhadd = { GhaddScreen.open(context) }),
    private val prefs: PauseButtonPrefs = PauseButtonPrefs(context),
    private val clock: () -> Long = System::currentTimeMillis,
) : PauseButtonView.Listener {
    constructor(
        context: Context,
        repository: SettingsRepository,
        appearance: Flow<Boolean?>,
    ) : this(context, repository.settings, repository::update, appearance)

    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val scope =
        CoroutineScope(
            SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, e -> Log.e(TAG, "pause button error", e) },
        )
    internal val painter = PauseButtonPainter(context)

    /** The shield has no usable models. Its state does not say so while it is paused. */
    private var modelsMissing = false

    private var current: FilterSettings? = null
    private var screenOn = true
    private var locked = false
    private var started = false

    private var button: PauseButtonView? = null
    private var params: WindowManager.LayoutParams? = null
    private var layer: PauseDragLayer? = null

    private var look: PauseButtonLook = PauseButtonLook.On
    private var area = EMPTY
    private var size = 0f
    private var spot = PauseButtonSpot(0f, 0f)

    private var dragging = false
    private var dragSpot = spot
    private var target = EMPTY
    private var overX = false
    private var raiseAfterDrag = false
    private var unlockWatch: Job? = null

    /**
     * Where Ghadd's floating views are on screen now. A display screenshot (Android 11 to 13) shows
     * them, so [FrameMask] paints these boxes out. Read on the inference thread.
     */
    @Volatile
    var boxes: List<BoundingBox> = emptyList()
        private set

    private val screenReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                onScreen(on = intent.action != Intent.ACTION_SCREEN_OFF, unlocked = intent.action == Intent.ACTION_USER_PRESENT)
            }
        }

    private val displayListener =
        object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit

            override fun onDisplayRemoved(displayId: Int) = Unit

            override fun onDisplayChanged(displayId: Int) = reposition()
        }

    fun start() {
        if (started) return
        started = true
        screenOn = context.getSystemService(PowerManager::class.java).isInteractive
        locked = isLocked()
        watchUnlock()
        val screen =
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
        ContextCompat.registerReceiver(context, screenReceiver, screen, ContextCompat.RECEIVER_NOT_EXPORTED)
        // System UI sends "user present", and a receiver that is not exported hears only Android's own
        // process (emulator, 2026-12-20). The broadcast is protected: no other app can send it.
        ContextCompat.registerReceiver(context, screenReceiver, IntentFilter(Intent.ACTION_USER_PRESENT), ContextCompat.RECEIVER_EXPORTED)
        context.getSystemService(DisplayManager::class.java).registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
        scope.launch {
            settings.catch { Log.e(TAG, "settings stream failed", it) }.collect {
                current = it
                sync()
            }
        }
        scope.launch { state.collectLatest(::followState) }
        scope.launch {
            appearance.catch { Log.e(TAG, "appearance stream failed", it) }.collect {
                painter.dark = it
                button?.invalidate()
                layer?.invalidate()
            }
        }
    }

    /** The shield's models loaded, or did not. From [com.ghadd.feature.shield.ShieldRuntime]. */
    fun setModelsMissing(missing: Boolean) {
        modelsMissing = missing
        setLook(PauseButtonLook.of(state.value, clock(), missing))
    }

    fun stop() {
        if (!started) return
        started = false
        scope.cancel()
        try {
            context.unregisterReceiver(screenReceiver)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "screen receiver was not registered", e)
        }
        context.getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener)
        removeButton()
        removeLayer()
    }

    /**
     * Puts the button's window on top again. Android stacks a service's overlay windows in the
     * order they were added, so the shield's cover window, added later, would hide the button.
     */
    fun raise() {
        val view = button ?: return
        val p = params ?: return
        if (dragging) {
            raiseAfterDrag = true
            return
        }
        raiseAfterDrag = false
        try {
            windowManager.removeViewImmediate(view)
            windowManager.addView(view, p)
        } catch (e: RuntimeException) {
            Log.w(TAG, "cannot raise the pause button", e)
            button = null
            params = null
            publishBoxes()
        }
    }

    /** The screen went on or off, or the user unlocked the phone. Never on the lock screen. */
    internal fun onScreen(
        on: Boolean,
        unlocked: Boolean = false,
    ) {
        screenOn = on
        locked = if (unlocked) false else isLocked()
        if (on) setLook(PauseButtonLook.of(state.value, clock(), modelsMissing))
        sync()
        watchUnlock()
    }

    /** In case no "user present" arrives: while the lock screen shows, ask Android once a second. */
    private fun watchUnlock() {
        unlockWatch?.cancel()
        if (!screenOn || !locked) return
        unlockWatch =
            scope.launch {
                while (isLocked()) delay(UNLOCK_CHECK_MILLIS)
                locked = false
                sync()
            }
    }

    private fun isLocked(): Boolean = context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    /** The look follows the shield's state at once. A timed pause also counts its minutes down. */
    private suspend fun followState(state: ShieldState) {
        while (true) {
            val now = clock()
            setLook(PauseButtonLook.of(state, now, modelsMissing))
            val until = (state as? ShieldState.PausedByUser)?.untilMillis ?: return
            val left = until - now
            if (left <= 0) return
            // Until the minutes shown change.
            val minutes = ceil(left / MINUTE_MILLIS)
            delay((left - (minutes - 1) * MINUTE_MILLIS).toLong() + 1)
        }
    }

    private fun setLook(new: PauseButtonLook) {
        look = new
        button?.look = new
        layer?.look = new
    }

    private fun sync() {
        if (PauseButtonRules.shows(current, screenOn, locked)) {
            attach()
        } else {
            removeButton()
            // A "hidden" message may stay for its few seconds, but not over a dark or locked screen.
            if (!screenOn || locked) removeLayer()
        }
    }

    @SuppressLint("RtlHardcoded")
    private fun attach() {
        if (button != null) return
        painter.reload()
        measure()
        spot = PauseButtonLayout.place(prefs.position, size, area, isRtl())
        val view = PauseButtonView(context, painter, this)
        view.look = look
        val p =
            WindowManager
                .LayoutParams(
                    size.roundToInt(),
                    size.roundToInt(),
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    // Not focusable, so the keyboard and Back stay with the app. Touches outside the window pass on.
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT,
                ).apply {
                    // Left, not start: x is a screen pixel in every language.
                    gravity = Gravity.TOP or Gravity.LEFT
                    x = spot.left.roundToInt()
                    y = spot.top.roundToInt()
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    fitInsetsTypes = 0
                    title = "Ghadd pause button"
                }
        try {
            windowManager.addView(view, p)
        } catch (e: WindowManager.BadTokenException) {
            Log.e(TAG, "cannot add the pause button", e)
            return
        }
        button = view
        params = p
        publishBoxes()
    }

    private fun removeButton() {
        val view = button ?: return
        if (dragging) {
            dragging = false
            removeLayer()
        }
        button = null
        params = null
        remove(view)
        publishBoxes()
    }

    private fun removeLayer(only: PauseDragLayer? = null) {
        val view = layer ?: return
        if (only != null && only !== view) return
        layer = null
        remove(view)
        publishBoxes()
    }

    private fun remove(view: View) {
        try {
            windowManager.removeViewImmediate(view)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "window already removed", e)
        }
    }

    /** The screen and the app area: the screen minus the status bar, the navigation bar and a camera cut-out. */
    private fun measure() {
        val metrics = windowManager.maximumWindowMetrics
        val b = metrics.bounds
        val screen = BoundingBox(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
        val bars = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        area = OverlayLayout.appArea(screen, bars.left.toFloat(), bars.top.toFloat(), bars.right.toFloat(), bars.bottom.toFloat())
        size = PauseButtonSizes.WINDOW_DP * painter.density
    }

    private fun isRtl(): Boolean = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL

    /**
     * After a rotation or another display change: the saved position, clamped to the new app area.
     * The window is laid out again only when its place or size changed.
     */
    private fun reposition() {
        val view = button ?: return
        val p = params ?: return
        val oldArea = area
        val oldSize = size
        painter.reload()
        measure()
        view.invalidate()
        val placed = PauseButtonLayout.place(prefs.position, size, area, isRtl())
        if (placed == spot && size == oldSize && area == oldArea) return
        if (dragging) cancelDrag()
        spot = placed
        p.width = size.roundToInt()
        p.height = size.roundToInt()
        move(view, p)
    }

    override fun onConfigurationChanged() = reposition()

    private fun move(
        view: View,
        p: WindowManager.LayoutParams,
    ) {
        p.x = spot.left.roundToInt()
        p.y = spot.top.roundToInt()
        try {
            windowManager.updateViewLayout(view, p)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "the pause button is gone", e)
        }
        publishBoxes()
    }

    override fun onTap() {
        button?.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        actions.onTap(state.value, modelsMissing)
    }

    override fun onDragStart() {
        if (button == null) return
        removeLayer()
        measure()
        dragging = true
        overX = false
        dragSpot = spot
        target = PauseButtonLayout.xTarget(area, PauseButtonSizes.X_DP * painter.density, PauseButtonSizes.X_MARGIN_DP * painter.density)
        val view = PauseDragLayer(context, painter)
        view.look = look
        view.target = target
        view.spot = spot
        // The button's own window keeps the gesture. It hides its drawing once the copy is on screen.
        view.onFirstFrame = { if (dragging && layer === view) button?.ghost = true }
        val p =
            WindowManager
                .LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    // Takes no touches: they reach the app below.
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT,
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    fitInsetsTypes = 0
                    title = "Ghadd pause button drag"
                }
        try {
            windowManager.addView(view, p)
        } catch (e: WindowManager.BadTokenException) {
            Log.e(TAG, "cannot add the drag layer", e)
            return
        }
        layer = view
        publishBoxes()
    }

    override fun onDrag(
        left: Float,
        top: Float,
    ) {
        if (!dragging) return
        dragSpot = PauseButtonLayout.clamp(left, top, size, area)
        val over = PauseButtonLayout.onX(PauseButtonLayout.box(dragSpot, size), target, PauseButtonSizes.X_REACH_DP * painter.density)
        if (over != overX) {
            overX = over
            if (over) button?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            layer?.hover = over
        }
        // Over the X the button snaps onto it, so the user sees where a drop goes.
        layer?.spot = if (over) PauseButtonLayout.centredOn(target, size) else dragSpot
        publishBoxes()
    }

    override fun onDrop() {
        if (!dragging) return
        dragging = false
        if (overX) hide() else settle()
        if (raiseAfterDrag) raise()
    }

    override fun onDragCancel() {
        if (dragging) cancelDrag()
    }

    private fun cancelDrag() {
        dragging = false
        button?.ghost = false
        removeLayer()
    }

    /** A drop off the X: the button stays there, inside the app area, and the place is saved. */
    private fun settle() {
        val view = button ?: return
        val p = params ?: return
        spot = dragSpot
        prefs.position = PauseButtonLayout.position(spot, size, area)
        move(view, p)
        view.ghost = false
        // The window moves a frame or two later. The copy stays until then, so nothing jumps.
        val copy = layer
        view.postDelayed({ if (!dragging) removeLayer(copy) }, SETTLE_MILLIS)
    }

    /** A drop on the X: hidden until Ghadd is opened (decision 0058). The switch stays on, and a pause goes on. */
    private fun hide() {
        val copy = layer
        copy?.showMessage(context.getString(R.string.pause_button_hidden), area)
        publishBoxes()
        scope.launch {
            try {
                update { it.withPauseButtonOnX() }
            } catch (e: IOException) {
                // The flag was not saved, so the button stays. It must not stay invisible.
                Log.w(TAG, "cannot hide the pause button", e)
                button?.ghost = false
            }
        }
        scope.launch {
            delay(MESSAGE_MILLIS)
            removeLayer(copy)
        }
    }

    private fun publishBoxes() {
        val list = ArrayList<BoundingBox>(3)
        if (button != null && !dragging) list.add(PauseButtonLayout.box(spot, size))
        val copy = layer
        if (copy != null) {
            copy.messageBox?.let(list::add)
            copy.target?.let { list.add(grown(it, PauseButtonSizes.X_HOVER_SCALE)) }
            copy.spot?.let { list.add(PauseButtonLayout.box(it, size)) }
        }
        boxes = list
    }

    private fun grown(
        box: BoundingBox,
        scale: Float,
    ): BoundingBox {
        val dx = box.width * (scale - 1f) / 2f
        val dy = box.height * (scale - 1f) / 2f
        return BoundingBox(box.left - dx, box.top - dy, box.right + dx, box.bottom + dy)
    }

    private companion object {
        const val TAG = "GhaddPauseButton"
        const val MINUTE_MILLIS = 60_000.0

        const val UNLOCK_CHECK_MILLIS = 1_000L

        /** How long "Pause button hidden…" stays. */
        const val MESSAGE_MILLIS = 4_000L

        /** After a drop, the copy under the finger stays this long while the window moves. */
        const val SETTLE_MILLIS = 48L
        val EMPTY = BoundingBox(0f, 0f, 0f, 0f)
    }
}
