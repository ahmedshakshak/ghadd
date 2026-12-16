package com.ghadd.core.detection

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Random

class LetterboxTest {
    @Test
    fun `tall frame is padded left and right`() {
        val lb = Letterbox().set(0f, 0f, 540f, 1200f, 640)
        assertEquals(640f / 1200f, lb.scale, 1e-6f)
        assertEquals(288, lb.contentWidth)
        assertEquals(640, lb.contentHeight)
        assertEquals(176, lb.padLeft)
        assertEquals(0, lb.padTop)
    }

    @Test
    fun `wide crop is padded top and bottom`() {
        val lb = Letterbox().set(10f, 20f, 300f, 100f, 224)
        assertEquals(224f / 300f, lb.scale, 1e-6f)
        assertEquals(224, lb.contentWidth)
        assertEquals(75, lb.contentHeight)
        assertEquals(0, lb.padLeft)
        assertEquals(74, lb.padTop)
    }

    @Test
    fun `mapping round-trips between model and source`() {
        val lb = Letterbox().set(30f, 40f, 540f, 1200f, 640)
        for (x in listOf(30f, 100f, 569f)) assertEquals(x, lb.toSourceX(lb.toModelX(x)), 1e-3f)
        for (y in listOf(40f, 700f, 1239f)) assertEquals(y, lb.toSourceY(lb.toModelY(y)), 1e-3f)
        assertEquals(30f, lb.toSourceX(lb.padLeft.toFloat()), 1e-3f)
        assertEquals(40f + 1200f, lb.toSourceY(640f), 1e-3f)
    }

    @Test
    fun `float input is normalized RGB with gray padding`() {
        val frame = PixelFrame()
        frame.reset(2, 4)
        frame.pixels.fill(0xFF_FF_80_00.toInt())
        val lb = Letterbox().set(0f, 0f, 2f, 4f, 4)
        val input = TensorInput(ModelSpec.InputType.FLOAT32, 4)
        Preprocessor(ModelSpec.Normalize(listOf(0f, 0f, 0f), listOf(1f, 1f, 1f)), null).fill(frame, lb, input)
        // Column 0 is padding (114), column 1 is content.
        assertEquals(114 / 255f, input.floats[0], 1e-6f)
        assertEquals(1f, input.floats[3], 1e-6f)
        assertEquals(128 / 255f, input.floats[4], 1e-6f)
        assertEquals(0f, input.floats[5], 1e-6f)
    }

    @Test
    fun `padding uses the given color on both paths`() {
        val frame = PixelFrame()
        frame.reset(2, 4)
        frame.pixels.fill(0xFF_FF_80_00.toInt())
        val lb = Letterbox().set(0f, 0f, 2f, 4f, 4)
        val identity = ModelSpec.Normalize(listOf(0f, 0f, 0f), listOf(1f, 1f, 1f))
        val black = Preprocessor(identity, null, intArrayOf(0, 10, 255))
        val fast = TensorInput(ModelSpec.InputType.FLOAT32, 4)
        val slow = TensorInput(ModelSpec.InputType.FLOAT32, 4)
        black.fill(frame, lb, fast)
        black.fillAny(frame, lb, slow)
        assertArrayEquals(floatArrayOf(0f, 10 / 255f, 1f), fast.floats.copyOfRange(0, 3), 1e-6f)
        assertArrayEquals(slow.floats, fast.floats, 1e-6f)
    }

    @Test
    fun `mean and std are applied per channel`() {
        val frame = PixelFrame()
        frame.reset(1, 1)
        frame.pixels[0] = 0xFF_FF_FF_FF.toInt()
        val input = TensorInput(ModelSpec.InputType.FLOAT32, 1)
        val normalize = ModelSpec.Normalize(listOf(0.5f, 0.25f, 0f), listOf(0.5f, 0.25f, 2f))
        Preprocessor(normalize, null).fill(frame, Letterbox().set(0f, 0f, 1f, 1f, 1), input)
        assertEquals(1f, input.floats[0], 1e-6f)
        assertEquals(3f, input.floats[1], 1e-6f)
        assertEquals(0.5f, input.floats[2], 1e-6f)
    }

    @Test
    fun `uint8 takes raw pixels and int8 is quantized`() {
        val frame = PixelFrame()
        frame.reset(1, 1)
        frame.pixels[0] = 0xFF_C8_64_00.toInt()
        val normalize = ModelSpec.Normalize(listOf(0f, 0f, 0f), listOf(1f, 1f, 1f))
        val lb = Letterbox().set(0f, 0f, 1f, 1f, 1)
        val raw = TensorInput(ModelSpec.InputType.UINT8, 1)
        Preprocessor(normalize, null).fill(frame, lb, raw)
        assertEquals(listOf(200, 100, 0), raw.bytes.map { it.toInt() and 0xFF })
        val q = TensorInput(ModelSpec.InputType.INT8, 1)
        Preprocessor(normalize, ModelSpec.Quantization(1 / 255f, -128)).fill(frame, lb, q)
        assertEquals(listOf(72, -28, -128), q.bytes.map { it.toInt() })
    }

    @Test
    fun `bilinear sampling blends neighbours when upscaling`() {
        val frame = PixelFrame()
        frame.reset(2, 1)
        frame.pixels[0] = 0xFF_00_00_00.toInt()
        frame.pixels[1] = 0xFF_C8_00_00.toInt()
        // A 2x1 source in a 4x4 input fills columns 0..3 of rows 1..2.
        val input = TensorInput(ModelSpec.InputType.UINT8, 4)
        Preprocessor(ModelSpec.Normalize(listOf(0f, 0f, 0f), listOf(1f, 1f, 1f)), null)
            .fill(frame, Letterbox().set(0f, 0f, 2f, 1f, 4), input)
        val row1 = (0 until 4).map { input.bytes[(1 * 4 + it) * 3].toInt() and 0xFF }
        assertEquals(listOf(0, 50, 150, 200), row1)
        assertEquals(114, input.bytes[0].toInt() and 0xFF)
    }

    @Test
    fun `crop samples only its own region`() {
        val frame = PixelFrame()
        frame.reset(4, 4)
        for (i in 0 until 16) frame.pixels[i] = if (i % 4 >= 2) 0xFF_FF_FF_FF.toInt() else 0xFF_00_00_00.toInt()
        val input = TensorInput(ModelSpec.InputType.UINT8, 2)
        Preprocessor(ModelSpec.Normalize(listOf(0f, 0f, 0f), listOf(1f, 1f, 1f)), null)
            .fill(frame, Letterbox().set(2f, 0f, 2f, 4f, 2), input)
        // Content is column 0 or 1 of a 2x2 input; the right half of the frame is white.
        val content = (0 until 4).map { input.bytes[it * 3].toInt() and 0xFF }.filter { it != 114 }
        assertEquals(listOf(255, 255), content)
    }

    @Test
    fun `the float path writes exactly what the general path writes`() {
        val random = Random(7)
        val frame = PixelFrame().apply { reset(97, 211) }
        for (i in 0 until frame.width * frame.height) frame.pixels[i] = (0xFF shl 24) or random.nextInt(0x1000000)
        val normalize = ModelSpec.Normalize(listOf(0.48f, 0.45f, 0.4f), listOf(0.26f, 0.26f, 0.27f))
        val preprocessor = Preprocessor(normalize, null)
        for (lb in listOf(Letterbox().set(0f, 0f, 97f, 211f, 64), Letterbox().set(10.5f, 30.25f, 60f, 20f, 48))) {
            val fast = TensorInput(ModelSpec.InputType.FLOAT32, lb.size)
            val general = TensorInput(ModelSpec.InputType.FLOAT32, lb.size)
            preprocessor.fill(frame, lb, fast)
            preprocessor.fillAny(frame, lb, general)
            assertArrayEquals(general.floats, fast.floats, 0f)
        }
    }
}
