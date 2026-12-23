package com.ghadd.feature.shield

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.ghadd.core.detection.PixelFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Needs a phone or an emulator: the JVM tests have no graphics chip. Run `:feature:shield:connectedDebugAndroidTest`. */
class FrameReaderDeviceTest {
    @Test
    fun everyFrameShowsItsOwnScreenshotFromTheGpu() {
        val reader = FrameReader()
        val frame = PixelFrame()
        for (i in 1..50) {
            val color = Color.rgb(i * 37 % 256, i * 91 % 256, i * 53 % 256)
            val screen = Bitmap.createBitmap(1080, 2340, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
            // The top left quarter is white, so a flipped or shifted frame fails too.
            Canvas(screen).drawRect(0f, 0f, 540f, 1170f, Paint().apply { this.color = Color.WHITE })
            screen.copy(Bitmap.Config.HARDWARE, false).hardwareBuffer.use {
                reader.read(it, null, 0f, 0f, false, frame)
            }

            fun pixel(
                x: Int,
                y: Int,
            ) = frame.pixels[frame.width * (frame.height * y / 4) + frame.width * x / 4]
            assertEquals("frame $i, top left", Color.WHITE, pixel(1, 1))
            for ((x, y) in listOf(3 to 1, 1 to 3, 3 to 3)) assertEquals("frame $i at $x, $y", color, pixel(x, y))
        }
        assertFalse("the software copy was used", reader.usesSoftware)
        reader.close()
    }
}
