package com.ghadd.feature.shield

import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.policy.XMatch
import com.ghadd.core.policy.XShapeDetector
import java.util.Locale
import kotlin.math.roundToInt

/** Item 27: the four corners of an ad window, where close buttons sit. */
internal enum class Corner(
    val code: String,
) {
    TOP_LEFT("tl"),
    TOP_RIGHT("tr"),
    BOTTOM_LEFT("bl"),
    BOTTOM_RIGHT("br"),
}

/**
 * One corner's X search: the best match there, found or a near miss, or null when no shape came
 * close. [bounds] is the button area around a found X, in screen pixels; null when none was found.
 */
internal data class CornerGlyph(
    val corner: Corner,
    val match: XMatch?,
    val bounds: BoundingBox?,
) {
    val found: Boolean get() = bounds != null
}

/** Item 27: the X search over the four corners of one frame. */
internal data class GlyphSearch(
    val corners: List<CornerGlyph>,
) {
    /** The button area of the best X found, or null. */
    val best: BoundingBox?
        get() = corners.filter { it.found }.maxByOrNull { it.match?.score ?: 0f }?.bounds

    /** For the debug log: "tl found 0.86 (980,120 64x64) tr none 0.31 bl none - br none -". */
    fun describe(): String =
        corners.joinToString(" ") { c ->
            val score = c.match?.let { String.format(Locale.ROOT, "%.2f", it.score) } ?: "-"
            val where =
                c.bounds?.let { b ->
                    " (${b.left.roundToInt()},${b.top.roundToInt()} ${b.width.roundToInt()}x${b.height.roundToInt()})"
                } ?: ""
            "${c.corner.code} ${if (c.found) "found" else "none"} $score$where"
        }
}

/**
 * Item 27 (decision 0014): looks for an X close glyph in each corner of an ad window's frame.
 * Corner areas and glyph sizes are in dp, so phones of any density are searched alike. Runs on the
 * inference thread; not thread-safe.
 */
internal class CornerGlyphSearch {
    private var gray = IntArray(0)
    private val work = XShapeDetector.Workspace()

    /** [density]: screen pixels per dp. */
    fun search(
        frame: PixelFrame,
        density: Float,
    ): GlyphSearch {
        val perDp = density / frame.screenScale
        val shorter = minOf(frame.width, frame.height)
        val side = (AREA_DP * perDp).roundToInt().coerceAtMost(shorter / 2).coerceAtMost(XShapeDetector.MAX_SIDE)
        if (side < XShapeDetector.MIN_SIDE) return GlyphSearch(Corner.entries.map { CornerGlyph(it, null, null) })
        if (gray.size < side * side) gray = IntArray(side * side)
        val scales = IntArray(SCALES_DP.size) { (SCALES_DP[it] * perDp).roundToInt().coerceAtLeast(2) }
        val minGlyph = (MIN_GLYPH_DP * perDp).roundToInt().coerceAtLeast(MIN_GLYPH_PX)
        val maxGlyph = (MAX_GLYPH_DP * perDp).roundToInt().coerceIn(minGlyph, side)
        val corners =
            Corner.entries.map { corner ->
                val left = if (corner == Corner.TOP_LEFT || corner == Corner.BOTTOM_LEFT) 0 else frame.width - side
                val top = if (corner == Corner.TOP_LEFT || corner == Corner.TOP_RIGHT) 0 else frame.height - side
                for (y in 0 until side) for (x in 0 until side) gray[y * side + x] = frame.gray(left + x, top + y)
                val match = XShapeDetector.find(gray, side, side, scales, minGlyph, maxGlyph, work)
                CornerGlyph(corner, match, match?.takeIf { it.found }?.let { buttonArea(frame, left + it.left, top + it.top, it) })
            }
        return GlyphSearch(corners)
    }

    /** The X grown to the button around it (circles behind an X are about twice its size), on the screen. */
    private fun buttonArea(
        frame: PixelFrame,
        left: Int,
        top: Int,
        match: XMatch,
    ): BoundingBox {
        val grow = maxOf(match.width, match.height) * BUTTON_GROW
        val l = (left - grow).coerceAtLeast(0f)
        val t = (top - grow).coerceAtLeast(0f)
        val r = (left + match.width + grow).coerceAtMost(frame.width.toFloat())
        val b = (top + match.height + grow).coerceAtMost(frame.height.toFloat())
        return BoundingBox(frame.toScreenX(l), frame.toScreenY(t), frame.toScreenX(r), frame.toScreenY(b))
    }

    companion object {
        /** Each corner area's side. Ad close buttons sit within about 100 dp of a corner. */
        const val AREA_DP = 112f

        /** Neighbourhood sizes the glyph is compared with: small, medium and large close buttons. */
        val SCALES_DP = floatArrayOf(16f, 28f, 44f)

        /** X glyphs from this size (a tiny button) up to [MAX_GLYPH_DP] (a large one). */
        const val MIN_GLYPH_DP = 6f
        const val MAX_GLYPH_DP = 48f
        const val MIN_GLYPH_PX = 5

        /** The cut-out shows the X and the circle or square drawn around it: half the X's size on each side. */
        const val BUTTON_GROW = 0.5f
    }
}
