package com.ghadd.feature.shield

import com.ghadd.core.detection.Detection
import com.ghadd.core.detection.FaceAwareGenderClassifier
import com.ghadd.core.detection.FaceDetection
import com.ghadd.core.detection.GenderClassifier
import com.ghadd.core.detection.GenderResult
import com.ghadd.core.detection.ModelSpec
import com.ghadd.core.detection.PersonDetector
import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.detection.fake.FakeFaceDetector
import com.ghadd.core.detection.fake.FakeFaceGenderClassifier
import com.ghadd.core.detection.fake.FakeGenderClassifier
import com.ghadd.core.detection.fake.FakePersonDetector
import com.ghadd.core.model.AdWithNobody
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.CloseButtonDelay
import com.ghadd.core.model.CoverLook
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.Gender
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.LightMode
import com.ghadd.core.model.ShieldMode
import com.ghadd.core.policy.AdRules
import com.ghadd.core.policy.AnswerSource
import com.ghadd.core.policy.Clock
import com.ghadd.core.policy.HideRule
import com.ghadd.core.policy.PeekVerdict
import com.ghadd.core.policy.SpecialCase
import com.ghadd.core.policy.UiNode
import com.ghadd.feature.shield.report.CaptureEntry
import com.ghadd.feature.shield.report.CaptureLog
import com.ghadd.feature.shield.report.DebugRecorder
import com.ghadd.feature.shield.report.DebugSink
import com.ghadd.feature.shield.report.DebugThumbnail
import com.ghadd.feature.shield.report.ShieldReportState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class ShieldControllerTest {
    private val app = "com.example.feed"
    private val launcher = "com.sec.android.app.launcher"
    private val adActivity = "com.google.android.gms.ads.AdActivity"
    private val screen = BoundingBox(0f, 0f, 1080f, 2400f)
    private val person = BoundingBox(100f, 200f, 400f, 900f)
    private val rules = AdRules.parse(File("src/main/assets/ad_rules.json").readText(), appVersionCode = 1)

    private class FakePlatform(
        override val screenBounds: BoundingBox,
    ) : ShieldPlatform {
        /** The screen minus the system bars; the whole screen unless a test sets the bars. */
        override var appArea: BoundingBox = screenBounds

        val scenes = ArrayList<OverlayScene>()
        val captures = ArrayList<Int?>()
        var result = CaptureResult.CAPTURED
        var gate: CompletableDeferred<Unit>? = null
        var tree: TreeSnapshot? = null

        /** Virtual time one capture takes. */
        var captureMillis = 0L

        /** Item 23: frames show content, not a blank (loading) screen. Off: every frame is black. */
        var textured = false

        /** Item 27: draws on each captured frame, for example an X close button. */
        var paint: ((PixelFrame) -> Unit)? = null

        override var density = 1f

        /** "capture" and "render" calls in order, with a shroud's reason, to check what comes first. */
        val log = ArrayList<String>()

        val scene: OverlayScene get() = scenes.lastOrNull() ?: OverlayScene.EMPTY

        /** The front window's visible bounds; null means the whole screen. */
        var window: BoundingBox? = null

        /** Windows Android no longer lists: their bounds are unknown. */
        val gone = HashSet<Int>()

        override fun windowBounds(windowId: Int): BoundingBox? = if (windowId in gone) null else window ?: screenBounds

        override suspend fun capture(
            windowId: Int?,
            allowFullScreen: Boolean,
            frame: PixelFrame,
        ): CaptureResult {
            captures.add(windowId)
            fullScreenAllowed.add(allowFullScreen)
            log.add("capture")
            gate?.await()
            if (captureMillis > 0) delay(captureMillis)
            frame.reset(540, 1200, screenScale = 2f, includesOverlay = windowId == null)
            if (textured) System.arraycopy(TEXTURE, 0, frame.pixels, 0, TEXTURE.size)
            paint?.invoke(frame)
            // Each capture shows a changed screen, so the analyzer runs the models every time.
            frame.pixels[0] = captures.size
            return result
        }

        override fun snapshotTree(): TreeSnapshot? = tree

        override fun render(scene: OverlayScene) {
            scenes.add(scene)
            log.add("render ${scene.shroud?.reason ?: "-"}${if (scene.peek) " peek" else ""}")
        }

        /** Decision 0060: the test's virtual time, in ms. */
        var clock: () -> Long = { 0L }

        /** Decision 0060: display screenshots taken for ad peeks. */
        var peeks = 0

        /** Decision 0060: the peek's frame still shows Ghadd's cover. */
        var peekShowsCover = false

        override fun nanoTime(): Long = clock() * 1_000_000L

        override fun watchOverlayFrame(): OverlayFrame = OverlayFrame { clock() * 1_000_000L }

        override suspend fun capturePeek(
            frame: PixelFrame,
            onRequested: () -> Unit,
            onAnswered: () -> Unit,
        ): CaptureResult {
            peeks++
            captures.add(null)
            log.add("peek")
            onRequested()
            if (captureMillis > 0) delay(captureMillis)
            onAnswered()
            frame.reset(540, 1200, screenScale = 2f, includesOverlay = false)
            if (textured) System.arraycopy(TEXTURE, 0, frame.pixels, 0, TEXTURE.size)
            if (peekShowsCover) frame.pixels.fill(OverlayRenderer.COVER_COLOR)
            paint?.invoke(frame)
            frame.pixels[0] = captures.size
            return result
        }

        /** Item 16: views on screen and their visible bounds; null once gone. */
        val views = LinkedHashMap<FakeView, BoundingBox?>()

        /** Item 16: the list child [scrollProbe] returns. */
        var probeView: FakeView? = null
        var anchorReads = 0

        /** 2026-12-21: photo and video views on screen and their visible bounds; null once gone. Not anchors. */
        val mediaViews = LinkedHashMap<FakeView, BoundingBox?>()

        /** 2026-12-21: tree walks, and the faces they were given. */
        var walks = 0
        val walkFaces = ArrayList<BoundingBox?>()

        override fun findAnchors(
            windowId: Int,
            boxes: List<BoundingBox>,
            scrollers: List<BoundingBox>,
            faces: List<BoundingBox?>,
        ): List<AnchorLookup> {
            walks++
            walkFaces.addAll(faces)
            return boxes.mapIndexed { i, box ->
                AnchorLookup(
                    views.entries
                        .filter { (view, bounds) -> view != probeView && bounds != null && AnchorRules.canHold(bounds, box, screenBounds) }
                        .minByOrNull { it.value!!.area }
                        ?.let { AnchorHit(it.key, it.value!!) },
                    media =
                        mediaViews.entries
                            .filter { (_, bounds) ->
                                bounds != null &&
                                    PersonClip.holds(PersonClip.uncut(bounds, screenBounds), box, faces.getOrNull(i))
                            }.minByOrNull { it.value!!.area }
                            ?.let { AnchorHit(it.key, PersonClip.uncut(it.value!!, screenBounds)) },
                    mediaViewport = screenBounds,
                    parts = partsOf(box, faces.getOrNull(i)),
                    partViewports = partsOf(box, faces.getOrNull(i)).map { screenBounds },
                )
            }
        }

        /** Rule 1: the photo and video views [box] is split into, as the walk finds them. */
        private fun partsOf(
            box: BoundingBox,
            face: BoundingBox?,
        ): List<AnchorHit> {
            val all = mediaViews.entries.filter { it.value != null }.map { it.key to PersonClip.uncut(it.value!!, screenBounds) }
            val bounds = all.map { it.second }
            return PersonClip.parts(box, bounds, face).map { p ->
                all[bounds.indexOfFirst { it === p }].let { AnchorHit(it.first, it.second) }
            }
        }

        override fun scrollProbe(region: BoundingBox): AnchorHit? = probeView?.let { v -> views[v]?.let { AnchorHit(v, it) } }

        override fun anchorBounds(anchor: ViewAnchor): BoundingBox? {
            anchorReads++
            val view = anchor as FakeView
            return if (view in mediaViews) mediaViews[view] else views[view]
        }

        /** Decision 0049: the view of a tree node, for a Sponsored post's cover to follow. */
        val nodeViews = HashMap<UiNode, FakeView>()

        override fun anchorOf(node: UiNode): ViewAnchor? = nodeViews[node]

        /** Whether each capture may fall back to the whole display. */
        val fullScreenAllowed = ArrayList<Boolean>()

        /** Item 25: what Android's window list names as the front app; null while it cannot be read. */
        var front: FrontApp? = null
        var frontReads = 0

        override fun frontApp(): FrontApp? {
            frontReads++
            return front
        }

        /** Moves every view by [dy], as a list scrolling by -[dy] does. */
        fun scrollViews(dy: Float) {
            for (entry in views.entries) entry.setValue(entry.value?.let { OverlayLayout.shifted(it, 0f, dy) })
            for (entry in mediaViews.entries) entry.setValue(entry.value?.let { OverlayLayout.shifted(it, 0f, dy) })
        }
    }

    private companion object {
        /** Item 23: a frame with content: bands of gray, as a photo gives. */
        val TEXTURE =
            IntArray(540 * 1200) { i ->
                val level = (i % 540 / 30 * 37 + i / 540 / 40 * 53) % 256
                (0xFF shl 24) or (level shl 16) or (level shl 8) or level
            }
    }

    private class FakeView(
        val name: String,
    ) : ViewAnchor {
        override fun toString() = name
    }

    /**
     * Debug reports (decision 0046): keeps what the controller hands over. Like [DebugRecorder], it
     * has [DebugRecorder.POOL] pictures: a picture comes back when it is recorded or released.
     */
    private class FakeSink : DebugSink {
        override var recording = false
        val entries = ArrayList<CaptureEntry>()
        val thumbnails = ArrayList<DebugThumbnail?>()
        val notes = ArrayList<String>()

        /** Pictures handed out and not given back yet. */
        var out = 0

        override fun note(line: String) {
            notes.add(line)
        }

        override fun thumbnail(frame: PixelFrame): DebugThumbnail? {
            if (out == DebugRecorder.POOL) return null
            out++
            return DebugThumbnail.of(frame, IntArray(0), maxSide = 8)
        }

        override fun record(
            entry: CaptureEntry,
            thumbnail: DebugThumbnail?,
        ) {
            entries.add(entry)
            thumbnails.add(thumbnail)
            if (thumbnail != null) out--
        }

        override fun release(thumbnail: DebugThumbnail) {
            out--
        }
    }

    private inner class Harness(
        val scope: TestScope,
        api: Int,
        screenBox: BoundingBox = screen,
        adCoverAllowed: Boolean = true,
    ) {
        val sink = FakeSink()
        val platform = FakePlatform(screenBox)
        val detector = FakePersonDetector(listOf(Detection(person, 0.9f)))
        val classifier = FakeGenderClassifier()
        val states = ArrayList<ShieldState>()
        val appsInFront = ArrayList<String>()
        val metrics = ShieldMetrics()
        val motionStats = MotionStats()
        val report = ShieldReportState()
        val infos = ArrayList<String>()
        val controller =
            ShieldController(
                // Foreground tasks for advanceUntilIdle, but not children of the test, so pending timers do not block it.
                scope = CoroutineScope(StandardTestDispatcher(scope.testScheduler) + SupervisorJob()),
                inference = StandardTestDispatcher(scope.testScheduler),
                treeDispatcher = StandardTestDispatcher(scope.testScheduler),
                clock = Clock { scope.testScheduler.currentTime },
                uptime = { scope.testScheduler.currentTime },
                apiLevel = api,
                rules = rules,
                platform = platform,
                ownPackage = "com.ghadd.app",
                publish = { states.add(it) },
                appInFront = { appsInFront.add(it) },
                metrics = metrics,
                homeScreen = { it == launcher },
                debug = sink,
                motionStats = motionStats,
                adCoverAllowed = adCoverAllowed,
                report = report,
                info = { infos.add(it) },
            )

        init {
            platform.clock = { scope.testScheduler.currentTime }
        }

        fun start(
            settings: FilterSettings? = settings(),
            genders: GenderClassifier = classifier,
        ) {
            controller.updateSettings(settings)
            controller.onModelsReady(FrameAnalyzer(detector, genders))
        }

        val state: ShieldState get() = states.last()

        fun summary(metric: ShieldMetric): MetricSummary = metrics.summary().single { it.metric == metric }
    }

    /** These tests check covers and motion, so each new person is covered until checked (decision 0053). */
    private fun settings(
        mode: ShieldMode = ShieldMode.BLUR,
        target: GenderTarget = GenderTarget.WOMEN,
        allowlist: Set<String> = emptySet(),
        safetyCheckFirst: Boolean? = true,
    ) = FilterSettings(genderTarget = target, shieldMode = mode, shieldAllowlist = allowlist, safetyCheckFirst = safetyCheckFirst)

    private fun TestScope.harness(
        api: Int = 34,
        screenBox: BoundingBox = screen,
        adCoverAllowed: Boolean = true,
    ) = Harness(this, api, screenBox, adCoverAllowed)

    private fun expanded(box: BoundingBox) = OverlayLayout.patchRect(box, screen)

    /** Rule 3 (2026-12-21 tuning): while the content moves up, the cover's bottom, its trailing edge, has no margin. */
    private fun movingUp(box: BoundingBox) = expanded(box)!!.let { BoundingBox(it.left, it.top, it.right, box.bottom) }

    /** Decision 0046: every checked capture goes to the debug buffer while the user keeps reports, and only then. */
    @Test
    fun `checked captures reach the debug buffer only while reports are kept`() =
        runTest {
            val h = harness()
            h.classifier.answer = { GenderResult(Gender.MALE, 0.97f) }
            h.start(settings(mode = ShieldMode.SMART_STRICT).copy(hideSensitivity = 0.7f, hideSensitivityChosen = true))
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertTrue(h.sink.entries.isEmpty())

            h.sink.recording = true
            h.controller.onContentChanged(app, 7, structural = true) { true }
            advanceUntilIdle()
            val entry = h.sink.entries.single()
            assertEquals(app, entry.packageName)
            assertEquals(GenderTarget.WOMEN, entry.target)
            assertEquals(0.70f, entry.sensitivity)
            assertTrue(entry.windowCapture)
            assertEquals(listOf(person), entry.analysis.detections.map { it.box })
            val track = entry.analysis.tracks.single()
            assertEquals("the second sure answer reveals", HideRule.TWO_SURE_VOTES, track.rule)
            assertEquals(AnswerSource.BODY, track.answer!!.source)
            assertNotNull(entry.risk)
            assertNotNull(h.sink.thumbnails.single())

            h.sink.recording = false
            h.controller.onContentChanged(app, 7, structural = true) { true }
            advanceUntilIdle()
            assertEquals(1, h.sink.entries.size)
        }

    /**
     * Decision 0046, tester report 2026-12-18: only 2 of 35 captures had pictures. A capture whose
     * result a window change dropped kept its picture, and the pool of 3 ran dry.
     */
    @Test
    fun `captures dropped after their check give their pictures back`() =
        runTest {
            val h = harness()
            h.sink.recording = true
            val other = "com.example.chat"
            var switches = DebugRecorder.POOL + 2
            val switching =
                object : PersonDetector {
                    override fun detect(frame: PixelFrame): List<Detection> {
                        // Another app comes to the front while this frame is checked: its result is dropped.
                        if (switches > 0) h.controller.onWindowChanged(if (switches-- % 2 == 0) app else other, "MainActivity", 7, true)
                        return listOf(Detection(person, 0.9f))
                    }

                    override fun close() = Unit
                }
            h.controller.updateSettings(settings())
            h.controller.onModelsReady(FrameAnalyzer(switching, h.classifier))
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertEquals(0, switches)
            assertTrue("dropped captures are not recorded", h.platform.captures.size > h.sink.entries.size)
            assertNotNull("the capture after them still has its picture", h.sink.thumbnails.last())
            assertEquals("every picture came back", 0, h.sink.out)
        }

    @Test
    fun `a window change is captured, detected and blurred`() =
        runTest {
            val h = harness()
            h.start()
            h.controller.onWindowChanged(app, "MainActivity", windowId = 7, isAppWindow = true)
            advanceUntilIdle()
            assertEquals(7, h.platform.captures.last())
            val scene = h.platform.scene
            assertEquals(HideStyle.BLUR, scene.style)
            assertEquals(expanded(person), scene.patches.single().box)
            assertNotNull(scene.patches.single().blur)
            assertNull(scene.shroud)
            assertEquals(ShieldState.Running(ShieldMode.BLUR, modelsReady = true), h.state)
        }

    /** Decision 0053: Blur after it shows has Safety check first off by default. */
    @Test
    fun `in blur after it shows a new person shows while checked, and a target answer blurs them`() =
        runTest {
            val h = harness()
            h.classifier.answer = { GenderResult(Gender.MALE, 0.7f) }
            h.start(settings(safetyCheckFirst = null))
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertTrue(
                h.platform.scene.patches
                    .isEmpty(),
            )
            h.classifier.answer = { GenderResult(Gender.FEMALE, 0.9f) }
            h.controller.onContentChanged(app, 7, structural = true) { true }
            advanceUntilIdle()
            assertNotNull(
                h.platform.scene.patches
                    .single()
                    .blur,
            )
            // Smart Strict shows a new person while checked too, unless the user turned the switch on.
            for ((choice, covers) in listOf(null to 0, true to 1)) {
                val smart = harness()
                smart.classifier.answer = { GenderResult(Gender.MALE, 0.7f) }
                smart.start(settings(mode = ShieldMode.SMART_STRICT, safetyCheckFirst = choice))
                smart.controller.onWindowChanged(app, "MainActivity", 7, true)
                advanceUntilIdle()
                assertEquals("choice $choice", covers, smart.platform.scene.patches.size)
            }
        }

    /**
     * Decision 0055: light mode comes from one gender-model run, measured when the models opened.
     * Automatic: over 150 ms checks only the 2 biggest people. On and Off ignore the time.
     */
    @Test
    fun `light mode follows the measured gender model time and the setting`() =
        runTest {
            val people =
                listOf(
                    Detection(BoundingBox(0f, 0f, 400f, 1000f), 0.9f),
                    Detection(BoundingBox(450f, 0f, 750f, 600f), 0.9f),
                    Detection(BoundingBox(800f, 1000f, 1000f, 1300f), 0.9f),
                )

            fun TestScope.checked(
                lightMode: LightMode,
                genderModelMillis: Long?,
            ): Pair<Int, CaptureEntry> {
                val h = harness()
                h.sink.recording = true
                h.classifier.answer = { GenderResult(Gender.MALE, 0.97f) }
                h.controller.updateSettings(settings().copy(lightMode = lightMode))
                h.controller.onModelsReady(FrameAnalyzer(FakePersonDetector(people), h.classifier), genderModelMillis)
                h.controller.onWindowChanged(app, "MainActivity", 7, true)
                advanceUntilIdle()
                return h.classifier.classified.size to h.sink.entries.single()
            }

            // A Galaxy M31: about 1.6 s per run. Light mode checks the 2 biggest; the third is the rest.
            val (slow, slowEntry) = checked(LightMode.AUTOMATIC, 1614L)
            assertEquals(2, slow)
            assertTrue(slowEntry.lightMode)
            assertEquals(1614L, slowEntry.genderModelMillis)
            // Blur after it shows: the rest show by default.
            assertEquals(
                HideRule.REST_SHOWN,
                slowEntry.analysis.tracks
                    .single { it.id == 3 }
                    .rule,
            )
            assertTrue(!slowEntry.coverRest)
            // A Galaxy S942B: normal mode checks everyone. At the line exactly, too.
            val (fast, fastEntry) = checked(LightMode.AUTOMATIC, 39L)
            assertEquals(3, fast)
            assertTrue(!fastEntry.lightMode)
            assertEquals(3, checked(LightMode.AUTOMATIC, 150L).first)
            assertEquals(3, checked(LightMode.AUTOMATIC, null).first)
            // On and Off do not look at the time.
            assertEquals(2, checked(LightMode.ON, 39L).first)
            assertEquals(3, checked(LightMode.OFF, 1614L).first)
        }

    /**
     * Decision 0057: after the switch to the gender model for the graphics chip, light mode on
     * Automatic follows the time of the model now in use, and each capture says which model ran.
     */
    @Test
    fun `light mode follows the gpu gender model's time after the switch`() =
        runTest {
            val people =
                listOf(
                    Detection(BoundingBox(0f, 0f, 400f, 1000f), 0.9f),
                    Detection(BoundingBox(450f, 0f, 750f, 600f), 0.9f),
                    Detection(BoundingBox(800f, 1000f, 1000f, 1300f), 0.9f),
                )

            fun TestScope.afterSwitch(gpuMillis: Long): Pair<CaptureEntry, CaptureEntry> {
                val h = harness()
                h.sink.recording = true
                h.classifier.answer = { GenderResult(Gender.MALE, 0.97f) }
                h.controller.updateSettings(settings())
                // A Galaxy M31 on the default model: 1217 ms, so light mode is on.
                h.controller.onModelsReady(FrameAnalyzer(FakePersonDetector(people), h.classifier), 1217L)
                h.controller.onWindowChanged(app, "MainActivity", 7, true)
                advanceUntilIdle()
                h.controller.onGpuGenderModel(gpuMillis)
                advanceUntilIdle()
                assertEquals("the switch itself asks for a capture", 2, h.sink.entries.size)
                return h.sink.entries[0] to h.sink.entries[1]
            }

            // 233 ms on the graphics chip is still above the 150 ms line: light mode stays on.
            val (before, m31) = afterSwitch(233L)
            assertTrue(before.lightMode)
            assertTrue(!before.gpuGenderModel)
            assertEquals(1217L, before.genderModelMillis)
            assertTrue(m31.lightMode)
            assertTrue(m31.gpuGenderModel)
            assertEquals(233L, m31.genderModelMillis)
            assertEquals(
                HideRule.REST_SHOWN,
                m31.analysis.tracks
                    .single { it.id == 3 }
                    .rule,
            )
            // A faster graphics chip, under the line: normal mode checks everyone again.
            val (_, fastChip) = afterSwitch(120L)
            assertTrue(!fastChip.lightMode)
            assertTrue(fastChip.gpuGenderModel)
            assertTrue(fastChip.analysis.tracks.none { it.rule == HideRule.REST_SHOWN || it.rule == HideRule.REST_COVERED })
        }

    @Test
    fun `the gpu gender model changes the light mode log line, and new models reset it`() =
        runTest {
            val h = harness()
            h.sink.recording = true
            h.controller.updateSettings(settings())
            // No models yet: a late switch is ignored.
            h.controller.onGpuGenderModel(233L)
            assertEquals("light mode off: gender model not measured (line 150 ms, setting AUTOMATIC)", h.controller.lightModeLine())
            h.controller.onModelsReady(FrameAnalyzer(h.detector, h.classifier), 1217L)
            h.controller.onGpuGenderModel(120L)
            assertEquals("light mode off: gender model 120 ms (line 150 ms, setting AUTOMATIC)", h.controller.lightModeLine())
            // The models open again, for example after a restart of the service: the default pair.
            h.controller.onModelsReady(FrameAnalyzer(h.detector, h.classifier), 1217L)
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertTrue(
                !h.sink.entries
                    .last()
                    .gpuGenderModel,
            )
            assertEquals("light mode on: gender model 1217 ms (line 150 ms, setting AUTOMATIC)", h.controller.lightModeLine())
        }

    @Test
    fun `the light mode log line names the setting, the time and the line`() =
        runTest {
            val h = harness()
            h.controller.updateSettings(settings())
            h.controller.onModelsReady(FrameAnalyzer(h.detector, h.classifier), 1614L)
            assertEquals("light mode on: gender model 1614 ms (line 150 ms, setting AUTOMATIC)", h.controller.lightModeLine())
            h.controller.updateSettings(settings().copy(lightMode = LightMode.OFF))
            assertEquals("light mode off: gender model 1614 ms (line 150 ms, setting OFF)", h.controller.lightModeLine())
            h.controller.onModelsMissing()
            assertEquals("light mode off: gender model not measured (line 150 ms, setting OFF)", h.controller.lightModeLine())
        }

    @Test
    fun `a confident non-target person is revealed on the second frame`() =
        runTest {
            val h = harness()
            h.classifier.answer = { GenderResult(Gender.MALE, 0.95f) }
            h.start()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertEquals(1, h.platform.scene.patches.size)
            h.controller.onContentChanged(app, 7, structural = true) { true }
            advanceUntilIdle()
            assertTrue(
                h.platform.scene.patches
                    .isEmpty(),
            )
        }

    @Test
    fun `strict modes draw covers`() =
        runTest {
            val h = harness(api = 33)
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertEquals(HideStyle.COVER, h.platform.scene.style)
            assertNull(
                h.platform.scene.patches
                    .single()
                    .blur,
            )
        }

    @Test
    fun `allowlisted apps and our own app pause the shield`() =
        runTest {
            val h = harness()
            h.start(settings(allowlist = setOf(app)))
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertEquals(ShieldState.Paused, h.state)
            assertTrue(h.platform.captures.isEmpty())
            assertTrue(h.platform.scene.isEmpty)
            h.controller.onWindowChanged("com.ghadd.app", "MainActivity", 8, true)
            advanceUntilIdle()
            assertEquals(ShieldState.Paused, h.state)
            assertTrue(h.platform.captures.isEmpty())
        }

    @Test
    fun `the home screen is no app in front, so covers go at once and nothing is captured`() =
        runTest {
            // Phone review 2026-12-16, item 3: on the launcher the shield sometimes blurred.
            val h = harness()
            h.start()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertEquals(1, h.platform.scene.patches.size)
            val captures = h.platform.captures.size

            h.controller.onWindowChanged(launcher, "Launcher", 3, true)
            assertTrue("covers go on the event, before any timer", h.platform.scene.isEmpty)
            h.controller.onContentChanged(launcher, 3, structural = true) { true }
            h.controller.onScrolled(launcher, 0, 400, null)
            advanceUntilIdle()
            assertEquals(captures, h.platform.captures.size)
            assertTrue(h.platform.scene.isEmpty)
            assertEquals(ShieldState.Paused, h.state)
            assertEquals(listOf(app), h.appsInFront)

            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertEquals(captures + 1, h.platform.captures.size)
            assertEquals(1, h.platform.scene.patches.size)
        }

    /** 2026-12-21: Home's last app is only an app the shield checked, not a quick pass on the way home. */
    @Test
    fun `an app in front for an instant is not the last app`() =
        runTest {
            val h = harness()
            h.start()
            h.controller.onWindowChanged("com.whatsapp", "HomeActivity", 5, true)
            advanceUntilIdle()
            assertEquals(listOf("com.whatsapp"), h.appsInFront)
            h.controller.onWindowChanged("com.google.android.googlequicksearchbox", "SearchActivity", 9, true)
            h.controller.onWindowChanged(launcher, "Launcher", 3, true)
            advanceUntilIdle()
            assertEquals(listOf("com.whatsapp"), h.appsInFront)
        }

    /** Phone review 2026-12-16, item 2a (decision 0044). */
    @Test
    fun `the developer view draws marks on top of covers only while it is on`() =
        runTest {
            val h = harness()
            h.classifier.answer = { GenderResult(Gender.FEMALE, 0.9f) }
            h.start(settings().copy(showDetections = true))
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            val scene = h.platform.scene
            assertEquals(1, scene.patches.size)
            assertEquals(listOf(DetectionMark(person, "F 0.90 body", shown = false)), scene.marks)

            h.controller.updateSettings(settings())
            assertTrue(
                "marks go at once when the setting goes off",
                h.platform.scene.marks
                    .isEmpty(),
            )
            assertEquals(1, h.platform.scene.patches.size)
        }

    @Test
    fun `the developer view is off by default`() =
        runTest {
            val h = harness()
            h.start()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertTrue(
                h.platform.scene.marks
                    .isEmpty(),
            )
        }

    @Test
    fun `a user pause removes covers and stops captures until resumed`() =
        runTest {
            val h = harness()
            h.start()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertEquals(1, h.platform.scene.patches.size)
            val captures = h.platform.captures.size

            h.controller.setUserPause(ShieldPause(untilMillis = 5_000L))
            assertEquals(ShieldState.PausedByUser(5_000L), h.state)
            assertTrue(h.platform.scene.isEmpty)
            h.controller.onContentChanged(app, 7, structural = true) { true }
            h.controller.onScrolled(app, 0, 40, null)
            advanceUntilIdle()
            assertEquals(captures, h.platform.captures.size)
            assertTrue(h.platform.scene.isEmpty)

            h.controller.setUserPause(null)
            advanceUntilIdle()
            assertEquals(ShieldState.Running(ShieldMode.BLUR, modelsReady = true), h.state)
            assertEquals(captures + 1, h.platform.captures.size)
            assertEquals(1, h.platform.scene.patches.size)
        }

    @Test
    fun `a pause until resumed has no end time and wins over missing models`() =
        runTest {
            val h = harness()
            h.controller.updateSettings(settings())
            h.controller.onModelsMissing()
            h.controller.setUserPause(ShieldPause(untilMillis = null))
            assertEquals(ShieldState.PausedByUser(null), h.state)
            h.controller.setUserPause(null)
            assertEquals(ShieldState.ModelsMissing, h.state)
        }

    @Test
    fun `checked apps are reported, ours is not, and a paused shield reports nothing`() =
        runTest {
            val h = harness()
            h.start()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            h.controller.onWindowChanged(app, "DetailActivity", 7, true)
            advanceUntilIdle()
            h.controller.onWindowChanged("com.ghadd.app", "MainActivity", 8, true)
            advanceUntilIdle()
            h.controller.onWindowChanged("com.android.systemui", "Shade", 9, isAppWindow = false)
            h.controller.setUserPause(ShieldPause(null))
            h.controller.onWindowChanged("com.example.bank", "Login", 10, true)
            advanceUntilIdle()
            // Checked apps only (2026-12-21): ours never, and a paused shield looks at nothing.
            assertEquals(listOf(app), h.appsInFront)
        }

    @Test
    fun `no settings yet means paused`() =
        runTest {
            val h = harness()
            h.start(settings = null)
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertEquals(ShieldState.Paused, h.state)
            assertTrue(h.platform.captures.isEmpty())
        }

    @Test
    fun `missing models are reported and nothing is captured`() =
        runTest {
            val h = harness()
            h.controller.updateSettings(settings())
            h.controller.onModelsMissing()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertEquals(ShieldState.ModelsMissing, h.state)
            assertTrue(h.platform.captures.isEmpty())
        }

    @Test
    fun `screen off clears the overlay and stops work`() =
        runTest {
            val h = harness()
            h.start()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            h.controller.onScreenOn(false)
            assertEquals(ShieldState.Paused, h.state)
            assertTrue(h.platform.scene.isEmpty)
            val captures = h.platform.captures.size
            h.controller.onContentChanged(app, 7, true) { true }
            advanceUntilIdle()
            assertEquals(captures, h.platform.captures.size)
            h.controller.onScreenOn(true)
            advanceUntilIdle()
            assertEquals(captures + 1, h.platform.captures.size)
        }

    @Test
    fun `keyboard and system windows do not change the app in front`() =
        runTest {
            val h = harness()
            h.start()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            h.controller.onWindowChanged("com.google.android.inputmethod.latin", "Keyboard", 9, isAppWindow = false)
            advanceUntilIdle()
            assertEquals(1, h.platform.scene.patches.size)
        }

    @Test
    fun `system UI in front hides the covers at once and keeps them for the app's return`() =
        runTest {
            // Emulator 2026-12-16 (bug A): the Chrome cover stayed on top of the notification
            // shade for 9 s and more, and hid its buttons.
            val h = harness(api = 33)
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            val cover =
                h.platform.scene.patches
                    .single()
            val captures = h.platform.captures.size

            h.controller.setSystemUiInFront(true)
            assertTrue("hidden at once", h.platform.scene.isEmpty)
            // Android 11 to 13 capture the whole display, shade included: nothing is checked under it.
            h.controller.onContentChanged(app, 7, structural = true) { true }
            h.controller.onScrolled(app, 0, 300, screen)
            advanceTimeBy(10_000)
            assertTrue(h.platform.scene.isEmpty)
            assertEquals(captures, h.platform.captures.size)

            // Our own cover hides the person again, so the detector finds nobody: the box is held.
            h.detector.detections = emptyList()
            h.controller.setSystemUiInFront(false)
            assertEquals(
                "back at once",
                cover,
                h.platform.scene.patches
                    .single(),
            )
            advanceUntilIdle()
            assertEquals("and confirmed", captures + 1, h.platform.captures.size)
            assertEquals(
                cover,
                h.platform.scene.patches
                    .single(),
            )
        }

    @Test
    fun `nothing is drawn over system UI, not even a cover-first shroud`() =
        runTest {
            val h = harness()
            h.start(settings(mode = ShieldMode.STRICT_EVERYWHERE))
            h.controller.setSystemUiInFront(true)
            // A notification opens another app while the shade is still listed.
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertTrue(h.platform.scene.isEmpty)
            assertTrue(h.platform.captures.isEmpty())
            h.controller.setSystemUiInFront(false)
            advanceUntilIdle()
            assertEquals(1, h.platform.captures.size)
            assertEquals(1, h.platform.scene.patches.size)
        }

    /**
     * Item 21 (release smoke 4, shot 35): two stray covers sat over the share sheet until it
     * closed. The sheet is no app: the app below stays the front app, its covers go while the sheet
     * is up, nothing is checked under it, and the covers come back when it closes.
     */
    @Test
    fun `the share sheet hides the covers, and they come back when it closes`() =
        runTest {
            val h = harness()
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            val cover =
                h.platform.scene.patches
                    .single()
            val captures = h.platform.captures.size

            // What the runtime sends: the sheet's window is no app window, and it covers the app.
            h.controller.onWindowChanged(
                ShieldWindows.INTENT_RESOLVER,
                "com.android.intentresolver.ChooserActivity",
                9,
                isAppWindow = false,
            )
            h.controller.setSystemUiInFront(true, kind = OverApp.CHOOSER)
            assertTrue("hidden at once", h.platform.scene.isEmpty)
            h.controller.onContentChanged(ShieldWindows.INTENT_RESOLVER, 9, structural = true) { false }
            h.controller.onContentChanged(app, 7, structural = true) { true }
            advanceTimeBy(5_000)
            assertTrue(h.platform.scene.isEmpty)
            assertEquals("nothing checked under the sheet", captures, h.platform.captures.size)
            assertEquals(listOf(app), h.appsInFront)

            h.controller.setSystemUiInFront(false)
            assertEquals(
                "back at once",
                cover,
                h.platform.scene.patches
                    .single(),
            )
            advanceUntilIdle()
            assertEquals("and confirmed", captures + 1, h.platform.captures.size)
        }

    @Test
    fun `boxes left unchecked under system UI still expire after the app returns`() =
        runTest {
            val h = harness()
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            h.controller.setSystemUiInFront(true)
            h.platform.result = CaptureResult.FAILED
            h.controller.setSystemUiInFront(false)
            assertEquals(1, h.platform.scene.patches.size)
            advanceTimeBy(ShieldController.STALE_MILLIS + 100)
            assertTrue(h.platform.scene.isEmpty)
        }

    @Test
    fun `known scroll deltas move covers with the content`() =
        runTest {
            val h = harness()
            h.start()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            h.platform.gate = CompletableDeferred()
            h.controller.onScrolled(app, dx = 0, dy = 100, container = screen)
            runCurrent()
            val moved = OverlayLayout.shifted(person, 0f, -100f)
            assertEquals(
                expanded(moved),
                h.platform.scene.patches
                    .single()
                    .box,
            )
            h.platform.gate!!.complete(Unit)
            advanceUntilIdle()
        }

    @Test
    fun `a refused screenshot is retried`() =
        runTest {
            val h = harness()
            h.start()
            h.platform.result = CaptureResult.RATE_LIMITED
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceTimeBy(CaptureScheduler.DEBOUNCE_MILLIS + 1)
            h.platform.result = CaptureResult.CAPTURED
            advanceUntilIdle()
            assertTrue(h.platform.captures.size >= 2)
            assertEquals(1, h.platform.scene.patches.size)
        }

    @Test
    fun `protected screens are left alone, or covered when the user asks`() =
        runTest {
            val h = harness()
            h.start()
            h.platform.result = CaptureResult.PROTECTED
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertTrue(h.platform.scene.isEmpty)
            h.controller.setCoverProtectedScreens(true)
            h.controller.onContentChanged(app, 7, true) { true }
            advanceUntilIdle()
            assertEquals(
                ShroudReason.PROTECTED_SCREEN,
                h.platform.scene.shroud
                    ?.reason,
            )
        }

    @Test
    fun `Android 11 to 13 keep people under our own patch hidden`() =
        runTest {
            val h = harness(api = 33)
            h.start()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertNull(h.platform.captures.last())
            // Our patch now hides the person in the capture; the detector finds nobody.
            h.detector.detections = emptyList()
            repeat(4) {
                h.controller.onContentChanged(app, 7, true) { true }
                advanceUntilIdle()
                assertEquals(1, h.platform.scene.patches.size)
            }
        }

    @Test
    fun `smart strict covers a full-screen ad first, and keeps it covered when a person is in it`() =
        runTest {
            val h = harness()
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.platform.gate = CompletableDeferred()
            h.controller.onWindowChanged(app, adActivity, 7, true)
            runCurrent()
            assertEquals(
                ShroudReason.AD,
                h.platform.scene.shroud
                    ?.reason,
            )
            assertTrue(
                h.platform.scene.shroud!!
                    .cutouts
                    .isEmpty(),
            )
            h.platform.gate!!.complete(Unit)
            h.platform.gate = null
            advanceTimeBy(5_000)
            assertTrue(h.platform.captures.isNotEmpty())
            assertEquals(
                ShroudReason.AD,
                h.platform.scene.shroud
                    ?.reason,
            )
        }

    /** Decision 0053, amended 2026-12-22: not sure keeps an ad covered while the checks go on, but never for good. */
    @Test
    fun `with safety check first off an ad with someone not sure stays covered until the checks are sure`() =
        runTest {
            val h = harness()
            h.platform.textured = true
            h.classifier.answer = { GenderResult(Gender.MALE, 0.8f) }
            h.start(settings(mode = ShieldMode.SMART_STRICT, safetyCheckFirst = null))
            h.controller.onWindowChanged(app, adActivity, 7, true)
            advanceTimeBy(6_000)
            assertEquals(
                ShroudReason.AD,
                h.platform.scene.shroud
                    ?.reason,
            )
            h.classifier.answer = { GenderResult(Gender.MALE, 0.95f) }
            advanceTimeBy(3_000)
            assertNull("sure he is a man: the ad shows", h.platform.scene.shroud)
            assertTrue(
                h.platform.scene.patches
                    .isEmpty(),
            )
            // Someone new Ghadd is not sure about, in the ad that shows: only their box is covered.
            val other = BoundingBox(600f, 1300f, 900f, 2000f)
            h.detector.detections = listOf(Detection(person, 0.9f), Detection(other, 0.9f))
            h.classifier.answer = { GenderResult(Gender.MALE, 0.8f) }
            advanceTimeBy(2_000)
            assertNull(h.platform.scene.shroud)
            assertEquals(1, h.platform.scene.patches.size)
            h.classifier.answer = { GenderResult(Gender.FEMALE, 0.9f) }
            advanceTimeBy(1_000)
            assertEquals(
                "a woman covers the ad for good",
                ShroudReason.AD,
                h.platform.scene.shroud
                    ?.reason,
            )
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    /** Decision 0053, amended 2026-12-22: the start of a Reel, but not someone who comes later in it. */
    @Test
    fun `with safety check first off a person not sure at the start of a short video stays covered, a later one shows`() =
        runTest {
            val h = harness()
            val youTube = "com.google.android.youtube"
            val player = SnapshotNode(null, null, "com.google.android.youtube:id/reel_recycler", null, false, screen, emptyList())
            h.platform.tree = TreeSnapshot(youTube, node(children = listOf(player)))
            h.classifier.answer = { GenderResult(Gender.MALE, 0.8f) }
            h.start(settings(mode = ShieldMode.SMART_STRICT, safetyCheckFirst = null))
            h.controller.onWindowChanged(youTube, "WatchWhileActivity", 7, true)
            advanceTimeBy(1_500)
            assertEquals(1, h.platform.scene.patches.size)
            advanceTimeBy(5_000)
            val later = BoundingBox(600f, 1300f, 900f, 2000f)
            h.detector.detections = listOf(Detection(person, 0.9f), Detection(later, 0.9f))
            h.controller.onContentChanged(youTube, 7, structural = true) { true }
            advanceTimeBy(1_000)
            assertTrue(
                "${h.platform.scene.patches}",
                h.platform.scene.patches
                    .single()
                    .box
                    .let { it.intersection(person) == person.area },
            )
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    @Test
    fun `with safety check first off a person not sure stays covered inside a sponsored post only`() =
        runTest {
            val (h, feed) = fbHarness()
            h.controller.updateSettings(settings(mode = ShieldMode.SMART_STRICT, safetyCheckFirst = null))
            h.classifier.answer = { GenderResult(Gender.MALE, 0.8f) }
            val inPost = BoundingBox(100f, 1400f, 400f, 2000f)
            h.detector.detections = listOf(Detection(BoundingBox(100f, 400f, 400f, 900f), 0.9f), Detection(inPost, 0.9f))
            feed.add(200f, label = "2h")
            feed.add(1_200f)
            h.controller.onWindowChanged(facebook, fbMain, 7, true)
            advanceTimeBy(1_500)
            assertTrue(
                "${h.platform.scene.patches}",
                h.platform.scene.patches
                    .single()
                    .box
                    .let { it.intersection(inPost) == inPost.area },
            )
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    /**
     * Items 15 and 23: an ad with nobody to hide settles for 2 s and 3 checks, then is shown. It is
     * checked as often as Android allows while it settles and while it shows.
     */
    @Test
    fun `an ad with nobody in it is revealed after it settles and checked at the fastest rate`() =
        runTest {
            val h = harness()
            h.platform.textured = true
            h.detector.detections = emptyList()
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.controller.onWindowChanged(app, adActivity, 7, true)
            // No screen events, yet checks go on about three times a second.
            advanceTimeBy(1_200)
            assertEquals(4, h.platform.captures.size)
            assertEquals(
                "still settling",
                ShroudReason.AD,
                h.platform.scene.shroud
                    ?.reason,
            )
            advanceTimeBy(1_300)
            assertNull(h.platform.scene.shroud)
            val before = h.platform.captures.size
            advanceTimeBy(1_020)
            assertEquals(before + 3, h.platform.captures.size)
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    /**
     * Item 23 (CapCut, Vungle, 20:12:46): the ad opened at 46.37 with the cover up. Its check at
     * 46.61 found nobody (the loading frame) and option B showed it. The check at 47.18 found two
     * women (F 0.96 and 0.97) and covered it again: about half a second of the ad showed. Replayed
     * here with the logged times: the ad is never shown.
     */
    @Test
    fun `the logged Vungle ad is never shown`() =
        runTest {
            val h = harness()
            val capCut = "com.lemon.lvoverseas"
            val women = listOf(Detection(BoundingBox(60f, 500f, 520f, 2000f), 0.9f), Detection(BoundingBox(560f, 480f, 1020f, 2000f), 0.9f))
            h.platform.textured = true
            h.platform.captureMillis = 160
            h.detector.detections = women
            h.classifier.answer = { box -> GenderResult(Gender.FEMALE, if (box.left < 540f) 0.97f else 0.96f) }
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.controller.onWindowChanged(capCut, "com.vega.edit.editpage.activity.EditActivity", 7, true)
            advanceTimeBy(5_000)
            // The ad's first frame (its loading frame) shows nobody; from the next one on, two women.
            h.detector.enqueue(emptyList())
            val captures = h.platform.captures.size
            val scenes = h.platform.scenes.size
            // 46.37: the ad opens.
            h.controller.onWindowChanged(capCut, "com.vungle.ads.internal.ui.VungleActivity", 8, true)
            advanceTimeBy(240)
            assertEquals("46.61: the first check ran and found nobody", captures + 1, h.platform.captures.size)
            assertEquals(
                ShroudReason.AD,
                h.platform.scene.shroud
                    ?.reason,
            )
            advanceTimeBy(570)
            assertEquals("47.18: two women", captures + 2, h.platform.captures.size)
            advanceTimeBy(5_000)
            val shown =
                h.platform.scenes
                    .drop(scenes)
                    .filter { it.shroud?.reason != ShroudReason.AD }
            assertTrue("the ad was shown ${shown.size} times", shown.isEmpty())
            assertEquals(
                LabelText.AD_STAYS_COVERED,
                h.platform.scene.shroud!!
                    .label!!
                    .text,
            )
            h.controller.onWindowChanged(capCut, "com.vega.edit.editpage.activity.EditActivity", 9, true)
            advanceUntilIdle()
        }

    /** Item 23: a blank or black frame is the ad loading. Nobody in it does not make the ad safe. */
    @Test
    fun `an ad whose frames stay blank is not shown`() =
        runTest {
            val h = harness()
            h.detector.detections = emptyList()
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.controller.onWindowChanged(app, adActivity, 7, true)
            advanceTimeBy(6_000)
            assertTrue(h.platform.captures.size >= 10)
            assertEquals(
                ShroudReason.AD,
                h.platform.scene.shroud
                    ?.reason,
            )
            // The ad's content arrives: nobody in it, so it shows after 3 checks in a row.
            h.platform.textured = true
            advanceTimeBy(1_100)
            assertNull(h.platform.scene.shroud)
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    /**
     * Item 15, option B (CapCut, 18:08:31): the ad's first frame showed nobody, so it was shown.
     * A woman appears: the ad is covered again and stays covered, whatever later frames show,
     * until its screen closes. A shown ad gets no cover-first on its changes: the fast checks do it.
     */
    @Test
    fun `a woman appearing mid-ad covers it again until its screen closes`() =
        runTest {
            val h = harness()
            h.platform.textured = true
            h.detector.detections = emptyList()
            h.classifier.answer = { GenderResult(Gender.FEMALE, 0.99f) }
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.controller.onWindowChanged(app, adActivity, 7, true)
            advanceTimeBy(2_500)
            assertNull(h.platform.scene.shroud)
            h.platform.log.clear()
            h.controller.onContentChanged(app, 7, structural = true) { true }
            assertTrue(h.platform.log.none { it == "render COVER_FIRST" })
            h.detector.detections = listOf(Detection(person, 0.9f))
            advanceTimeBy(400)
            assertEquals(
                ShroudReason.AD,
                h.platform.scene.shroud
                    ?.reason,
            )
            h.detector.detections = emptyList()
            advanceTimeBy(5_000)
            assertEquals(
                "a later safe frame never lifts it",
                ShroudReason.AD,
                h.platform.scene.shroud
                    ?.reason,
            )
            // The runtime ends the cover when this window leaves Android's list.
            assertEquals(7, h.controller.coveredAdWindow)
            h.controller.onWindowChanged(app, "", 8, true)
            assertNull(h.platform.scene.shroud)
            assertNull(h.controller.coveredAdWindow)
            advanceUntilIdle()
        }

    /** Item 18: the ad cover says why, counts down to the open edges, and says when it stays. */
    @Test
    fun `an ad cover is labelled, counts down, and says when it stays covered`() =
        runTest {
            val h = harness()
            h.classifier.answer = { GenderResult(Gender.FEMALE, 0.99f) }
            h.start(settings(mode = ShieldMode.SMART_STRICT).copy(closeButtonDelay = CloseButtonDelay.TEN))
            h.platform.gate = CompletableDeferred()
            h.controller.onWindowChanged(app, adActivity, 7, true)
            runCurrent()
            assertEquals(
                ShroudLabel(LabelText.AD_CHECKING, LabelNote.EDGES_OPEN_IN, 10),
                h.platform.scene.shroud!!
                    .label,
            )
            advanceTimeBy(1_001)
            assertEquals(
                9,
                h.platform.scene.shroud!!
                    .label!!
                    .seconds,
            )
            h.platform.gate!!.complete(Unit)
            h.platform.gate = null
            advanceTimeBy(1_000)
            assertEquals(
                ShroudLabel(LabelText.AD_STAYS_COVERED, LabelNote.EDGES_OPEN_IN, 8),
                h.platform.scene.shroud!!
                    .label,
            )
            advanceTimeBy(9_000)
            assertEquals(
                ShroudLabel(LabelText.AD_STAYS_COVERED),
                h.platform.scene.shroud!!
                    .label,
            )
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    // Item 27: ways out of a covered full-screen ad.

    /** A white X on a dark circle, centred at frame point ([cx], [cy]), as Vungle-like ads draw it. */
    private fun drawCloseButton(
        frame: PixelFrame,
        cx: Int,
        cy: Int,
    ) {
        for (y in cy - 22..cy + 22) {
            for (x in cx - 22..cx + 22) {
                val dx = x - cx
                val dy = y - cy
                if (dx * dx + dy * dy > 22 * 22) continue
                val stroke =
                    kotlin.math.abs(dx) <= 10 &&
                        kotlin.math.abs(dy) <= 10 &&
                        (kotlin.math.abs(dx - dy) <= 2 || kotlin.math.abs(dx + dy) <= 2)
                frame.pixels[y * frame.width + x] = if (stroke) 0xFFFAFAFA.toInt() else 0xFF282828.toInt()
            }
        }
    }

    @Test
    fun `an X found in a corner of a covered ad gets a cut-out, and every check logs each corner`() =
        runTest {
            val h = harness()
            h.sink.recording = true
            h.platform.density = 2.625f
            h.platform.textured = true
            h.classifier.answer = { GenderResult(Gender.FEMALE, 0.99f) }
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.controller.onWindowChanged(app, adActivity, 7, true)
            advanceTimeBy(1_000)
            assertEquals(
                LabelText.AD_STAYS_COVERED,
                h.platform.scene.shroud!!
                    .label!!
                    .text,
            )
            assertTrue(
                h.platform.scene.shroud!!
                    .cutouts
                    .isEmpty(),
            )
            val misses = h.sink.notes.filter { it.startsWith("ad x ") }
            assertTrue("${h.sink.notes}", misses.isNotEmpty())
            assertTrue(misses.last(), misses.last().matches(Regex("ad x tl none \\S+ tr none \\S+ bl none \\S+ br none \\S+ \\| tree .*")))
            // The countdown ends and the ad's X shows in the top-right corner (frame 540 x 1200, screen x2).
            h.platform.paint = { drawCloseButton(it, cx = 500, cy = 60) }
            h.controller.onContentChanged(app, 7, structural = true) { true }
            advanceTimeBy(700)
            val cutout =
                h.platform.scene.shroud!!
                    .cutouts
                    .single()
            assertTrue("$cutout", cutout.left < 1000f && 1000f < cutout.right && cutout.top < 120f && 120f < cutout.bottom)
            assertEquals(
                LabelNote.CLOSE_BUTTON,
                h.platform.scene.shroud!!
                    .label!!
                    .note,
            )
            assertTrue(
                h.sink.notes
                    .last { it.startsWith("ad x ") }
                    .contains("tr found"),
            )
            // The X goes away: after 3 checks that miss it, the hole closes.
            h.platform.paint = null
            repeat(3) {
                h.controller.onContentChanged(app, 7, structural = true) { true }
                advanceTimeBy(400)
            }
            assertTrue(
                h.platform.scene.shroud!!
                    .cutouts
                    .isEmpty(),
            )
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    @Test
    fun `a flagged ad with no close button is checked again each second without screen events`() =
        runTest {
            val h = harness()
            h.platform.textured = true
            h.classifier.answer = { GenderResult(Gender.FEMALE, 0.99f) }
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.controller.onWindowChanged(app, adActivity, 7, true)
            advanceTimeBy(1_000)
            val before = h.platform.captures.size
            advanceTimeBy(5_000)
            assertTrue("${h.platform.captures.size - before} captures", h.platform.captures.size - before in 4..6)
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    /** Item 27: the corners open 5 s after the ad opened, off the system bars, except where a hidden person is. */
    @Test
    fun `the corners of a covered ad open after 5 s, but not where a person is`() =
        runTest {
            val galaxy = BoundingBox(0f, 0f, 1080f, 2340f)
            val h = harness(screenBox = galaxy)
            h.platform.appArea = BoundingBox(0f, 110f, 1080f, 2214f)
            h.platform.density = 2.625f
            h.platform.textured = true
            // A woman reaching into the bottom-left corner.
            h.detector.detections = listOf(Detection(BoundingBox(20f, 1500f, 500f, 2300f), 0.9f))
            h.classifier.answer = { GenderResult(Gender.FEMALE, 0.99f) }
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.controller.onWindowChanged(app, adActivity, 7, true)
            advanceTimeBy(4_900)
            assertTrue(
                h.platform.scene.shroud!!
                    .cutouts
                    .isEmpty(),
            )
            advanceTimeBy(200)
            val side = 56f * 2.625f
            assertEquals(
                listOf(
                    BoundingBox(0f, 110f, side, 110f + side),
                    BoundingBox(1080f - side, 110f, 1080f, 110f + side),
                    BoundingBox(1080f - side, 2214f - side, 1080f, 2214f),
                ),
                h.platform.scene.shroud!!
                    .cutouts,
            )
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    /** Item 18: cover-first explains itself; Strict everywhere says less. */
    @Test
    fun `cover-first shrouds say they are checking`() =
        runTest {
            val h = harness()
            h.start(settings(mode = ShieldMode.STRICT_EVERYWHERE))
            h.platform.gate = CompletableDeferred()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            runCurrent()
            assertEquals(
                ShroudLabel(LabelText.CHECKING),
                h.platform.scene.shroud!!
                    .label,
            )
            h.platform.gate!!.complete(Unit)
            advanceUntilIdle()
        }

    /** Item 15, option B: a man shown after two sure answers does not flag the ad. */
    @Test
    fun `a confidently revealed man does not flag the ad`() =
        runTest {
            val h = harness()
            h.platform.textured = true
            h.classifier.answer = { GenderResult(Gender.MALE, 0.97f) }
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.controller.onWindowChanged(app, adActivity, 7, true)
            runCurrent()
            assertEquals(
                ShroudReason.AD,
                h.platform.scene.shroud
                    ?.reason,
            )
            // First frame: one sure answer, not shown yet. Second frame: he is shown. The ad shows
            // once it has settled (item 23).
            advanceTimeBy(2_500)
            assertTrue(h.platform.captures.size >= 2)
            assertNull(h.platform.scene.shroud)
            assertTrue(
                h.platform.scene.patches
                    .isEmpty(),
            )
            advanceTimeBy(3_000)
            assertNull(h.platform.scene.shroud)
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    @Test
    fun `a close button in the tree gets a cut-out, and edges uncover after the delay`() =
        runTest {
            val h = harness()
            val close = BoundingBox(980f, 60f, 1060f, 140f)
            h.platform.tree = TreeSnapshot(app, node(children = listOf(node(text = "Close", clickable = true, bounds = close))))
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.controller.onWindowChanged(app, adActivity, 7, true)
            advanceTimeBy(2_000)
            val shroud = h.platform.scene.shroud!!
            assertEquals(OverlayLayout.cutoutRect(close, screen), shroud.cutouts.single())

            h.platform.tree = TreeSnapshot(app, node())
            h.controller.onContentChanged(app, 7, true) { true }
            advanceTimeBy(31_000)
            assertEquals(
                OverlayLayout.edgesUncovered(screen),
                h.platform.scene.shroud!!
                    .bounds,
            )
        }

    @Test
    fun `below Android 14 smart strict falls back to blur-after-detection`() =
        runTest {
            val h = harness(api = 33)
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            h.controller.onContentChanged(app, 7, structural = true) { true }
            advanceUntilIdle()
            assertTrue(h.platform.scenes.none { it.shroud != null })
            assertEquals(0, h.platform.peeks)
        }

    @Test
    fun `strict everywhere covers each change until it is checked`() =
        runTest {
            val h = harness()
            h.start(settings(mode = ShieldMode.STRICT_EVERYWHERE))
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            h.platform.gate = CompletableDeferred()
            h.controller.onContentChanged(app, 7, structural = true) { true }
            runCurrent()
            assertEquals(
                ShroudReason.COVER_FIRST,
                h.platform.scene.shroud
                    ?.reason,
            )
            h.platform.gate!!.complete(Unit)
            advanceUntilIdle()
            assertNull(h.platform.scene.shroud)
            assertEquals(1, h.platform.scene.patches.size)
        }

    @Test
    fun `text-only changes do not cover first`() =
        runTest {
            val h = harness()
            h.start(settings(mode = ShieldMode.STRICT_EVERYWHERE))
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            val before = h.platform.scenes.size
            h.controller.onContentChanged(app, 7, structural = false) { true }
            runCurrent()
            assertTrue(
                h.platform.scenes
                    .drop(before)
                    .none { it.shroud != null },
            )
            advanceUntilIdle()
        }

    /**
     * Item 15c (CapCut, 18:05:33-36): a DNS hint alone raised a full cover and dropped it twice in
     * 3 s, with no ad on screen. Now it only checks sooner: no shroud, no debounce; people found are
     * covered as usual.
     */
    @Test
    fun `a DNS ad hint alone raises no shroud, it checks the screen at once`() =
        runTest {
            val h = harness()
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceTimeBy(1_000)
            val before = h.platform.captures.size
            h.controller.onAdHint("ads.example")
            runCurrent()
            assertEquals("checked at once", before + 1, h.platform.captures.size)
            advanceTimeBy(1_000)
            h.platform.log.clear()
            h.controller.onContentChanged(app, 7, structural = true) { true }
            runCurrent()
            assertEquals("no debounce while the hint is fresh", listOf("capture"), h.platform.log)
            assertTrue(h.platform.scenes.none { it.shroud != null })
            assertEquals(1, h.platform.scene.patches.size)
            advanceUntilIdle()
        }

    @Test
    fun `stop clears the overlay and reports disabled`() =
        runTest {
            val h = harness()
            h.start()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            h.controller.stop()
            assertTrue(h.platform.scene.isEmpty)
            assertEquals(ShieldState.Disabled, h.state)
        }

    @Test
    fun `time to cover after a check runs from the event to the patch`() =
        runTest {
            val h = harness()
            h.platform.captureMillis = 60
            h.start()
            h.controller.onWindowChanged(app, "MainActivity", 7, true, atMillis = currentTime - 20)
            advanceUntilIdle()
            val cover = h.summary(ShieldMetric.COVER_AFTER_CHECK)
            assertEquals(1L, cover.count)
            // 20 ms of dispatch, the 80 ms debounce, then a 60 ms capture.
            assertEquals(20 + CaptureScheduler.DEBOUNCE_MILLIS + 60, cover.p50Millis)
            assertEquals(60L, h.summary(ShieldMetric.CAPTURE_TO_RESULT).p50Millis)
            assertEquals(0L, h.summary(ShieldMetric.COVER_FIRST).count)

            // The same person in the next frame was covered all along: no new sample.
            h.controller.onContentChanged(app, 7, structural = true) { true }
            advanceUntilIdle()
            assertEquals(1L, h.summary(ShieldMetric.COVER_AFTER_CHECK).count)
            assertEquals(2L, h.summary(ShieldMetric.CAPTURE_TO_RESULT).count)
        }

    @Test
    fun `cover first is timed from the event, and its check adds no second sample`() =
        runTest {
            val h = harness()
            h.start(settings(mode = ShieldMode.STRICT_EVERYWHERE))
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            h.controller.onContentChanged(app, 7, structural = true, atMillis = currentTime - 12) { true }
            advanceUntilIdle()
            val first = h.summary(ShieldMetric.COVER_FIRST)
            assertEquals(2L, first.count)
            assertEquals(12L, first.p95Millis)
            assertEquals(0L, h.summary(ShieldMetric.COVER_AFTER_CHECK).count)
        }

    @Test
    fun `an ad cover counts as cover first`() =
        runTest {
            val h = harness()
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.controller.onWindowChanged(app, adActivity, 7, true, atMillis = currentTime - 5)
            assertEquals(5L, h.summary(ShieldMetric.COVER_FIRST).p50Millis)
            advanceTimeBy(5_000)
            assertEquals(0L, h.summary(ShieldMetric.COVER_AFTER_CHECK).count)
        }

    @Test
    fun `on Android 14+ a HIGH-risk change is covered by the event call, before any capture`() =
        runTest {
            val h = harness()
            h.start(settings(mode = ShieldMode.STRICT_EVERYWHERE))
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            h.platform.log.clear()
            h.controller.onContentChanged(app, 7, structural = true) { true }
            // No coroutine has run yet: the event call itself drew the shroud.
            assertEquals(listOf("render COVER_FIRST"), h.platform.log)
            advanceUntilIdle()
            assertEquals(listOf("render COVER_FIRST", "capture", "render -"), h.platform.log)
        }

    @Test
    fun `a full-screen ad is covered by the window event, before any capture`() =
        runTest {
            val h = harness()
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.platform.log.clear()
            h.controller.onWindowChanged(app, adActivity, 7, true)
            assertEquals(listOf("render AD"), h.platform.log)
            advanceTimeBy(1_000)
            assertEquals("capture", h.platform.log[1])
        }

    /**
     * Item 15a (CapCut, 18:08:31): the log said "shroud none" for the ad's first capture. The shroud
     * was up from the window event; the line showed only the state after the check, which revealed
     * the empty first frame. The line now shows both.
     */
    @Test
    fun `an ad screen is covered before its first capture, and the log shows the shroud before and after`() =
        runTest {
            val h = harness()
            h.sink.recording = true
            h.detector.detections = emptyList()
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.platform.log.clear()
            h.controller.onWindowChanged(app, adActivity, 7, true)
            assertEquals(listOf("render AD"), h.platform.log)
            advanceTimeBy(300)
            assertEquals("capture", h.platform.log[1])
            val entry = h.sink.entries.first()
            assertEquals(ShroudReason.AD, entry.shroudAtCapture)
            assertEquals("nobody in it, yet it settles first (item 23)", ShroudReason.AD, entry.shroud)
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    /**
     * Item 15a, the race (emulator, 2026-12-16): a capture of the screen before the ad was running
     * when the ad's window event raised the shroud. That frame showed nobody, and its check revealed
     * the ad. A check of a frame taken before the ad cover started is not the ad's check.
     */
    @Test
    fun `a capture taken before the ad opened never reveals the ad`() =
        runTest {
            val h = harness()
            h.detector.detections = emptyList()
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            h.platform.gate = CompletableDeferred()
            h.controller.onContentChanged(app, 7, structural = true) { true }
            advanceTimeBy(100)
            assertEquals("a capture of the old screen is running", "capture", h.platform.log.last())
            h.controller.onWindowChanged(app, adActivity, 8, true)
            assertEquals(
                ShroudReason.AD,
                h.platform.scene.shroud
                    ?.reason,
            )
            val gate = h.platform.gate!!
            h.platform.gate = null
            gate.complete(Unit)
            runCurrent()
            assertEquals(
                "the old frame does not reveal the ad",
                ShroudReason.AD,
                h.platform.scene.shroud
                    ?.reason,
            )
            // Captures of the ad itself follow; nobody in it, so it is shown once it settled (items 15, 23).
            h.platform.textured = true
            advanceTimeBy(2_500)
            assertNull(h.platform.scene.shroud)
            h.controller.onWindowChanged(app, "MainActivity", 9, true)
            advanceUntilIdle()
        }

    @Test
    fun `a scroll to the next Short is covered before its capture`() =
        runTest {
            val h = harness()
            val youTube = "com.google.android.youtube"
            val player = SnapshotNode(null, null, "com.google.android.youtube:id/reel_recycler", null, false, screen, emptyList())
            h.platform.tree = TreeSnapshot(youTube, node(children = listOf(player)))
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.controller.onWindowChanged(youTube, "WatchWhileActivity", 7, true)
            advanceTimeBy(5_000)
            assertNull(h.platform.scene.shroud)
            h.platform.log.clear()
            h.controller.onScrolled(youTube, dx = null, dy = null, container = null)
            assertEquals(listOf("render COVER_FIRST"), h.platform.log)
            // Item 18: a Short starting says the shield is checking it.
            assertEquals(
                ShroudLabel(LabelText.CHECKING_FOR_YOU),
                h.platform.scene.shroud!!
                    .label,
            )
            advanceTimeBy(1_000)
            // Under the shroud a veil may come and go; the capture still follows the cover.
            val beforeCapture = h.platform.log.takeWhile { it != "capture" }
            assertTrue(beforeCapture.all { it == "render COVER_FIRST" })
            assertTrue(h.platform.log.contains("capture"))
        }

    @Test
    fun `while models load, a HIGH-risk change is covered, then checked once they are ready`() =
        runTest {
            val h = harness()
            h.controller.updateSettings(settings(mode = ShieldMode.STRICT_EVERYWHERE))
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            runCurrent()
            assertEquals(
                ShroudReason.COVER_FIRST,
                h.platform.scene.shroud
                    ?.reason,
            )
            assertTrue(h.platform.captures.isEmpty())
            h.controller.onModelsReady(FrameAnalyzer(h.detector, h.classifier))
            advanceTimeBy(1_000)
            assertNull(h.platform.scene.shroud)
            assertEquals(1, h.platform.scene.patches.size)
        }

    @Test
    fun `with models missing, smart strict still covers a full-screen ad until the close-button delay`() =
        runTest {
            val h = harness()
            h.controller.updateSettings(settings(mode = ShieldMode.SMART_STRICT))
            h.controller.onModelsMissing()
            h.controller.onWindowChanged(app, adActivity, 7, true)
            runCurrent()
            assertEquals(ShieldState.ModelsMissing, h.state)
            assertEquals(
                screen,
                h.platform.scene.shroud!!
                    .bounds,
            )
            advanceTimeBy(29_000)
            assertEquals(
                screen,
                h.platform.scene.shroud!!
                    .bounds,
            )
            advanceTimeBy(2_000)
            assertEquals(
                OverlayLayout.edgesUncovered(screen),
                h.platform.scene.shroud!!
                    .bounds,
            )
            assertTrue(h.platform.captures.isEmpty())
        }

    @Test
    fun `with models missing, a HIGH-risk change stays covered for the user's delay, then the window is left alone`() =
        runTest {
            val h = harness()
            h.controller.updateSettings(settings(mode = ShieldMode.STRICT_EVERYWHERE).copy(closeButtonDelay = CloseButtonDelay.TEN))
            h.controller.onModelsMissing()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            assertEquals(
                ShroudReason.COVER_FIRST,
                h.platform.scene.shroud
                    ?.reason,
            )
            advanceTimeBy(9_000)
            assertNotNull(h.platform.scene.shroud)
            advanceTimeBy(2_000)
            assertNull(h.platform.scene.shroud)
            // No new trap in the same window.
            h.controller.onContentChanged(app, 7, structural = true) { true }
            assertNull(h.platform.scene.shroud)
            // A new window at a HIGH-risk moment is covered again.
            h.controller.onWindowChanged(app, "DetailActivity", 7, true)
            assertNotNull(h.platform.scene.shroud)
            assertTrue(h.platform.captures.isEmpty())
            assertEquals(ShieldState.ModelsMissing, h.state)
        }

    @Test
    fun `failed captures keep the cover until the close-button delay, then lift it`() =
        runTest {
            val h = harness()
            h.start(settings(mode = ShieldMode.STRICT_EVERYWHERE))
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceTimeBy(1_000)
            assertNull(h.platform.scene.shroud)
            h.platform.result = CaptureResult.FAILED
            h.controller.onContentChanged(app, 7, structural = true) { true }
            advanceTimeBy(10_000)
            assertEquals(
                ShroudReason.COVER_FIRST,
                h.platform.scene.shroud
                    ?.reason,
            )
            assertTrue("retried well past three failures", h.platform.captures.size > 10)
            advanceTimeBy(21_000)
            assertNull(h.platform.scene.shroud)
            val captures = h.platform.captures.size
            advanceTimeBy(5_000)
            assertEquals("no retries once lifted", captures, h.platform.captures.size)
        }

    @Test
    fun `a model that throws keeps the cover and never stops the shield`() =
        runTest {
            val h = harness()
            val broken =
                object : PersonDetector {
                    override fun detect(frame: PixelFrame): List<Detection> = throw IllegalStateException("GPU lost")

                    override fun close() = Unit
                }
            h.controller.updateSettings(settings(mode = ShieldMode.STRICT_EVERYWHERE).copy(closeButtonDelay = CloseButtonDelay.TEN))
            h.controller.onModelsReady(FrameAnalyzer(broken, h.classifier))
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceTimeBy(5_000)
            assertEquals(
                ShroudReason.COVER_FIRST,
                h.platform.scene.shroud
                    ?.reason,
            )
            advanceTimeBy(6_000)
            assertNull(h.platform.scene.shroud)
            assertEquals(ShieldState.Running(ShieldMode.STRICT_EVERYWHERE, modelsReady = true), h.state)
        }

    @Test
    fun `a person scrolled up the page leaves no cover where the photo was (bug A)`() =
        runTest {
            val h = harness()
            val low = BoundingBox(100f, 1200f, 400f, 1900f)
            h.detector.detections = listOf(Detection(low, 0.9f))
            h.start()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertEquals(
                expanded(low),
                h.platform.scene.patches
                    .single()
                    .box,
            )
            // The page scrolls 1000 px in three events. The person is now 1000 px higher.
            val high = OverlayLayout.shifted(low, 0f, -1000f)
            h.detector.detections = listOf(Detection(high, 0.9f))
            listOf(400, 400, 200).forEach { h.controller.onScrolled(app, 0, it, screen) }
            advanceTimeBy(5_000)
            assertEquals(
                listOf(expanded(high)),
                h.platform.scene.patches
                    .map { it.box },
            )
        }

    @Test
    fun `a person the detector stops finding loses the cover after one confirming frame`() =
        runTest {
            val h = harness()
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceTimeBy(1_000)
            val captures = h.platform.captures.size
            h.detector.detections = emptyList()
            h.controller.onContentChanged(app, 7, structural = true) { true }
            advanceTimeBy(CaptureScheduler.DEBOUNCE_MILLIS + 1)
            // Missed once: the cover stays, unconfirmed, and a confirming frame is asked for.
            assertEquals(captures + 1, h.platform.captures.size)
            assertEquals(1, h.platform.scene.patches.size)
            advanceTimeBy(2_000)
            assertTrue(
                h.platform.scene.patches
                    .isEmpty(),
            )
            assertEquals(captures + 2, h.platform.captures.size)
        }

    @Test
    fun `an unconfirmed cover expires when the confirming capture fails`() =
        runTest {
            val h = harness()
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceTimeBy(1_000)
            val captures = h.platform.captures.size
            h.detector.detections = emptyList()
            h.controller.onContentChanged(app, 7, structural = true) { true }
            advanceTimeBy(CaptureScheduler.DEBOUNCE_MILLIS + 1)
            assertEquals(captures + 1, h.platform.captures.size)
            assertEquals(1, h.platform.scene.patches.size)
            h.platform.result = CaptureResult.FAILED
            advanceTimeBy(ShieldController.UNCONFIRMED_MILLIS + 10)
            assertTrue(
                h.platform.scene.patches
                    .isEmpty(),
            )
        }

    @Test
    fun `boxes go when captures keep failing after a change, and the retries stop`() =
        runTest {
            val h = harness()
            h.start()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            h.platform.result = CaptureResult.FAILED
            h.controller.onContentChanged(app, 7, structural = true) { true }
            advanceTimeBy(ShieldController.STALE_MILLIS - 100)
            assertEquals(1, h.platform.scene.patches.size)
            assertTrue("failed captures are retried", h.platform.captures.size >= 4)
            advanceTimeBy(200)
            assertTrue(
                h.platform.scene.patches
                    .isEmpty(),
            )
            // At most the retry already planned runs; then nothing.
            advanceTimeBy(CaptureScheduler.MIN_INTERVAL_MILLIS)
            val captures = h.platform.captures.size
            advanceTimeBy(5_000)
            assertEquals(captures, h.platform.captures.size)
        }

    /**
     * Items 16, 22, 24 fallback: a scroll of unknown distance that no view and no velocity can
     * measure (a custom-drawn list). Covers and blur patches stay until the check after the scroll.
     * In Strict everywhere a veil hides the whole list; in Blur and Smart Strict there is no veil,
     * and the covers grow along the list instead (lean toward hiding).
     */
    @Test
    fun `an unmeasured scroll keeps the covers, grown along the list, and veils it only in strict everywhere`() =
        runTest {
            for (mode in listOf(ShieldMode.BLUR, ShieldMode.SMART_STRICT, ShieldMode.STRICT_EVERYWHERE)) {
                val h = harness()
                h.start(settings(mode = mode))
                h.controller.onWindowChanged(app, "MainActivity", 7, true)
                advanceUntilIdle()
                h.platform.gate = CompletableDeferred()
                h.controller.onScrolled(app, dx = null, dy = null, container = screen)
                advanceTimeBy(ShieldController.UNKNOWN_SCROLL_GRACE_MILLIS + 1)
                val box =
                    h.platform.scene.patches
                        .single()
                        .box
                if (mode == ShieldMode.STRICT_EVERYWHERE) {
                    assertEquals(mode.name, listOf(screen), h.platform.scene.veils)
                    assertEquals(mode.name, expanded(person), box)
                } else {
                    assertTrue(
                        mode.name,
                        h.platform.scene.veils
                            .isEmpty(),
                    )
                    // Grown as far as a calm scroll moves since it began (one event interval before its first event).
                    val since = ShieldController.UNKNOWN_SCROLL_GRACE_MILLIS + 1 + ScrollPredictor.EVENT_INTERVAL_MILLIS
                    val grow = minOf(ShieldController.UNSURE_PX_PER_MS * since, person.height * ShieldController.MAX_UNSURE_SHARE)
                    val grown = expanded(BoundingBox(person.left, person.top - grow, person.right, person.bottom + grow))!!
                    assertEquals(mode.name, grown.top, box.top, 2f)
                    assertEquals(mode.name, grown.bottom, box.bottom, 2f)
                    assertEquals(mode.name, grown.left, box.left, 0f)
                }
                // The detector finds nobody after the scroll: the check leaves no cover and no veil.
                h.detector.detections = emptyList()
                h.platform.gate!!.complete(Unit)
                h.platform.gate = null
                advanceUntilIdle()
                assertTrue(mode.name, h.platform.scene.isEmpty)
            }
        }

    @Test
    fun `an unknown scroll that the app also reports with a distance moves the blur instead`() =
        runTest {
            val h = harness()
            h.start()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            h.platform.gate = CompletableDeferred()
            val webView = BoundingBox(0f, 136f, 1080f, 1986f)
            val content = BoundingBox(0f, 136f, 1080f, 2337f)
            // Chrome: the WebView reports no distance, a content view reports it.
            h.controller.onScrolled(app, dx = null, dy = null, container = webView)
            h.controller.onScrolled(app, dx = 0, dy = 100, container = content)
            advanceTimeBy(ShieldController.UNKNOWN_SCROLL_GRACE_MILLIS + 1)
            assertEquals(
                expanded(OverlayLayout.shifted(person, 0f, -100f)),
                h.platform.scene.patches
                    .single()
                    .box,
            )
            // Later unknown scrolls of that view are the same motion: nothing is hidden.
            h.controller.onScrolled(app, dx = null, dy = null, container = webView)
            advanceTimeBy(ShieldController.UNKNOWN_SCROLL_GRACE_MILLIS + 1)
            assertEquals(1, h.platform.scene.patches.size)
            h.platform.gate!!.complete(Unit)
            advanceUntilIdle()
        }

    @Test
    fun `a scroll is checked again once it has settled`() =
        runTest {
            val h = harness()
            h.start()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceTimeBy(1_000)
            val before = h.platform.captures.size
            h.controller.onScrolled(app, 0, 50, screen)
            advanceUntilIdle()
            // One capture after the debounce, one after the fling could have coasted to a stop.
            assertEquals(before + 2, h.platform.captures.size)
        }

    @Test
    fun `patches stay inside the app window, never over the status bar (bug D)`() =
        runTest {
            val h = harness()
            // Pixel 7 emulator: 1080 x 2400, status bar 0 to 136, Chrome's window below it.
            h.platform.window = BoundingBox(0f, 136f, 1080f, 2400f)
            // A photo cut by the window's top edge: the detector box starts at the window's top.
            val atTop = BoundingBox(168f, 136f, 902f, 955f)
            h.detector.detections = listOf(Detection(atTop, 0.9f))
            h.start()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            val box =
                h.platform.scene.patches
                    .single()
                    .box
            assertEquals(136f, box.top)
            assertEquals(OverlayLayout.patchRect(atTop, screen)!!.bottom, box.bottom)
        }

    /**
     * Item 14: covers never hide Android's buttons. Pixel 7 emulator, 3-button navigation: status bar
     * 0 to 136, buttons from 2274. The ad window is edge to edge, so its bounds are the whole screen.
     */
    @Test
    fun `an ad shroud and patches stop at the status bar and the 3-button navigation bar`() =
        runTest {
            val h = harness()
            val area = BoundingBox(0f, 136f, 1080f, 2274f)
            h.platform.appArea = area
            val top = BoundingBox(100f, 20f, 400f, 700f)
            val bottom = BoundingBox(600f, 1900f, 900f, 2390f)
            h.detector.detections = listOf(Detection(top, 0.9f), Detection(bottom, 0.9f))
            h.start(settings(mode = ShieldMode.SMART_STRICT).copy(closeButtonDelay = CloseButtonDelay.TEN))
            h.controller.onWindowChanged(app, adActivity, 7, true)
            assertEquals(
                area,
                h.platform.scene.shroud!!
                    .bounds,
            )
            advanceTimeBy(1_000)
            val boxes =
                h.platform.scene.patches
                    .map { it.box }
            assertEquals(136f, boxes.minOf { it.top })
            assertEquals(2274f, boxes.maxOf { it.bottom })
            // After the user's delay the edges uncover inside the app area, not at the screen's edges.
            advanceTimeBy(10_000)
            assertEquals(
                OverlayLayout.edgesUncovered(area),
                h.platform.scene.shroud!!
                    .bounds,
            )
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    /** Item 14: Strict everywhere's cover-first shroud too, on a Galaxy S942B-like phone in landscape. */
    @Test
    fun `a cover-first shroud in landscape stops at the side navigation bar`() =
        runTest {
            val landscape = BoundingBox(0f, 0f, 2340f, 1080f)
            val h = harness(screenBox = landscape)
            // Status bar 0 to 110; the 3 buttons sit at the right edge from x 2214.
            val area = BoundingBox(0f, 110f, 2214f, 1080f)
            h.platform.appArea = area
            h.detector.detections = listOf(Detection(BoundingBox(2000f, 300f, 2300f, 900f), 0.9f))
            h.start(settings(mode = ShieldMode.STRICT_EVERYWHERE))
            h.platform.gate = CompletableDeferred()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            runCurrent()
            assertEquals(
                area,
                h.platform.scene.shroud!!
                    .bounds,
            )
            h.platform.gate!!.complete(Unit)
            advanceUntilIdle()
            assertNull(h.platform.scene.shroud)
            assertEquals(
                2214f,
                h.platform.scene.patches
                    .single()
                    .box.right,
            )
        }

    @Test
    fun `Android 11 to 13 release held boxes after a large scroll`() =
        runTest {
            val h = harness(api = 33)
            h.start()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            // Our patch hides the person; the detector sees nobody.
            h.detector.detections = emptyList()
            h.controller.onContentChanged(app, 7, true) { true }
            advanceUntilIdle()
            assertEquals(1, h.platform.scene.patches.size)
            // A scroll of a third of the screen: the box is not held as if still there.
            h.controller.onScrolled(app, 0, 900, screen)
            advanceUntilIdle()
            assertTrue(
                h.platform.scene.patches
                    .isEmpty(),
            )
        }

    private fun node(
        text: String? = null,
        clickable: Boolean = false,
        bounds: BoundingBox = screen,
        children: List<UiNode> = emptyList(),
    ): UiNode = SnapshotNode(text, null, null, null, clickable, bounds, children)

    @Test
    fun `a system UI event after a reconnect does not become the front app`() =
        runTest {
            // Review 2026-12-16: after a rebind, the status bar clock ticked first. It became the
            // front app and every event of the real app was ignored: no captures, no covers.
            val h = harness()
            h.start()
            h.controller.onContentChanged("com.android.systemui", 3, structural = true) { false }
            repeat(3) {
                h.controller.onContentChanged(app, 7, structural = true) { true }
                advanceUntilIdle()
            }
            assertEquals(listOf(app), h.appsInFront)
            assertTrue(h.platform.captures.isNotEmpty())
            assertEquals(1, h.platform.scene.patches.size)
        }

    /**
     * Item 25 (20:16:52): the service reconnected while Facebook was in front. The window list could
     * not name it yet, and Facebook sent no window event, so the shield ignored it for minutes.
     * Now the front app is read again after 0.2 s, doubling to 5 s, until it is known.
     */
    @Test
    fun `after a reconnect the front app is read from the window list until it is known`() =
        runTest {
            val h = harness()
            h.start()
            h.controller.seedFrontApp()
            assertEquals(1, h.platform.frontReads)
            advanceTimeBy(199)
            assertEquals(1, h.platform.frontReads)
            advanceTimeBy(2)
            assertEquals("again after 0.2 s", 2, h.platform.frontReads)
            advanceTimeBy(400)
            assertEquals("then after 0.4 s", 3, h.platform.frontReads)
            val captures = h.platform.captures.size
            h.platform.front = FrontApp(app, 7)
            advanceTimeBy(800)
            assertEquals(4, h.platform.frontReads)
            advanceUntilIdle()
            // Home's last app is reported once the shield checked it (2026-12-21).
            assertEquals(listOf(app), h.appsInFront)
            assertEquals(captures + 1, h.platform.captures.size)
            assertEquals(1, h.platform.scene.patches.size)
            advanceTimeBy(60_000)
            assertEquals("known: no more reads", 4, h.platform.frontReads)
        }

    @Test
    fun `an app window event ends the reads, and the screen coming on starts them`() =
        runTest {
            val h = harness()
            h.start()
            h.controller.seedFrontApp()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertEquals(1, h.platform.frontReads)

            val off = harness()
            off.start()
            off.controller.onScreenOn(false)
            off.controller.seedFrontApp()
            advanceTimeBy(10_000)
            assertEquals("no reads while the screen is off", 0, off.platform.frontReads)
            off.platform.front = FrontApp(app, 7)
            off.controller.onScreenOn(true)
            assertEquals(1, off.platform.frontReads)
            advanceUntilIdle()
            // Home's last app is reported once the shield checked it (2026-12-21).
            assertEquals(listOf(app), off.appsInFront)
        }

    /**
     * Item 25: the shield thought WhatsApp was in front while the user was in Facebook. Facebook's
     * events were ignored for good. Now 3 s of events with no capture read the front app again.
     */
    @Test
    fun `events with no capture for 3 s heal a wrong front app`() =
        runTest {
            val h = harness()
            h.sink.recording = true
            h.start()
            h.controller.onWindowChanged("com.whatsapp", "HomeActivity", 5, true)
            advanceUntilIdle()
            val captures = h.platform.captures.size
            h.platform.front = FrontApp(app, 7)
            repeat(30) {
                h.controller.onContentChanged(app, 7, structural = true) { true }
                advanceTimeBy(100)
            }
            assertEquals("2.9 s: not yet", captures, h.platform.captures.size)
            assertEquals(listOf("com.whatsapp"), h.appsInFront)
            h.controller.onContentChanged(app, 7, structural = true) { true }
            assertEquals("not checked yet", listOf("com.whatsapp"), h.appsInFront)
            advanceUntilIdle()
            assertEquals(listOf("com.whatsapp", app), h.appsInFront)
            assertEquals(captures + 1, h.platform.captures.size)
            assertEquals(1, h.platform.scene.patches.size)
            assertTrue(h.sink.notes.contains("skip not_front_app $app front com.whatsapp"))
            assertTrue(h.sink.notes.contains("heal front $app was com.whatsapp"))
        }

    /** Item 25: a screenshot that never returns would stop every later capture. */
    @Test
    fun `events with no capture for 3 s heal a capture that never returned`() =
        runTest {
            val h = harness()
            h.start()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            advanceTimeBy(1_000)
            val captures = h.platform.captures.size
            h.platform.front = FrontApp(app, 7)
            h.platform.gate = CompletableDeferred()
            h.controller.onContentChanged(app, 7, structural = true) { true }
            advanceTimeBy(100)
            assertEquals("this screenshot never returns", captures + 1, h.platform.captures.size)
            h.platform.gate = null
            repeat(30) {
                h.controller.onContentChanged(app, 7, structural = true) { true }
                advanceTimeBy(100)
            }
            assertEquals(captures + 1, h.platform.captures.size)
            h.controller.onContentChanged(app, 7, structural = true) { true }
            advanceUntilIdle()
            assertEquals("checked again", captures + 2, h.platform.captures.size)
            assertEquals(1, h.platform.scene.patches.size)
            assertEquals(listOf(app), h.appsInFront)
        }

    @Test
    fun `a resting shield and a front app it ignores never heal`() =
        runTest {
            val h = harness()
            h.start(settings(allowlist = setOf(app)))
            h.platform.front = FrontApp(app, 7)
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            repeat(100) {
                h.controller.onContentChanged(app, 7, structural = true) { true }
                h.controller.onContentChanged(ShieldWindows.SYSTEM_UI, 2, structural = true) { false }
                advanceTimeBy(100)
            }
            h.controller.setUserPause(ShieldPause(untilMillis = null))
            repeat(100) {
                h.controller.onContentChanged("com.whatsapp", 5, structural = true) { true }
                advanceTimeBy(100)
            }
            assertEquals(0, h.platform.frontReads)
            assertTrue(h.platform.captures.isEmpty())
        }

    /** Item 25 (debug mode): each event that starts no capture says why, at most every 2 s per reason and app. */
    @Test
    fun `events that start no capture log why`() =
        runTest {
            val h = harness()
            h.sink.recording = true
            h.start(settings(allowlist = setOf("com.example.ignored")))
            h.controller.onContentChanged(ShieldWindows.SYSTEM_UI, 2, structural = true) { false }
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            h.controller.onContentChanged("com.whatsapp", 5, structural = true) { true }
            h.controller.setSystemUiInFront(true, kind = OverApp.CHOOSER)
            h.controller.onContentChanged(app, 7, structural = true) { true }
            h.controller.setSystemUiInFront(false)
            advanceUntilIdle()
            h.controller.setUserPause(ShieldPause(untilMillis = null))
            repeat(3) { h.controller.onContentChanged(app, 7, structural = true) { true } }
            h.controller.setUserPause(null)
            advanceUntilIdle()
            h.controller.onScreenOn(false)
            h.controller.onScrolled(app, 0, 100, null)
            h.controller.onScreenOn(true)
            advanceUntilIdle()
            h.controller.onWindowChanged("com.example.ignored", "MainActivity", 8, true)
            h.controller.onWindowChanged(launcher, "Launcher", 3, true)
            h.controller.onWindowChanged("com.google.android.inputmethod.latin", "Keyboard", 9, isAppWindow = false)
            advanceUntilIdle()
            assertEquals(
                listOf(
                    "skip front_app_unknown com.android.systemui",
                    "skip not_front_app com.whatsapp front $app",
                    "skip chooser $app",
                    "skip paused $app",
                    "skip screen_off $app",
                    "skip app_ignored com.example.ignored",
                    "skip home_screen $launcher",
                    "skip not_app_window com.google.android.inputmethod.latin",
                ),
                h.sink.notes,
            )

            // A capture running, then the rate limit.
            h.sink.notes.clear()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            advanceTimeBy(1_000)
            h.platform.gate = CompletableDeferred()
            h.controller.onContentChanged(app, 7, structural = true) { true }
            advanceTimeBy(200)
            h.controller.onContentChanged(app, 7, structural = true) { true }
            h.platform.gate!!.complete(Unit)
            h.platform.gate = null
            runCurrent()
            h.controller.onScrolled(app, 0, 100, null)
            advanceUntilIdle()
            assertEquals(listOf("skip capture_in_flight $app", "skip rate_limit $app"), h.sink.notes)

            // Nothing is logged while the user keeps no reports.
            h.sink.recording = false
            h.sink.notes.clear()
            h.controller.onContentChanged("com.whatsapp", 5, structural = true) { true }
            assertTrue(h.sink.notes.isEmpty())
        }

    /** Decision 0046 (amended 2026-12-18): a report says why nothing was captured, even with the debug log off. */
    @Test
    fun `reports count why events start no capture, and name the front app`() =
        runTest {
            val h = harness()
            h.start()
            assertNull(h.report.frontApp)
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertEquals(app, h.report.frontApp)
            assertEquals(emptyMap<String, Int>(), h.report.skips.counts(currentTime))

            h.controller.setUserPause(ShieldPause(untilMillis = null))
            repeat(3) { h.controller.onContentChanged(app, 7, structural = true) { true } }
            h.controller.onScrolled(app, 0, 100, null)
            assertEquals(mapOf("paused" to 4), h.report.skips.counts(currentTime))
            assertTrue("the debug log is off", h.sink.notes.isEmpty())

            h.controller.stop()
            assertNull(h.report.frontApp)
        }

    @Test
    fun `covers from before a user pause do not come back after it`() =
        runTest {
            // Review 2026-12-16: the pause hid the overlay but kept its boxes. On resume they were
            // drawn at their old places, and Android 11 to 13 held them for 9 more frames.
            val h = harness(api = 33)
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertEquals(1, h.platform.scene.patches.size)

            h.controller.setUserPause(ShieldPause(untilMillis = null))
            h.detector.detections = emptyList()
            h.controller.setUserPause(null)
            assertTrue(
                "nothing old is redrawn",
                h.platform.scene.patches
                    .isEmpty(),
            )
            advanceUntilIdle()
            assertTrue(
                "nor held as our own cover",
                h.platform.scene.patches
                    .isEmpty(),
            )
        }

    // Item 16: covers that follow scrolling. A Facebook-like feed: a list below a 200 px top bar
    // that reports scrolls with no distance, (0, 0); a photo with a person in it.
    private val feed = BoundingBox(0f, 200f, 1080f, 2400f)
    private val photo = BoundingBox(0f, 300f, 1080f, 1300f)
    private val inPhoto = BoundingBox(200f, 400f, 600f, 1200f)

    private fun TestScope.feedHarness(mode: ShieldMode = ShieldMode.SMART_STRICT): Harness {
        val h = harness()
        h.platform.views[FakeView("photo")] = photo
        h.detector.detections = listOf(Detection(inPhoto, 0.9f))
        h.start(settings(mode = mode))
        h.controller.onWindowChanged(app, "MainActivity", 7, true)
        advanceUntilIdle()
        // Checks wait, so only the views move the covers.
        h.platform.gate = CompletableDeferred()
        return h
    }

    @Test
    fun `on a feed that scrolls with no distance, a cover follows its photo`() =
        runTest {
            val h = feedHarness()
            assertEquals(
                expanded(inPhoto),
                h.platform.scene.patches
                    .single()
                    .box,
            )
            repeat(3) {
                h.platform.scrollViews(-150f)
                h.controller.onScrolled(app, dx = 0, dy = 0, container = feed)
                advanceTimeBy(ShieldController.ANCHOR_INTERVAL_MILLIS + 1)
            }
            assertEquals(
                expanded(OverlayLayout.shifted(inPhoto, 0f, -450f)),
                h.platform.scene.patches
                    .single()
                    .box,
            )
            assertEquals(3L, h.motionStats.coversMoved)
            // The measured scroll is no unknown move: no veil over the whole list.
            advanceTimeBy(ShieldController.UNKNOWN_SCROLL_GRACE_MILLIS * 4)
            assertTrue(
                h.platform.scene.veils
                    .none { it == feed },
            )
            h.platform.gate!!.complete(Unit)
            h.platform.gate = null
            advanceUntilIdle()
        }

    /** Item 22: the entering strip is veiled in Strict everywhere only. */
    @Test
    fun `new content entering the feed is veiled until a check has seen it, in strict everywhere`() =
        runTest {
            val h = feedHarness(ShieldMode.STRICT_EVERYWHERE)
            h.platform.scrollViews(-300f)
            h.controller.onScrolled(app, dx = 0, dy = 0, container = feed)
            advanceTimeBy(ShieldController.ANCHOR_INTERVAL_MILLIS + 1)
            assertEquals(listOf(BoundingBox(0f, 2100f, 1080f, 2400f)), h.platform.scene.veils)
            // The check of a capture after the scroll clears the band.
            h.detector.detections = listOf(Detection(OverlayLayout.shifted(inPhoto, 0f, -300f), 0.9f))
            h.platform.gate!!.complete(Unit)
            h.platform.gate = null
            advanceUntilIdle()
            assertTrue(
                h.platform.scene.veils
                    .isEmpty(),
            )
            assertTrue(h.motionStats.veils >= 1)
        }

    @Test
    fun `with nobody hidden, a list child measures the scroll for the veil`() =
        runTest {
            val h = feedHarness(ShieldMode.STRICT_EVERYWHERE)
            h.platform.views.clear()
            val post = FakeView("post")
            h.platform.views[post] = BoundingBox(0f, 1400f, 1080f, 2000f)
            h.platform.probeView = post
            h.detector.detections = emptyList()
            h.platform.gate!!.complete(Unit)
            h.platform.gate = null
            h.controller.onContentChanged(app, 7, structural = true) { true }
            advanceUntilIdle()
            assertTrue(h.platform.scene.isEmpty)
            h.platform.gate = CompletableDeferred()
            // The first scroll event finds the post; the next ones measure it.
            h.controller.onScrolled(app, dx = 0, dy = 0, container = feed)
            advanceTimeBy(ShieldController.ANCHOR_INTERVAL_MILLIS + 1)
            h.platform.scrollViews(-200f)
            h.controller.onScrolled(app, dx = 0, dy = 0, container = feed)
            advanceTimeBy(ShieldController.ANCHOR_INTERVAL_MILLIS + 1)
            assertEquals(listOf(BoundingBox(0f, 2200f, 1080f, 2400f)), h.platform.scene.veils)
            h.platform.gate!!.complete(Unit)
            advanceUntilIdle()
        }

    /** Item 24, lean toward hiding: a cover whose photo's view is gone stays until a check says the person left. */
    @Test
    fun `a cover whose photo's view is gone stays until the check it asks for`() =
        runTest {
            val h = feedHarness()
            h.platform.views[
                h.platform.views.keys
                    .single(),
            ] = null
            h.controller.onScrolled(app, dx = 0, dy = 0, container = feed)
            advanceTimeBy(ShieldController.ANCHOR_INTERVAL_MILLIS + 1)
            assertEquals(1, h.platform.scene.patches.size)
            assertEquals(1L, h.motionStats.coversDropped)
            // The check finds nobody: then the cover goes.
            h.detector.detections = emptyList()
            h.platform.gate!!.complete(Unit)
            h.platform.gate = null
            advanceUntilIdle()
            assertTrue(
                h.platform.scene.patches
                    .isEmpty(),
            )
        }

    @Test
    fun `a cover is cut where the list cuts its photo`() =
        runTest {
            // Decision 0039 rule 3 is off (2026-12-21): these expect the trimmed trailing edge.
            assumeTrue(ShieldController.TRIM_TRAILING_EDGE)
            val h = feedHarness()
            // The photo slides under the top bar: its visible top stays at the list's top, 200.
            val view =
                h.platform.views.keys
                    .single()
            h.platform.views[view] = BoundingBox(0f, 200f, 1080f, 900f)
            h.controller.onScrolled(app, dx = 0, dy = 0, container = feed)
            advanceTimeBy(ShieldController.ANCHOR_INTERVAL_MILLIS + 1)
            val box =
                h.platform.scene.patches
                    .single()
                    .box
            assertEquals("cut at the list's top", 200f, box.top)
            assertEquals("the trailing edge has no margin", OverlayLayout.shifted(inPhoto, 0f, -400f).bottom, box.bottom)
            h.platform.gate!!.complete(Unit)
            advanceUntilIdle()
        }

    /** Item 24, layer 2: one read per frame while the list scrolls, however many events come; none after it stops. */
    @Test
    fun `views are read once a frame while the list scrolls, and not after it stops`() =
        runTest {
            val h = feedHarness()
            val before = h.platform.anchorReads
            repeat(100) {
                h.controller.onScrolled(app, dx = 0, dy = 0, container = feed)
                advanceTimeBy(10)
            }
            val reads = h.platform.anchorReads - before
            assertTrue("$reads reads in 1 s", reads in 50..63)
            advanceTimeBy(1_000)
            val after = h.platform.anchorReads
            advanceTimeBy(1_000)
            assertEquals("the frame loop stopped with the scroll", after, h.platform.anchorReads)
            assertTrue(h.motionStats.snapshot().roundP50Micros != null)
            h.platform.gate!!.complete(Unit)
            advanceUntilIdle()
        }

    @Test
    fun `a known scroll moves covers by its distance, even when the views report late, and veils the strip only in strict everywhere`() =
        runTest {
            for (mode in listOf(ShieldMode.SMART_STRICT, ShieldMode.STRICT_EVERYWHERE)) {
                val h = feedHarness(mode)
                // Chrome reports distances, but its views' bounds lag (emulator, 2026-12-16): they stay put.
                h.controller.onScrolled(app, dx = 0, dy = 120, container = feed)
                advanceTimeBy(ShieldController.ANCHOR_INTERVAL_MILLIS + 1)
                assertEquals(
                    mode.name,
                    expanded(OverlayLayout.shifted(inPhoto, 0f, -120f)),
                    h.platform.scene.patches
                        .single()
                        .box,
                )
                val strip = if (mode == ShieldMode.STRICT_EVERYWHERE) listOf(BoundingBox(0f, 2280f, 1080f, 2400f)) else emptyList()
                assertEquals(mode.name, strip, h.platform.scene.veils)
                assertEquals(0L, h.motionStats.coversDropped)
                h.platform.gate!!.complete(Unit)
                advanceUntilIdle()
            }
        }

    // Decision 0047: Advanced shield settings. The user switches parts of the shield off.
    // Decision 0059: "Hide people while scrolling" off. Scrolling is not checked; the special cases
    // are checked as with the switch on.

    @Test
    fun `with the switch off nothing is captured or covered while scrolling`() =
        runTest {
            for (mode in listOf(ShieldMode.SMART_STRICT, ShieldMode.STRICT_EVERYWHERE)) {
                val h = harness()
                h.sink.recording = true
                h.start(settings(mode = mode).copy(hidePeople = false))
                h.controller.onWindowChanged(app, "MainActivity", 7, true)
                h.controller.onContentChanged(app, 7, structural = true) { true }
                h.controller.onScrolled(app, 0, 100, null)
                h.controller.onAdHint("ads.example")
                advanceTimeBy(5_000)
                assertTrue(mode.name, h.platform.captures.isEmpty())
                assertEquals(mode.name, 0, h.detector.calls)
                assertTrue(mode.name, h.platform.scenes.all { it.patches.isEmpty() && it.shroud == null })
                assertTrue("${h.sink.notes}", h.sink.notes.contains("skip people_off $app"))
                assertTrue("${h.sink.notes}", h.sink.notes.none { it.startsWith("capture people_off") })
                // Events that start no capture are expected now: the shield does not try to heal.
                assertEquals(0, h.platform.frontReads)
            }
        }

    @Test
    fun `with the switch off and no special case left, the switch counts as on`() =
        runTest {
            val left =
                listOf(
                    "blur" to settings(mode = ShieldMode.BLUR).copy(hidePeople = false),
                    "strict, ads off" to settings(mode = ShieldMode.STRICT_EVERYWHERE).copy(hidePeople = false, coverAds = false),
                    "smart, all three off" to
                        settings(mode = ShieldMode.SMART_STRICT).copy(
                            hidePeople = false,
                            coverAds = false,
                            coverFirstSponsored = false,
                            coverFirstShortVideoStart = false,
                        ),
                )
            for ((name, stored) in left) {
                val h = harness()
                h.start(stored)
                h.controller.onWindowChanged(app, "MainActivity", 7, true)
                advanceTimeBy(2_000)
                assertTrue(name, h.platform.captures.isNotEmpty())
                assertEquals(name, 1, h.platform.scene.patches.size)
            }
            // Android 11 to 13 cover only full-screen ads first (decision 0060). With that off, nothing is left.
            val old = harness(api = 33)
            old.start(settings(mode = ShieldMode.SMART_STRICT).copy(hidePeople = false, coverAds = false))
            old.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceTimeBy(2_000)
            assertEquals(1, old.platform.scene.patches.size)
        }

    @Test
    fun `switching hide people off removes the covers at once`() =
        runTest {
            val h = harness()
            val on = settings(mode = ShieldMode.SMART_STRICT)
            h.start(on)
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertEquals(1, h.platform.scene.patches.size)
            h.controller.updateSettings(on.copy(hidePeople = false))
            assertTrue(
                h.platform.scene.patches
                    .isEmpty(),
            )
            val captures = h.platform.captures.size
            h.controller.onContentChanged(app, 7, structural = true) { true }
            advanceUntilIdle()
            assertEquals(captures, h.platform.captures.size)
        }

    @Test
    fun `with the switch off a full-screen ad is covered first, checked, and shown after its checks`() =
        runTest {
            for (mode in listOf(ShieldMode.SMART_STRICT, ShieldMode.STRICT_EVERYWHERE)) {
                val h = harness()
                h.sink.recording = true
                h.platform.textured = true
                h.detector.detections = emptyList()
                h.start(settings(mode = mode).copy(hidePeople = false))
                h.controller.onWindowChanged(app, adActivity, 7, true)
                runCurrent()
                assertEquals(
                    mode.name,
                    LabelText.AD_CHECKING,
                    h.platform.scene.shroud!!
                        .label!!
                        .text,
                )
                advanceTimeBy(2_500)
                assertNull(mode.name, h.platform.scene.shroud)
                assertTrue(mode.name, h.detector.calls >= 3)
                assertTrue("${h.sink.notes}", h.sink.notes.contains("capture people_off ad $app"))
                assertEquals(
                    mode.name,
                    SpecialCase.AD,
                    h.sink.entries
                        .last()
                        .specialCase,
                )
                // The ad ends: checks stop, as while scrolling.
                h.controller.onWindowChanged(app, "MainActivity", 8, true)
                runCurrent()
                val captures = h.platform.captures.size
                h.controller.onContentChanged(app, 8, structural = true) { true }
                advanceTimeBy(2_000)
                assertEquals(mode.name, captures, h.platform.captures.size)
            }
        }

    /** Android 16 emulator, 2026-12-20: a cold start sent the app's starting window after the ad's own. */
    @Test
    fun `a late event of a window Android no longer lists does not end a covered ad`() =
        runTest {
            for (people in listOf(true, false)) {
                val h = harness()
                h.sink.recording = true
                h.platform.textured = true
                h.classifier.answer = { GenderResult(Gender.FEMALE, 0.99f) }
                h.start(settings(mode = ShieldMode.SMART_STRICT).copy(hidePeople = people))
                h.controller.onWindowChanged(app, adActivity, 7, true)
                runCurrent()
                h.platform.gone.add(6)
                h.controller.onWindowChanged(app, "android.widget.FrameLayout", 6, true)
                advanceTimeBy(3_000)
                assertEquals(
                    "people $people",
                    ShroudReason.AD,
                    h.platform.scene.shroud
                        ?.reason,
                )
                assertEquals("people $people", 7, h.controller.coveredAdWindow)
                assertTrue("${h.sink.notes}", h.sink.notes.contains("ad window event ignored: window 6 is gone"))
                // A listed window of the app ends it, as before.
                h.controller.onWindowChanged(app, "MainActivity", 8, true)
                runCurrent()
                assertNull("people $people", h.controller.coveredAdWindow)
                advanceUntilIdle()
            }
        }

    @Test
    fun `with the switch off a person in a full-screen ad keeps it covered to the end`() =
        runTest {
            val h = harness()
            h.platform.textured = true
            h.classifier.answer = { GenderResult(Gender.FEMALE, 0.99f) }
            h.start(settings(mode = ShieldMode.SMART_STRICT).copy(hidePeople = false))
            h.controller.onWindowChanged(app, adActivity, 7, true)
            advanceTimeBy(6_000)
            assertEquals(
                ShroudReason.AD,
                h.platform.scene.shroud
                    ?.reason,
            )
            assertEquals(
                LabelText.AD_STAYS_COVERED,
                h.platform.scene.shroud!!
                    .label!!
                    .text,
            )
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            runCurrent()
            assertNull(h.platform.scene.shroud)
            assertTrue(
                h.platform.scene.patches
                    .isEmpty(),
            )
        }

    @Test
    fun `with the switch off the ad settings apply as with the switch on`() =
        runTest {
            val h = harness()
            h.platform.textured = true
            h.detector.detections = emptyList()
            val stored =
                settings(mode = ShieldMode.SMART_STRICT).copy(
                    hidePeople = false,
                    adWithNobody = AdWithNobody.KEEP_COVERED,
                )
            h.start(stored)
            h.controller.onWindowChanged(app, adActivity, 7, true)
            advanceTimeBy(6_000)
            assertEquals(
                ShroudReason.AD,
                h.platform.scene.shroud
                    ?.reason,
            )
            assertTrue("people are checked", h.detector.calls > 0)
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    @Test
    fun `keep it covered to the end keeps an ad with nobody in it covered`() =
        runTest {
            val h = harness()
            h.platform.textured = true
            h.detector.detections = emptyList()
            h.start(settings(mode = ShieldMode.SMART_STRICT).copy(adWithNobody = AdWithNobody.KEEP_COVERED))
            h.controller.onWindowChanged(app, adActivity, 7, true)
            advanceTimeBy(6_000)
            assertEquals(
                ShroudReason.AD,
                h.platform.scene.shroud
                    ?.reason,
            )
            assertEquals(
                LabelText.AD_STAYS_COVERED,
                h.platform.scene.shroud!!
                    .label!!
                    .text,
            )
            // People are still checked under it, as in any covered ad.
            assertTrue(h.detector.calls > 0)
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    @Test
    fun `with cover ads off a full-screen ad is not covered, and people in it are hidden as usual`() =
        runTest {
            val h = harness()
            h.sink.recording = true
            h.classifier.answer = { GenderResult(Gender.FEMALE, 0.99f) }
            h.start(settings(mode = ShieldMode.SMART_STRICT).copy(coverAds = false))
            h.controller.onWindowChanged(app, adActivity, 7, true)
            advanceTimeBy(6_000)
            assertTrue(h.platform.scenes.none { it.shroud != null })
            assertNull(h.controller.coveredAdWindow)
            assertEquals(1, h.platform.scene.patches.size)
            assertTrue("${h.sink.notes}", h.sink.notes.contains("skip ad_cover_off $app"))
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    @Test
    fun `with cover ads off strict everywhere still covers each change of the ad first`() =
        runTest {
            val h = harness()
            h.start(settings(mode = ShieldMode.STRICT_EVERYWHERE).copy(coverAds = false))
            h.platform.gate = CompletableDeferred()
            h.controller.onWindowChanged(app, adActivity, 7, true)
            runCurrent()
            assertEquals(
                ShroudReason.COVER_FIRST,
                h.platform.scene.shroud
                    ?.reason,
            )
            assertNull(h.controller.coveredAdWindow)
            h.platform.gate!!.complete(Unit)
            advanceUntilIdle()
        }

    /** Decision 0047, amended 2026-12-22: settings stored with the old switches off open both ways out again. */
    @Test
    fun `the hole over the X and the corner peek work with their old switches stored off`() =
        runTest {
            val h = harness()
            h.sink.recording = true
            h.platform.textured = true
            h.classifier.answer = { GenderResult(Gender.FEMALE, 0.99f) }
            val close = BoundingBox(980f, 60f, 1060f, 140f)
            h.platform.tree = TreeSnapshot(app, node(children = listOf(node(text = "Close", clickable = true, bounds = close))))
            h.start(settings(mode = ShieldMode.SMART_STRICT).copy(adCloseHole = false, adCornerPeek = false))
            h.controller.onWindowChanged(app, adActivity, 7, true)
            repeat(3) {
                h.controller.onContentChanged(app, 7, structural = true) { true }
                advanceTimeBy(1_000)
            }
            assertTrue(
                "${h.platform.scene}",
                h.platform.scene.shroud!!
                    .cutouts
                    .any { it.intersection(close) > 0f },
            )
            advanceTimeBy(5_000)
            assertTrue("${h.sink.notes}", h.sink.notes.any { it.startsWith("ad corners open") })
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    // Decision 0011 fallback: a build that may not cover ads (AD_COVER_ALLOWED false).

    @Test
    fun `without ad covering a full-screen ad is checked at once, not covered, and people in it are hidden`() =
        runTest {
            val h = harness(adCoverAllowed = false)
            h.sink.recording = true
            h.classifier.answer = { GenderResult(Gender.FEMALE, 0.99f) }
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceTimeBy(1_000)
            val captures = h.platform.captures.size
            h.controller.onWindowChanged(app, adActivity, 8, true)
            runCurrent()
            assertEquals("no debounce: the ad window is a hint", captures + 1, h.platform.captures.size)
            advanceTimeBy(6_000)
            assertTrue(h.platform.scenes.none { it.shroud != null })
            assertNull(h.controller.coveredAdWindow)
            assertEquals(1, h.platform.scene.patches.size)
            assertTrue("${h.sink.notes}", h.sink.notes.contains("skip ad_cover_not_allowed $app"))
            h.controller.onWindowChanged(app, "MainActivity", 9, true)
            advanceUntilIdle()
        }

    @Test
    fun `without ad covering stored ads-only settings still hide people and cover no ad`() =
        runTest {
            for (mode in ShieldMode.entries) {
                val h = harness(adCoverAllowed = false)
                h.platform.textured = true
                h.classifier.answer = { GenderResult(Gender.FEMALE, 0.99f) }
                h.start(settings(mode = mode).copy(hidePeople = false))
                h.controller.onWindowChanged(app, adActivity, 7, true)
                advanceTimeBy(6_000)
                assertNull(mode.name, h.controller.coveredAdWindow)
                assertTrue(mode.name, h.platform.scenes.none { it.shroud?.reason == ShroudReason.AD })
                assertTrue(mode.name, h.detector.calls > 0)
                assertEquals(mode.name, 1, h.platform.scene.patches.size)
                h.controller.onWindowChanged(app, "MainActivity", 8, true)
                advanceUntilIdle()
            }
        }

    @Test
    fun `without ad covering a sponsored label makes the shield check, never cover first`() =
        runTest {
            val instagram = "com.instagram.android"
            for (allowed in listOf(true, false)) {
                val h = harness(adCoverAllowed = allowed)
                h.sink.recording = true
                h.detector.detections = emptyList()
                h.start(settings(mode = ShieldMode.SMART_STRICT))
                h.controller.onWindowChanged(instagram, "com.instagram.mainactivity.MainActivity", 7, true)
                advanceTimeBy(1_000)
                val captures = h.platform.captures.size
                h.platform.tree = TreeSnapshot(instagram, node(children = listOf(node(text = "Sponsored"))))
                h.controller.onContentChanged(instagram, 7, structural = true) { true }
                advanceTimeBy(2_000)
                val coveredFirst = h.platform.scenes.any { it.shroud?.reason == ShroudReason.COVER_FIRST }
                assertEquals("allowed $allowed", allowed, coveredFirst)
                assertTrue("allowed $allowed", h.platform.captures.size > captures)
                assertEquals(
                    "${h.sink.notes}",
                    !allowed,
                    h.sink.notes.contains("skip ad_cover_not_allowed $instagram"),
                )
                h.controller.onWindowChanged(app, "MainActivity", 8, true)
                advanceUntilIdle()
            }
        }

    // Decision 0049: a Sponsored post is covered at its own frame, not the window. A Facebook-like
    // feed below a 200 px top bar that reports scrolls with no distance; each post is 1,000 px: a
    // header with the page's name and its label ("Sponsored" or a time), then a photo.

    private val facebook = "com.facebook.katana"
    private val fbMain = "com.facebook.katana.activity.FbMainTabActivity"
    private val fbFeed = BoundingBox(0f, 200f, 1080f, 2400f)

    /**
     * The feed the fake platform shows. Each post and its label have views the shield can follow,
     * unless [followable] is false.
     */
    private inner class Feed(
        val h: Harness,
        val scrollable: Boolean = true,
        val followable: Boolean = true,
    ) {
        private val views = ArrayList<FakeView>()
        private val labelViews = ArrayList<FakeView>()
        private val tops = ArrayList<Float>()
        private val labels = ArrayList<String>()
        private val pages = ArrayList<String>()

        fun add(
            top: Float,
            label: String = "Sponsored",
        ): FakeView {
            val view = FakeView("post${views.size}")
            labelViews.add(FakeView("label${views.size}"))
            pages.add("Page ${views.size}")
            views.add(view)
            tops.add(top)
            labels.add(label)
            publish()
            return view
        }

        fun label(
            view: FakeView,
            label: String,
        ) {
            labels[views.indexOf(view)] = label
            publish()
        }

        /** The list reuses [view]'s row for another ad: the same views, another page. */
        fun reuse(
            view: FakeView,
            page: String,
        ) {
            pages[views.indexOf(view)] = page
            publish()
        }

        /** Shows the feed again, after another screen. */
        fun show() = publish()

        /** The content moves up by [dy] pixels, as a scroll down the feed does. */
        fun scroll(dy: Float) {
            for (i in tops.indices) tops[i] -= dy
            publish()
        }

        private fun publish() {
            h.platform.nodeViews.clear()
            val posts =
                views.indices.map { i ->
                    val node = post(tops[i], labels[i], pages[i], labelViews[i])
                    if (followable) h.platform.nodeViews[node] = views[i]
                    h.platform.views[views[i]] = node.boundsInScreen.takeIf { it.area > 0f }
                    node
                }
            val list = SnapshotNode(null, null, null, null, false, fbFeed, posts, isScrollable = scrollable)
            val bar = SnapshotNode("Facebook", null, null, null, false, BoundingBox(0f, 0f, 1080f, 200f), emptyList())
            h.platform.tree = TreeSnapshot(facebook, SnapshotNode(null, null, null, null, false, screen, listOf(bar, list)))
        }

        private fun post(
            top: Float,
            label: String,
            page: String,
            labelView: FakeView,
        ): SnapshotNode {
            val name = SnapshotNode(page, null, null, null, false, visible(top + 30f, top + 80f), emptyList())
            val tag = SnapshotNode(label, null, null, null, false, visible(top + 80f, top + 120f), emptyList())
            if (followable) h.platform.nodeViews[tag] = labelView
            val header = SnapshotNode(null, null, null, null, false, visible(top, top + 150f), listOf(name, tag))
            val photo = SnapshotNode(null, null, null, null, false, visible(top + 150f, top + 1_000f), emptyList())
            return SnapshotNode(null, null, null, null, false, visible(top, top + 1_000f), listOf(header, photo))
        }

        /** Android gives visible bounds: cut by the list, empty off it. */
        private fun visible(
            top: Float,
            bottom: Float,
        ) = OverlayLayout.intersect(BoundingBox(0f, top, 1080f, bottom), fbFeed) ?: BoundingBox(0f, 0f, 0f, 0f)
    }

    private fun TestScope.fbHarness(
        scrollable: Boolean = true,
        followable: Boolean = true,
    ): Pair<Harness, Feed> {
        val h = harness()
        h.sink.recording = true
        h.detector.detections = emptyList()
        h.start(settings(mode = ShieldMode.SMART_STRICT))
        return h to Feed(h, scrollable, followable)
    }

    private fun Harness.postBoxes() = platform.scene.posts.map { it.bounds }

    @Test
    fun `a sponsored post is covered at its own frame, not the window, until its check`() =
        runTest {
            val (h, feed) = fbHarness()
            feed.add(200f, label = "2h")
            feed.add(1_200f)
            h.platform.gate = CompletableDeferred()
            h.controller.onWindowChanged(facebook, fbMain, 7, true)
            advanceTimeBy(300)
            val post =
                h.platform.scene.posts
                    .single()
            assertEquals(BoundingBox(0f, 1200f, 1080f, 2200f), post.bounds)
            assertEquals(ShroudReason.POST, post.reason)
            assertEquals(ShroudLabel(LabelText.CHECKING_FOR_YOU), post.label)
            assertNull("nothing veils the rest of the window", h.platform.scene.shroud)
            assertTrue("${h.sink.notes}", h.sink.notes.contains("sponsored frame (0,1200 1080x1000)"))
            h.platform.gate!!.complete(Unit)
            h.platform.gate = null
            advanceUntilIdle()
            assertTrue(
                "revealed by the check of the newest change",
                h.platform.scene.posts
                    .isEmpty(),
            )
            assertNull(h.platform.scene.shroud)
            // A capture under a post cover never falls back to the display: it would see our cover.
            assertTrue(h.sink.entries.any { it.shroudAtCapture == ShroudReason.POST })
            assertTrue(h.platform.fullScreenAllowed.contains(false))
        }

    @Test
    fun `a post's cover follows the feed while it scrolls`() =
        runTest {
            val (h, feed) = fbHarness()
            feed.add(1_200f)
            h.platform.gate = CompletableDeferred()
            h.controller.onWindowChanged(facebook, fbMain, 7, true)
            advanceTimeBy(300)
            for (step in 1..3) {
                feed.scroll(200f)
                h.controller.onScrolled(facebook, dx = 0, dy = 0, container = fbFeed)
                advanceTimeBy(ShieldController.ANCHOR_INTERVAL_MILLIS + 1)
                assertEquals(listOf(BoundingBox(0f, 1200f - 200f * step, 1080f, 2200f - 200f * step)), h.postBoxes())
            }
            assertNull(h.platform.scene.shroud)
            h.platform.gate!!.complete(Unit)
            h.platform.gate = null
            advanceUntilIdle()
            assertTrue(
                "the settle check reveals it",
                h.platform.scene.posts
                    .isEmpty(),
            )
        }

    @Test
    fun `a post entering at the bottom is covered down to the list's edge`() =
        runTest {
            val (h, feed) = fbHarness()
            feed.add(2_300f)
            h.platform.gate = CompletableDeferred()
            h.controller.onWindowChanged(facebook, fbMain, 7, true)
            advanceTimeBy(300)
            assertEquals(listOf(BoundingBox(0f, 2300f, 1080f, 2400f)), h.postBoxes())
            feed.scroll(500f)
            h.controller.onScrolled(facebook, dx = 0, dy = 0, container = fbFeed)
            advanceTimeBy(ShieldController.ANCHOR_INTERVAL_MILLIS + 1)
            assertEquals(listOf(BoundingBox(0f, 1800f, 1080f, 2400f)), h.postBoxes())
            h.platform.gate!!.complete(Unit)
            h.platform.gate = null
            advanceUntilIdle()
        }

    @Test
    fun `a post's cover goes when the post scrolls away or its label goes`() =
        runTest {
            val (h, feed) = fbHarness()
            feed.add(1_200f)
            h.platform.gate = CompletableDeferred()
            h.controller.onWindowChanged(facebook, fbMain, 7, true)
            advanceTimeBy(300)
            assertEquals(1, h.platform.scene.posts.size)
            // Up past the top bar, a little at a time, until it is off the list.
            repeat(4) {
                feed.scroll(600f)
                h.controller.onScrolled(facebook, dx = 0, dy = 0, container = fbFeed)
                advanceTimeBy(ShieldController.ANCHOR_INTERVAL_MILLIS + 1)
            }
            advanceTimeBy(ShieldController.TREE_INTERVAL_MILLIS + 100)
            assertTrue(
                h.platform.scene.posts
                    .isEmpty(),
            )
            assertNull(h.platform.scene.shroud)

            val next = feed.add(800f)
            h.controller.onContentChanged(facebook, 7, structural = false) { true }
            advanceTimeBy(ShieldController.TREE_INTERVAL_MILLIS + 100)
            assertEquals(listOf(BoundingBox(0f, 800f, 1080f, 1800f)), h.postBoxes())
            // The label goes: the post is no ad any more.
            feed.label(next, "2h")
            h.controller.onContentChanged(facebook, 7, structural = false) { true }
            advanceTimeBy(ShieldController.TREE_INTERVAL_MILLIS + 100)
            assertTrue(
                h.platform.scene.posts
                    .isEmpty(),
            )
            assertNull(h.platform.scene.shroud)
            h.platform.gate!!.complete(Unit)
            h.platform.gate = null
            advanceUntilIdle()
        }

    @Test
    fun `each post is revealed by a check, and a new post is covered alone`() =
        runTest {
            val (h, feed) = fbHarness()
            feed.add(200f)
            h.controller.onWindowChanged(facebook, fbMain, 7, true)
            advanceUntilIdle()
            assertTrue(
                "the first post was checked and shown",
                h.platform.scene.posts
                    .isEmpty(),
            )

            h.platform.gate = CompletableDeferred()
            feed.add(1_200f)
            // A text-only change: the shown post is not covered again; the new one is.
            h.controller.onContentChanged(facebook, 7, structural = false) { true }
            advanceTimeBy(300)
            assertEquals(listOf(BoundingBox(0f, 1200f, 1080f, 2200f)), h.postBoxes())
            h.platform.gate!!.complete(Unit)
            h.platform.gate = null
            advanceUntilIdle()
            assertTrue(
                h.platform.scene.posts
                    .isEmpty(),
            )

            // Each post was checked once: a structural change covers neither again.
            h.platform.gate = CompletableDeferred()
            h.controller.onContentChanged(facebook, 7, structural = true) { true }
            advanceTimeBy(ShieldController.TREE_INTERVAL_MILLIS + 100)
            assertTrue(h.postBoxes().isEmpty())
            assertNull(h.platform.scene.shroud)
            h.platform.gate!!.complete(Unit)
            h.platform.gate = null
            advanceUntilIdle()
        }

    @Test
    fun `a checked post stays shown across screens of the app, and is covered again after 3 s away`() =
        runTest {
            val (h, feed) = fbHarness()
            feed.add(1_200f)
            h.controller.onWindowChanged(facebook, fbMain, 7, true)
            advanceUntilIdle()
            assertTrue(h.postBoxes().isEmpty())
            h.platform.scenes.clear()
            val comments = "com.facebook.katana.activity.CommentsActivity"
            // To the comments and back within 3 s: the post was checked, so nothing covers it.
            h.platform.tree = TreeSnapshot(facebook, node(text = "Comments"))
            h.controller.onWindowChanged(facebook, comments, 8, true)
            advanceTimeBy(1_000)
            feed.show()
            h.controller.onWindowChanged(facebook, fbMain, 7, true)
            assertTrue(h.postBoxes().isEmpty())
            advanceTimeBy(ShieldController.TREE_INTERVAL_MILLIS + 100)
            assertTrue(h.platform.scenes.none { it.posts.isNotEmpty() || it.shroud != null })
            // Away for longer than 3 s: back on screen, it is a new post, covered until its check.
            h.platform.tree = TreeSnapshot(facebook, node(text = "Comments"))
            h.controller.onWindowChanged(facebook, comments, 8, true)
            advanceTimeBy(ShieldController.FORGET_POST_MILLIS + 1_000)
            h.platform.gate = CompletableDeferred()
            feed.show()
            h.controller.onWindowChanged(facebook, fbMain, 7, true)
            advanceTimeBy(ShieldController.TREE_INTERVAL_MILLIS + 100)
            assertEquals(listOf(BoundingBox(0f, 1200f, 1080f, 2200f)), h.postBoxes())
            h.platform.gate!!.complete(Unit)
            h.platform.gate = null
            advanceUntilIdle()
            assertTrue(h.postBoxes().isEmpty())
        }

    @Test
    fun `a full-screen ad still covers the window, and the post covers go with the old screen`() =
        runTest {
            val (h, feed) = fbHarness()
            feed.add(1_200f)
            h.platform.gate = CompletableDeferred()
            h.controller.onWindowChanged(facebook, fbMain, 7, true)
            advanceTimeBy(300)
            assertEquals(1, h.platform.scene.posts.size)
            h.controller.onWindowChanged(facebook, adActivity, 8, true)
            assertEquals(
                ShroudReason.AD,
                h.platform.scene.shroud
                    ?.reason,
            )
            assertTrue(
                h.platform.scene.posts
                    .isEmpty(),
            )
            advanceTimeBy(300)
            assertEquals(
                ShroudReason.AD,
                h.platform.scene.shroud
                    ?.reason,
            )
            assertTrue(
                h.platform.scene.posts
                    .isEmpty(),
            )
            h.platform.gate!!.complete(Unit)
            h.platform.gate = null
            // The ad's screen closes: its checks stop.
            h.controller.onWindowChanged(app, "MainActivity", 9, true)
            advanceUntilIdle()
        }

    @Test
    fun `with no scrolling list, or no view to follow, the window is covered as before`() =
        runTest {
            for ((reason, scrollable, followable) in listOf(Triple("no list", false, true), Triple("no view", true, false))) {
                val (h, feed) = fbHarness(scrollable, followable)
                feed.add(1_200f)
                h.platform.gate = CompletableDeferred()
                h.controller.onWindowChanged(facebook, fbMain, 7, true)
                advanceTimeBy(300)
                assertEquals(
                    reason,
                    ShroudReason.COVER_FIRST,
                    h.platform.scene.shroud
                        ?.reason,
                )
                assertEquals(
                    reason,
                    ShroudLabel(LabelText.CHECKING_FOR_YOU),
                    h.platform.scene.shroud
                        ?.label,
                )
                assertTrue(
                    reason,
                    h.platform.scene.posts
                        .isEmpty(),
                )
                assertTrue("${h.sink.notes}", h.sink.notes.contains("sponsored frame none: $reason"))
                h.platform.gate!!.complete(Unit)
                h.platform.gate = null
                advanceUntilIdle()
                assertNull(reason, h.platform.scene.shroud)
            }
        }

    @Test
    fun `strict everywhere still covers the window, and the sponsored switch still turns post covers off`() =
        runTest {
            val strict = harness()
            strict.detector.detections = emptyList()
            strict.start(settings(mode = ShieldMode.STRICT_EVERYWHERE))
            Feed(strict).add(1_200f)
            strict.platform.gate = CompletableDeferred()
            strict.controller.onWindowChanged(facebook, fbMain, 7, true)
            advanceTimeBy(300)
            assertEquals(
                ShroudReason.COVER_FIRST,
                strict.platform.scene.shroud
                    ?.reason,
            )
            assertTrue(
                strict.platform.scene.posts
                    .isEmpty(),
            )
            strict.platform.gate!!.complete(Unit)
            advanceUntilIdle()

            val off = harness()
            off.detector.detections = emptyList()
            off.start(settings(mode = ShieldMode.SMART_STRICT).copy(coverFirstSponsored = false))
            Feed(off).add(1_200f)
            off.controller.onWindowChanged(facebook, fbMain, 7, true)
            advanceTimeBy(300)
            assertTrue(off.platform.scenes.none { it.posts.isNotEmpty() || it.shroud != null })
            advanceUntilIdle()
        }

    @Test
    fun `failed captures keep a post covered until the close-button delay, then lift it`() =
        runTest {
            val (h, feed) = fbHarness()
            feed.add(1_200f)
            h.platform.result = CaptureResult.FAILED
            h.controller.onWindowChanged(facebook, fbMain, 7, true)
            advanceTimeBy(1_000)
            assertEquals(1, h.platform.scene.posts.size)
            val captures = h.platform.captures.size
            advanceTimeBy(5_000)
            assertTrue("failed captures are retried", h.platform.captures.size > captures)
            advanceTimeBy(CloseButtonDelay.THIRTY.seconds * 1_000L)
            assertTrue(
                h.platform.scene.posts
                    .isEmpty(),
            )
            // Lapsed: a change does not cover it again until a check works.
            h.controller.onContentChanged(facebook, 7, structural = true) { true }
            assertTrue(
                h.platform.scene.posts
                    .isEmpty(),
            )
            h.platform.result = CaptureResult.CAPTURED
            advanceUntilIdle()
            assertTrue(
                "a working check covers nothing old",
                h.platform.scene.posts
                    .isEmpty(),
            )
        }

    // Decision 0049, phone test build 10: each post is checked once, by the first check after its
    // cover went up, and nothing stays covered once the post has gone.

    @Test
    fun `a checked post is not covered again while the feed scrolls or changes`() =
        runTest {
            val (h, feed) = fbHarness()
            feed.add(1_200f)
            h.controller.onWindowChanged(facebook, fbMain, 7, true)
            advanceUntilIdle()
            assertTrue(h.postBoxes().isEmpty())
            h.platform.scenes.clear()
            repeat(4) {
                feed.scroll(100f)
                h.controller.onScrolled(facebook, dx = 0, dy = 0, container = fbFeed)
                h.controller.onContentChanged(facebook, 7, structural = true) { true }
                advanceTimeBy(ShieldController.TREE_INTERVAL_MILLIS + 100)
            }
            advanceUntilIdle()
            assertTrue(h.platform.scenes.none { it.posts.isNotEmpty() || it.shroud != null })
        }

    @Test
    fun `a list row reused for another sponsor is covered as a new post`() =
        runTest {
            val (h, feed) = fbHarness()
            val row = feed.add(1_200f)
            h.controller.onWindowChanged(facebook, fbMain, 7, true)
            advanceUntilIdle()
            assertTrue(h.postBoxes().isEmpty())
            h.platform.gate = CompletableDeferred()
            // The same label and post views now show another page's ad.
            feed.reuse(row, "Another page")
            h.controller.onContentChanged(facebook, 7, structural = false) { true }
            advanceTimeBy(ShieldController.TREE_INTERVAL_MILLIS + 100)
            assertEquals(listOf(BoundingBox(0f, 1200f, 1080f, 2200f)), h.postBoxes())
            h.platform.gate!!.complete(Unit)
            h.platform.gate = null
            advanceUntilIdle()
            assertTrue(h.postBoxes().isEmpty())
        }

    @Test
    fun `the first check after a post's cover went up reveals it, while the feed keeps scrolling`() =
        runTest {
            val (h, feed) = fbHarness()
            // Captures take 100 ms and a scroll comes every 40 ms: no capture starts after the newest change.
            h.platform.captureMillis = 100
            feed.add(1_400f)
            h.controller.onWindowChanged(facebook, fbMain, 7, true)
            var coveredAt: Long? = null
            var revealedAt: Long? = null
            repeat(50) {
                feed.scroll(10f)
                h.controller.onScrolled(facebook, dx = 0, dy = 0, container = fbFeed)
                advanceTimeBy(40)
                val covered = h.postBoxes().isNotEmpty()
                if (covered && coveredAt == null) coveredAt = currentTime
                if (!covered && coveredAt != null && revealedAt == null) revealedAt = currentTime
                assertTrue("not covered again", revealedAt == null || !covered)
            }
            assertNotNull(coveredAt)
            assertNotNull("revealed while the feed still scrolls", revealedAt)
            assertTrue("covered for ${revealedAt!! - coveredAt!!} ms", revealedAt!! - coveredAt!! <= 800)
            assertTrue(h.platform.scenes.none { it.shroud != null })
            advanceUntilIdle()
        }

    @Test
    fun `a post's cover goes in the same round when its view leaves at the list's edge`() =
        runTest {
            val (h, feed) = fbHarness()
            feed.add(1_200f)
            h.platform.gate = CompletableDeferred()
            h.controller.onWindowChanged(facebook, fbMain, 7, true)
            advanceTimeBy(300)
            assertEquals(1, h.postBoxes().size)
            // A fling: the post reaches the top bar, then leaves the list, with no tree read between.
            feed.scroll(1_000f)
            h.controller.onScrolled(facebook, dx = 0, dy = 0, container = fbFeed)
            advanceTimeBy(ShieldController.ANCHOR_INTERVAL_MILLIS + 1)
            assertEquals(listOf(BoundingBox(0f, 200f, 1080f, 1200f)), h.postBoxes())
            feed.scroll(1_000f)
            h.controller.onScrolled(facebook, dx = 0, dy = 0, container = fbFeed)
            advanceTimeBy(ShieldController.ANCHOR_INTERVAL_MILLIS + 1)
            assertTrue(h.postBoxes().isEmpty())
            h.platform.gate!!.complete(Unit)
            h.platform.gate = null
            advanceUntilIdle()
            assertTrue(h.postBoxes().isEmpty())
        }

    @Test
    fun `the window cover for a post with no frame is checked once, and comes back only for another post`() =
        runTest {
            // No list: the window is covered for the label, as before.
            val (h, feed) = fbHarness(scrollable = false)
            val row = feed.add(1_200f)
            h.controller.onWindowChanged(facebook, fbMain, 7, true)
            advanceUntilIdle()
            assertTrue(h.sink.notes.any { it.startsWith("sponsored window covered: ") })
            assertNull(h.platform.scene.shroud)
            h.platform.scenes.clear()
            repeat(3) {
                h.controller.onContentChanged(facebook, 7, structural = true) { true }
                advanceTimeBy(ShieldController.TREE_INTERVAL_MILLIS + 100)
            }
            advanceUntilIdle()
            assertTrue("the same post", h.platform.scenes.none { it.shroud != null })
            // Another sponsor in the same row: a new post, so the window is covered for it.
            h.platform.gate = CompletableDeferred()
            feed.reuse(row, "Another page")
            h.controller.onContentChanged(facebook, 7, structural = false) { true }
            advanceTimeBy(ShieldController.TREE_INTERVAL_MILLIS + 100)
            assertEquals(
                ShroudReason.COVER_FIRST,
                h.platform.scene.shroud
                    ?.reason,
            )
            h.platform.gate!!.complete(Unit)
            h.platform.gate = null
            advanceUntilIdle()
            assertNull(h.platform.scene.shroud)
        }

    @Test
    fun `the window cover for sponsored labels is revealed by one check while the screen keeps changing`() =
        runTest {
            val (h, feed) = fbHarness(scrollable = false)
            h.platform.captureMillis = 100
            feed.add(1_200f)
            h.controller.onWindowChanged(facebook, fbMain, 7, true)
            var coveredAt: Long? = null
            var revealedAt: Long? = null
            repeat(40) {
                h.controller.onContentChanged(facebook, 7, structural = true) { true }
                advanceTimeBy(40)
                val covered = h.platform.scene.shroud != null
                if (covered && coveredAt == null) coveredAt = currentTime
                if (!covered && coveredAt != null && revealedAt == null) revealedAt = currentTime
                assertTrue("not covered again", revealedAt == null || !covered)
            }
            assertNotNull(coveredAt)
            assertNotNull("revealed while changes keep coming", revealedAt)
            assertTrue("covered for ${revealedAt!! - coveredAt!!} ms", revealedAt!! - coveredAt!! <= 800)
            advanceUntilIdle()
        }

    @Test
    fun `a missed frame logs the label's path, and each post's key when covered and revealed`() =
        runTest {
            val (h, feed) = fbHarness(scrollable = false)
            feed.add(1_200f)
            h.controller.onWindowChanged(facebook, fbMain, 7, true)
            advanceUntilIdle()
            val chain = h.sink.notes.filter { it.startsWith("sponsored chain ") }
            assertEquals("${h.sink.notes}", 1, chain.size)
            assertTrue(chain.single(), chain.single().startsWith("sponsored chain no list \"Sponsored\": "))
            assertTrue("no text but the label: ${chain.single()}", !chain.single().contains("Page"))
            // At most one chain line every 2 s.
            h.controller.onContentChanged(facebook, 7, structural = false) { true }
            advanceTimeBy(ShieldController.TREE_INTERVAL_MILLIS + 100)
            assertEquals(1, h.sink.notes.count { it.startsWith("sponsored chain ") })
            val window = h.sink.notes.filter { it.startsWith("sponsored window ") }
            assertEquals(2, window.size)
            assertEquals(window[0].substringAfter(": "), window[1].substringAfter(": "))
            assertTrue(window[1].startsWith("sponsored window revealed: "))

            val (p, posts) = fbHarness()
            posts.add(1_200f)
            p.controller.onWindowChanged(facebook, fbMain, 7, true)
            advanceUntilIdle()
            val covered = p.sink.notes.single { it.startsWith("sponsored post covered: ") }
            val revealed = p.sink.notes.single { it.startsWith("sponsored post revealed: ") }
            assertEquals(covered.substringAfter(": "), revealed.substringAfter(": "))
            assertTrue(covered, Regex("[0-9a-f]{8}/[0-9a-f]{8}").matches(covered.substringAfter(": ")))
        }

    // Decision 0059: with the switch off a Sponsored post is a special case, in cover risky moments
    // first. It is covered first and checked as with the switch on. People are checked inside its
    // frame only, while it shows.

    private val inPost = BoundingBox(200f, 1400f, 600f, 2000f)
    private val abovePost = BoundingBox(200f, 400f, 600f, 1000f)

    private fun TestScope.offFeed(
        sponsored: Boolean = true,
        scrollable: Boolean = true,
    ): Pair<Harness, Feed> {
        val h = harness()
        h.sink.recording = true
        h.start(settings(mode = ShieldMode.SMART_STRICT).copy(hidePeople = false, coverFirstSponsored = sponsored))
        return h to Feed(h, scrollable)
    }

    /** Each person cover's centre, as an empty box. */
    private fun Harness.patchCenters() =
        platform.scene.patches.map {
            val x = (it.box.left + it.box.right) / 2
            val y = (it.box.top + it.box.bottom) / 2
            BoundingBox(x, y, x, y)
        }

    private fun BoundingBox.holds(point: BoundingBox) =
        point.left >= left && point.right <= right && point.top >= top && point.bottom <= bottom

    @Test
    fun `with the switch off a sponsored post is covered first, checked, and only people inside it are hidden`() =
        runTest {
            val (h, feed) = offFeed()
            h.detector.detections = listOf(Detection(inPost, 0.9f), Detection(abovePost, 0.9f))
            feed.add(200f, label = "2h")
            feed.add(1_200f)
            h.platform.gate = CompletableDeferred()
            h.controller.onWindowChanged(facebook, fbMain, 7, true)
            advanceTimeBy(300)
            val post =
                h.platform.scene.posts
                    .single()
            assertEquals(BoundingBox(0f, 1200f, 1080f, 2200f), post.bounds)
            assertEquals(ShroudLabel(LabelText.CHECKING_FOR_YOU), post.label)
            assertNull(h.platform.scene.shroud)
            h.platform.gate!!.complete(Unit)
            advanceTimeBy(1_000)
            assertTrue("checked and shown", h.postBoxes().isEmpty())
            val centers = h.patchCenters()
            assertEquals("only the person inside the post", 1, centers.size)
            assertTrue(BoundingBox(0f, 1200f, 1080f, 2200f).holds(centers.single()))
            assertTrue("${h.sink.notes}", h.sink.notes.contains("capture people_off sponsored $facebook"))
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    @Test
    fun `with the switch off checks go on while a sponsored post shows, and stop when it goes`() =
        runTest {
            val (h, feed) = offFeed()
            h.detector.detections = listOf(Detection(inPost, 0.9f))
            val row = feed.add(1_200f)
            h.controller.onWindowChanged(facebook, fbMain, 7, true)
            advanceTimeBy(1_000)
            val first = h.platform.captures.size
            assertTrue(first > 0)
            assertEquals(1, h.platform.scene.patches.size)
            // Still on screen: a change is checked, as with the switch on.
            h.controller.onContentChanged(facebook, 7, structural = true) { true }
            advanceTimeBy(1_000)
            assertTrue(h.platform.captures.size > first)
            assertTrue("a checked post is not covered again", h.postBoxes().isEmpty())
            assertEquals(1, h.platform.scene.patches.size)
            // The label goes: the post is no ad any more. Its person's cover goes, and checks stop.
            feed.label(row, "2h")
            h.controller.onContentChanged(facebook, 7, structural = false) { true }
            advanceTimeBy(ShieldController.TREE_INTERVAL_MILLIS + 100)
            assertTrue(
                h.platform.scene.patches
                    .isEmpty(),
            )
            val after = h.platform.captures.size
            h.controller.onContentChanged(facebook, 7, structural = true) { true }
            h.controller.onScrolled(facebook, dx = 0, dy = 0, container = fbFeed)
            advanceTimeBy(2_000)
            assertEquals(after, h.platform.captures.size)
            assertTrue("${h.sink.notes}", h.sink.notes.contains("skip people_off $facebook"))
            advanceUntilIdle()
        }

    @Test
    fun `with the switch off a person inside a sponsored post stays covered while the feed scrolls`() =
        runTest {
            val (h, feed) = offFeed()
            h.detector.detections = listOf(Detection(inPost, 0.9f))
            feed.add(1_200f)
            h.controller.onWindowChanged(facebook, fbMain, 7, true)
            advanceTimeBy(1_000)
            assertEquals(1, h.platform.scene.patches.size)
            feed.scroll(200f)
            h.platform.scrollViews(-200f)
            h.detector.detections = listOf(Detection(OverlayLayout.shifted(inPost, 0f, -200f), 0.9f))
            h.controller.onScrolled(facebook, dx = 0, dy = 200, container = fbFeed)
            advanceTimeBy(1_000)
            val centers = h.patchCenters()
            assertEquals(1, centers.size)
            assertTrue(BoundingBox(0f, 1000f, 1080f, 2000f).holds(centers.single()))
            advanceUntilIdle()
        }

    @Test
    fun `with the switch off a sponsored label with no frame covers the window, and a check shows it, as with the switch on`() =
        runTest {
            val (h, feed) = offFeed(scrollable = false)
            h.detector.detections = listOf(Detection(abovePost, 0.9f))
            feed.add(1_200f)
            h.platform.gate = CompletableDeferred()
            h.controller.onWindowChanged(facebook, fbMain, 7, true)
            advanceTimeBy(300)
            assertEquals(
                ShroudReason.COVER_FIRST,
                h.platform.scene.shroud
                    ?.reason,
            )
            assertTrue("${h.sink.notes}", h.sink.notes.contains("sponsored frame none: no list"))
            h.platform.gate!!.complete(Unit)
            advanceTimeBy(1_000)
            assertNull(h.platform.scene.shroud)
            // No frame: the whole window is checked, as with the switch on.
            assertEquals(1, h.platform.scene.patches.size)
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    @Test
    fun `with the switch off a sponsored post is no special case with its switch off`() =
        runTest {
            val (h, feed) = offFeed(sponsored = false)
            h.detector.detections = listOf(Detection(inPost, 0.9f))
            feed.add(1_200f)
            h.controller.onWindowChanged(facebook, fbMain, 7, true)
            h.controller.onContentChanged(facebook, 7, structural = true) { true }
            advanceTimeBy(2_000)
            assertTrue(h.platform.scenes.none { it.posts.isNotEmpty() || it.shroud != null || it.patches.isNotEmpty() })
            assertTrue(h.platform.captures.isEmpty())
            assertTrue("${h.sink.notes}", h.sink.notes.contains("skip sponsored_off $facebook"))
            advanceUntilIdle()
        }

    @Test
    fun `switching the switch off keeps a checked post checked, and checks only inside it`() =
        runTest {
            val (h, feed) = fbHarness()
            h.detector.detections = listOf(Detection(inPost, 0.9f), Detection(abovePost, 0.9f))
            feed.add(1_200f)
            val on = settings(mode = ShieldMode.SMART_STRICT)
            h.controller.onWindowChanged(facebook, fbMain, 7, true)
            advanceTimeBy(1_000)
            assertTrue("checked and shown", h.postBoxes().isEmpty())
            assertEquals(2, h.platform.scene.patches.size)
            h.controller.updateSettings(on.copy(hidePeople = false))
            h.controller.onContentChanged(facebook, 7, structural = true) { true }
            advanceTimeBy(ShieldController.TREE_INTERVAL_MILLIS + 500)
            assertTrue("not covered again", h.postBoxes().isEmpty())
            val centers = h.patchCenters()
            assertEquals(1, centers.size)
            assertTrue(BoundingBox(0f, 1200f, 1080f, 2200f).holds(centers.single()))
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    // Decision 0059: with the switch off a Reels or Shorts player is a special case while it shows.

    @Test
    fun `with the switch off people are checked while a short video player shows, and not after it is gone`() =
        runTest {
            val h = harness()
            h.sink.recording = true
            val youTube = "com.google.android.youtube"
            val player = SnapshotNode(null, null, "com.google.android.youtube:id/reel_recycler", null, false, screen, emptyList())
            h.platform.tree = TreeSnapshot(youTube, node(children = listOf(player)))
            h.start(settings(mode = ShieldMode.SMART_STRICT).copy(hidePeople = false, coverAds = false, coverFirstSponsored = false))
            h.controller.onWindowChanged(youTube, "WatchWhileActivity", 7, true)
            advanceTimeBy(5_000)
            assertEquals(1, h.platform.scene.patches.size)
            assertTrue("${h.sink.notes}", h.sink.notes.contains("capture people_off short_video $youTube"))
            assertEquals(
                SpecialCase.SHORT_VIDEO,
                h.sink.entries
                    .last()
                    .specialCase,
            )
            // Each swipe is covered first, then checked, as with the switch on.
            val swiped = h.platform.captures.size
            h.platform.log.clear()
            h.controller.onScrolled(youTube, dx = null, dy = null, container = null)
            assertEquals("render COVER_FIRST", h.platform.log.first())
            advanceTimeBy(1_000)
            assertTrue(h.platform.captures.size > swiped)
            // Long after the start, a change is still checked while the player shows.
            advanceTimeBy(5_000)
            val later = h.platform.captures.size
            h.controller.onContentChanged(youTube, 7, structural = true) { true }
            advanceTimeBy(1_000)
            assertTrue(h.platform.captures.size > later)
            assertEquals(1, h.platform.scene.patches.size)
            // The player is gone: the covers go, and changes are not checked.
            h.platform.tree = TreeSnapshot(youTube, node())
            h.controller.onContentChanged(youTube, 7, structural = true) { true }
            advanceTimeBy(1_000)
            assertTrue(
                h.platform.scene.patches
                    .isEmpty(),
            )
            val gone = h.platform.captures.size
            h.controller.onContentChanged(youTube, 7, structural = true) { true }
            advanceTimeBy(2_000)
            assertEquals(gone, h.platform.captures.size)
            assertTrue("${h.sink.notes}", h.sink.notes.contains("skip people_off $youTube"))
        }

    @Test
    fun `with the switch off the hide settings apply inside a special case`() =
        runTest {
            val h = harness()
            h.sink.recording = true
            val youTube = "com.google.android.youtube"
            val player = SnapshotNode(null, null, "com.google.android.youtube:id/reel_recycler", null, false, screen, emptyList())
            h.platform.tree = TreeSnapshot(youTube, node(children = listOf(player)))
            h.start(
                settings(mode = ShieldMode.SMART_STRICT, safetyCheckFirst = false).copy(
                    hidePeople = false,
                    lightMode = LightMode.ON,
                    coverRest = false,
                ),
            )
            h.controller.onWindowChanged(youTube, "WatchWhileActivity", 7, true)
            advanceTimeBy(3_000)
            val entry = h.sink.entries.last()
            assertEquals(SpecialCase.SHORT_VIDEO, entry.specialCase)
            assertEquals(false, entry.safetyCheckFirst)
            assertEquals(true, entry.lightMode)
            assertEquals(false, entry.coverRest)
            // The start of a Reel is a risky moment: not decided yet stays covered, as with the switch on.
            assertEquals(
                HideRule.NOT_SURE_YET,
                entry.analysis.tracks
                    .single()
                    .rule,
            )
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    // Decision 0060: Android 11 to 13 cover a full-screen ad at once, then peek at it.

    private fun TestScope.oldPhone(settings: FilterSettings = settings(mode = ShieldMode.SMART_STRICT)): Harness {
        val h = harness(api = 33)
        h.sink.recording = true
        h.platform.textured = true
        h.start(settings)
        return h
    }

    @Test
    fun `android 11 to 13 cover a full-screen ad at once, capture nothing under it, and peek after 2 s`() =
        runTest {
            val h = oldPhone()
            h.detector.detections = emptyList()
            h.controller.onWindowChanged(app, adActivity, 7, true)
            runCurrent()
            assertEquals(
                ShroudReason.AD,
                h.platform.scene.shroud
                    ?.reason,
            )
            assertTrue(h.platform.captures.isEmpty())
            // Changes under the cover start no capture: a display screenshot would show the cover.
            h.controller.onContentChanged(app, 7, structural = true) { true }
            advanceTimeBy(1_900)
            assertTrue(h.platform.captures.isEmpty())
            assertTrue("${h.sink.notes}", h.sink.notes.any { it.startsWith("skip ad_covered $app") })
            h.platform.log.clear()
            advanceTimeBy(200)
            assertEquals(1, h.platform.peeks)
            val peek = h.platform.log.indexOf("peek")
            assertEquals("the covers are lifted before the screenshot", "render AD peek", h.platform.log[peek - 1])
            assertEquals("and come back after it", "render AD", h.platform.log[peek + 1])
            // Nobody in it: the ad shows, and the normal checks go on while it shows.
            assertNull(h.platform.scene.shroud)
            val captures = h.platform.captures.size
            advanceTimeBy(1_020)
            assertEquals(captures + 3, h.platform.captures.size)
            assertEquals("no more peeks", 1, h.platform.peeks)
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    @Test
    fun `a target in the peek keeps the ad covered to the end, and the corners open after 5 s`() =
        runTest {
            val h = oldPhone()
            h.classifier.answer = { GenderResult(Gender.FEMALE, 0.99f) }
            h.controller.onWindowChanged(app, adActivity, 7, true)
            advanceTimeBy(2_200)
            assertEquals(1, h.platform.peeks)
            assertEquals(
                LabelText.AD_STAYS_COVERED,
                h.platform.scene.shroud!!
                    .label!!
                    .text,
            )
            val captures = h.platform.captures.size
            advanceTimeBy(4_000)
            assertEquals("no capture under a flagged cover", captures, h.platform.captures.size)
            assertEquals(
                ShroudReason.AD,
                h.platform.scene.shroud
                    ?.reason,
            )
            assertTrue(
                "the corners open",
                h.platform.scene.shroud!!
                    .cutouts
                    .isNotEmpty(),
            )
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            runCurrent()
            assertNull(h.platform.scene.shroud)
            advanceUntilIdle()
        }

    @Test
    fun `only people not sure yet get one more peek, then the ad stays covered`() =
        runTest {
            for (safety in listOf(true, false)) {
                val h = oldPhone(settings(mode = ShieldMode.SMART_STRICT, safetyCheckFirst = safety))
                h.controller.onWindowChanged(app, adActivity, 7, true)
                advanceTimeBy(2_200)
                assertEquals("safety $safety", 1, h.platform.peeks)
                assertEquals(
                    "safety $safety",
                    ShroudReason.AD,
                    h.platform.scene.shroud
                        ?.reason,
                )
                advanceTimeBy(2_200)
                assertEquals("safety $safety", 2, h.platform.peeks)
                assertEquals(
                    LabelText.AD_STAYS_COVERED,
                    h.platform.scene.shroud!!
                        .label!!
                        .text,
                )
                advanceTimeBy(4_000)
                assertEquals("never a third peek", 2, h.platform.peeks)
                h.controller.onWindowChanged(app, "MainActivity", 8, true)
                advanceUntilIdle()
            }
        }

    @Test
    fun `a peek that sees the cover is tried once more, restoring at the answer, then the ad stays covered`() =
        runTest {
            val h = oldPhone()
            h.detector.detections = emptyList()
            h.platform.peekShowsCover = true
            h.controller.onWindowChanged(app, adActivity, 7, true)
            advanceTimeBy(6_000)
            assertEquals(2, h.platform.peeks)
            assertEquals(
                ShroudReason.AD,
                h.platform.scene.shroud
                    ?.reason,
            )
            assertEquals(
                LabelText.AD_STAYS_COVERED,
                h.platform.scene.shroud!!
                    .label!!
                    .text,
            )
            assertTrue("${h.infos}", h.infos.all { it.contains("cover in frame") })
            val peeks =
                h.report.peeks
                    .json(0)!!["last"]!!
                    .jsonArray
                    .map { it.jsonObject }
            assertEquals(listOf("at request", "at answer"), peeks.map { it["restored"]!!.jsonPrimitive.content })
            assertEquals(
                2,
                h.report.peeks
                    .json(0)!!["failed"]!!
                    .jsonPrimitive.int,
            )
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    @Test
    fun `keep it covered to the end means no peek and no capture on android 11 to 13`() =
        runTest {
            val h = oldPhone(settings(mode = ShieldMode.SMART_STRICT).copy(adWithNobody = AdWithNobody.KEEP_COVERED))
            h.detector.detections = emptyList()
            h.controller.onWindowChanged(app, adActivity, 7, true)
            advanceTimeBy(8_000)
            assertEquals(0, h.platform.peeks)
            assertTrue(h.platform.captures.isEmpty())
            assertEquals(
                ShroudReason.AD,
                h.platform.scene.shroud
                    ?.reason,
            )
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    @Test
    fun `after the peek showed the ad, a target later covers it to the end with no more peeks`() =
        runTest {
            val h = oldPhone()
            h.detector.detections = emptyList()
            h.classifier.answer = { GenderResult(Gender.FEMALE, 0.99f) }
            h.controller.onWindowChanged(app, adActivity, 7, true)
            advanceTimeBy(2_300)
            assertNull(h.platform.scene.shroud)
            h.detector.detections = listOf(Detection(person, 0.9f))
            advanceTimeBy(400)
            assertEquals(
                ShroudReason.AD,
                h.platform.scene.shroud
                    ?.reason,
            )
            h.detector.detections = emptyList()
            advanceTimeBy(5_000)
            assertEquals(
                "a later safe frame never lifts it",
                ShroudReason.AD,
                h.platform.scene.shroud
                    ?.reason,
            )
            assertEquals(1, h.platform.peeks)
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    @Test
    fun `each peek logs one line with its times, and the debug report keeps them`() =
        runTest {
            val h = oldPhone()
            h.detector.detections = emptyList()
            h.platform.captureMillis = 40
            h.controller.onWindowChanged(app, adActivity, 7, true)
            advanceTimeBy(2_300)
            val line = h.infos.single()
            assertTrue(line, Regex("""ad peek 1: uncovered \d+ ms, screenshot 40 ms, people 0 \(nobody\), uncover""").matches(line))
            assertTrue(h.sink.notes.contains(line))
            val entry = h.sink.entries.single { it.peek != null }
            assertEquals(PeekVerdict.UNCOVER, entry.peek!!.verdict)
            assertTrue(CaptureLog.summary(entry), CaptureLog.summary(entry).contains(line))
            val json = h.report.peeks.json(0)!!
            assertEquals(1, json["count"]!!.jsonPrimitive.int)
            assertEquals(40, json["screenshotMs"]!!.jsonObject["median"]!!.jsonPrimitive.int)
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    @Test
    fun `blur after it shows and cover ads off cover no ad on android 11 to 13`() =
        runTest {
            for (s in listOf(settings(mode = ShieldMode.BLUR), settings(mode = ShieldMode.SMART_STRICT).copy(coverAds = false))) {
                val h = oldPhone(s)
                h.controller.onWindowChanged(app, adActivity, 7, true)
                advanceTimeBy(3_000)
                assertTrue(h.platform.scenes.none { it.shroud != null })
                assertEquals(0, h.platform.peeks)
                h.controller.onWindowChanged(app, "MainActivity", 8, true)
                advanceUntilIdle()
            }
        }

    @Test
    fun `strict everywhere covers and peeks at a full-screen ad on android 11 to 13 too`() =
        runTest {
            val h = oldPhone(settings(mode = ShieldMode.STRICT_EVERYWHERE))
            h.detector.detections = emptyList()
            h.controller.onWindowChanged(app, "MainActivity", 6, true)
            h.controller.onContentChanged(app, 6, structural = true) { true }
            advanceUntilIdle()
            assertTrue("no cover-first outside the ad", h.platform.scenes.none { it.shroud != null })
            h.controller.onWindowChanged(app, adActivity, 7, true)
            runCurrent()
            assertEquals(
                ShroudReason.AD,
                h.platform.scene.shroud
                    ?.reason,
            )
            advanceTimeBy(2_300)
            assertEquals(1, h.platform.peeks)
            assertNull(h.platform.scene.shroud)
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    @Test
    fun `with the switch off android 11 to 13 check people only in a full-screen ad`() =
        runTest {
            val h = oldPhone(settings(mode = ShieldMode.SMART_STRICT).copy(hidePeople = false))
            h.controller.onWindowChanged(app, "MainActivity", 6, true)
            h.controller.onContentChanged(app, 6, structural = true) { true }
            advanceTimeBy(2_000)
            assertTrue(h.platform.captures.isEmpty())
            h.classifier.answer = { GenderResult(Gender.FEMALE, 0.99f) }
            h.controller.onWindowChanged(app, adActivity, 7, true)
            advanceTimeBy(2_300)
            assertEquals(1, h.platform.peeks)
            assertEquals(
                LabelText.AD_STAYS_COVERED,
                h.platform.scene.shroud!!
                    .label!!
                    .text,
            )
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    @Test
    fun `a capture from before the cover that found someone to hide keeps the ad covered without a peek`() =
        runTest {
            val h = oldPhone()
            h.classifier.answer = { GenderResult(Gender.FEMALE, 0.99f) }
            h.controller.onWindowChanged(app, "MainActivity", 6, true)
            h.platform.gate = CompletableDeferred()
            h.controller.onContentChanged(app, 6, structural = true) { true }
            advanceTimeBy(200)
            assertEquals(1, h.platform.captures.size)
            // The ad opens while that capture runs. Its frame shows the ad's first frame.
            h.controller.onWindowChanged(app, adActivity, 7, true)
            runCurrent()
            h.platform.gate!!.complete(Unit)
            h.platform.gate = null
            advanceTimeBy(4_000)
            assertEquals(0, h.platform.peeks)
            assertEquals(
                LabelText.AD_STAYS_COVERED,
                h.platform.scene.shroud!!
                    .label!!
                    .text,
            )
            assertTrue("${h.infos}", h.infos.single().startsWith("ad peek skipped"))
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    @Test
    fun `android 14 and newer never peek`() =
        runTest {
            val h = harness(api = 34)
            h.platform.textured = true
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.controller.onWindowChanged(app, adActivity, 7, true)
            advanceTimeBy(5_000)
            assertEquals(0, h.platform.peeks)
            assertTrue("window captures under the cover", h.platform.captures.isNotEmpty() && h.platform.captures.all { it == 7 })
            assertTrue(h.infos.isEmpty())
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    // Decision 0061: blurred covers come from the shield's own screenshots.

    private fun blurred(mode: ShieldMode = ShieldMode.SMART_STRICT) = settings(mode = mode).copy(coverLook = CoverLook.BLURRED)

    @Test
    fun `a large cover is solid until the first screenshot, shows the last one at once, then each check refreshes it`() =
        runTest {
            val h = harness()
            h.platform.textured = true
            h.detector.detections = emptyList()
            h.start(blurred())
            h.controller.onWindowChanged(app, adActivity, 7, true)
            assertNull(
                "no screenshot yet: solid",
                h.platform.scene.shroud!!
                    .backdrop,
            )
            advanceTimeBy(300)
            val underAd =
                h.platform.scene.shroud!!
                    .backdrop
            assertNotNull("the check under the cover gives it a blur", underAd)
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceTimeBy(5_000)
            h.platform.log.clear()
            h.controller.onWindowChanged(app, adActivity, 9, true)
            assertEquals(listOf("render AD"), h.platform.log)
            val atOnce =
                h.platform.scene.shroud!!
                    .backdrop!!
            assertNotSame("the last screenshot, of the app, before any new capture", underAd, atOnce)
            assertTrue(atOnce.image.columns * atOnce.image.rows <= CoverBlur.MAX_CELLS * CoverBlur.MAX_CELLS)
            advanceTimeBy(300)
            assertEquals("capture", h.platform.log[1])
            assertNotSame(
                "the check under the cover refreshes it",
                atOnce,
                h.platform.scene.shroud!!
                    .backdrop,
            )
            h.controller.onWindowChanged(app, "MainActivity", 10, true)
            advanceUntilIdle()
        }

    @Test
    fun `solid covers never carry a blur`() =
        runTest {
            val h = harness()
            h.platform.textured = true
            h.start(settings(mode = ShieldMode.SMART_STRICT).copy(coverLook = CoverLook.SOLID))
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertNull(
                h.platform.scene.patches
                    .single()
                    .blur,
            )
            h.controller.onWindowChanged(app, adActivity, 8, true)
            advanceTimeBy(300)
            assertNull(
                h.platform.scene.shroud!!
                    .backdrop,
            )
            h.controller.onWindowChanged(app, "MainActivity", 9, true)
            advanceUntilIdle()
        }

    @Test
    fun `people covers blur their own region, in cover-first modes too, and each check refreshes it`() =
        runTest {
            val h = harness()
            h.platform.textured = true
            h.start(blurred())
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            val patch =
                h.platform.scene.patches
                    .single()
            val first = patch.blur!!
            assertEquals(patch.box, first.rect)
            h.controller.onContentChanged(app, 7, structural = true) { true }
            advanceUntilIdle()
            assertNotSame(
                "a window screenshot never shows the cover",
                first.image,
                h.platform.scene.patches
                    .single()
                    .blur!!
                    .image,
            )
        }

    @Test
    fun `android 11 to 13 never refresh a person's blur from a frame that shows the cover`() =
        runTest {
            val h = harness(api = 33)
            h.platform.textured = true
            h.start(settings())
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            val first =
                h.platform.scene.patches
                    .single()
                    .blur!!
            val captures = h.platform.captures.size
            h.controller.onContentChanged(app, 7, structural = true) { true }
            advanceUntilIdle()
            assertTrue(h.platform.captures.size > captures)
            assertSame(
                "the blur from before the cover stays",
                first.image,
                h.platform.scene.patches
                    .single()
                    .blur!!
                    .image,
            )
        }

    @Test
    fun `android 11 to 13 keep the ad cover solid for the peek`() =
        runTest {
            val h = oldPhone(blurred())
            h.classifier.answer = { GenderResult(Gender.FEMALE, 0.99f) }
            h.controller.onWindowChanged(app, adActivity, 7, true)
            advanceTimeBy(2_200)
            assertEquals(1, h.platform.peeks)
            assertEquals(
                ShroudReason.AD,
                h.platform.scene.shroud!!
                    .reason,
            )
            assertNull(
                h.platform.scene.shroud!!
                    .backdrop,
            )
            h.controller.onWindowChanged(app, "MainActivity", 8, true)
            advanceUntilIdle()
        }

    @Test
    fun `a pause drops the blurred screen, so the next cover starts solid`() =
        runTest {
            val h = harness()
            h.platform.textured = true
            h.detector.detections = emptyList()
            h.start(blurred())
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            h.controller.setUserPause(ShieldPause(untilMillis = null))
            h.controller.setUserPause(null)
            h.controller.onWindowChanged(app, adActivity, 8, true)
            assertNull(
                h.platform.scene.shroud!!
                    .backdrop,
            )
            h.controller.onWindowChanged(app, "MainActivity", 9, true)
            advanceUntilIdle()
        }

    // Decision 0039, amended 2026-12-21: Galaxy S26, Facebook. A close-up selfie video under its post
    // header. The detector found her head and shoulders, and carried a second box through the
    // caption, the buttons and the navigation bar. The face path found her face in both.

    private val s26 = BoundingBox(0f, 0f, 1080f, 2340f)
    private val s26Area = BoundingBox(0f, 110f, 1080f, 2214f)
    private val fbVideo = BoundingBox(0f, 290f, 1080f, 1640f)
    private val fbBody = BoundingBox(7f, 290f, 1074f, 2323f)
    private val fbHead = BoundingBox(35f, 290f, 955f, 1072f)
    private val fbFaces = mapOf(fbBody to BoundingBox(180f, 439f, 817f, 1075f), fbHead to BoundingBox(169f, 411f, 835f, 1074f))

    private fun TestScope.facebookSelfie(video: Boolean = true): Harness {
        val h = harness(screenBox = s26)
        h.platform.appArea = s26Area
        if (video) h.platform.mediaViews[FakeView("video")] = fbVideo
        h.detector.detections = listOf(Detection(fbBody, 0.89f), Detection(fbHead, 0.29f))
        val genders =
            FaceAwareGenderClassifier(
                FakeGenderClassifier(),
                FakeFaceDetector { box -> fbFaces[box]?.let { FaceDetection(it, 0.9f) } },
                FakeFaceGenderClassifier { GenderResult(Gender.FEMALE, 0.97f) },
                ModelSpec.Fusion(minFaceScore = 0.5f, minFaceSize = 16f, faceSure = 0.9f, bodySure = 0.8f),
            )
        h.start(settings(mode = ShieldMode.SMART_STRICT), genders)
        return h
    }

    /** The body box is track 1, the head box track 2. */
    private fun Harness.coverOf(box: BoundingBox): BoundingBox =
        platform.scene.patches
            .single { it.trackId == if (box == fbBody) 1 else 2 }
            .box

    @Test
    fun `facebook selfie - the body box is clipped to the video and the head box keeps its box`() =
        runTest {
            val h = facebookSelfie()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertEquals("the faces went to the walk", fbFaces.values.toSet(), h.platform.walkFaces.toSet())
            assertEquals(fbVideo, h.coverOf(fbBody))
            val head = OverlayLayout.patchRect(fbHead, s26Area)!!
            assertEquals(
                "only the margin over the post header goes",
                BoundingBox(head.left, fbVideo.top, head.right, head.bottom),
                h.coverOf(fbHead),
            )
            assertNull(h.platform.scene.shroud)
        }

    @Test
    fun `facebook selfie - the debug report says what clipped each cover and by how much`() =
        runTest {
            val h = facebookSelfie()
            h.sink.recording = true
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertEquals(
                "the video is found after the first check",
                ClipSource.NONE,
                h.sink.entries[0]
                    .clips
                    .getValue(1)
                    .source,
            )
            h.controller.onContentChanged(app, 7, structural = true) { true }
            advanceUntilIdle()
            val entry = h.sink.entries.last()
            val body = entry.clips.getValue(1)
            assertEquals(ClipSource.MEDIA, body.source)
            assertEquals(1080f * (2214f - 110f), body.before)
            assertEquals(fbVideo.area, body.after)
            assertTrue(CaptureLog.summary(entry), CaptureLog.summary(entry).contains(" | clipped #1 media 64%, #2 media 92% |"))
            val json = CaptureLog.json(entry, 0L, "cpu").getValue("people").jsonArray
            val clip = json[0].jsonObject.getValue("clip").jsonObject
            assertEquals("media", clip.getValue("by").jsonPrimitive.content)
            assertEquals(fbVideo.area.toInt(), clip.getValue("areaAfter").jsonPrimitive.int)
            assertEquals("the video was read again after the check", fbVideo, h.coverOf(fbBody))
        }

    @Test
    fun `facebook selfie - with no tree to read the covers stay as they were`() =
        runTest {
            val h = facebookSelfie(video = false)
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertEquals(OverlayLayout.patchRect(fbBody, s26Area), h.coverOf(fbBody))
            assertEquals(OverlayLayout.patchRect(fbHead, s26Area), h.coverOf(fbHead))
        }

    @Test
    fun `a cover with no photo or video view found gets one more look after each scroll`() =
        runTest {
            val h = facebookSelfie(video = false)
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            val walks = h.platform.walks
            h.controller.onContentChanged(app, 7, structural = true) { true }
            advanceUntilIdle()
            assertEquals("no new walk on a still screen", walks, h.platform.walks)
            h.platform.mediaViews[FakeView("video")] = fbVideo
            h.controller.onScrolled(app, dx = 0, dy = 30, container = s26)
            advanceUntilIdle()
            assertEquals(fbVideo, h.coverOf(fbBody))
        }

    @Test
    fun `a tree read during a scroll is not trusted, the settle check's is`() =
        runTest {
            val h = facebookSelfie()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            h.controller.onScrolled(app, dx = 0, dy = 30, container = s26)
            advanceTimeBy(ShieldController.CLIP_STILL_MILLIS - 50)
            assertTrue(h.platform.captures.isNotEmpty())
            assertEquals("checked while the feed may still move", OverlayLayout.patchRect(fbBody, s26Area), h.coverOf(fbBody))
            advanceUntilIdle()
            assertEquals(fbVideo, h.coverOf(fbBody))
        }

    /**
     * While the feed moves a cover can trail or lead its photo. The margin on the leading edge hides
     * that. Rule 3: the trailing edge ends at the photo.
     */
    @Test
    fun `a clipped cover moves with the content, and so does its clip, with the margin only ahead while it moves`() =
        runTest {
            // Decision 0039 rule 3 is off (2026-12-21): these expect the trimmed trailing edge.
            assumeTrue(ShieldController.TRIM_TRAILING_EDGE)
            val h = facebookSelfie()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            h.platform.gate = CompletableDeferred()
            h.controller.onScrolled(app, dx = 0, dy = 200, container = s26)
            runCurrent()
            assertEquals("no margin below the photo", BoundingBox(0f, s26Area.top, 1080f, fbVideo.bottom - 200f), h.coverOf(fbBody))
            h.platform.gate!!.complete(Unit)
            advanceUntilIdle()
            assertEquals("tight again after the settle check", fbVideo, h.coverOf(fbBody))
        }

    @Test
    fun `while the feed moves a known way the trimmed frames go to the debug report`() =
        runTest {
            // Decision 0039 rule 3 is off (2026-12-21): these expect the trimmed trailing edge.
            assumeTrue(ShieldController.TRIM_TRAILING_EDGE)
            val h = facebookSelfie()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            h.sink.recording = true
            h.platform.gate = CompletableDeferred()
            h.controller.onScrolled(app, dx = 0, dy = 200, container = s26)
            runCurrent()
            h.platform.gate!!.complete(Unit)
            advanceUntilIdle()
            val entry = h.sink.entries.first()
            assertTrue(entry.clips.getValue(1).trims >= 1)
            assertTrue(CaptureLog.summary(entry), CaptureLog.summary(entry).contains(" | trimmed #1 x"))
            val clip =
                CaptureLog
                    .json(entry, 0L, "cpu")
                    .getValue("people")
                    .jsonArray[0]
                    .jsonObject
                    .getValue("clip")
                    .jsonObject
            assertTrue(clip.getValue("trims").jsonPrimitive.int >= 1)
            assertEquals(1, clip.getValue("parts").jsonPrimitive.int)
        }

    @Test
    fun `a scroll with no measured direction keeps the margin on every side`() =
        runTest {
            val h = facebookSelfie()
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            // An earlier scroll went up. Its direction does not carry over to the next scroll.
            h.controller.onScrolled(app, dx = 0, dy = 200, container = s26)
            advanceUntilIdle()
            h.sink.recording = true
            h.platform.gate = CompletableDeferred()
            advanceTimeBy(ScrollPredictor.QUIET_MILLIS + 1)
            h.controller.onScrolled(app, dx = null, dy = null, container = s26)
            advanceTimeBy(ShieldController.UNKNOWN_SCROLL_GRACE_MILLIS * 4 + 1)
            val margin = fbBody.height * OverlayLayout.PATCH_MARGIN
            assertTrue("${h.coverOf(fbBody)}", h.coverOf(fbBody).bottom >= fbVideo.bottom - 200f + margin)
            h.platform.gate!!.complete(Unit)
            advanceUntilIdle()
            assertEquals(
                "never trimmed",
                0,
                h.sink.entries
                    .first()
                    .clips
                    .getValue(1)
                    .trims,
            )
        }

    // 2026-12-21 tuning. Galaxy S26, Facebook, 13:38. One box ran from a man's video at the top,
    // through the next post's header, into its photo. Score 0.31; 0.54 to 0.74 in other captures.
    // The view bounds are read off the screenshot: no tree was read.

    private val twoPosts = BoundingBox(7f, 129f, 1075f, 2246f)
    private val topVideo = BoundingBox(0f, 115f, 1080f, 695f)
    private val photoPost = BoundingBox(0f, 1165f, 1080f, 2214f)
    private val manFace = BoundingBox(216f, 142f, 676f, 603f)

    private fun TestScope.twoPostsHarness(
        score: Float,
        face: Boolean = true,
    ): Harness {
        val h = harness(screenBox = s26)
        h.platform.appArea = s26Area
        h.platform.mediaViews[FakeView("video")] = topVideo
        h.platform.mediaViews[FakeView("photo")] = photoPost
        h.detector.detections = listOf(Detection(twoPosts, score))
        val genders =
            FaceAwareGenderClassifier(
                FakeGenderClassifier(),
                FakeFaceDetector { box -> if (face && box == twoPosts) FaceDetection(manFace, 0.9f) else null },
                FakeFaceGenderClassifier { GenderResult(Gender.FEMALE, 0.97f) },
                ModelSpec.Fusion(minFaceScore = 0.5f, minFaceSize = 16f, faceSure = 0.9f, bodySure = 0.8f),
            )
        h.sink.recording = true
        h.start(settings(mode = ShieldMode.SMART_STRICT), genders)
        return h
    }

    @Test
    fun `facebook two posts - at 0_31 the giant weak box gets no cover, and the report says why`() =
        runTest {
            val h = twoPostsHarness(0.31f, face = false)
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertTrue(
                "${h.platform.scene.patches}",
                h.platform.scene.patches
                    .isEmpty(),
            )
            h.controller.onContentChanged(app, 7, structural = true) { true }
            advanceUntilIdle()
            assertTrue(
                h.platform.scene.patches
                    .isEmpty(),
            )
            val entry = h.sink.entries.last()
            assertEquals(
                "tracked and decided as any box",
                "HIDE",
                entry.analysis.tracks
                    .single()
                    .rule.decision.name,
            )
            val json = CaptureLog.json(entry, 0L, "cpu")
            assertEquals(1, json.getValue("giantWeakSkipped").jsonPrimitive.int)
            val clip =
                json
                    .getValue("people")
                    .jsonArray[0]
                    .jsonObject
                    .getValue("clip")
                    .jsonObject
            assertEquals("skipped", clip.getValue("by").jsonPrimitive.content)
            assertEquals("spans 2 pictures", clip.getValue("reason").jsonPrimitive.content)
            assertTrue(CaptureLog.summary(entry), CaptureLog.summary(entry).contains(" | skipped giant #1 spans 2 pictures"))
        }

    @Test
    fun `facebook two posts - at 0_31 a known face keeps its own cover`() =
        runTest {
            val h = twoPostsHarness(0.31f)
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            val face = OverlayLayout.patchRect(manFace, s26Area)!!
            val cover =
                h.platform.scene.patches
                    .single()
                    .box
            assertEquals(face.left, cover.left, 0.01f)
            assertEquals(face.top, cover.top, 0.01f)
            assertEquals(face.right, cover.right, 0.01f)
            assertEquals(face.bottom, cover.bottom, 0.01f)
        }

    @Test
    fun `a giant weak box inside one photo is kept and clipped to the photo`() =
        runTest {
            // Instagram, S26 2026-12-21 (#206): a woman's close-up at 0.326 fills one photo.
            val closeUp = BoundingBox(7f, 506f, 1074f, 2328f)
            val photo = BoundingBox(0f, 500f, 1080f, 2214f)
            val h = harness(screenBox = s26)
            h.platform.appArea = s26Area
            h.platform.mediaViews[FakeView("photo")] = photo
            h.detector.detections = listOf(Detection(closeUp, 0.326f))
            h.start(settings(mode = ShieldMode.SMART_STRICT))
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            assertEquals(
                photo,
                h.platform.scene.patches
                    .single()
                    .box,
            )
        }

    @Test
    fun `facebook two posts - at 0_6 the cover is cut into the video and the photo, not the header`() =
        runTest {
            val h = twoPostsHarness(0.6f)
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            val covers =
                h.platform.scene.patches
                    .map { it.box }
            assertEquals(setOf(BoundingBox(0f, 110f, 1080f, 695f), BoundingBox(0f, 1165f, 1080f, 2214f)), covers.toSet())
            assertTrue(
                "one person, two covers",
                h.platform.scene.patches
                    .all { it.trackId == 1 },
            )
            h.controller.onContentChanged(app, 7, structural = true) { true }
            advanceUntilIdle()
            val entry = h.sink.entries.last()
            val clip = entry.clips.getValue(1)
            assertEquals(ClipSource.SPLIT, clip.source)
            assertEquals(2, clip.parts)
            assertTrue(CaptureLog.summary(entry), CaptureLog.summary(entry).contains(" | clipped #1 split 2 78%"))
            assertEquals("the split was read again after the check", 2, h.platform.scene.patches.size)
            // The person's votes are untouched: still hidden by the face answer.
            assertEquals(
                HideRule.TARGET_VOTE,
                entry.analysis.tracks
                    .single()
                    .rule,
            )
        }

    @Test
    fun `facebook two posts - when the photo goes the cover is whole again`() =
        runTest {
            val h = twoPostsHarness(0.6f)
            h.controller.onWindowChanged(app, "MainActivity", 7, true)
            advanceUntilIdle()
            h.platform.mediaViews.keys
                .removeAll { it.toString() == "photo" }
            h.controller.onContentChanged(app, 7, structural = true) { true }
            advanceUntilIdle()
            assertEquals(
                OverlayLayout.patchRect(twoPosts, s26Area),
                h.platform.scene.patches
                    .single()
                    .box,
            )
        }

    @Test
    fun `window covers are not clipped to a photo`() =
        runTest {
            val h = facebookSelfie()
            h.controller.onWindowChanged(app, adActivity, 7, true)
            advanceTimeBy(1_000)
            assertEquals(
                ShroudReason.AD,
                h.platform.scene.shroud!!
                    .reason,
            )
            assertEquals(
                s26Area,
                h.platform.scene.shroud!!
                    .bounds,
            )
        }
}
