package com.ghadd.feature.shield

import com.ghadd.core.detection.PixelFrame

/**
 * Item 23: tells a loading frame from content. A full-screen ad often starts with a black, white or
 * single-colour frame. The detector finds nobody there, yet that proves nothing about the ad.
 */
internal object BlankFrame {
    /** Samples per side of the grid that is read. */
    const val GRID = 48

    /** Gray levels per histogram bucket. */
    private const val BUCKET = 4

    /** Neighbouring buckets that count as one colour: 24 gray levels. */
    private const val BAND_BUCKETS = 6

    /** A frame is blank when this share of its samples sits in one band of gray. */
    const val UNIFORM_SHARE = 0.95f

    /** True when [frame] is mostly one flat colour: blank, black or a plain loading screen. */
    fun isBlank(frame: PixelFrame): Boolean {
        if (frame.width <= 0 || frame.height <= 0) return true
        val histogram = IntArray(256 / BUCKET)
        var samples = 0
        for (gy in 0 until GRID) {
            val y = ((gy * 2 + 1) * frame.height / (GRID * 2)).coerceAtMost(frame.height - 1)
            for (gx in 0 until GRID) {
                val x = ((gx * 2 + 1) * frame.width / (GRID * 2)).coerceAtMost(frame.width - 1)
                histogram[frame.gray(x, y) / BUCKET]++
                samples++
            }
        }
        var band = 0
        for (i in 0 until BAND_BUCKETS) band += histogram[i]
        var best = band
        for (i in BAND_BUCKETS until histogram.size) {
            band += histogram[i] - histogram[i - BAND_BUCKETS]
            if (band > best) best = band
        }
        return best >= samples * UNIFORM_SHARE
    }
}
