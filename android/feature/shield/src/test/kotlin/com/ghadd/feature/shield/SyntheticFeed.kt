package com.ghadd.feature.shield

import com.ghadd.core.detection.PixelFrame
import kotlin.math.sin
import kotlin.random.Random

/**
 * A feed-like page for frame-shift tests (item 24): blocks of text lines, photos and gaps. Seeded,
 * so every run draws the same page. Rows are gray ARGB pixels, [width] wide.
 */
internal class SyntheticFeed(
    val width: Int,
    length: Int,
    seed: Long,
) {
    private val rows: Array<IntArray>

    init {
        val random = Random(seed)
        val out = ArrayList<IntArray>(length)
        while (out.size < length) {
            when (random.nextInt(3)) {
                0 -> text(random, out)
                1 -> photo(random, out)
                else -> gap(random, out)
            }
        }
        rows = out.take(length).toTypedArray()
    }

    val length: Int get() = rows.size

    /**
     * Draws the page into [frame], scrolled down by [scroll] rows and moved right by [shiftX]
     * columns, below a plain top bar of [bar] rows that does not scroll.
     */
    fun paint(
        frame: PixelFrame,
        scroll: Int,
        bar: Int = 0,
        shiftX: Int = 0,
    ) {
        for (y in 0 until frame.height) {
            val line = y * frame.width
            if (y < bar) {
                for (x in 0 until frame.width) frame.pixels[line + x] = BAR
                continue
            }
            val row = rows[(y - bar + scroll).coerceIn(0, rows.size - 1)]
            for (x in 0 until frame.width) frame.pixels[line + x] = row[Math.floorMod(x - shiftX, width).coerceAtMost(row.size - 1)]
        }
    }

    private fun text(
        random: Random,
        out: MutableList<IntArray>,
    ) {
        repeat(random.nextInt(2, 7)) {
            val ink = random.nextInt(30, 90)
            val end = (width * random.nextDouble(0.4, 1.0)).toInt()
            repeat(random.nextInt(12, 22)) { r ->
                out.add(IntArray(width) { x -> gray(if (x in 16 until end && (x / 7 + r) % 3 != 0) ink else PAPER) })
            }
            repeat(random.nextInt(6, 14)) { out.add(IntArray(width) { gray(PAPER) }) }
        }
    }

    private fun photo(
        random: Random,
        out: MutableList<IntArray>,
    ) {
        val height = random.nextInt(120, 400)
        val phase = random.nextDouble(0.0, 6.0)
        val tone = random.nextInt(60, 180)
        // Column texture of its own, so a photo moved sideways can be told apart from itself.
        val columns = IntArray(width) { random.nextInt(-20, 20) }
        for (r in 0 until height) {
            val base = tone + 50 * sin(phase + r / 23.0) + 25 * sin(r / 7.0 + phase * 2)
            val noise = random.nextInt(-12, 12)
            out.add(IntArray(width) { x -> gray((base + 30 * sin(x / 31.0 + r / 57.0) + noise + columns[x]).toInt()) })
        }
    }

    private fun gap(
        random: Random,
        out: MutableList<IntArray>,
    ) {
        repeat(random.nextInt(10, 40)) { out.add(IntArray(width) { gray(PAPER) }) }
        out.add(IntArray(width) { gray(SEPARATOR) })
    }

    companion object {
        private const val PAPER = 248
        private const val SEPARATOR = 210
        private const val BAR = 0xFF3B5998.toInt()

        fun gray(level: Int): Int {
            val g = level.coerceIn(0, 255)
            return (0xFF shl 24) or (g shl 16) or (g shl 8) or g
        }
    }
}
