package com.ghadd.feature.shield

import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.PowerManager
import android.util.Log
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.annotation.RequiresApi
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.FrostAvailability
import java.util.function.Consumer
import kotlin.math.roundToInt

/**
 * Decision 0061: is cross-window blur on now? Android 12 and newer report it, and tell when it
 * changes: battery saver, the "Allow window-level blurs" setting, heat, tunnel mode. Main thread.
 */
internal class CrossWindowBlur(
    private val context: Context,
    private val onChange: () -> Unit,
) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private var listener: Consumer<Boolean>? = null

    val enabled: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && windowManager.isCrossWindowBlurEnabled

    val availability: FrostAvailability
        get() =
            FrostAvailability.of(
                Build.VERSION.SDK_INT,
                enabled,
                context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true,
            )

    fun start() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || listener != null) return
        val l = Consumer<Boolean> { onChange() }
        listener = l
        windowManager.addCrossWindowBlurEnabledListener(context.mainExecutor, l)
    }

    fun stop() {
        val l = listener ?: return
        listener = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) windowManager.removeCrossWindowBlurEnabledListener(l)
    }
}

/**
 * Decision 0061: one frosted window. Android blurs what is behind it, inside its bounds and round
 * corners, with `Window.setBackgroundBlurRadius`. Only a `Window` has that, so a [Dialog] holds it,
 * as a `TYPE_ACCESSIBILITY_OVERLAY` that takes no touches. Its background turns solid the moment
 * blur goes off, so it never shows content plainly. Main thread only.
 */
@RequiresApi(Build.VERSION_CODES.S)
internal class FrostWindow(
    context: Context,
    private val solidColor: Int,
) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val background = FrostBackground(solidColor) { windowManager.isCrossWindowBlurEnabled }
    private val dialog = Dialog(context, android.R.style.Theme_Translucent_NoTitleBar)
    private var rect: BoundingBox? = null
    private var radius = -1
    private var watching = 0

    init {
        val window = checkNotNull(dialog.window)
        dialog.setCancelable(false)
        dialog.setContentView(View(context))
        // Nothing to read here: the overlay above says what a cover is.
        window.decorView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        window.setBackgroundDrawable(background)
        window.setWindowAnimations(0)
        window.setDimAmount(0f)
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.addFlags(
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        )
        window.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        window.setFormat(PixelFormat.TRANSLUCENT)
        window.attributes =
            window.attributes.apply {
                gravity = Gravity.TOP or Gravity.START
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                fitInsetsTypes = 0
                width = 1
                height = 1
                title = "Ghadd frost"
            }
    }

    /** Adds the window, hidden. Windows added later are drawn above it. */
    fun add(): Boolean =
        try {
            dialog.show()
            dialog.hide()
            true
        } catch (e: WindowManager.BadTokenException) {
            Log.w(TAG, "cannot add a frosted window", e)
            false
        }

    /**
     * Shows the window at [rect] (screen pixels, whole numbers), or moves it there. [onDrawn] runs
     * once a frame at the new place went out and one more display frame passed.
     */
    fun place(
        rect: BoundingBox,
        cornerPx: Float,
        radiusPx: Int,
        onDrawn: () -> Unit,
    ) {
        val window = dialog.window ?: return
        background.cornerPx = cornerPx
        if (radiusPx != radius) {
            radius = radiusPx
            window.setBackgroundBlurRadius(radiusPx)
        }
        if (rect != this.rect) {
            this.rect = rect
            window.attributes =
                window.attributes.apply {
                    x = rect.left.roundToInt()
                    y = rect.top.roundToInt()
                    width = rect.width.roundToInt().coerceAtLeast(1)
                    height = rect.height.roundToInt().coerceAtLeast(1)
                }
        }
        if (!dialog.isShowing || window.decorView.visibility != View.VISIBLE) dialog.show()
        watch(window.decorView, onDrawn)
    }

    fun hide() {
        if (dialog.isShowing) dialog.hide()
    }

    fun remove() {
        try {
            dialog.dismiss()
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "frosted window already removed", e)
        }
    }

    private fun watch(
        decor: View,
        onDrawn: () -> Unit,
    ) {
        val id = ++watching
        // Runs on a render thread once the frame went out; the move is on screen one frame later.
        decor.viewTreeObserver.registerFrameCommitCallback {
            decor.post {
                Choreographer.getInstance().postFrameCallback {
                    Choreographer.getInstance().postFrameCallback { if (id == watching) onDrawn() }
                }
            }
        }
        decor.invalidate()
    }

    private companion object {
        const val TAG = "GhaddFrost"
    }
}

/**
 * A frosted window's background: clear while blur is on, so the blur shows; solid when blur is off.
 * It is drawn again in the frame where Android turns the blur off, so no frame shows content plainly.
 * Its outline gives the blur its round corners.
 */
internal class FrostBackground(
    solidColor: Int,
    private val blurOn: () -> Boolean,
) : Drawable() {
    private val paint = Paint().apply { color = solidColor }
    var cornerPx: Float = 0f
        set(value) {
            if (field == value) return
            field = value
            invalidateSelf()
        }

    override fun draw(canvas: Canvas) {
        if (blurOn()) return
        val b = bounds
        canvas.drawRoundRect(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), cornerPx, cornerPx, paint)
    }

    override fun getOutline(outline: Outline) {
        outline.setRoundRect(bounds, cornerPx)
    }

    override fun setAlpha(alpha: Int) = Unit

    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
