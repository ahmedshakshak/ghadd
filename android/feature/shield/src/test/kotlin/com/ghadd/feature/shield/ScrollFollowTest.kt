package com.ghadd.feature.shield

import com.ghadd.core.detection.Detection
import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.detection.fake.FakeGenderClassifier
import com.ghadd.core.detection.fake.FakePersonDetector
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.ShieldMode
import com.ghadd.core.policy.Clock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Item 24: covers follow a scrolling list in every app, also when the app reports no distance and
 * exposes no views (layer 3), and between scroll events that do report a distance (item 19).
 */
class ScrollFollowTest {
    private val app = "com.example.feed"
    private val screen = BoundingBox(0f, 0f, 1080f, 2400f)

    /** A list below a 200 px top bar. */
    private val feed = BoundingBox(0f, 200f, 1080f, 2400f)
    private val atRest = BoundingBox(200f, 1500f, 600f, 2100f)

    private class Platform(
        override val screenBounds: BoundingBox,
    ) : ShieldPlatform {
        var scene = OverlayScene.EMPTY
        var gate: CompletableDeferred<Unit>? = null
        var paint: (PixelFrame) -> Unit = {}
        var captures = 0

        override fun windowBounds(windowId: Int): BoundingBox = screenBounds

        override suspend fun capture(
            windowId: Int?,
            allowFullScreen: Boolean,
            frame: PixelFrame,
        ): CaptureResult {
            gate?.await()
            captures++
            frame.reset(540, 1200, screenScale = 2f)
            paint(frame)
            return CaptureResult.CAPTURED
        }

        override fun snapshotTree(): TreeSnapshot? = null

        override fun render(scene: OverlayScene) {
            this.scene = scene
        }
    }

    private class Harness(
        scope: TestScope,
        screen: BoundingBox,
        predicting: Boolean,
    ) {
        val platform = Platform(screen)
        val detector = FakePersonDetector()
        val stats = MotionStats()
        val controller =
            ShieldController(
                scope = CoroutineScope(StandardTestDispatcher(scope.testScheduler) + SupervisorJob()),
                inference = StandardTestDispatcher(scope.testScheduler),
                treeDispatcher = StandardTestDispatcher(scope.testScheduler),
                clock = Clock { scope.testScheduler.currentTime },
                uptime = { scope.testScheduler.currentTime },
                apiLevel = 34,
                rules = null,
                platform = platform,
                ownPackage = "com.ghadd.app",
                publish = {},
                motionStats = stats,
                predict = { predicting },
            )

        fun start(mode: ShieldMode) {
            // Covers until checked in every mode: this test follows covers (decision 0053).
            controller.updateSettings(FilterSettings(genderTarget = GenderTarget.WOMEN, shieldMode = mode, safetyCheckFirst = true))
            controller.onModelsReady(FrameAnalyzer(detector, FakeGenderClassifier()))
        }

        /** How far [photo] sticks out of the one cover drawn now; null without a cover. */
        fun exposed(photo: BoundingBox): Float? =
            platform.scene.patches
                .singleOrNull()
                ?.box
                ?.let { c -> maxOf(0f, c.top - photo.top, photo.bottom - c.bottom, c.left - photo.left, photo.right - c.right) }
    }

    /**
     * Layer 3: a Facebook-like list sends scroll events with no distance and has no views to follow.
     * The shift between two captures gives the velocity; covers move with it between captures.
     * Without it, each cover stays where the last check saw its photo, then jumps.
     */
    @Test
    fun `with no view and no distance, covers move at the velocity the frames measure`() =
        runTest {
            val worst = HashMap<Boolean, Float>()
            val lags = HashMap<Boolean, Long?>()
            for (predicting in listOf(false, true)) {
                val h = Harness(this, screen, predicting)
                val page = SyntheticFeed(540, 5_000, seed = 3)
                var startAt = Long.MAX_VALUE

                // The content moves up 1 px per ms, for 800 px.
                fun offset(): Float = ((currentTime - startAt).coerceAtLeast(0L).toFloat()).coerceAtMost(800f)
                h.platform.paint = { frame ->
                    page.paint(frame, (offset() / 2f).roundToInt(), bar = 100)
                    h.detector.detections = listOf(Detection(OverlayLayout.shifted(atRest, 0f, -offset()), 0.9f))
                }
                h.start(ShieldMode.SMART_STRICT)
                h.controller.onWindowChanged(app, "MainActivity", 7, true)
                advanceUntilIdle()
                startAt = currentTime
                var error = 0f
                for (step in 1..8) {
                    repeat(10) {
                        advanceTimeBy(10)
                        // After the first capture of the scroll (about 330 ms in), cover and photo are compared.
                        val out = h.exposed(OverlayLayout.shifted(atRest, 0f, -offset()))
                        if (step >= 5 && out != null) error = max(error, out)
                    }
                    // Android sends the list's scroll events every 100 ms, here with no distance.
                    h.controller.onScrolled(app, dx = 0, dy = 0, container = feed)
                }
                worst[predicting] = error
                lags[predicting] = h.stats.snapshot().lagMeanPx
                if (predicting) assertTrue("the frames measured the scroll", h.stats.snapshot().confidentShifts > 0)
                advanceUntilIdle()
            }
            assertTrue("predicted: the photo stuck out ${worst[true]} px", worst[true]!! < 10f)
            assertTrue("unmoved: the photo stuck out ${worst[false]} px", worst[false]!! > 80f)
            assertTrue("mean lag at screenshots: $lags", lags[true]!! <= lags[false]!!)
        }

    /**
     * Item 19: Chrome reports distances, but only every 100 ms. Between events, covers move at the
     * velocity of the last two distances, so they no longer trail the photo by up to one event.
     */
    @Test
    fun `between scroll events with distances, covers keep moving`() =
        runTest {
            val worst = HashMap<Boolean, Float>()
            for (predicting in listOf(false, true)) {
                val h = Harness(this, screen, predicting)
                h.detector.detections = listOf(Detection(atRest, 0.9f))
                h.start(ShieldMode.BLUR)
                h.controller.onWindowChanged(app, "MainActivity", 7, true)
                advanceUntilIdle()
                // Checks wait: only the events and the prediction move the cover.
                h.platform.gate = CompletableDeferred()
                val startAt = currentTime
                var error = 0f
                for (step in 1..6) {
                    repeat(10) {
                        advanceTimeBy(10)
                        val out = h.exposed(OverlayLayout.shifted(atRest, 0f, -1.5f * (currentTime - startAt)))
                        if (step >= 3 && out != null) error = max(error, out)
                    }
                    // 1.5 px per ms: 150 px each 100 ms.
                    h.controller.onScrolled(app, dx = 0, dy = 150, container = feed)
                }
                // The list stops with its last event: the cover must not run off the photo.
                val stopped = OverlayLayout.shifted(atRest, 0f, -900f)
                repeat(30) {
                    advanceTimeBy(10)
                    h.exposed(stopped)?.let { error = max(error, it) }
                }
                worst[predicting] = error
                h.platform.gate!!.complete(Unit)
                advanceUntilIdle()
            }
            assertTrue("predicted: the photo stuck out ${worst[true]} px", worst[true]!! < 10f)
            assertTrue("events only: the photo stuck out ${worst[false]} px", worst[false]!! > 60f)
        }

    /** A predicted cover stays inside its list and grows a little along the scroll; it never covers the top bar. */
    @Test
    fun `a predicted cover grows along the scroll and stays inside its list`() =
        runTest {
            val h = Harness(this, screen, predicting = true)
            val near = BoundingBox(200f, 600f, 600f, 1000f)
            h.detector.detections = listOf(Detection(near, 0.9f))
            h.start(ShieldMode.SMART_STRICT)
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            h.platform.gate = CompletableDeferred()
            repeat(3) {
                h.controller.onScrolled(app, dx = 0, dy = 150, container = feed)
                if (it < 2) advanceTimeBy(100)
            }
            advanceTimeBy(40)
            val box =
                h.platform.scene.patches
                    .single()
                    .box
            // Moved 450 px by the distances and about 60 px by the prediction: its top is under the bar.
            assertEquals("cut at the list's top, not over the bar", feed.top, box.top)
            // Rule 3 does not trim a predicted cover: it can lead its photo.
            val plain = OverlayLayout.patchRect(OverlayLayout.shifted(near, 0f, -510f), screen)!!
            assertTrue("stretched back past the plain cover: $box vs $plain", box.bottom > plain.bottom + 40f)
            h.platform.gate!!.complete(Unit)
            advanceUntilIdle()
        }
}
