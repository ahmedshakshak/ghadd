package com.ghadd.feature.shield

import kotlin.math.abs

/**
 * How the content moved between two captures, measured on the frames alone (item 24, layer 3).
 * Screen pixels; positive [dy] is down. [confident] is false when the frames do not say it clearly:
 * a blank or repeating view, or content that changed instead of moving.
 */
internal data class ImageShift(
    val dx: Float,
    val dy: Float,
    val confident: Boolean,
    /** Mean gray difference of the best match, 0 to 255. */
    val cost: Float = 0f,
    val nanos: Long = 0L,
) {
    companion object {
        /** The same frame twice: nothing moved. */
        val NONE = ImageShift(0f, 0f, confident = true)
    }
}

/** The best shift of one profile against another. [shift] is in profile cells, with a sub-cell part. */
internal class Alignment(
    val shift: Float,
    val cost: Float,
    val confident: Boolean,
)

/**
 * Finds the scroll between two frames from their gray profiles (item 24, layer 3): the mean gray of
 * each row, and of each column. A scroll moves the row profile by the scrolled distance, so the
 * shift with the smallest difference is the move. Cheap: one pass over the pixels per frame, then a
 * coarse search on a 4x shorter profile and a fine search around its best match. Pure.
 */
internal object ShiftEstimator {
    /** The coarse search works on profiles this many times shorter. */
    const val COARSE = 4

    /** Coarse minima looked at closely. */
    const val CANDIDATES = 4

    /** Under this many coarse cells, every shift is tried at full length. */
    private const val MIN_COARSE_CELLS = 8

    /** A match must overlap at least this share of the profile. */
    const val MIN_OVERLAP_SHARE = 0.25f

    /** The best match must cost at most this share of the best one elsewhere: else the view repeats. */
    const val DISTINCT_RATIO = 0.6f

    /** Two matches closer in cost than this, in gray levels, are equally good. */
    const val MIN_COST_GAP = 0.05f

    /** Mean gray step between neighbouring rows below which a view is too plain to measure. */
    const val MIN_TEXTURE = 0.5f

    /** The best match must differ by at most this many times the profile's texture. */
    const val MAX_COST_TEXTURE = 1.5f

    /** Mean gray difference of a best match above which content changed rather than moved. */
    const val MAX_COST = 12f

    /**
     * Mean gray of each row from [top] to [bottom] (exclusive) over columns [left] to [right], every
     * second column. Into [out] from index 0.
     */
    fun rows(
        pixels: IntArray,
        width: Int,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        out: FloatArray,
    ) {
        val columns = ((right - left + 1) / 2).coerceAtLeast(1)
        for (y in top until bottom) {
            var sum = 0
            val row = y * width
            var x = left
            while (x < right) {
                sum += gray(pixels[row + x])
                x += 2
            }
            out[y - top] = sum.toFloat() / columns
        }
    }

    /**
     * Mean gray of each column from [left] to [right] (exclusive) over rows [top] to [bottom], every
     * second row. Into [out] from index 0.
     */
    fun columns(
        pixels: IntArray,
        width: Int,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        out: FloatArray,
    ) {
        for (x in left until right) out[x - left] = 0f
        var rows = 0
        var y = top
        while (y < bottom) {
            val row = y * width
            for (x in left until right) out[x - left] += gray(pixels[row + x]).toFloat()
            rows++
            y += 2
        }
        if (rows > 0) for (x in left until right) out[x - left] /= rows
    }

    /**
     * The shift s with cur[i] = prev[i - s] that fits best, for s in -[maxShift]..[maxShift], over
     * the first [n] cells. Null when no shift leaves enough overlap.
     */
    fun align(
        prev: FloatArray,
        cur: FloatArray,
        n: Int,
        maxShift: Int,
    ): Alignment? {
        val minOverlap = maxOf((n * MIN_OVERLAP_SHARE).toInt(), 8)
        val limit = minOf(maxShift, n - minOverlap)
        if (limit < 0) return null
        val texture = texture(cur, n)
        // Coarse: both profiles averaged over COARSE cells, every shift. Its best few minima are
        // looked at closely: a shift between two coarse cells can rank second there.
        val cn = n / COARSE
        val coarseLimit = limit / COARSE
        val centers =
            if (cn >= 2 * MIN_COARSE_CELLS && coarseLimit > 0) {
                val cp = shrink(prev, n)
                val cc = shrink(cur, n)
                val costs = FloatArray(2 * coarseLimit + 1) { cost(cp, cc, cn, it - coarseLimit, maxOf(minOverlap / COARSE, 2)) }
                costs.indices
                    .filter { i ->
                        costs[i] < Float.MAX_VALUE &&
                            (i == 0 || costs[i] <= costs[i - 1]) &&
                            (i == costs.lastIndex || costs[i] <= costs[i + 1])
                    }.sortedBy { costs[it] }
                    .take(CANDIDATES)
                    .map { (it - coarseLimit) * COARSE }
            } else {
                null
            }
        // Fine: every shift near each candidate, at full length; or every shift when the profile is short.
        val results = ArrayList<Pair<Int, Float>>(CANDIDATES)
        if (centers == null) {
            fine(prev, cur, n, -limit, limit, minOverlap)?.let(results::add)
        } else {
            for (c in centers) {
                fine(
                    prev,
                    cur,
                    n,
                    maxOf(-limit, c - COARSE - 1),
                    minOf(limit, c + COARSE + 1),
                    minOverlap,
                )?.let(results::add)
            }
        }
        val (best, bestCost) = results.minByOrNull { it.second } ?: return null
        // The best match elsewhere: a list of equal rows matches at many shifts.
        val other = results.filter { abs(it.first - best) > 2 * COARSE }.minOfOrNull { it.second } ?: Float.MAX_VALUE
        val sub = subCell(prev, cur, n, best, minOverlap, bestCost, limit)
        val distinct = other == Float.MAX_VALUE || bestCost + MIN_COST_GAP <= other * DISTINCT_RATIO
        val confident =
            texture >= MIN_TEXTURE &&
                distinct &&
                bestCost <= MAX_COST &&
                bestCost <= texture * MAX_COST_TEXTURE
        return Alignment(best + sub, bestCost, confident)
    }

    /** The cheapest shift in [from]..[to] with its cost, or null when none overlaps enough. */
    private fun fine(
        prev: FloatArray,
        cur: FloatArray,
        n: Int,
        from: Int,
        to: Int,
        minOverlap: Int,
    ): Pair<Int, Float>? {
        var best = 0
        var bestCost = Float.MAX_VALUE
        for (s in from..to) {
            val c = cost(prev, cur, n, s, minOverlap)
            if (c < bestCost) {
                bestCost = c
                best = s
            }
        }
        return if (bestCost == Float.MAX_VALUE) null else best to bestCost
    }

    /** Mean absolute difference of cur[i] and prev[i - s] where both exist; MAX_VALUE when they overlap too little. */
    private fun cost(
        prev: FloatArray,
        cur: FloatArray,
        n: Int,
        s: Int,
        minOverlap: Int,
    ): Float {
        val start = maxOf(0, s)
        val end = minOf(n, n + s)
        val overlap = end - start
        if (overlap < minOverlap) return Float.MAX_VALUE
        var sum = 0f
        for (i in start until end) sum += abs(cur[i] - prev[i - s])
        return sum / overlap
    }

    /** A parabola through the costs at best - 1, best and best + 1 gives the part between cells. */
    private fun subCell(
        prev: FloatArray,
        cur: FloatArray,
        n: Int,
        best: Int,
        minOverlap: Int,
        bestCost: Float,
        limit: Int,
    ): Float {
        if (best - 1 < -limit || best + 1 > limit) return 0f
        val left = cost(prev, cur, n, best - 1, minOverlap)
        val right = cost(prev, cur, n, best + 1, minOverlap)
        if (left == Float.MAX_VALUE || right == Float.MAX_VALUE) return 0f
        val curve = left - 2 * bestCost + right
        if (curve <= 0f) return 0f
        return ((left - right) / (2 * curve)).coerceIn(-0.5f, 0.5f)
    }

    /** Mean gray step between neighbouring cells. */
    private fun texture(
        values: FloatArray,
        n: Int,
    ): Float {
        if (n < 2) return 0f
        var sum = 0f
        for (i in 1 until n) sum += abs(values[i] - values[i - 1])
        return sum / (n - 1)
    }

    private fun shrink(
        values: FloatArray,
        n: Int,
    ): FloatArray {
        val out = FloatArray(n / COARSE)
        for (i in out.indices) {
            var sum = 0f
            for (k in 0 until COARSE) sum += values[i * COARSE + k]
            out[i] = sum / COARSE
        }
        return out
    }

    fun gray(p: Int): Int = ((p shr 16 and 0xFF) * 77 + (p shr 8 and 0xFF) * 150 + (p and 0xFF) * 29) shr 8
}
