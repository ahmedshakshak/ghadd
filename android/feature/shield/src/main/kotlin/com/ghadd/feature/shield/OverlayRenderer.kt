package com.ghadd.feature.shield

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import androidx.core.graphics.withTranslation
import com.ghadd.core.model.BoundingBox
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Draws [OverlayScene]s in one full-screen `TYPE_ACCESSIBILITY_OVERLAY` window (decisions 0005,
 * 0014). The window takes no touches: taps reach the app below, cut-outs included.
 * Main thread only. [context] must be the accessibility service.
 */
internal class OverlayRenderer(
    private val context: Context,
    /** Called after the overlay window is added. Windows added before it are now below it (decision 0058). */
    private val onAttached: () -> Unit = {},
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

    /**
     * Decision 0060: watches the window's next frame. Call it right after [render]. Its
     * [OverlayFrame.awaitShown] waits until the frame went to the system, then one display frame
     * more, so it is on screen. It returns when the frame went out, on [System.nanoTime]. Null with
     * no visible window; the wait gives null after [DRAWN_TIMEOUT_MILLIS].
     */
    fun watchFrame(): OverlayFrame? {
        val v = view ?: return null
        if (v.visibility != View.VISIBLE || !v.isAttachedToWindow) return null
        val committed = CompletableDeferred<Long>()
        // Runs on a render thread once the next frame went out.
        v.viewTreeObserver.registerFrameCommitCallback { committed.complete(System.nanoTime()) }
        v.invalidate()
        return OverlayFrame {
            val at = withTimeoutOrNull(DRAWN_TIMEOUT_MILLIS) { committed.await() }
            awaitFrame()
            at
        }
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
            onAttached()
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
                announce(value.shroud?.label ?: value.posts.firstOrNull()?.label)
                invalidate()
            }

        init {
            // Item 18: TalkBack reads a new label once. Countdowns tick without a new announcement.
            accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        }

        private val density = resources.displayMetrics.density
        private val coverPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COVER_COLOR }
        private val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BLUR_TINT }
        private val veilPaint = Paint().apply { color = VEIL_COLOR }

        // Decision 0061: draws a small blurred picture stretched over its place, with bilinear filtering.
        private val blurPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val blurMatrix = Matrix()
        private val blurSource = RectF()
        private val blurTarget = RectF()

        // Item 18: label text in sp, so it follows the user's font size (tested at 2.0).
        private val labelTextPaint =
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ICON_COLOR
                textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, LABEL_SP, resources.displayMetrics)
            }
        private val notePaint =
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = NOTE_COLOR
                textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, NOTE_SP, resources.displayMetrics)
            }
        private var labelLayout: StaticLayout? = null
        private var noteLayout: StaticLayout? = null
        private var laidOut: Pair<ShroudLabel, Int>? = null
        private var announced: String? = null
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
        private val blurBitmaps = IdentityHashMap<BlurPatch, Bitmap>()
        private val used = Collections.newSetFromMap(IdentityHashMap<BlurPatch, Boolean>())

        override fun onDraw(canvas: Canvas) {
            // Scene boxes are screen pixels; shift them into this window.
            getLocationOnScreen(location)
            canvas.withTranslation(-location[0].toFloat(), -location[1].toFloat()) { drawScene(this) }
        }

        private fun drawScene(canvas: Canvas) {
            val current = scene
            // Decision 0060: an ad peek. The window keeps its surface, so the covers come back in one frame.
            if (current.peek) return
            used.clear()
            val radius = PERSON_CORNER_DP * density
            for (patch in current.patches) {
                rect.set(patch.box)
                canvas.drawRoundRect(rect, radius, radius, coverPaint)
                val blur = patch.blur
                if (blur != null) {
                    // Decision 0061: solid first. A blur that misses the cover leaves it solid.
                    if (shade(blur)) canvas.drawRoundRect(rect, radius, radius, blurPaint)
                    canvas.drawRoundRect(rect, radius, radius, tintPaint)
                } else {
                    drawIcon(canvas, rect)
                }
            }
            for (veil in current.veils) {
                rect.set(veil)
                canvas.drawRect(rect, veilPaint)
            }
            // Decision 0049: Sponsored posts look like the window's cover-first, at their own frames.
            for (post in current.posts) drawShroud(canvas, post)
            current.shroud?.let { drawShroud(canvas, it) }
            blurBitmaps.keys.retainAll(used)
            // Developer view last, on top of every cover: outlines and text only (decision 0044).
            for (mark in current.marks) drawMark(canvas, mark)
        }

        /**
         * Decision 0061: sets [blurPaint] to draw [blur] at its place. False when nothing of it is
         * inside the cover [rect]; the cover then stays solid.
         */
        private fun shade(blur: PlacedBlur): Boolean {
            val place = blur.rect
            if (place.right <= rect.left || place.left >= rect.right || place.bottom <= rect.top || place.top >= rect.bottom) return false
            val image = blur.image
            val bitmap = blurBitmap(image)
            used.add(image)
            blurSource.set(0f, 0f, image.columns.toFloat(), image.rows.toFloat())
            blurTarget.set(place.left, place.top, place.right, place.bottom)
            blurMatrix.setRectToRect(blurSource, blurTarget, Matrix.ScaleToFit.FILL)
            // Clamp repeats the edge cells past the picture: a cover reaching off the frame stays blurred.
            blurPaint.shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(blurMatrix) }
            return true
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
                val backdrop = shroud.backdrop
                if (backdrop != null) {
                    if (shade(backdrop)) drawRect(rect, blurPaint)
                    drawRect(rect, tintPaint)
                }
            }
            val label = shroud.label
            if (label == null || !drawLabel(canvas, shroud, label)) {
                rect.set(shroud.bounds)
                drawIcon(canvas, rect)
            }
        }

        /**
         * Item 18: the icon and one or two short lines, centred on the cover and off its cut-outs.
         * False when they do not fit; the cover then shows the icon only.
         */
        private fun drawLabel(
            canvas: Canvas,
            shroud: Shroud,
            label: ShroudLabel,
        ): Boolean {
            val margin = LABEL_MARGIN_DP * density
            val width = minOf(shroud.bounds.width - 2 * margin, LABEL_MAX_WIDTH_DP * density).toInt()
            if (width <= 0) return false
            layout(label, width)
            val avoid = shroud.cutouts
            val main = labelLayout ?: return false
            val note = noteLayout
            val iconSide = ICON_DP * density
            val gap = LABEL_GAP_DP * density
            val textHeight = main.height + (note?.let { gap / 2 + it.height } ?: 0f)
            val withIcon = iconSide + gap + textHeight
            val box =
                OverlayLayout
                    .labelRect(
                        shroud.bounds,
                        avoid,
                        width.toFloat(),
                        withIcon,
                        margin,
                    )?.also { drawIcon(canvas, it, iconSide) }
                    ?: OverlayLayout.labelRect(shroud.bounds, avoid, width.toFloat(), textHeight.toFloat(), margin)
                    ?: return false
            var y = if (box.height >= withIcon) box.top + iconSide + gap else box.top
            canvas.withTranslation(box.left, y) { main.draw(this) }
            y += main.height + gap / 2
            if (note != null) canvas.withTranslation(box.left, y) { note.draw(this) }
            return true
        }

        private fun layout(
            label: ShroudLabel,
            width: Int,
        ) {
            if (laidOut == label to width) return
            laidOut = label to width
            labelLayout = staticLayout(mainText(label), labelTextPaint, width)
            noteLayout = noteText(label)?.let { staticLayout(it, notePaint, width) }
        }

        private fun staticLayout(
            text: String,
            paint: TextPaint,
            width: Int,
        ): StaticLayout =
            StaticLayout.Builder
                .obtain(text, 0, text.length, paint, width)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                // Arabic lines run right to left; the centred block looks the same either way.
                .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
                .build()

        private fun mainText(label: ShroudLabel): String =
            context.getString(
                when (label.text) {
                    LabelText.AD_CHECKING -> R.string.shield_label_ad_checking
                    LabelText.AD_STAYS_COVERED -> R.string.shield_label_ad_stays_covered
                    LabelText.CHECKING_FOR_YOU -> R.string.shield_label_checking_for_you
                    LabelText.CHECKING -> R.string.shield_label_checking
                    LabelText.PROTECTED -> R.string.shield_label_protected
                },
            )

        private fun noteText(label: ShroudLabel): String? {
            val seconds = label.seconds ?: 0
            return when (label.note) {
                LabelNote.CLOSE_BUTTON -> context.getString(R.string.shield_label_close_button)
                LabelNote.EDGES_OPEN_IN -> context.resources.getQuantityString(R.plurals.shield_label_edges_open_in, seconds, seconds)
                LabelNote.AD_ENDS_IN -> context.resources.getQuantityString(R.plurals.shield_label_ad_ends_in, seconds, seconds)
                null -> null
            }
        }

        /** The words TalkBack reads: the main line, and the close-button note. Never the ticking seconds. */
        private fun announce(label: ShroudLabel?) {
            val words =
                label?.let {
                    val note = if (it.note == LabelNote.CLOSE_BUTTON) " " + context.getString(R.string.shield_label_close_button) else ""
                    mainText(it) + note
                }
            if (words == announced) return
            announced = words
            contentDescription = words
        }

        private fun drawIcon(
            canvas: Canvas,
            area: RectF,
        ) {
            val drawable = icon ?: return
            val side = min(ICON_DP * density, min(area.width(), area.height()) / 3).roundToInt()
            if (side < MIN_ICON_PX) return
            val cx = area.centerX().roundToInt()
            val cy = area.centerY().roundToInt()
            iconBounds.set(cx - side / 2, cy - side / 2, cx + side / 2, cy + side / 2)
            drawable.bounds = iconBounds
            drawable.draw(canvas)
        }

        /** The icon at the top centre of a label block. */
        private fun drawIcon(
            canvas: Canvas,
            block: BoundingBox,
            side: Float,
        ) {
            val drawable = icon ?: return
            val cx = ((block.left + block.right) / 2).roundToInt()
            val half = (side / 2).roundToInt()
            iconBounds.set(cx - half, block.top.roundToInt(), cx + half, block.top.roundToInt() + 2 * half)
            drawable.bounds = iconBounds
            drawable.draw(canvas)
        }

        /** One small bitmap per blurred picture, kept while a cover draws it. */
        private fun blurBitmap(blur: BlurPatch): Bitmap =
            blurBitmaps.getOrPut(blur) {
                createBitmap(blur.columns, blur.rows).apply { setPixels(blur.pixels, 0, blur.columns, 0, 0, blur.columns, blur.rows) }
            }

        private fun RectF.set(box: BoundingBox) {
            set(box.left, box.top, box.right, box.bottom)
        }
    }

    companion object {
        private const val TAG = "GhaddOverlay"

        /** Decision 0060: a frame is drawn within a few display frames; past this the peek goes on without the time. */
        const val DRAWN_TIMEOUT_MILLIS = 100L

        /** Calm slate green, fully opaque. [CoverInFrame] looks for it in a peek frame (decision 0060). */
        const val COVER_COLOR = CoverColors.SOLID

        /** Decision 0061: mutes the blur's colours a little more. */
        const val BLUR_TINT = CoverColors.BLUR_TINT

        const val PERSON_CORNER_DP = CoverColors.PERSON_CORNER_DP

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

        /** Item 18: label sizes. A quiet line, a smaller note, both scale with the font size. */
        const val LABEL_SP = 16f
        const val NOTE_SP = 14f
        const val NOTE_COLOR = 0xFFB4C2BC.toInt()
        const val LABEL_MARGIN_DP = 24f
        const val LABEL_GAP_DP = 12f
        const val LABEL_MAX_WIDTH_DP = 320f
    }
}
