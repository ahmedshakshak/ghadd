package com.ghadd.feature.shield.pause

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.Button
import androidx.core.content.ContextCompat
import androidx.core.graphics.withScale
import androidx.core.graphics.withTranslation
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import com.ghadd.core.model.BoundingBox
import com.ghadd.feature.shield.R
import kotlin.math.roundToInt

/** Sizes of the floating pause button and its X target, in dp (decision 0058). */
internal object PauseButtonSizes {
    /** The button's window: its touch target. */
    const val WINDOW_DP = 56f

    /** The round button drawn inside the window. */
    const val DISC_DP = 44f

    const val X_DP = 56f

    /** The X grows by this while the button is over it. */
    const val X_HOVER_SCALE = 1.25f

    /** From the bottom of the app area to the X. */
    const val X_MARGIN_DP = 40f

    /** A button whose centre is this near the centre of the X is on it. */
    const val X_REACH_DP = 52f
}

/** Draws the button in each look. The button and the copy that follows the finger share it. */
internal class PauseButtonPainter(
    private val context: Context,
) {
    var density = 1f
        private set

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG)
    private val digits =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
    private val shield: Drawable? = ContextCompat.getDrawable(context, R.drawable.ghadd_shield_cover)?.mutate()
    private val rect = RectF()

    /** Ghadd's Appearance choice: true is Dark, false is Light, null follows the phone. */
    var dark: Boolean? = null
        set(value) {
            if (field == value) return
            field = value
            reload()
        }

    var quietFill = 0
        private set
    private var quietMark = 0
    private var quietLine = 0
    var alertFill = 0
        private set
    private var alertMark = 0
    var xFill = 0
        private set
    var xMark = 0
        private set
    var xHoverFill = 0
        private set
    var xHoverMark = 0
        private set
    var messageFill = 0
        private set
    var messageText = 0
        private set

    init {
        reload()
    }

    /** Reads the colours and the density again: the Appearance choice, the phone's theme or the display changed. */
    fun reload() {
        density = context.resources.displayMetrics.density
        val themed = PauseButtonTheme.context(context, dark)
        quietFill = themed.getColor(R.color.pause_button_quiet_fill)
        quietMark = themed.getColor(R.color.pause_button_quiet_mark)
        quietLine = themed.getColor(R.color.pause_button_quiet_line)
        alertFill = themed.getColor(R.color.pause_button_alert_fill)
        alertMark = themed.getColor(R.color.pause_button_alert_mark)
        xFill = themed.getColor(R.color.pause_button_x_fill)
        xMark = themed.getColor(R.color.pause_button_x_mark)
        xHoverFill = themed.getColor(R.color.pause_button_x_hover_fill)
        xHoverMark = themed.getColor(R.color.pause_button_x_hover_mark)
        messageFill = themed.getColor(R.color.pause_button_message_fill)
        messageText = themed.getColor(R.color.pause_button_message_text)
    }

    /** The button centred on ([cx], [cy]). [lifted]: under the finger, so the quiet look is drawn opaque. */
    fun draw(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        look: PauseButtonLook,
        lifted: Boolean,
    ) {
        val radius = PauseButtonSizes.DISC_DP * density / 2f
        when (look) {
            PauseButtonLook.On -> drawQuiet(canvas, cx, cy, radius, lifted)
            is PauseButtonLook.Paused -> {
                drawAlertDisc(canvas, cx, cy, radius)
                drawPauseMark(canvas, cx, cy, look.minutesLeft)
            }
            PauseButtonLook.NotWorking -> {
                drawAlertDisc(canvas, cx, cy, radius)
                drawAttentionMark(canvas, cx, cy)
            }
        }
    }

    private fun drawQuiet(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        lifted: Boolean,
    ) {
        fill.color = quietFill
        fill.alpha = if (lifted) OPAQUE else QUIET_FILL_ALPHA
        canvas.drawCircle(cx, cy, radius, fill)
        val markAlpha = if (lifted) OPAQUE else QUIET_MARK_ALPHA
        line.color = quietLine
        line.alpha = markAlpha
        line.strokeWidth = density
        canvas.drawCircle(cx, cy, radius - density / 2f, line)
        val drawable = shield ?: return
        val half = (SHIELD_DP * density / 2f).roundToInt()
        drawable.setBounds(cx.roundToInt() - half, cy.roundToInt() - half, cx.roundToInt() + half, cy.roundToInt() + half)
        drawable.setTint(quietMark)
        drawable.alpha = markAlpha
        drawable.draw(canvas)
    }

    /** Opaque amber with a ring in the mark colour, so it stands out on light and on dark screens. */
    private fun drawAlertDisc(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
    ) {
        fill.color = alertMark
        fill.setShadowLayer(SHADOW_DP * density, 0f, density, SHADOW_COLOR)
        canvas.drawCircle(cx, cy, radius, fill)
        fill.clearShadowLayer()
        fill.color = alertFill
        canvas.drawCircle(cx, cy, radius - RING_DP * density, fill)
    }

    /** Two bars. With [minutes] they move up and the number sits below, in Latin digits (decision 0050). */
    private fun drawPauseMark(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        minutes: Int?,
    ) {
        mark.color = alertMark
        if (minutes == null) {
            drawBars(canvas, cx, cy, width = 5f * density, height = 17f * density)
            return
        }
        drawBars(canvas, cx, cy - 9f * density, width = 3f * density, height = 9f * density)
        digits.color = alertMark
        digits.textSize = DIGITS_DP * density
        val middle = cy + 8f * density
        canvas.drawText(minutes.toString(), cx, middle - (digits.ascent() + digits.descent()) / 2f, digits)
    }

    private fun drawBars(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        width: Float,
        height: Float,
    ) {
        val corner = width / 3f
        for (side in intArrayOf(-1, 1)) {
            val centre = cx + side * width
            rect.set(centre - width / 2f, cy - height / 2f, centre + width / 2f, cy + height / 2f)
            canvas.drawRoundRect(rect, corner, corner, mark)
        }
    }

    private fun drawAttentionMark(
        canvas: Canvas,
        cx: Float,
        cy: Float,
    ) {
        mark.color = alertMark
        val half = 2.25f * density
        rect.set(cx - half, cy - 11f * density, cx + half, cy + 3f * density)
        canvas.drawRoundRect(rect, half, half, mark)
        canvas.drawCircle(cx, cy + 8.5f * density, 2.75f * density, mark)
    }

    /** The X target centred in [target]. [hover]: the button is over it, so it grows and changes colour. */
    fun drawX(
        canvas: Canvas,
        target: BoundingBox,
        hover: Boolean,
    ) {
        val cx = (target.left + target.right) / 2f
        val cy = (target.top + target.bottom) / 2f
        val scale = if (hover) PauseButtonSizes.X_HOVER_SCALE else 1f
        // Inside withScale, "density" would be the canvas's own.
        val dp = density
        fill.color = if (hover) xHoverFill else xFill
        fill.setShadowLayer(SHADOW_DP * dp, 0f, dp, SHADOW_COLOR)
        line.color = if (hover) xHoverMark else xMark
        line.strokeWidth = 3f * dp
        line.strokeCap = Paint.Cap.ROUND
        val arm = 9f * dp
        canvas.withScale(scale, scale, cx, cy) {
            drawCircle(cx, cy, target.width / 2f, fill)
            fill.clearShadowLayer()
            drawLine(cx - arm, cy - arm, cx + arm, cy + arm, line)
            drawLine(cx - arm, cy + arm, cx + arm, cy - arm, line)
        }
        line.strokeCap = Paint.Cap.BUTT
    }

    private companion object {
        const val OPAQUE = 255

        /** "A little bit hidden": the quiet look lets the app show through. Its outline and mark stay easier to find. */
        const val QUIET_FILL_ALPHA = 140
        const val QUIET_MARK_ALPHA = 200
        const val SHIELD_DP = 26f
        const val RING_DP = 2f
        const val SHADOW_DP = 3f
        const val SHADOW_COLOR = 0x66000000
        const val DIGITS_DP = 14f
    }
}

/**
 * The floating pause button (decision 0058): Ghadd's own view in its own small window. It takes
 * the touches on itself only. A tap goes to [Listener.onTap]; a drag past the touch slop moves it.
 */
@SuppressLint("ViewConstructor")
internal class PauseButtonView(
    context: Context,
    private val painter: PauseButtonPainter,
    private val listener: Listener,
) : View(context) {
    interface Listener {
        fun onTap()

        fun onDragStart()

        /** [left], [top]: where the finger puts the window's top-left corner, in screen pixels. */
        fun onDrag(
            left: Float,
            top: Float,
        )

        fun onDrop()

        fun onDragCancel()

        /** The theme, the language, the font size or the screen changed. */
        fun onConfigurationChanged()
    }

    var look: PauseButtonLook = PauseButtonLook.On
        set(value) {
            if (field == value) return
            val described = describes(field) != describes(value)
            field = value
            if (described) describe()
            invalidate()
        }

    /** True while the copy in the drag layer shows the button. This view then draws nothing but keeps the gesture. */
    var ghost = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    private val gesture = TapOrDrag(ViewConfiguration.get(context).scaledTouchSlop.toFloat())
    private var grabX = 0f
    private var grabY = 0f

    init {
        isClickable = true
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        describe()
    }

    /** A screen reader says "button". */
    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        describe()
        listener.onConfigurationChanged()
    }

    /** The state, never the minutes: a ticking number would be read again and again. */
    private fun describe() {
        contentDescription = context.getString(describes(look))
        val action =
            when (look) {
                PauseButtonLook.On -> R.string.pause_button_action_pause
                is PauseButtonLook.Paused -> R.string.pause_button_action_resume
                PauseButtonLook.NotWorking -> R.string.pause_button_action_open
            }
        ViewCompat.replaceAccessibilityAction(this, AccessibilityActionCompat.ACTION_CLICK, context.getString(action), null)
    }

    private fun describes(look: PauseButtonLook): Int =
        when (look) {
            PauseButtonLook.On -> R.string.pause_button_on
            is PauseButtonLook.Paused -> R.string.pause_button_paused
            PauseButtonLook.NotWorking -> R.string.pause_button_not_working
        }

    override fun onDraw(canvas: Canvas) {
        if (ghost) return
        val cx = width / 2f
        val cy = height / 2f
        if (isPressed) {
            canvas.withScale(PRESSED_SCALE, PRESSED_SCALE, cx, cy) { painter.draw(this, cx, cy, look, lifted = false) }
        } else {
            painter.draw(canvas, cx, cy, look, lifted = false)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                gesture.down(event.rawX, event.rawY)
                grabX = event.x
                grabY = event.y
                press(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val wasDragging = gesture.dragging
                if (gesture.move(event.rawX, event.rawY)) {
                    if (!wasDragging) {
                        press(false)
                        listener.onDragStart()
                    }
                    listener.onDrag(event.rawX - grabX, event.rawY - grabY)
                }
            }
            MotionEvent.ACTION_UP -> {
                press(false)
                if (gesture.dragging) listener.onDrop() else performClick()
            }
            MotionEvent.ACTION_CANCEL -> {
                press(false)
                if (gesture.dragging) listener.onDragCancel()
            }
        }
        return true
    }

    /** Also what a screen reader's double-tap runs. */
    override fun performClick(): Boolean {
        super.performClick()
        listener.onTap()
        return true
    }

    private fun press(pressed: Boolean) {
        if (isPressed == pressed) return
        isPressed = pressed
        invalidate()
    }

    private companion object {
        const val PRESSED_SCALE = 0.92f
    }
}

/**
 * Shown only while the button is dragged, and for the message after a drop on the X (decision
 * 0058). One full-screen window that takes no touches. It draws the X target and the button under
 * the finger, so the button's own window does not move until the drop.
 */
@SuppressLint("ViewConstructor")
internal class PauseDragLayer(
    context: Context,
    private val painter: PauseButtonPainter,
) : View(context) {
    var look: PauseButtonLook = PauseButtonLook.On
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** The X target, screen pixels. Null: not drawn. */
    var target: BoundingBox? = null
        set(value) {
            field = value
            invalidate()
        }

    /** The button is over the X. */
    var hover = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** Where the button under the finger is drawn: its window's top-left, screen pixels. Null: not drawn. */
    var spot: PauseButtonSpot? = null
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** The frame of the message, screen pixels, while one shows. */
    var messageBox: BoundingBox? = null
        private set

    /** Runs once, after this layer's first frame is on the screen. */
    var onFirstFrame: (() -> Unit)? = null

    private var messageLayout: StaticLayout? = null
    private val messagePaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pill = RectF()
    private val location = IntArray(2)

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.registerFrameCommitCallback {
            post {
                onFirstFrame?.invoke()
                onFirstFrame = null
            }
        }
    }

    /**
     * Replaces the X and the button with [text], above the bottom of [area]. A screen reader reads
     * it once: the layer becomes a polite live region, like the shield's cover labels.
     */
    fun showMessage(
        text: String,
        area: BoundingBox,
    ) {
        target = null
        spot = null
        val density = painter.density
        val padX = MESSAGE_PAD_X_DP * density
        val padY = MESSAGE_PAD_Y_DP * density
        val side = MESSAGE_SIDE_DP * density
        messagePaint.color = painter.messageText
        messagePaint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, MESSAGE_SP, resources.displayMetrics)
        val room = (minOf(area.width - 2 * side, MESSAGE_MAX_DP * density) - 2 * padX).toInt().coerceAtLeast(1)
        val width = minOf(room, Layout.getDesiredWidth(text, messagePaint).toInt() + 1)
        val layout =
            StaticLayout.Builder
                .obtain(text, 0, text.length, messagePaint, width)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
                .build()
        messageLayout = layout
        val centre = (area.left + area.right) / 2f
        val bottom = area.bottom - PauseButtonSizes.X_MARGIN_DP * density
        val halfWidth = width / 2f + padX
        messageBox = BoundingBox(centre - halfWidth, maxOf(area.top, bottom - layout.height - 2 * padY), centre + halfWidth, bottom)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        contentDescription = text
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        // Boxes are screen pixels; shift them into this window.
        getLocationOnScreen(location)
        canvas.withTranslation(-location[0].toFloat(), -location[1].toFloat()) {
            target?.let { painter.drawX(this, it, hover) }
            spot?.let {
                val half = PauseButtonSizes.WINDOW_DP * painter.density / 2f
                painter.draw(this, it.left + half, it.top + half, look, lifted = true)
            }
            drawMessage(this)
        }
    }

    private fun drawMessage(canvas: Canvas) {
        val box = messageBox ?: return
        val layout = messageLayout ?: return
        val density = painter.density
        pill.set(box.left, box.top, box.right, box.bottom)
        pillPaint.color = painter.messageFill
        messagePaint.color = painter.messageText
        val corner = MESSAGE_CORNER_DP * density
        canvas.drawRoundRect(pill, corner, corner, pillPaint)
        canvas.withTranslation(box.left + MESSAGE_PAD_X_DP * density, box.top + MESSAGE_PAD_Y_DP * density) { layout.draw(this) }
    }

    private companion object {
        const val MESSAGE_SP = 14f
        const val MESSAGE_PAD_X_DP = 16f
        const val MESSAGE_PAD_Y_DP = 12f
        const val MESSAGE_SIDE_DP = 16f
        const val MESSAGE_MAX_DP = 360f
        const val MESSAGE_CORNER_DP = 12f
    }
}
