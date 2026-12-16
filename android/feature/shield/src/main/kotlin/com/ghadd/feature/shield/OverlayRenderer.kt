package com.ghadd.feature.shield

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import androidx.core.graphics.withTranslation
import com.ghadd.core.model.BoundingBox
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Draws [OverlayScene]s in one full-screen `TYPE_ACCESSIBILITY_OVERLAY` window (decisions 0005,
 * 0014). The window takes no touches: taps reach the app below, cut-outs included.
 * Main thread only. [context] must be the accessibility service.
 */
internal class OverlayRenderer(
    private val context: Context,
) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private var view: OverlayView? = null

    fun render(scene: OverlayScene) {
        if (scene.isEmpty && view == null) return
        val v = view ?: attach() ?: return
        v.scene = scene
        // A hidden window has no surface, so an empty overlay costs no composition.
        v.visibility = if (scene.isEmpty) View.GONE else View.VISIBLE
    }

    /** Removes the window. The next non-empty scene adds it again. */
    fun detach() {
        val v = view ?: return
        view = null
        try {
            windowManager.removeViewImmediate(v)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "overlay already removed", e)
        }
    }

    private fun attach(): OverlayView? {
        val v = OverlayView(context)
        val params =
            WindowManager
                .LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT,
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    fitInsetsTypes = 0
                    title = "Ghadd shield"
                }
        return try {
            windowManager.addView(v, params)
            view = v
            v
        } catch (e: WindowManager.BadTokenException) {
            Log.e(TAG, "cannot add the overlay", e)
            null
        }
    }

    private class OverlayView(
        context: Context,
    ) : View(context) {
        var scene: OverlayScene = OverlayScene.EMPTY
            set(value) {
                if (field == value) return
                field = value
                invalidate()
            }

        private val density = resources.displayMetrics.density
        private val coverPaint = Paint().apply { color = COVER_COLOR }
        private val tintPaint = Paint().apply { color = BLUR_TINT }
        private val veilPaint = Paint().apply { color = VEIL_COLOR }
        private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val textPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ICON_COLOR
                textAlign = Paint.Align.CENTER
                textSize = 20 * density
            }
        private val markPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2 * density
            }
        private val labelBackground = Paint()
        private val labelPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = MARK_TEXT
                textSize = 12 * density
            }
        private val icon: Drawable? = ContextCompat.getDrawable(context, R.drawable.ghadd_shield_cover)?.mutate()
        private val location = IntArray(2)
        private val rect = RectF()
        private val iconBounds = Rect()
        private val blurBitmaps = HashMap<Int, Bitmap>()
        private val used = HashSet<Int>()

        override fun onDraw(canvas: Canvas) {
            // Scene boxes are screen pixels; shift them into this window.
            getLocationOnScreen(location)
            canvas.withTranslation(-location[0].toFloat(), -location[1].toFloat()) { drawScene(this) }
        }

        private fun drawScene(canvas: Canvas) {
            val current = scene
            used.clear()
            for (patch in current.patches) {
                rect.set(patch.box)
                val blur = patch.blur
                if (current.style == HideStyle.BLUR && blur != null) {
                    used.add(patch.trackId)
                    canvas.drawBitmap(blurBitmap(patch.trackId, blur), null, rect, bitmapPaint)
                    canvas.drawRect(rect, tintPaint)
                } else {
                    val radius = 8 * density
                    canvas.drawRoundRect(rect, radius, radius, coverPaint)
                    drawIcon(canvas, rect, null)
                }
            }
            blurBitmaps.keys.retainAll(used)
            for (veil in current.veils) {
                rect.set(veil)
                canvas.drawRect(rect, veilPaint)
            }
            current.shroud?.let { drawShroud(canvas, it) }
            // Developer view last, on top of every cover: outlines and text only (decision 0044).
            for (mark in current.marks) drawMark(canvas, mark)
        }

        private fun drawMark(
            canvas: Canvas,
            mark: DetectionMark,
        ) {
            rect.set(mark.box)
            markPaint.color = if (mark.shown) MARK_SHOWN else MARK_HIDDEN
            canvas.drawRect(rect, markPaint)
            val pad = 3 * density
            val width = labelPaint.measureText(mark.label) + 2 * pad
            val height = labelPaint.textSize + 2 * pad
            labelBackground.color = markPaint.color
            canvas.drawRect(rect.left, rect.top, rect.left + width, rect.top + height, labelBackground)
            canvas.drawText(mark.label, rect.left + pad, rect.top + pad - labelPaint.ascent(), labelPaint)
        }

        private fun drawShroud(
            canvas: Canvas,
            shroud: Shroud,
        ) {
            canvas.withSave {
                for (cutout in shroud.cutouts) {
                    rect.set(cutout)
                    clipOutRect(rect)
                }
                rect.set(shroud.bounds)
                drawRect(rect, coverPaint)
            }
            rect.set(shroud.bounds)
            drawIcon(canvas, rect, shroud.countdownSeconds?.toString())
        }

        private fun drawIcon(
            canvas: Canvas,
            area: RectF,
            label: String?,
        ) {
            val drawable = icon ?: return
            val side = min(ICON_DP * density, min(area.width(), area.height()) / 3).roundToInt()
            if (side < MIN_ICON_PX) return
            val cx = area.centerX().roundToInt()
            val cy = area.centerY().roundToInt()
            iconBounds.set(cx - side / 2, cy - side / 2, cx + side / 2, cy + side / 2)
            drawable.bounds = iconBounds
            drawable.draw(canvas)
            if (label != null) canvas.drawText(label, area.centerX(), iconBounds.bottom + textPaint.textSize * 1.4f, textPaint)
        }

        private fun blurBitmap(
            trackId: Int,
            blur: BlurPatch,
        ): Bitmap {
            var bitmap = blurBitmaps[trackId]
            if (bitmap == null || bitmap.width != blur.columns || bitmap.height != blur.rows) {
                bitmap = createBitmap(blur.columns, blur.rows)
                blurBitmaps[trackId] = bitmap
            }
            bitmap.setPixels(blur.pixels, 0, blur.columns, 0, 0, blur.columns, blur.rows)
            return bitmap
        }

        private fun RectF.set(box: BoundingBox) {
            set(box.left, box.top, box.right, box.bottom)
        }
    }

    private companion object {
        const val TAG = "GhaddOverlay"

        /** Calm slate green, fully opaque. */
        const val COVER_COLOR = 0xFF3E4A47.toInt()

        /** Mutes the blur's colors a little more. */
        const val BLUR_TINT = 0x553E4A47

        /**
         * Item 16: unchecked scrolled content. The cover's slate at 90%: only a faint shadow of the
         * content and its motion shows through, so the user still sees the list move.
         */
        const val VEIL_COLOR = 0xE63E4A47.toInt()

        const val ICON_COLOR = 0xFFD5DED9.toInt()

        /** Developer view: amber outlines for hidden people, cyan for shown ones, black label text. */
        const val MARK_HIDDEN = 0xFFFFC107.toInt()
        const val MARK_SHOWN = 0xFF26C6DA.toInt()
        const val MARK_TEXT = 0xFF000000.toInt()
        const val ICON_DP = 40f
        const val MIN_ICON_PX = 16
    }
}
