package com.ghadd.feature.shield

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.HardwareRenderer
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RenderNode
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.util.Log
import androidx.core.graphics.createBitmap
import com.ghadd.core.detection.PixelFrame
import java.io.Closeable
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Turns a screenshot's `HardwareBuffer` into a smaller [PixelFrame] (decision 0029).
 *
 * First choice: the GPU scales the frame into a reused `ImageReader`, so a frame allocates almost
 * nothing. If that fails once, it falls back for good to a software copy, which allocates a
 * full-size bitmap per frame. Runs on the inference thread only.
 */
internal class FrameReader(
    private val maxSide: Int = MAX_SIDE,
) : Closeable {
    private var gpu: GpuScaler? = null
    private var gpuFailed = false

    /** True after the GPU failed once: every later frame costs several times more. */
    val usesSoftware: Boolean get() = gpuFailed
    private var software: Bitmap? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val rect = Rect()

    /**
     * Reads [buffer] into [frame]. The buffer shows the screen from ([screenLeft], [screenTop]).
     * Does not close [buffer].
     */
    fun read(
        buffer: HardwareBuffer,
        colorSpace: ColorSpace?,
        screenLeft: Float,
        screenTop: Float,
        includesOverlay: Boolean,
        frame: PixelFrame,
    ) {
        val width = buffer.width
        val height = buffer.height
        val scale = minOf(1f, maxSide / max(width, height).toFloat())
        val targetWidth = (width * scale).roundToInt().coerceAtLeast(1)
        val targetHeight = (height * scale).roundToInt().coerceAtLeast(1)
        // The long side sets the scale: its rounding error is the smaller share.
        val screenScale = max(width, height) / max(targetWidth, targetHeight).toFloat()
        frame.reset(targetWidth, targetHeight, screenLeft, screenTop, screenScale, includesOverlay)
        val bitmap = Bitmap.wrapHardwareBuffer(buffer, colorSpace) ?: error("cannot wrap the screenshot")
        try {
            if (!gpuFailed) {
                try {
                    gpuScaler(targetWidth, targetHeight).draw(bitmap, frame)
                    return
                } catch (e: RuntimeException) {
                    Log.w(TAG, "GPU frame scaling failed; using a software copy from now on", e)
                    gpuFailed = true
                    gpu?.close()
                    gpu = null
                }
            }
            readInSoftware(bitmap, frame)
        } finally {
            bitmap.recycle()
        }
    }

    private fun gpuScaler(
        width: Int,
        height: Int,
    ): GpuScaler {
        val current = gpu
        if (current != null && current.width == width && current.height == height) return current
        current?.close()
        return GpuScaler(width, height).also { gpu = it }
    }

    private fun readInSoftware(
        hardware: Bitmap,
        frame: PixelFrame,
    ) {
        val copy = hardware.copy(Bitmap.Config.ARGB_8888, false) ?: error("cannot copy the screenshot")
        try {
            var target = software
            if (target == null || target.width != frame.width || target.height != frame.height) {
                target?.recycle()
                target = createBitmap(frame.width, frame.height)
                software = target
            }
            rect.set(0, 0, frame.width, frame.height)
            Canvas(target).drawBitmap(copy, null, rect, paint)
            target.getPixels(frame.pixels, 0, frame.width, 0, 0, frame.width, frame.height)
        } finally {
            copy.recycle()
        }
    }

    override fun close() {
        gpu?.close()
        gpu = null
        software?.recycle()
        software = null
    }

    /** Draws a hardware bitmap scaled into a CPU-readable image. */
    private class GpuScaler(
        val width: Int,
        val height: Int,
    ) : Closeable {
        private val reader =
            ImageReader.newInstance(
                width,
                height,
                PixelFormat.RGBA_8888,
                2,
                HardwareBuffer.USAGE_CPU_READ_OFTEN or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT,
            )

        // `also`, not `apply`: inside `apply`, width and height are the node's own, still 0, and nothing is drawn.
        private val node = RenderNode("ghadd-frame").also { it.setPosition(0, 0, width, height) }
        private val renderer =
            HardwareRenderer().apply {
                setSurface(reader.surface)
                setContentRoot(node)
            }
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val target = Rect(0, 0, width, height)
        private val row = IntArray(width)

        fun draw(
            bitmap: Bitmap,
            frame: PixelFrame,
        ) {
            val canvas = node.beginRecording()
            try {
                canvas.drawBitmap(bitmap, null, target, paint)
            } finally {
                node.endRecording()
            }
            renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
            val image = reader.acquireLatestImage() ?: error("no frame from the GPU")
            image.use {
                val plane = it.planes[0]
                check(plane.pixelStride == 4) { "unexpected pixel stride ${plane.pixelStride}" }
                val ints = plane.buffer.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
                val rowStride = plane.rowStride / 4
                for (y in 0 until height) {
                    ints.position(y * rowStride)
                    ints.get(row, 0, width)
                    val offset = y * width
                    for (x in 0 until width) {
                        // Memory order R, G, B, A reads as ABGR; the frame wants opaque ARGB.
                        val v = row[x]
                        frame.pixels[offset + x] = OPAQUE or ((v and 0xFF) shl 16) or (v and 0xFF00) or ((v shr 16) and 0xFF)
                    }
                }
            }
        }

        override fun close() {
            renderer.destroy()
            node.discardDisplayList()
            reader.close()
        }
    }

    companion object {
        private const val TAG = "GhaddFrameReader"

        /** Longest frame side in pixels. Detector inputs are 640; crops keep some detail. */
        const val MAX_SIDE = 1024

        private const val OPAQUE = -0x1000000
    }
}
