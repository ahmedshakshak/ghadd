package com.ghadd.feature.shield

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import androidx.core.graphics.withTranslation
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.policy.AdExitStage
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Draws [OverlayScene]s in one full-screen `TYPE_ACCESSIBILITY_OVERLAY` window (decisions 0005,
 * 0014). The window takes no touches: taps reach the app below, cut-outs included. An ad cover's
 * "Close ad" buttons (item 27) get a second, small window on top that takes the touches on them
 * only; [onExitTap] gets the user's tap.
 * Main thread only. [context] must be the accessibility service.
 */
internal class OverlayRenderer(
    private val context: Context,
    private val onExitTap: (ExitButton) -> Unit = {},
) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private var view: OverlayView? = null
    private var exitPanel: ExitPanel? = null
    private var exitAttached = false
    private var exitPlaced: Pair<ExitButtons, BoundingBox>? = null

    fun render(scene: OverlayScene) {
        if (scene.isEmpty && view == null) return
        val v = view ?: attach() ?: return
        // The buttons first: the cover's label keeps clear of them.
        v.keepClear = placeExit(scene.exit)
        v.scene = scene
        // A hidden window has no surface, so an empty overlay costs no composition.
        v.visibility = if (scene.isEmpty) View.GONE else View.VISIBLE
    }

    /** Removes the windows. The next non-empty scene adds them again. */
    fun detach() {
        removeExit()
        val v = view ?: return
        view = null
        try {
            windowManager.removeViewImmediate(v)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "overlay already removed", e)
        }
    }

    /** Item 27: shows the buttons in their own window at the bottom of the ad cover. Returns where, or null. */
    private fun placeExit(exit: ExitButtons?): BoundingBox? {
        if (exit == null) {
            removeExit()
            return null
        }
        exitPlaced?.let { (placed, rect) -> if (placed == exit && exitAttached) return rect }
        val panel = exitPanel ?: ExitPanel(context, onExitTap).also { exitPanel = it }
        panel.show(exit.stage)
        val density = context.resources.displayMetrics.density
        val margin = EXIT_MARGIN_DP * density
        val maxWidth = (exit.area.width - 2 * margin).toInt().coerceAtLeast(0)
        panel.measure(
            View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val rect =
            OverlayLayout.exitButtonRect(
                exit.area,
                exit.avoid,
                panel.measuredWidth.toFloat(),
                panel.measuredHeight.toFloat(),
                margin,
            )
        if (rect == null) {
            removeExit()
            return null
        }
        val params = exitParams(rect)
        try {
            if (exitAttached) windowManager.updateViewLayout(panel, params) else windowManager.addView(panel, params)
            exitAttached = true
            exitPlaced = exit to rect
        } catch (e: WindowManager.BadTokenException) {
            Log.e(TAG, "cannot add the close-ad buttons", e)
            return null
        }
        return rect
    }

    private fun exitParams(rect: BoundingBox): WindowManager.LayoutParams =
        WindowManager
            .LayoutParams(
                rect.width.roundToInt(),
                rect.height.roundToInt(),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                // Touchable, unlike the cover: taps on the buttons stop here. Not focusable, so keys still reach the app.
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = rect.left.roundToInt()
                y = rect.top.roundToInt()
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                fitInsetsTypes = 0
                title = "Ghadd close ad"
            }

    private fun removeExit() {
        exitPlaced = null
        val panel = exitPanel ?: return
        if (!exitAttached) return
        exitAttached = false
        try {
            windowManager.removeViewImmediate(panel)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "close-ad buttons already removed", e)
        }
    }

    /**
     * Item 27: "Close ad", and once Back did not close the ad, "Can't close yet" with "Go to home
     * screen". Large touch targets; TalkBack reads what each button does.
     */
    private class ExitPanel(
        context: Context,
        onTap: (ExitButton) -> Unit,
    ) : LinearLayout(context) {
        private val density = resources.displayMetrics.density
        private val message =
            TextView(context).apply {
                setText(R.string.shield_exit_cant_close)
                setTextColor(ICON_COLOR)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, NOTE_SP)
                gravity = Gravity.CENTER
                // TalkBack says it once when it appears.
                accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
            }
        private val home =
            button(context, R.string.shield_exit_go_home, R.string.shield_exit_go_home_description) { onTap(ExitButton.GO_HOME) }
        private val close =
            button(context, R.string.shield_exit_close_ad, R.string.shield_exit_close_ad_description) { onTap(ExitButton.CLOSE_AD) }

        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val pad = (PANEL_PADDING_DP * density).roundToInt()
            setPadding(pad, pad, pad, pad)
            background =
                GradientDrawable().apply {
                    cornerRadius = PANEL_RADIUS_DP * density
                    setColor(COVER_COLOR)
                    setStroke((1 * density).roundToInt(), NOTE_COLOR)
                }
            val gap = (BUTTON_GAP_DP * density).roundToInt()
            addView(message, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            addView(home, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = gap })
            addView(close, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = gap })
        }

        fun show(stage: AdExitStage) {
            val offerHome = if (stage == AdExitStage.OFFER_HOME) VISIBLE else GONE
            message.visibility = offerHome
            home.visibility = offerHome
            // The close button is visible but off while Back may still be closing the ad: a second
            // Back could leave the app behind the ad too.
            (close.layoutParams as LayoutParams).topMargin =
                if (stage == AdExitStage.OFFER_HOME) (BUTTON_GAP_DP * density).roundToInt() else 0
            close.isEnabled = stage != AdExitStage.CLOSING
            close.alpha = if (close.isEnabled) 1f else DISABLED_ALPHA
        }

        private fun button(
            context: Context,
            text: Int,
            description: Int,
            onClick: () -> Unit,
        ): Button =
            Button(context).apply {
                setText(text)
                contentDescription = context.getString(description)
                isAllCaps = false
                stateListAnimator = null
                setTextColor(COVER_COLOR)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, BUTTON_SP)
                minHeight = (MIN_TOUCH_DP * density).roundToInt()
                minimumHeight = (MIN_TOUCH_DP * density).roundToInt()
                val h = (BUTTON_PADDING_DP * density).roundToInt()
                setPadding(h, 0, h, 0)
                background =
                    GradientDrawable().apply {
                        cornerRadius = MIN_TOUCH_DP * density / 2
                        setColor(ICON_COLOR)
                    }
                setOnClickListener { onClick() }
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
                announce(value.shroud?.label)
                invalidate()
            }

        /** Item 27: where the close-ad buttons sit. The label keeps clear of them. Screen pixels. */
        var keepClear: BoundingBox? = null
            set(value) {
                if (field == value) return
                field = value
                invalidate()
            }

        init {
            // Item 18: TalkBack reads a new label once. Countdowns tick without a new announcement.
            accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        }

        private val density = resources.displayMetrics.density
        private val coverPaint = Paint().apply { color = COVER_COLOR }
        private val tintPaint = Paint().apply { color = BLUR_TINT }
        private val veilPaint = Paint().apply { color = VEIL_COLOR }
        private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)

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
                    drawIcon(canvas, rect)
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
            val avoid = keepClear?.let { shroud.cutouts + it } ?: shroud.cutouts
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
                LabelNote.EDGES_OPEN_IN -> context.getString(R.string.shield_label_edges_open_in, seconds)
                LabelNote.AD_ENDS_IN -> context.getString(R.string.shield_label_ad_ends_in, seconds)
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

        /** Item 18: label sizes. A quiet line, a smaller note, both scale with the font size. */
        const val LABEL_SP = 16f
        const val NOTE_SP = 14f
        const val NOTE_COLOR = 0xFFB4C2BC.toInt()
        const val LABEL_MARGIN_DP = 24f
        const val LABEL_GAP_DP = 12f
        const val LABEL_MAX_WIDTH_DP = 320f

        /** Item 27: the close-ad buttons, above the cover's lower edge; 48 dp touch targets. */
        const val EXIT_MARGIN_DP = 24f
        const val PANEL_PADDING_DP = 12f
        const val PANEL_RADIUS_DP = 16f
        const val BUTTON_GAP_DP = 8f
        const val BUTTON_PADDING_DP = 20f
        const val MIN_TOUCH_DP = 48f
        const val BUTTON_SP = 16f
        const val DISABLED_ALPHA = 0.5f
    }
}
