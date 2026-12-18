package com.ghadd.feature.shield.report

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.util.Log
import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.policy.HideDecision
import com.ghadd.feature.shield.DetectionLabel
import java.io.ByteArrayOutputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * Debug reports (decision 0046) as the shield controller sees them. Main thread, except
 * [thumbnail], which runs on the inference thread before the next capture reuses the frame.
 */
internal interface DebugSink {
    /** True while the user keeps the last minute for reports. */
    val recording: Boolean

    /** A small copy of [frame], or null when the writer is behind (the log line is still kept). */
    fun thumbnail(frame: PixelFrame): DebugThumbnail?

    /** One checked capture. The work happens off the main thread. */
    fun record(
        entry: CaptureEntry,
        thumbnail: DebugThumbnail?,
    )

    /** Gives back a [thumbnail] that no [record] got, so its buffer serves the next capture. */
    fun release(thumbnail: DebugThumbnail) = Unit

    /** Item 25: one short line for logcat, such as why an event started no capture. */
    fun note(line: String) = Unit
}

/**
 * Writes each checked capture into the [store]'s rolling buffer: the log line, the frame as the
 * model saw it (scaled down, JPEG), the same frame with boxes and labels, and the screen text at most
 * once a second (captures in between have none). Also logs a summary line with tag `GhaddDebug`. One "ghadd-debug" thread does the
 * work; at most [POOL] frames wait, later ones keep their log line only.
 */
internal class DebugRecorder(
    private val store: DebugReportStore,
    /** Where the models run, read when a capture is written. */
    private val backend: () -> String,
    /** The screen text of the window in front; called on the writer thread. */
    private val screenText: () -> String?,
    private val clock: () -> Long = System::currentTimeMillis,
) : DebugSink {
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "ghadd-debug").apply { isDaemon = true } }
    private val buffers = ArrayBlockingQueue<IntArray>(POOL)

    @Volatile
    private var allocated = 0
    private val textReads = Throttle(TEXT_EVERY_MILLIS)

    private val boxPaint =
        Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
    private val facePaint =
        Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
            color = FACE_COLOR
        }
    private val labelPaint =
        Paint().apply {
            textSize = 11f
            isAntiAlias = true
            color = 0xFF000000.toInt()
        }
    private val labelBackground = Paint()

    override val recording: Boolean get() = store.enabled.value

    override fun thumbnail(frame: PixelFrame): DebugThumbnail? {
        val buffer =
            buffers.poll() ?: if (allocated < POOL) {
                allocated++
                IntArray(DebugThumbnail.MAX_SIDE * DebugThumbnail.MAX_SIDE)
            } else {
                return null
            }
        return DebugThumbnail.of(frame, buffer)
    }

    override fun record(
        entry: CaptureEntry,
        thumbnail: DebugThumbnail?,
    ) {
        val time = clock()
        try {
            executor.execute { write(entry, thumbnail, time) }
        } catch (e: RejectedExecutionException) {
            thumbnail?.let(::release)
        }
    }

    override fun release(thumbnail: DebugThumbnail) {
        buffers.offer(thumbnail.pixels)
    }

    override fun note(line: String) {
        if (store.enabled.value) Log.i(TAG, line)
    }

    fun close() {
        executor.shutdown()
    }

    private fun write(
        entry: CaptureEntry,
        thumbnail: DebugThumbnail?,
        time: Long,
    ) {
        try {
            if (!store.enabled.value) return
            Log.i(TAG, CaptureLog.summary(entry))
            val text =
                if (textReads.due(time)) {
                    readText()
                } else {
                    null
                }
            var frameJpeg: ByteArray? = null
            var boxesJpeg: ByteArray? = null
            if (thumbnail != null) {
                val bitmap =
                    Bitmap.createBitmap(
                        thumbnail.pixels,
                        0,
                        thumbnail.width,
                        thumbnail.width,
                        thumbnail.height,
                        Bitmap.Config.ARGB_8888,
                    )
                try {
                    frameJpeg = jpeg(bitmap)
                    val marked = bitmap.copy(Bitmap.Config.ARGB_8888, true)
                    try {
                        draw(Canvas(marked), entry, thumbnail)
                        boxesJpeg = jpeg(marked)
                    } finally {
                        marked.recycle()
                    }
                } finally {
                    bitmap.recycle()
                }
            }
            val log = CaptureLog.json(entry, time, backend()).toString()
            store.add(CaptureFiles(time, entry.packageName, log, frameJpeg, boxesJpeg, text))
        } catch (e: Exception) {
            Log.w(TAG, "debug capture not saved", e)
        } finally {
            thumbnail?.let(::release)
        }
    }

    private fun readText(): String? =
        try {
            screenText()
        } catch (e: RuntimeException) {
            Log.w(TAG, "screen text not read", e)
            null
        }

    /** Boxes in the developer view's colors: amber hidden, cyan shown, grey held under our own cover. */
    private fun draw(
        canvas: Canvas,
        entry: CaptureEntry,
        thumb: DebugThumbnail,
    ) {
        for (d in entry.analysis.detections) {
            boxPaint.color = DETECTION_COLOR
            canvas.drawRect(thumb.x(d.box.left), thumb.y(d.box.top), thumb.x(d.box.right), thumb.y(d.box.bottom), boxPaint)
        }
        for (t in entry.analysis.tracks) {
            val color =
                when {
                    t.held -> HELD_COLOR
                    t.rule.decision == HideDecision.SHOW -> SHOWN_COLOR
                    else -> HIDDEN_COLOR
                }
            boxPaint.color = color
            val left = thumb.x(t.box.left)
            val top = thumb.y(t.box.top)
            canvas.drawRect(left, top, thumb.x(t.box.right), thumb.y(t.box.bottom), boxPaint)
            t.answer?.face?.let { f ->
                facePaint.alpha = if (t.answer.faceGender != null) 255 else 128
                canvas.drawRect(thumb.x(f.box.left), thumb.y(f.box.top), thumb.x(f.box.right), thumb.y(f.box.bottom), facePaint)
            }
            val label = "#${t.id} ${DetectionLabel.text(t.gender, t.confidence, t.source)} ${t.rule}"
            val width = labelPaint.measureText(label)
            val y = (top - 2f).coerceAtLeast(labelPaint.textSize)
            labelBackground.color = color
            canvas.drawRect(left, y - labelPaint.textSize, left + width + 4f, y + 2f, labelBackground)
            canvas.drawText(label, left + 2f, y, labelPaint)
        }
    }

    private fun jpeg(bitmap: Bitmap): ByteArray {
        val out = ByteArrayOutputStream(JPEG_GUESS_BYTES)
        bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        return out.toByteArray()
    }

    companion object {
        const val TAG = "GhaddDebug"
        const val POOL = 3
        const val TEXT_EVERY_MILLIS = 1_000L
        const val JPEG_QUALITY = 70
        private const val JPEG_GUESS_BYTES = 32 * 1024
        private const val DETECTION_COLOR = 0x80FFFFFF.toInt()
        private const val HIDDEN_COLOR = 0xFFFFC107.toInt()
        private const val SHOWN_COLOR = 0xFF26C6DA.toInt()
        private const val HELD_COLOR = 0xFF9E9E9E.toInt()
        private const val FACE_COLOR = 0xFFE040FB.toInt()
    }
}

/** True at most once per [everyMillis]: the first call, then once the time has passed. */
internal class Throttle(
    private val everyMillis: Long,
) {
    private var next: Long? = null

    fun due(nowMillis: Long): Boolean {
        val n = next
        if (n != null && nowMillis < n) return false
        next = nowMillis + everyMillis
        return true
    }
}
