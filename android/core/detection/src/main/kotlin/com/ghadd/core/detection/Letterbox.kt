package com.ghadd.core.detection

import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Maps a source rectangle of a frame into a square model input of side [size], keeping the
 * aspect ratio and padding the rest (letterbox). Reused between frames; [set] changes it.
 */
class Letterbox {
    var size: Int = 0
        private set
    var srcLeft: Float = 0f
        private set
    var srcTop: Float = 0f
        private set
    var srcWidth: Float = 0f
        private set
    var srcHeight: Float = 0f
        private set

    /** Model pixels per source pixel. */
    var scale: Float = 1f
        private set
    var contentWidth: Int = 0
        private set
    var contentHeight: Int = 0
        private set
    var padLeft: Int = 0
        private set
    var padTop: Int = 0
        private set

    fun set(
        srcLeft: Float,
        srcTop: Float,
        srcWidth: Float,
        srcHeight: Float,
        size: Int,
    ): Letterbox {
        require(srcWidth > 0f && srcHeight > 0f) { "source must not be empty" }
        require(size > 0) { "size must be positive" }
        this.size = size
        this.srcLeft = srcLeft
        this.srcTop = srcTop
        this.srcWidth = srcWidth
        this.srcHeight = srcHeight
        scale = min(size / srcWidth, size / srcHeight)
        contentWidth = (srcWidth * scale).roundToInt().coerceIn(1, size)
        contentHeight = (srcHeight * scale).roundToInt().coerceIn(1, size)
        padLeft = (size - contentWidth) / 2
        padTop = (size - contentHeight) / 2
        return this
    }

    fun toSourceX(modelX: Float): Float = srcLeft + (modelX - padLeft) / scale

    fun toSourceY(modelY: Float): Float = srcTop + (modelY - padTop) / scale

    fun toModelX(sourceX: Float): Float = (sourceX - srcLeft) * scale + padLeft

    fun toModelY(sourceY: Float): Float = (sourceY - srcTop) * scale + padTop
}

/**
 * One model input tensor, NHWC with 3 channels. Holds floats for `float32` models and bytes for
 * 8-bit models. Allocated once per model and reused for every frame.
 */
class TensorInput(
    val type: ModelSpec.InputType,
    val size: Int,
) {
    val elements: Int = size * size * CHANNELS
    val floats: FloatArray = if (type == ModelSpec.InputType.FLOAT32) FloatArray(elements) else EMPTY_FLOATS
    val bytes: ByteArray = if (type == ModelSpec.InputType.FLOAT32) EMPTY_BYTES else ByteArray(elements)

    companion object {
        const val CHANNELS = 3
        private val EMPTY_FLOATS = FloatArray(0)
        private val EMPTY_BYTES = ByteArray(0)
    }
}

/**
 * Fills a [TensorInput] from a frame region with letterbox and bilinear sampling.
 * Padding is [padColor] (R, G, B), gray 114 by default as in Ultralytics. Reuses its index tables
 * between calls.
 */
class Preprocessor(
    private val normalize: ModelSpec.Normalize,
    private val quantization: ModelSpec.Quantization?,
    private val padColor: IntArray = intArrayOf(PAD, PAD, PAD),
) {
    init {
        require(padColor.size == 3 && padColor.all { it in 0..255 }) { "padColor needs 3 values in 0..255" }
    }

    private val invStd = FloatArray(3) { 1f / normalize.std[it] }
    private var x0 = IntArray(0)
    private var x1 = IntArray(0)
    private var fx = FloatArray(0)
    private var y0 = IntArray(0)
    private var y1 = IntArray(0)
    private var fy = FloatArray(0)

    /** Each channel's normalized value for every 8-bit level, so float inputs skip the arithmetic. */
    private val floatLevels = Array(3) { c -> FloatArray(256) { v -> normalized(v, c) } }

    /** Writes [frame]'s region described by [letterbox] into [input]. */
    fun fill(
        frame: PixelFrame,
        letterbox: Letterbox,
        input: TensorInput,
    ) {
        if (input.type == ModelSpec.InputType.FLOAT32) fillFloat(frame, letterbox, input) else fillAny(frame, letterbox, input)
    }

    /**
     * The float32 path (decision 0039): the same samples and values as [fillAny], written through
     * per-channel lookup tables with whole padding runs filled at once.
     */
    private fun fillFloat(
        frame: PixelFrame,
        letterbox: Letterbox,
        input: TensorInput,
    ) {
        require(letterbox.size == input.size) { "letterbox and input sizes differ" }
        val size = input.size
        prepareTables(frame, letterbox, size)
        val out = input.floats
        val levelR = floatLevels[0]
        val levelG = floatLevels[1]
        val levelB = floatLevels[2]
        val padR = levelR[padColor[0]]
        val padG = levelG[padColor[1]]
        val padB = levelB[padColor[2]]
        val pixels = frame.pixels
        val stride = frame.width
        val contentLeft = letterbox.padLeft
        val contentRight = letterbox.padLeft + letterbox.contentWidth
        var index = 0
        for (my in 0 until size) {
            val rowInside = my >= letterbox.padTop && my < letterbox.padTop + letterbox.contentHeight
            val firstContent = if (rowInside) contentLeft else size
            val endContent = if (rowInside) contentRight else size
            for (mx in 0 until firstContent) {
                out[index++] = padR
                out[index++] = padG
                out[index++] = padB
            }
            if (rowInside) {
                val r0 = y0[my] * stride
                val r1 = y1[my] * stride
                val wy = fy[my]
                for (mx in firstContent until endContent) {
                    val wx = fx[mx]
                    val p00 = pixels[r0 + x0[mx]]
                    val p01 = pixels[r0 + x1[mx]]
                    val p10 = pixels[r1 + x0[mx]]
                    val p11 = pixels[r1 + x1[mx]]
                    out[index++] = levelR[lerp2(p00 shr 16 and 0xFF, p01 shr 16 and 0xFF, p10 shr 16 and 0xFF, p11 shr 16 and 0xFF, wx, wy)]
                    out[index++] = levelG[lerp2(p00 shr 8 and 0xFF, p01 shr 8 and 0xFF, p10 shr 8 and 0xFF, p11 shr 8 and 0xFF, wx, wy)]
                    out[index++] = levelB[lerp2(p00 and 0xFF, p01 and 0xFF, p10 and 0xFF, p11 and 0xFF, wx, wy)]
                }
            }
            for (mx in endContent until size) {
                out[index++] = padR
                out[index++] = padG
                out[index++] = padB
            }
        }
    }

    /** Any input type, one pixel at a time. Tests compare the float path with it. */
    internal fun fillAny(
        frame: PixelFrame,
        letterbox: Letterbox,
        input: TensorInput,
    ) {
        require(letterbox.size == input.size) { "letterbox and input sizes differ" }
        val size = input.size
        prepareTables(frame, letterbox, size)
        val padPixel = (padColor[0] shl 16) or (padColor[1] shl 8) or padColor[2]
        val pixels = frame.pixels
        val stride = frame.width
        var index = 0
        for (my in 0 until size) {
            val rowInside = my >= letterbox.padTop && my < letterbox.padTop + letterbox.contentHeight
            val r0 = y0[my] * stride
            val r1 = y1[my] * stride
            val wy = fy[my]
            for (mx in 0 until size) {
                val inside = rowInside && mx >= letterbox.padLeft && mx < letterbox.padLeft + letterbox.contentWidth
                if (!inside) {
                    write(input, index, padPixel)
                } else {
                    val wx = fx[mx]
                    val p00 = pixels[r0 + x0[mx]]
                    val p01 = pixels[r0 + x1[mx]]
                    val p10 = pixels[r1 + x0[mx]]
                    val p11 = pixels[r1 + x1[mx]]
                    val r = lerp2(p00 shr 16 and 0xFF, p01 shr 16 and 0xFF, p10 shr 16 and 0xFF, p11 shr 16 and 0xFF, wx, wy)
                    val g = lerp2(p00 shr 8 and 0xFF, p01 shr 8 and 0xFF, p10 shr 8 and 0xFF, p11 shr 8 and 0xFF, wx, wy)
                    val b = lerp2(p00 and 0xFF, p01 and 0xFF, p10 and 0xFF, p11 and 0xFF, wx, wy)
                    write(input, index, (r shl 16) or (g shl 8) or b)
                }
                index += TensorInput.CHANNELS
            }
        }
    }

    private fun write(
        input: TensorInput,
        index: Int,
        rgb: Int,
    ) {
        for (c in 0 until TensorInput.CHANNELS) {
            val v = rgb shr (16 - 8 * c) and 0xFF
            when (input.type) {
                ModelSpec.InputType.FLOAT32 -> input.floats[index + c] = normalized(v, c)
                ModelSpec.InputType.UINT8 ->
                    input.bytes[index + c] =
                        (quantization?.let { quantize(normalized(v, c), it, 0, 255) } ?: v).toByte()
                ModelSpec.InputType.INT8 -> input.bytes[index + c] = quantize(normalized(v, c), quantization!!, -128, 127).toByte()
            }
        }
    }

    private fun normalized(
        v: Int,
        channel: Int,
    ): Float = (v / 255f - normalize.mean[channel]) * invStd[channel]

    private fun quantize(
        value: Float,
        q: ModelSpec.Quantization,
        min: Int,
        max: Int,
    ): Int = (value / q.scale + q.zeroPoint).roundToInt().coerceIn(min, max)

    private fun prepareTables(
        frame: PixelFrame,
        letterbox: Letterbox,
        size: Int,
    ) {
        if (x0.size != size) {
            x0 = IntArray(size)
            x1 = IntArray(size)
            fx = FloatArray(size)
            y0 = IntArray(size)
            y1 = IntArray(size)
            fy = FloatArray(size)
        }
        // Clamp to the source region and to the frame, so samples never leave either.
        val minX = maxOf(0f, floor(letterbox.srcLeft))
        val maxX = minOf(frame.width - 1f, letterbox.srcLeft + letterbox.srcWidth - 1f).coerceAtLeast(minX)
        val minY = maxOf(0f, floor(letterbox.srcTop))
        val maxY = minOf(frame.height - 1f, letterbox.srcTop + letterbox.srcHeight - 1f).coerceAtLeast(minY)
        for (m in 0 until size) {
            val sx = (letterbox.toSourceX(m + 0.5f) - 0.5f).coerceIn(minX, maxX)
            x0[m] = sx.toInt()
            x1[m] = minOf(x0[m] + 1, maxX.toInt())
            fx[m] = sx - x0[m]
            val sy = (letterbox.toSourceY(m + 0.5f) - 0.5f).coerceIn(minY, maxY)
            y0[m] = sy.toInt()
            y1[m] = minOf(y0[m] + 1, maxY.toInt())
            fy[m] = sy - y0[m]
        }
    }

    private fun lerp2(
        p00: Int,
        p01: Int,
        p10: Int,
        p11: Int,
        wx: Float,
        wy: Float,
    ): Int {
        val top = p00 + (p01 - p00) * wx
        val bottom = p10 + (p11 - p10) * wx
        return (top + (bottom - top) * wy + 0.5f).toInt().coerceIn(0, 255)
    }

    companion object {
        /** Default letterbox padding gray level, as in Ultralytics. */
        const val PAD = 114
    }
}
