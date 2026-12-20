package com.ghadd.feature.shield

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import androidx.core.graphics.withTranslation
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.FrostAvailability
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.withTimeoutOrNull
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
    /** Decision 0061: frosted windows shown now and blur on or off, for logs. */
    private val onFrost: (String) -> Unit = {},
    /** Decision 0061: blur across windows went on or off. */
    private val onBlurChange: (FrostAvailability) -> Unit = {},
) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private var view: OverlayView? = null

    // Decision 0061: frosted covers. A few windows under the overlay blur what is behind each cover.
    private val handler = Handler(Looper.getMainLooper())
    private val blur =
        CrossWindowBlur(context) {
            onBlurChange(availability())
            replan()
        }
    private val planner = FrostPlanner()
    private var pool: List<FrostWindow>? = null
    private var frostWanted = false

    /** Android refused a frosted window: the covers stay solid until the shield starts again. */
    private var poolFailed = false
    private var current: OverlayScene = OverlayScene.EMPTY
    private val retry = Runnable { replan() }
    private var frostNote: String? = null

    /** Decision 0061: listens for blur going on or off, and reports where it stands now. */
    fun start() {
        blur.start()
        onBlurChange(availability())
    }

    private fun availability(): FrostAvailability = blur.availability

    fun render(scene: OverlayScene) {
        current = scene
        // An empty scene from the controller still says the look, so the windows are ready before the first cover.
        if (scene.frost != null) {
            frostWanted = true
        } else if (!scene.isEmpty) {
            frostWanted = false
        }
        val glass = frost(scene)
        if (scene.isEmpty && view == null) return
        val v = view ?: attach() ?: return
        v.show(scene, glass)
        // A hidden window has no surface, so an empty overlay costs no composition.
        v.visibility = if (scene.isEmpty) View.GONE else View.VISIBLE
    }

    /**
     * Decision 0061: the user's look. Frosted adds the windows now if the overlay shows nothing, so
     * the first cover does not wait for them.
     */
    fun prepare(frosted: Boolean) {
        if (!frosted || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        frostWanted = true
        if (pool == null && !poolFailed) addPool()
    }

    private fun replan() {
        handler.removeCallbacks(retry)
        render(current)
    }

    /**
     * Decision 0061: plans the frosted windows for [scene] and returns where each cover is glass.
     * The windows must sit under the overlay, so they are added while the overlay shows nothing.
     */
    private fun frost(scene: OverlayScene): Map<FrostKey, BoundingBox> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return emptyMap()
        if (frostWanted && pool == null && !poolFailed) addPool()
        val windows = pool ?: return emptyMap()
        val available = blur.enabled
        val corner = PERSON_CORNER_DP * context.resources.displayMetrics.density
        val frame = planner.plan(FrostTargets.of(scene, corner), available, SystemClock.uptimeMillis(), scene.frost?.radiusPx ?: 0)
        for (op in frame.ops) {
            val window = windows.getOrNull(op.slot) ?: continue
            when (op) {
                is FrostOp.Place -> window.place(op.rect, op.cornerPx, op.radiusPx) { if (planner.confirm(op.slot, op.rect)) replan() }
                is FrostOp.Hide -> window.hide()
            }
        }
        handler.removeCallbacks(retry)
        // Never sooner than the next frame: a plan must not spin the main thread.
        frame.retryAtMillis?.let { handler.postAtTime(retry, maxOf(it, SystemClock.uptimeMillis() + MIN_RETRY_MILLIS)) }
        val note = "frost windows ${planner.windowsUp}, glass ${frame.glass.size}, blur ${if (available) "on" else "off"}"
        if (scene.frost != null && note != frostNote) {
            frostNote = note
            onFrost(note)
        }
        return frame.glass
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun addPool() {
        val v = view
        // A shown overlay cannot go below new windows without a gap, so wait until it shows nothing.
        if (v != null && v.visibility == View.VISIBLE) return
        if (v != null) detachOverlay()
        val start = SystemClock.uptimeMillis()
        val windows = List(FrostTargets.MAX_WINDOWS) { FrostWindow(context, COVER_COLOR) }
        if (windows.all { it.add() }) {
            pool = windows
            onFrost("frost windows added: ${windows.size} in ${SystemClock.uptimeMillis() - start} ms")
        } else {
            windows.forEach { it.remove() }
            poolFailed = true
        }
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

    /** Removes the windows. The next non-empty scene adds them again. */
    fun detach() {
        detachOverlay()
        handler.removeCallbacks(retry)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) pool?.forEach { it.remove() }
        pool = null
        planner.reset()
        blur.stop()
        poolFailed = false
        current = OverlayScene.EMPTY
    }

    private fun detachOverlay() {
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
        private var scene: OverlayScene = OverlayScene.EMPTY

        /** Decision 0061: where each frosted cover is glass. Solid everywhere else. */
        private var glass: Map<FrostKey, BoundingBox> = emptyMap()

        fun show(
            scene: OverlayScene,
            glass: Map<FrostKey, BoundingBox>,
        ) {
            if (this.scene == scene && this.glass == glass) return
            this.scene = scene
            this.glass = glass
            announce(scene.shroud?.label ?: scene.posts.firstOrNull()?.label)
            invalidate()
        }

        init {
            // Item 18: TalkBack reads a new label once. Countdowns tick without a new announcement.
            accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        }

        private val density = resources.displayMetrics.density
        private val coverPaint = Paint().apply { color = COVER_COLOR }
        private val tintPaint = Paint().apply { color = BLUR_TINT }
        private val frostPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = FROST_TINT }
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
            // Decision 0060: an ad peek. The window keeps its surface, so the covers come back in one frame.
            if (current.peek) return
            if (glass.isNotEmpty()) {
                drawFrosted(canvas, current)
                return
            }
            used.clear()
            for (patch in current.patches) {
                rect.set(patch.box)
                val blur = patch.blur
                if (current.style == HideStyle.BLUR && blur != null) {
                    used.add(patch.trackId)
                    canvas.drawBitmap(blurBitmap(patch.trackId, blur), null, rect, bitmapPaint)
                    canvas.drawRect(rect, tintPaint)
                } else {
                    val radius = PERSON_CORNER_DP * density
                    canvas.drawRoundRect(rect, radius, radius, coverPaint)
                    drawIcon(canvas, rect)
                }
            }
            blurBitmaps.keys.retainAll(used)
            for (veil in current.veils) {
                rect.set(veil)
                canvas.drawRect(rect, veilPaint)
            }
            // Decision 0049: Sponsored posts look like the window's cover-first, at their own frames.
            for (post in current.posts) drawShroud(canvas, post)
            current.shroud?.let { drawShroud(canvas, it) }
            // Developer view last, on top of every cover: outlines and text only (decision 0044).
            for (mark in current.marks) drawMark(canvas, mark)
        }

        /**
         * Decision 0061: the scene with frosted covers. Glass parts show the blur of the window below,
         * under a light tint. Every other part of a cover is drawn solid, as before. Icons and labels
         * go on top.
         */
        private fun drawFrosted(
            canvas: Canvas,
            current: OverlayScene,
        ) {
            used.clear()
            val radius = PERSON_CORNER_DP * density
            canvas.withSave {
                for (g in glass.values) {
                    rect.set(g)
                    clipOutRect(rect)
                }
                for (patch in current.patches) {
                    rect.set(patch.box)
                    val blur = patch.blur
                    if (current.style == HideStyle.BLUR && blur != null) {
                        used.add(patch.trackId)
                        drawBitmap(blurBitmap(patch.trackId, blur), null, rect, bitmapPaint)
                        drawRect(rect, tintPaint)
                    } else {
                        drawRoundRect(rect, radius, radius, coverPaint)
                    }
                }
                for (veil in current.veils) {
                    rect.set(veil)
                    drawRect(rect, veilPaint)
                }
                for (post in current.posts) fillShroud(this, post)
                current.shroud?.let { fillShroud(this, it) }
            }
            blurBitmaps.keys.retainAll(used)
            for ((key, g) in glass) {
                val cover = coverOf(current, key) ?: continue
                canvas.withSave {
                    rect.set(g)
                    clipRect(rect)
                    rect.set(cover)
                    val r = if (key is FrostKey.Person) radius else 0f
                    drawRoundRect(rect, r, r, frostPaint)
                }
            }
            val shroud = current.shroud
            for (patch in current.patches) {
                if (current.style == HideStyle.BLUR && patch.blur != null && FrostKey.Person(patch.trackId) !in glass) continue
                // The window cover is drawn over people: their icons must not show on it.
                if (shroud != null && underShroud(patch.box, shroud)) continue
                rect.set(patch.box)
                drawIcon(canvas, rect)
            }
            for (post in current.posts) {
                // The window cover is drawn over the posts: a post's label must not show on it.
                if (shroud == null || shroud.bounds.intersection(post.bounds) == 0f) labelShroud(canvas, post)
            }
            shroud?.let { labelShroud(canvas, it) }
            for (mark in current.marks) drawMark(canvas, mark)
        }

        private fun underShroud(
            box: BoundingBox,
            shroud: Shroud,
        ): Boolean {
            val x = (box.left + box.right) / 2
            val y = (box.top + box.bottom) / 2
            val b = shroud.bounds
            if (x < b.left || x >= b.right || y < b.top || y >= b.bottom) return false
            return shroud.cutouts.none { x >= it.left && x < it.right && y >= it.top && y < it.bottom }
        }

        private fun coverOf(
            current: OverlayScene,
            key: FrostKey,
        ): BoundingBox? =
            when (key) {
                is FrostKey.Person -> current.patches.firstOrNull { it.trackId == key.trackId }?.box
                is FrostKey.Post -> current.posts.getOrNull(key.index)?.bounds
                is FrostKey.Shroud -> current.shroud?.bounds
            }

        private fun fillShroud(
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
        }

        private fun labelShroud(
            canvas: Canvas,
            shroud: Shroud,
        ) {
            val label = shroud.label
            if (label == null || !drawLabel(canvas, shroud, label)) {
                rect.set(shroud.bounds)
                drawIcon(canvas, rect)
            }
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
            fillShroud(canvas, shroud)
            labelShroud(canvas, shroud)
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

    companion object {
        private const val TAG = "GhaddOverlay"

        /** Decision 0060: a frame is drawn within a few display frames; past this the peek goes on without the time. */
        const val DRAWN_TIMEOUT_MILLIS = 100L

        /** Calm slate green, fully opaque. [CoverInFrame] looks for it in a peek frame (decision 0060). */
        const val COVER_COLOR = CoverColors.SOLID

        private const val MIN_RETRY_MILLIS = 16L

        const val BLUR_TINT = CoverColors.BLUR_TINT
        const val FROST_TINT = CoverColors.FROST_TINT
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
