package com.ghadd.feature.shield.pause

import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.FilterSettings
import com.ghadd.feature.shield.ShieldState
import com.ghadd.feature.shield.ShieldStatus
import kotlin.math.ceil
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** The one quick pause (decisions 0031, 0058). The notification button and the floating button share it. */
object QuickPause {
    val DURATION: Duration = 15.minutes
}

/** When the floating pause button shows (decision 0058). */
internal object PauseButtonRules {
    /**
     * The switch, the X flag, the screen and the lock decide. The shield's state does not: the button
     * also shows while the shield is paused or cannot work. No settings yet means first run is not done.
     */
    fun shows(
        settings: FilterSettings?,
        screenOn: Boolean,
        locked: Boolean,
    ): Boolean = settings?.pauseButtonShown == true && screenOn && !locked
}

/** How the floating pause button looks (decision 0058). */
internal sealed interface PauseButtonLook {
    /** The shield is on: quiet and partly see-through. */
    data object On : PauseButtonLook

    /** The user paused the shield: a strong colour. [minutesLeft] is null for a pause with no end, or a long one. */
    data class Paused(
        val minutesLeft: Int?,
    ) : PauseButtonLook

    /** The shield cannot hide people (no models): a strong colour and an attention mark. */
    data object NotWorking : PauseButtonLook

    companion object {
        /** Two digits fit the button. A longer pause shows the pause mark alone. */
        const val MAX_MINUTES_SHOWN = 99

        private const val MINUTE_MILLIS = 60_000.0

        fun of(
            state: ShieldState,
            nowMillis: Long,
        ): PauseButtonLook =
            when (state) {
                is ShieldState.PausedByUser -> paused(state.untilMillis, nowMillis)
                ShieldState.ModelsMissing, ShieldState.Disabled -> NotWorking
                // Resting (the home screen, an ignored app, Ghadd in front) is the shield doing its job.
                is ShieldState.Running, ShieldState.Paused -> On
            }

        private fun paused(
            untilMillis: Long?,
            nowMillis: Long,
        ): PauseButtonLook {
            if (untilMillis == null) return Paused(null)
            val left = untilMillis - nowMillis
            // The pause is over; the shield's state follows in a moment.
            if (left <= 0) return On
            val minutes = ceil(left / MINUTE_MILLIS).toInt()
            return Paused(minutes.takeIf { it <= MAX_MINUTES_SHOWN })
        }
    }
}

/** What a tap on the floating pause button does (decision 0058). */
internal enum class PauseButtonTap {
    PAUSE,
    RESUME,
    ;

    companion object {
        /** A pause of any kind is resumed. Every other state is paused for [QuickPause.DURATION]. */
        fun of(state: ShieldState): PauseButtonTap = if (state is ShieldState.PausedByUser) RESUME else PAUSE
    }
}

/** Runs a tap through the shield's one pause path, [ShieldStatus]. Home and the notification use the same. */
internal class PauseButtonActions(
    private val pause: (Duration) -> Unit = { ShieldStatus.pause(it) },
    private val resume: () -> Unit = ShieldStatus::resume,
) {
    fun onTap(state: ShieldState): PauseButtonTap {
        val tap = PauseButtonTap.of(state)
        when (tap) {
            PauseButtonTap.PAUSE -> pause(QuickPause.DURATION)
            PauseButtonTap.RESUME -> resume()
        }
        return tap
    }
}

/**
 * Tells a tap from a drag by the system touch slop (decision 0058). A finger that leaves the slop
 * circle drags, also when it comes back.
 */
internal class TapOrDrag(
    private val slop: Float,
) {
    private var downX = 0f
    private var downY = 0f

    var dragging = false
        private set

    fun down(
        x: Float,
        y: Float,
    ) {
        downX = x
        downY = y
        dragging = false
    }

    /** True once the gesture is a drag. */
    fun move(
        x: Float,
        y: Float,
    ): Boolean {
        if (!dragging) {
            val dx = x - downX
            val dy = y - downY
            dragging = dx * dx + dy * dy > slop * slop
        }
        return dragging
    }
}

/**
 * Where the button sits: its share of the free travel inside the app area, 0 to 1 on each axis.
 * A share keeps its edge after a rotation.
 */
internal data class PauseButtonPosition(
    val x: Float,
    val y: Float,
)

/** The top-left corner of the button's window, in screen pixels. */
internal data class PauseButtonSpot(
    val left: Float,
    val top: Float,
)

/** Pure geometry of the floating pause button and its X target (decision 0058). Screen pixels. */
internal object PauseButtonLayout {
    /** A new button sits at the end edge, a little above the middle. */
    private const val DEFAULT_Y = 0.3f

    /** [left], [top] moved so a square of [size] stays inside [area]. An area smaller than the square pins it to the area's start. */
    fun clamp(
        left: Float,
        top: Float,
        size: Float,
        area: BoundingBox,
    ): PauseButtonSpot =
        PauseButtonSpot(
            left.coerceIn(area.left, maxOf(area.left, area.right - size)),
            top.coerceIn(area.top, maxOf(area.top, area.bottom - size)),
        )

    /** The spot of [position] in [area]. Null is the default: the end edge, which is the left one in [rtl]. */
    fun place(
        position: PauseButtonPosition?,
        size: Float,
        area: BoundingBox,
        rtl: Boolean,
    ): PauseButtonSpot {
        val p = position ?: PauseButtonPosition(if (rtl) 0f else 1f, DEFAULT_Y)
        val travelX = (area.width - size).coerceAtLeast(0f)
        val travelY = (area.height - size).coerceAtLeast(0f)
        return clamp(area.left + share(p.x) * travelX, area.top + share(p.y) * travelY, size, area)
    }

    /** The position to save for a button at [spot]. */
    fun position(
        spot: PauseButtonSpot,
        size: Float,
        area: BoundingBox,
    ): PauseButtonPosition {
        val travelX = area.width - size
        val travelY = area.height - size
        return PauseButtonPosition(
            if (travelX > 0f) share((spot.left - area.left) / travelX) else 0f,
            if (travelY > 0f) share((spot.top - area.top) / travelY) else 0f,
        )
    }

    fun box(
        spot: PauseButtonSpot,
        size: Float,
    ): BoundingBox = BoundingBox(spot.left, spot.top, spot.left + size, spot.top + size)

    /** The X target: a square of [size] at the bottom centre of [area], [margin] above its bottom edge. */
    fun xTarget(
        area: BoundingBox,
        size: Float,
        margin: Float,
    ): BoundingBox {
        val centre = (area.left + area.right) / 2f
        val bottom = maxOf(area.top + size, area.bottom - margin)
        return BoundingBox(centre - size / 2f, bottom - size, centre + size / 2f, bottom)
    }

    /** True when the centre of [button] is within [reach] of the centre of [target]: a drop here hides the button. */
    fun onX(
        button: BoundingBox,
        target: BoundingBox,
        reach: Float,
    ): Boolean {
        val dx = (button.left + button.right) / 2f - (target.left + target.right) / 2f
        val dy = (button.top + button.bottom) / 2f - (target.top + target.bottom) / 2f
        return dx * dx + dy * dy <= reach * reach
    }

    /** The spot that puts a button of [size] on the centre of [target]. */
    fun centredOn(
        target: BoundingBox,
        size: Float,
    ): PauseButtonSpot = PauseButtonSpot((target.left + target.right - size) / 2f, (target.top + target.bottom - size) / 2f)

    private fun share(value: Float): Float = if (value.isNaN()) 0f else value.coerceIn(0f, 1f)
}
