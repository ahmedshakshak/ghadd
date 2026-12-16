package com.ghadd.feature.shield

import com.ghadd.core.detection.Detection
import com.ghadd.core.detection.GenderResult
import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.detection.fake.FakeGenderClassifier
import com.ghadd.core.detection.fake.FakePersonDetector
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.Gender
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.ShieldMode
import com.ghadd.core.policy.AdRules
import com.ghadd.core.policy.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Benchmark-style checks of the shield's own CPU cost, with fake models (decision 0035). Real
 * models, screenshots and drawing are not included: they need a device. The bounds are loose on
 * purpose, so slow CI machines pass; they catch a pipeline that got many times slower.
 */
class PipelineBenchmarkTest {
    private val people =
        List(PEOPLE) { i ->
            val left = 40f + i * 200f
            Detection(BoundingBox(left, 300f + i * 150f, left + 180f, 900f + i * 150f), 0.9f)
        }

    private fun frame(): PixelFrame =
        PixelFrame().apply {
            reset(540, 1200, screenScale = 2f)
            for (i in 0 until width * height) pixels[i] = (0xFF shl 24) or (i * 2654435761L).toInt().and(0xFFFFFF)
        }

    @Test
    fun `one frame through detector fakes, tracker, policy and blur stays cheap`() {
        val frame = frame()
        val detector = FakePersonDetector(people)
        // Uncertain answers keep every track classified each frame: the worst case.
        val classifier = FakeGenderClassifier { GenderResult(Gender.FEMALE, 0.6f) }
        val analyzer = FrameAnalyzer(detector, classifier)
        val request = AnalysisRequest(GenderTarget.WOMEN, hideAllPeople = false, style = HideStyle.BLUR, epoch = 1)
        // Each frame differs by one pixel, so every frame runs the models: the worst case.
        repeat(WARMUP) {
            frame.pixels[0] = it
            analyzer.analyze(frame, request)
        }
        val start = System.nanoTime()
        repeat(FRAMES) {
            frame.pixels[0] = WARMUP + it
            analyzer.analyze(frame, request)
        }
        val perFrameMicros = (System.nanoTime() - start) / FRAMES / 1_000
        println("FrameAnalyzer: $perFrameMicros µs per frame with $PEOPLE people, blur on")
        assertTrue("FrameAnalyzer took $perFrameMicros µs per frame", perFrameMicros < MAX_ANALYZE_MICROS)
    }

    @Test
    fun `an event through the controller to the overlay stays cheap`() =
        runTest {
            val platform = BenchPlatform()
            val metrics = ShieldMetrics()
            val dispatcher = StandardTestDispatcher(testScheduler)
            val controller =
                ShieldController(
                    scope = CoroutineScope(dispatcher + SupervisorJob()),
                    inference = dispatcher,
                    treeDispatcher = dispatcher,
                    clock = Clock { testScheduler.currentTime },
                    uptime = { testScheduler.currentTime },
                    apiLevel = 34,
                    rules = AdRules.parse(File("src/main/assets/ad_rules.json").readText(), appVersionCode = 1),
                    platform = platform,
                    ownPackage = "com.ghadd.app",
                    publish = {},
                    metrics = metrics,
                )
            controller.updateSettings(FilterSettings(genderTarget = GenderTarget.BOTH, shieldMode = ShieldMode.STRICT_EVERYWHERE))
            controller.onModelsReady(FrameAnalyzer(FakePersonDetector(people), FakeGenderClassifier()))
            controller.onWindowChanged("com.example.feed", "Main", 7, true)
            advanceUntilIdle()
            repeat(WARMUP) {
                controller.onContentChanged("com.example.feed", 7, structural = true) { true }
                advanceUntilIdle()
            }
            val start = System.nanoTime()
            repeat(FRAMES) {
                controller.onContentChanged("com.example.feed", 7, structural = true) { true }
                advanceUntilIdle()
            }
            val perEventMicros = (System.nanoTime() - start) / FRAMES / 1_000
            println("ShieldController: $perEventMicros µs per event, cover first, capture, check and render")
            assertTrue("every event covers first, then reveals", platform.renders >= 2 * FRAMES)
            assertTrue("ShieldController took $perEventMicros µs per event", perEventMicros < MAX_EVENT_MICROS)
        }

    private class BenchPlatform : ShieldPlatform {
        override val screenBounds = BoundingBox(0f, 0f, 1080f, 2400f)
        var renders = 0
        private var captures = 0

        override fun windowBounds(windowId: Int): BoundingBox = screenBounds

        override suspend fun capture(
            windowId: Int?,
            allowFullScreen: Boolean,
            frame: PixelFrame,
        ): CaptureResult {
            frame.reset(540, 1200, screenScale = 2f)
            frame.pixels[0] = ++captures
            return CaptureResult.CAPTURED
        }

        override fun snapshotTree(): TreeSnapshot? = null

        override fun render(scene: OverlayScene) {
            renders++
        }
    }

    private companion object {
        const val PEOPLE = 5
        const val WARMUP = 200
        const val FRAMES = 1_000

        /** A frame budget is ~300 ms; the shield's own share should be a tiny part of it. */
        const val MAX_ANALYZE_MICROS = 5_000L
        const val MAX_EVENT_MICROS = 10_000L
    }
}
