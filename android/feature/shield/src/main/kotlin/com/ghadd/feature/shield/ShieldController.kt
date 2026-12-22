package com.ghadd.feature.shield

import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.model.AdWithNobody
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.CloseButtonDelay
import com.ghadd.core.model.CoverLook
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.LightMode
import com.ghadd.core.model.RiskLevel
import com.ghadd.core.model.ShieldMode
import com.ghadd.core.model.asRun
import com.ghadd.core.policy.AdCoverController
import com.ghadd.core.policy.AdPeek
import com.ghadd.core.policy.AdPeekPlan
import com.ghadd.core.policy.AdRules
import com.ghadd.core.policy.AdScreenMatch
import com.ghadd.core.policy.CheckResult
import com.ghadd.core.policy.Clock
import com.ghadd.core.policy.CloseButtonFinder
import com.ghadd.core.policy.CoverState
import com.ghadd.core.policy.FrameMiss
import com.ghadd.core.policy.HideRule
import com.ghadd.core.policy.PeekFinding
import com.ghadd.core.policy.PeekVerdict
import com.ghadd.core.policy.RiskEvaluator
import com.ghadd.core.policy.RiskEvent
import com.ghadd.core.policy.RiskReason
import com.ghadd.core.policy.SpecialCase
import com.ghadd.core.policy.SponsoredFrame
import com.ghadd.core.policy.SponsoredLabel
import com.ghadd.core.policy.UiNode
import com.ghadd.feature.shield.report.CaptureEntry
import com.ghadd.feature.shield.report.DebugSink
import com.ghadd.feature.shield.report.DebugThumbnail
import com.ghadd.feature.shield.report.PeekLog
import com.ghadd.feature.shield.report.ShieldReportState
import com.ghadd.feature.shield.report.SkipLog
import com.ghadd.feature.shield.report.SkipReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Result of one screenshot request. */
internal enum class CaptureResult {
    CAPTURED,

    /** Android said the last screenshot was too recent. */
    RATE_LIMITED,

    /** The window blocks screenshots (`FLAG_SECURE`). */
    PROTECTED,
    FAILED,
}

/** A copied element tree of the active window. */
internal class TreeSnapshot(
    val packageName: String,
    val root: UiNode,
)

/** What the controller needs from Android. The service implements it; tests fake it. */
internal interface ShieldPlatform {
    /** The whole display, in screen pixels. */
    val screenBounds: BoundingBox

    /**
     * The display minus the status bar and the navigation bar (3 buttons, or the gesture handle
     * area), in the current rotation, whether the bars show or not. Nothing is drawn outside it (item 14).
     */
    val appArea: BoundingBox get() = screenBounds

    /** Bounds of [windowId] in screen pixels, or null if unknown. */
    fun windowBounds(windowId: Int): BoundingBox?

    /**
     * Fills [frame]. With a [windowId] (Android 14+) only that window is captured, without our
     * overlay. [allowFullScreen] permits falling back to the whole display if that fails; the
     * display capture would include our covers.
     */
    suspend fun capture(
        windowId: Int?,
        allowFullScreen: Boolean,
        frame: PixelFrame,
    ): CaptureResult

    /** Copies the active window's element tree. Called off the main thread. */
    fun snapshotTree(): TreeSnapshot?

    fun render(scene: OverlayScene)

    /**
     * Items 16, 24: for each box, the smallest visible view in [windowId] that holds it and moves
     * with the content, or why there is none ([AnchorFinder]). [scrollers] are the bounds of views
     * that sent scroll events. The same walk finds the photo or video view each box and its face in
     * [faces] sit in (decision 0039, amended 2026-12-21). Off the main thread.
     */
    fun findAnchors(
        windowId: Int,
        boxes: List<BoundingBox>,
        scrollers: List<BoundingBox> = emptyList(),
        faces: List<BoundingBox?> = emptyList(),
    ): List<AnchorLookup> = boxes.map { AnchorLookup.NO_TREE }

    /** Item 16: a visible child of the view that scrolled last, if that view is at [region]. Off the main thread. */
    fun scrollProbe(region: BoundingBox): AnchorHit? = null

    /** Item 16: [anchor]'s visible bounds now; null when it is gone or off screen. Off the main thread. */
    fun anchorBounds(anchor: ViewAnchor): BoundingBox? = null

    /**
     * Decision 0049: the view of [node], a node of the last [snapshotTree], for a cover to follow.
     * Equal anchors name the same view. Null when the node keeps no view.
     */
    fun anchorOf(node: UiNode): ViewAnchor? = null

    /** Item 25: the app the user is in, from Android's window list ([ShieldWindows.frontApp]); null when unknown. */
    fun frontApp(): FrontApp? = null

    /** Item 27: screen pixels per dp. */
    val density: Float get() = 1f

    /**
     * Decision 0060: watches the overlay's next frame. Call it right after [render], before that
     * frame is drawn. Null when there is no window to watch.
     */
    fun watchOverlayFrame(): OverlayFrame? = null

    /**
     * Decision 0060: a display screenshot for an ad peek on Android 11 to 13. The peek lifted every
     * cover, so the frame does not count as showing the overlay. On the main thread, [onRequested]
     * runs once the request went to Android, and [onAnswered] as soon as Android answers, before
     * the frame is read: the covers can come back at once.
     */
    suspend fun capturePeek(
        frame: PixelFrame,
        onRequested: () -> Unit,
        onAnswered: () -> Unit,
    ): CaptureResult {
        onRequested()
        return capture(null, allowFullScreen = true, frame).also { onAnswered() }
    }

    /** Decision 0060: the clock of [OverlayFrame.awaitShown], in nanoseconds. */
    fun nanoTime(): Long = System.nanoTime()
}

/** Decision 0060: one overlay frame being watched ([ShieldPlatform.watchOverlayFrame]). */
internal fun interface OverlayFrame {
    /** Suspends until the frame is on screen. Returns when it went to the system, on [ShieldPlatform.nanoTime], or null after a timeout. */
    suspend fun awaitShown(): Long?
}

/**
 * The shield pipeline (decisions 0005, 0006, 0009, 0011, 0014, 0021, 0029):
 * accessibility events, then [CaptureScheduler], capture, [FrameAnalyzer] on the inference
 * thread, then the overlay. Smart Strict cover-first and the ad cover run here too.
 *
 * Main thread only, except the work it sends to [inference], [treeDispatcher] and [anchorDispatcher].
 */
internal class ShieldController(
    private val scope: CoroutineScope,
    private val inference: CoroutineDispatcher,
    private val treeDispatcher: CoroutineDispatcher,
    /** Monotonic clock for risk windows and ad timers. */
    private val clock: Clock,
    /** Clock of the scope's `delay` and of `AccessibilityEvent.getEventTime`. Also times [metrics]. */
    private val uptime: () -> Long,
    private val apiLevel: Int,
    private val rules: AdRules?,
    private val platform: ShieldPlatform,
    private val ownPackage: String,
    private val publish: (ShieldState) -> Unit,
    /** Called when another app's window comes to the front. */
    private val appInFront: (String) -> Unit = {},
    /** Time-to-cover and detection latency (decision 0035). In memory only. */
    private val metrics: ShieldMetrics = ShieldMetrics(),
    /** Logs problems the shield recovers from. */
    private val warn: (String, Throwable?) -> Unit = { _, _ -> },
    /** Debug log of each analysis. The message is built only when the log is on. */
    private val trace: (() -> String) -> Unit = {},
    /** Always-on log lines, such as one per ad peek (decision 0060). */
    private val info: (String) -> Unit = {},
    /** True for the launcher, recents and system UI ([ShieldWindows.isNoAppInFront]). Asked when the front app changes. */
    private val homeScreen: (String) -> Boolean = { false },
    /** Debug reports (decision 0046): gets every checked capture while the user keeps them. */
    private val debug: DebugSink? = null,
    /** Item 16: finds and refreshes the views covers follow. One thread, so reads never overlap. */
    private val anchorDispatcher: CoroutineDispatcher = treeDispatcher,
    /** Item 16: covers moved by their views, covers dropped, veil time. In memory only. */
    private val motionStats: MotionStats = MotionStats(),
    /** Item 24, layer 2: paces cover updates to the display's frames while a list scrolls. */
    private val frames: FramePacer = FramePacer.DELAY,
    /** Item 24, layer 3: false turns the prediction off, to measure what it changes. */
    private val predict: () -> Boolean = { true },
    /** Decision 0011 fallback: false in a build that may not cover ads. Hide people then stays on. */
    private val adCoverAllowed: Boolean = true,
    /** Decision 0046 (amended 2026-12-18): the front app and the skip counts, for `report.json`. */
    private val report: ShieldReportState = ShieldReportState(),
) {
    private val risk: RiskEvaluator? = rules?.let { RiskEvaluator(it, ShieldMode.SMART_STRICT, apiLevel, adCoverAllowed) }
    private val closeFinder: CloseButtonFinder? = rules?.let(::CloseButtonFinder)
    private val frame = PixelFrame()
    private val scheduler = CaptureScheduler(scope, uptime) { captureAndAnalyze() }
    private val treeScheduler =
        CaptureScheduler(scope, uptime, TREE_INTERVAL_MILLIS, TREE_DEBOUNCE_MILLIS, TREE_INTERVAL_MILLIS) { readTree() }

    private var settings: FilterSettings? = null
    private var analyzer: FrameAnalyzer? = null

    /** Decision 0055: one gender-model run when the models opened, in ms. Light mode on Automatic decides from it. */
    private var genderModelMillis: Long? = null

    /** Decision 0057: true once the analyzer runs the gender model for the graphics chip. */
    private var gpuGenderModel = false
    private var modelsMissing = false
    private var screenOn = true
    private var coverProtectedScreens = false
    private var userPause: ShieldPause? = null
    private var stopped = false

    /** System UI, the keyboard or a picker covers the front app ([ShieldWindows.overApp]). Nothing is drawn. */
    private var systemUiInFront = false

    /** Which system window covers the front app while [systemUiInFront]. */
    private var overApp: OverApp? = null

    /** Item 25: why events start no capture, for debug logs. */
    private val skips = SkipLog()

    /** Item 25: events that start no capture for 3 s heal the front-window state. */
    private val stall = StallWatch()
    private var seedJob: Job? = null
    private var seedTries = 0

    private var foregroundPackage: String? = null

    /** The home screen is in front: no app to check, so nothing is captured or drawn (decision 0044). */
    private var onHomeScreen = false
    private var windowId: Int? = null
    private var epoch = 0

    private var patches: List<Patch> = emptyList()

    /** Developer view of the last analysis (decision 0044). Drawn only while the setting is on. */
    private var marks: List<DetectionMark> = emptyList()
    private var heldFrames: Map<Int, Int> = emptyMap()
    private var heldValid = true
    private var coverFirst = false
    private var protectedScreen = false
    private var adCover: AdCoverController? = null

    /** Item 27: the open corners last logged, "tl tr bl br" with "-" for a closed one. */
    private var peekNote: String? = null

    /** Decision 0060: Android 11 to 13 cover a full-screen ad and peek at it, instead of capturing it under the cover. */
    private val adPeek = AdPeek.appliesTo(apiLevel)

    /** Decision 0060: the peeks of the covered ad on Android 11 to 13; null otherwise. */
    private var peekPlan: AdPeekPlan? = null
    private var peekJob: Job? = null

    /** Decision 0060: every cover is lifted for a peek. */
    private var peeking = false

    /** Decision 0060: the frames that lifted the covers and brought them back. */
    private var hiddenFrame: OverlayFrame? = null
    private var restoredFrame: OverlayFrame? = null

    /** Decision 0060: the last peek, for the debug report of its capture. */
    private var lastPeek: PeekLog? = null

    /** Decision 0060: a peek of this ad saw Ghadd's cover in its frame, so the next one waits for Android's answer. */
    private var peekSawCover = false

    /** Decision 0060: what a peek needs from the overlay and from Android. */
    private val peekSteps =
        object : PeekSteps {
            override fun hide() {
                peeking = true
                restoredFrame = null
                render()
                hiddenFrame = platform.watchOverlayFrame()
            }

            override fun restore() {
                if (!peeking) return
                peeking = false
                render()
                restoredFrame = platform.watchOverlayFrame()
            }

            override suspend fun awaitHidden(): Long? = hiddenFrame?.awaitShown()

            override suspend fun awaitRestored(): Long? = restoredFrame?.awaitShown()

            override suspend fun screenshot(
                frame: PixelFrame,
                onRequested: () -> Unit,
                onAnswered: () -> Unit,
            ): CaptureResult = platform.capturePeek(frame, onRequested, onAnswered)

            override fun nanos(): Long = platform.nanoTime()
        }
    private var adScreen: AdScreenMatch? = null
    private var adWindow: Int? = null

    /** Item 23: the last checked frame was blank (an ad loading). Read only while an ad settles. */
    private var frameBlank = false
    private var treeCloseButton: BoundingBox? = null

    /** Item 27: how the last element-tree read matched a close button, for the debug log. */
    private var treeNote = "not read"
    private var glyphCloseButton: BoundingBox? = null

    /** Item 27: checks in a row that did not find the X glyph again. A found X goes after [GLYPH_MISSES]. */
    private var glyphMisses = 0
    private var glyphRecheckJob: Job? = null
    private var generation = 0L

    /** When the cover-first shroud or a post cover rose, or its last successful check, on [clock]. */
    private var coverFirstSince = 0L

    /** Decision 0049: one cover per Sponsored post on screen, at the post's own frame, in place of the window's. */
    private val posts = ArrayList<PostCover>()

    /**
     * Decision 0049: Sponsored posts a check saw, by key. They are not covered again. The value is
     * when a tree read first missed the post, or [ON_SCREEN].
     */
    private val checkedPosts = HashMap<PostKey, Long>()

    /** Decision 0049: Sponsored posts on screen that no check saw yet, by key, with [capturesStarted] when a tree read found each. */
    private val pendingPosts = HashMap<PostKey, Long>()

    /** Decision 0049: the keys of the Sponsored labels the last tree read found on screen. Null: a post with no key. */
    private var sponsoredKeys: List<PostKey?> = emptyList()

    /** Captures started so far. A check saw the covers raised before its capture started (decision 0049). */
    private var capturesStarted = 0L

    /** Decision 0049: why the cover-first shroud rose, and [capturesStarted] then. */
    private var coverFirstReason: RiskReason? = null
    private var coverFirstAfter = 0L

    /** Decision 0049: what the last frame line in the debug log said, and when. */
    private var frameNoteKey: String? = null
    private var frameNoteAt = Long.MIN_VALUE / 2

    /** Decision 0049: when the last chain line went to the debug log. */
    private var chainNoteAt = Long.MIN_VALUE / 2

    /** A cover-first shroud timed out unchecked. No new one in this window until a check succeeds. */
    private var coverLapsed = false
    private var coverDeadlineJob: Job? = null
    private var redrawJob: Job? = null

    /** Content motion since the capture of the last analyzed frame started (decision 0039). */
    private var motion = FrameMotion.NONE

    /** A scroll of unknown distance, waiting briefly for a known one that reports the same move. */
    private var unknownScrollPending = false
    private var unknownScrollRegion: BoundingBox? = null
    private var unknownScrollJob: Job? = null

    /** Views whose scrolls this app also reports with a distance; their unknown scrolls are ignored. */
    private val measuredScrollers = ArrayList<BoundingBox>()

    /** Item 16: the view each hidden person's cover follows, by track id. */
    private val anchors = HashMap<Int, Anchored>()

    /** Item 16: tracks whose view was looked for and not found; not looked for again in this window. */
    private val unanchored = HashSet<Int>()

    /** 2026-12-21: tracks whose photo or video view was looked for on a still screen. Looked for again only when it goes. */
    private val mediaLooked = HashSet<Int>()

    /** 2026-12-21: the photo or video view each cover is clipped to. Read again after each still check. */
    private val mediaViews = HashMap<Int, ViewAnchor>()

    /** 2026-12-21: the list or window that cuts each of those views ([PersonClip.uncut]). */
    private val mediaViewports = HashMap<Int, BoundingBox>()

    /** Rule 1 (2026-12-21 tuning): the pictures a split cover is cut to, each with the list or window that cuts it. */
    private val partViews = HashMap<Int, List<Pair<ViewAnchor, BoundingBox>>>()

    /** Rule 3: the way the content last moved in this scroll, measured. Null: unknown. */
    private var moveDirection: MoveDirection? = null

    /** Rule 3, debug reports: frames drawn with each cover's trailing edge trimmed, since the last check and up to it. */
    private val trimCounts = HashMap<Int, Int>()
    private var trimsAtCheck: Map<Int, Int> = emptyMap()

    /** Item 16: a view in the list that scrolled, to measure its scrolls when no cover follows a view in it. */
    private var probe: Anchored? = null
    private var probeRegion: BoundingBox? = null

    /** Item 16: the view whose last scroll had no distance, and when. Anchors measure it. */
    private var unmeasuredRegion: BoundingBox? = null
    private var unmeasuredAt = Long.MIN_VALUE / 2

    /** Item 16: new content entering the scrolled view since the last check. Veiled until a check. */
    private val bands = EnteringBands()

    /** Item 16: a scroll nothing could measure, with covers in it: the whole view is veiled until a check after it. */
    private var scrollVeil: BoundingBox? = null
    private var scrolls = 0L
    private var scrollsAtCapture = 0L
    private var anchorJob: Job? = null
    private var anchorsDirty = false
    private var lookupPending = false
    private var lastAnchorRefreshAt = Long.MIN_VALUE / 2
    private var refreshCursor = 0
    private var unknownScrollWaits = 0

    /** When the veil went up, for [MotionStats]; null while none shows. */
    private var veilSince: Long? = null

    /** Item 24, layer 3: where covers in the scrolled view are between measurements. */
    private val predictor = ScrollPredictor()

    /** Item 24: views that sent scroll events in this window. A view at one of them counts as scrolling. */
    private val scrollRegions = ArrayList<BoundingBox>()

    /** Item 24: the last scroll event, and the first of this burst of scrolling. */
    private var lastScrollAt = Long.MIN_VALUE / 2
    private var scrollStartAt = Long.MIN_VALUE / 2

    /** Item 24: when the capture of the last analyzed frame started, and the scrolls counted then. */
    private var lastAnalyzedAt = Long.MIN_VALUE / 2
    private var scrollsAtAnalysis = 0L

    /** Item 24: true when the screen changed in a way a frame shift cannot follow since the last analyzed frame. */
    private var shiftBroken = true

    /** Item 24: what moved each cover since the last check ([MoveSource] bits); where it was drawn when the screenshot was taken, and what had moved it. */
    private val movedBy = HashMap<Int, Int>()
    private val drawnAtCapture = HashMap<Int, BoundingBox>()

    /** 2026-12-21: the photo or video view each cover was clipped to when the screenshot was taken. Outside it is no person. */
    private val mediaAtCapture = HashMap<Int, BoundingBox>()
    private val movedAtCapture = HashMap<Int, Int>()

    /** Item 24: views moved covers since the screenshot started (their moves count from when they were read). */
    private var anchorMovesSinceCapture = false

    /** Item 24: a scroll nothing measured, outside Strict everywhere: covers in it grow along it until a check. */
    private var uncertainRegion: BoundingBox? = null

    /** Item 24: views not found for covers since the last capture, and each cover's lag at the last check, for the debug log. */
    private val missNotes = ArrayList<String>()
    private val lagNotes = ArrayList<String>()

    /** Item 24: one view read is in flight, so a scroll's distance may still be measured. */
    private var reading = false
    private var lastPresenceAt = Long.MIN_VALUE / 2
    private var probeMissAt = Long.MIN_VALUE / 2

    /** Item 24: smoothed cost of one frame's view reads, in microseconds; slow reads drop to 30 Hz. */
    private var roundMicros = 0L

    /** Item 24: the scrolls counted at the last check, and when its capture started. */
    private var scrollsAtCheck = 0L
    private var checkedCaptureAt = Long.MIN_VALUE / 2

    /** Grows each time [patches] is replaced or trimmed, so a timer can tell it is out of date. */
    private var patchesVersion = 0L
    private var unconfirmedJob: Job? = null
    private var staleJob: Job? = null
    private var lastState: ShieldState? = null
    private var lastScene: OverlayScene? = null

    /** Event time of the oldest change no capture has started for yet. */
    private var uncheckedSince: Long? = null

    /** True when those changes happened under a shroud, so the user never saw them. */
    private var changesUnderShroud = false

    /** Event time of the oldest change since the last element-tree read. */
    private var treeEventsSince: Long? = null

    private val mode: ShieldMode get() = settings?.shieldMode ?: ShieldMode.SMART_STRICT

    /** Decision 0061: how covers look now. */
    private val style: HideStyle get() = HideStyle.of(settings?.coverLookEffective ?: CoverLook.SOLID)

    /**
     * Decision 0061: the whole screen, blurred, from the last checked screenshot that shows none of
     * our covers. A large cover shows it the moment it appears. Null until the first one: solid.
     */
    private var backdrop: PlacedBlur? = null

    /** Decision 0061: where each Sponsored post was when the [backdrop]'s capture started. Its blur moves with it. */
    private var backdropPosts: Map<PostCover, BoundingBox> = emptyMap()

    /**
     * Decision 0047: the parts of the shield the user keeps on. All on until settings arrive.
     * [peopleOn] is "Hide people while scrolling": off, people are checked only in a special case (decision 0059).
     */
    private val peopleOn: Boolean get() = settings?.hidePeople != false
    private val adsOn: Boolean get() = adCoverAllowed && settings?.coverAds != false

    /**
     * With no models the shield still covers HIGH-risk screens first (fail closed, decision 0036).
     * That needs a cover-first mode on Android 14+; otherwise there is nothing to do.
     */
    private val running: Boolean
        get() =
            !stopped &&
                userPause == null &&
                screenOn &&
                settings != null &&
                !isAllowlisted(foregroundPackage) &&
                !onHomeScreen &&
                (!modelsMissing || (mode != ShieldMode.BLUR && apiLevel >= MIN_WINDOW_CAPTURE_API))

    /** Decision 0059: people were checked at the last [syncChecking]. */
    private var checking = true

    init {
        publishState()
    }

    fun updateSettings(new: FilterSettings?) {
        // Decision 0059: off with no special case left reads as on, as the screens show it.
        settings = new?.asRun(apiLevel >= RiskEvaluator.MIN_COVER_FIRST_API, adCoverAllowed)
        risk?.let {
            it.mode = mode
            it.hidePeople = peopleOn
            it.coverAds = adsOn
            it.coverFirstSponsored = new?.coverFirstSponsored != false
            it.coverFirstShortVideoStart = new?.coverFirstShortVideoStart != false
        }
        // Decision 0049: a mode or a switch that ends Sponsored cover-first ends the post covers.
        if (risk?.sponsoredFrames.isNullOrEmpty()) posts.clear()
        if (risk?.sponsoredLabels.isNullOrEmpty()) sponsoredKeys = emptyList()
        updateAdCover()
        syncChecking()
        refresh()
        requestCapture()
    }

    /** Decision 0059: people are checked now: the switch is on, or a special case is on screen. */
    private fun checksPeople(): Boolean = peopleOn || specialCase() != null

    /** Decision 0059: the special case on screen, or null. Only counts while the switch is off. */
    private fun specialCase(): SpecialCase? = risk?.specialCase

    /**
     * Decision 0059: people checks started or stopped: the switch changed, or a special case came or
     * went. A start asks for a capture. A stop drops covers, tracks and a cover-first shroud at once.
     */
    private fun syncChecking() {
        val now = checksPeople()
        if (now == checking) return
        checking = now
        if (now) {
            requestCapture()
        } else {
            forgetPeople()
            render()
        }
    }

    /**
     * Decisions 0047, 0059: people checks stopped. Covers, tracks and a cover-first shroud go at once.
     * No Sponsored post is on screen then, so the posts go too.
     */
    private fun forgetPeople() {
        epoch++
        setPatches(emptyList())
        heldFrames = emptyMap()
        clearAnchors()
        forgetPosts()
        coverFirst = false
        coverLapsed = false
        coverDeadlineJob?.cancel()
    }

    /** [genderModelMillis]: one gender-model run, measured when the models opened (decision 0055). Null: not measured. */
    fun onModelsReady(
        analyzer: FrameAnalyzer,
        genderModelMillis: Long? = null,
    ) {
        this.analyzer = analyzer
        this.genderModelMillis = genderModelMillis
        gpuGenderModel = false
        modelsMissing = false
        refresh()
        requestCapture()
    }

    fun onModelsMissing() {
        analyzer = null
        genderModelMillis = null
        gpuGenderModel = false
        modelsMissing = true
        refresh()
    }

    /**
     * Decision 0057: the analyzer switched to the gender model for the graphics chip. [genderModelMillis]
     * is one run of it. Light mode on Automatic follows the model now in use, so the next capture
     * may check in another mode.
     */
    fun onGpuGenderModel(genderModelMillis: Long) {
        if (analyzer == null) return
        this.genderModelMillis = genderModelMillis
        gpuGenderModel = true
        requestCapture()
    }

    /** Decision 0055: one logcat line after the models open: light mode on or off, the measured time and the line. */
    fun lightModeLine(): String = ShieldModels.lightModeLine(settings?.lightMode ?: LightMode.AUTOMATIC, genderModelMillis)

    fun onScreenOn(on: Boolean) {
        val wasOn = screenOn
        screenOn = on
        refresh()
        requestCapture()
        if (on && !wasOn && foregroundPackage == null) seedFrontApp()
    }

    /** The user's pause (null: none). While paused nothing is captured and nothing is drawn. */
    fun setUserPause(pause: ShieldPause?) {
        if (pause == userPause) return
        userPause = pause
        refresh()
        requestCapture()
    }

    /**
     * System UI or the keyboard came in front of the app, or went away (emulator 2026-12-16, bug A).
     * A share sheet or "Open with" picker counts the same ([kind] [OverApp.CHOOSER], item 21).
     * In front: our overlay would sit on top of it, so it draws nothing at once, and nothing is
     * checked. Boxes and tracks stay. Gone: the app's covers come back at once, and a capture
     * confirms them like after any change (decisions 0006, 0039).
     */
    fun setSystemUiInFront(
        inFront: Boolean,
        atMillis: Long = uptime(),
        kind: OverApp = OverApp.SYSTEM_UI,
    ) {
        if (!stopped) overApp = if (inFront) kind else null
        if (stopped || inFront == systemUiInFront) return
        systemUiInFront = inFront
        if (inFront) {
            // Changes from before are checked when the app is back, not under system UI.
            scheduler.stop()
            staleJob?.cancel()
            uncheckedSince = null
            changesUnderShroud = false
            show(OverlayScene.EMPTY)
            return
        }
        if (!running) return
        render()
        onScreenChange(structural = false, atMillis)
    }

    fun setCoverProtectedScreens(cover: Boolean) {
        coverProtectedScreens = cover
        if (!cover && protectedScreen) {
            protectedScreen = false
            render()
        }
    }

    /**
     * The window of the covered ad, or null. The ad cover lasts until this window leaves Android's
     * window list or another window comes to the front (item 15b). [ShieldRuntime] checks the list.
     */
    val coveredAdWindow: Int? get() = if (adCover != null) adWindow else null

    /** `TYPE_WINDOW_STATE_CHANGED`. Windows that are not app windows (keyboard, system UI) are ignored. */
    fun onWindowChanged(
        packageName: String,
        className: String,
        windowId: Int,
        isAppWindow: Boolean,
        atMillis: Long = uptime(),
    ) {
        if (stopped) return
        if (!isAppWindow) {
            logSkip(packageName, if (foregroundPackage == null) SkipReason.FRONT_APP_UNKNOWN else SkipReason.NOT_APP_WINDOW)
            return
        }
        if (lateWindowEvent(packageName, className, windowId)) {
            note("ad window event ignored: window $windowId is gone")
            return
        }
        if (packageName != foregroundPackage) {
            foregroundPackage = packageName
            report.frontApp = packageName
            onHomeScreen = homeScreen(packageName)
            epoch++
            setPatches(emptyList())
            heldFrames = emptyMap()
            resetCloseButtons()
            coverFirst = false
            uncheckedSince = null
            changesUnderShroud = false
            measuredScrollers.clear()
            clearUnknownScroll()
            motion = FrameMotion.NONE
            // Decision 0049: another app's posts. In the same app, posts no check saw are covered first
            // below; the tree read the window change asks for keeps them or drops them.
            forgetPosts()
        } else {
            // Another screen of the same app: boxes from the last frame cannot be placed in it.
            motion = motion.then(FrameMotion.unknown(null))
        }
        clearAnchors()
        this.windowId = windowId
        heldValid = false
        protectedScreen = false
        coverLapsed = false
        risk?.onEvent(RiskEvent.WindowChanged(clock.nowMillis(), packageName, className))
        if (!adsOn && risk?.currentAdScreen != null) logSkip(packageName, adCoverOffReason())
        val adBefore = adCover
        updateAdCover()
        syncChecking()
        refresh()
        if (!running) {
            logSkip(packageName)
            return
        }
        val raised = onScreenChange(structural = true, atMillis)
        if (raised || (adCover != null && adCover !== adBefore)) metrics.record(ShieldMetric.COVER_FIRST, uptime() - atMillis)
        requestTree(atMillis)
    }

    /**
     * Decision 0014: a covered ad ends when another window comes to the front. A late event of the
     * same app from a window Android no longer lists is not that: on a cold start, Android 16 sends
     * the app's starting window after the ad's own (emulator, 2026-12-20). The ad's window is still listed.
     */
    private fun lateWindowEvent(
        packageName: String,
        className: String,
        windowId: Int,
    ): Boolean {
        val ad = adWindow ?: return false
        if (adCover == null || packageName != foregroundPackage || windowId == ad) return false
        if (rules?.adScreen(className) != null) return false
        return platform.windowBounds(windowId) == null && platform.windowBounds(ad) != null
    }

    /**
     * `TYPE_WINDOW_CONTENT_CHANGED`. [structural] is false for text-only changes. Before any window
     * change (right after the service connects) the first app window's change names the front app;
     * [isAppWindow] is asked only then. System UI or the keyboard must never become the front app:
     * every event of the real app would then be ignored (review 2026-12-16).
     */
    fun onContentChanged(
        packageName: String,
        windowId: Int,
        structural: Boolean,
        atMillis: Long = uptime(),
        isAppWindow: () -> Boolean,
    ) {
        if (stopped) return
        if (foregroundPackage == null) {
            onWindowChanged(packageName, "", windowId, isAppWindow(), atMillis)
            return
        }
        // Under system UI the app cannot be checked; it is checked when it is back.
        if (dropped(packageName)) return
        this.windowId = windowId
        if (onScreenChange(structural, atMillis)) metrics.record(ShieldMetric.COVER_FIRST, uptime() - atMillis)
        requestTree(atMillis)
        // A change can move views without a scroll event (a post grows, a video starts).
        if (anchors.isNotEmpty() || posts.isNotEmpty()) requestAnchorRefresh()
    }

    /**
     * `TYPE_VIEW_SCROLLED`. [dx] and [dy] are the content's scroll in pixels, or null when Android
     * did not report them. [container] is the scrolled view's bounds, if known. A list that reports
     * no distance at all, (0, 0), as Facebook's feed does, counts as unknown (item 16): the views
     * the covers follow measure the move.
     */
    fun onScrolled(
        packageName: String,
        dx: Int?,
        dy: Int?,
        container: BoundingBox?,
        atMillis: Long = uptime(),
    ) {
        if (dropped(packageName)) return
        risk?.onEvent(RiskEvent.Scrolled(clock.nowMillis(), packageName))
        scrolls++
        noteScroll(container, atMillis)
        // 2026-12-21: covers with no photo or video view yet get one more look after this scroll settles.
        mediaLooked.retainAll(mediaViews.keys + partViews.keys)
        // Decision 0059: while no person is checked no person cover moves. Sponsored post covers still follow the feed.
        if (checksPeople()) {
            if (dx != null && dy != null && (dx != 0 || dy != 0)) onKnownScroll(dx, dy, container) else onUnknownScroll(container)
        }
        requestAnchorRefresh()
        // Decision 0049: while a Sponsored post is on screen, the tree is read as the feed scrolls.
        if (posts.isNotEmpty() || sponsoredKeys.isNotEmpty()) requestTree(atMillis)
        if (onScreenChange(structural = true, atMillis, motion = true)) metrics.record(ShieldMetric.COVER_FIRST, uptime() - atMillis)
    }

    /** Content moves opposite to the scroll position; boxes in the scrolled view follow it at once. */
    private fun onKnownScroll(
        dx: Int,
        dy: Int,
        container: BoundingBox?,
    ) {
        if (unknownScrollPending && FrameMotion.sameRegion(unknownScrollRegion, container)) {
            // The app reports this move twice: once without a distance (Chrome's WebView), once with.
            val region = container ?: unknownScrollRegion
            if (region != null && measuredScrollers.none { FrameMotion.sameRegion(it, region) } && measuredScrollers.size < MAX_SCROLLERS) {
                measuredScrollers.add(region)
            }
            clearUnknownScroll()
        }
        if (dx == 0 && dy == 0) return
        val shiftX = -dx.toFloat()
        val shiftY = -dy.toFloat()
        // Item 24: two distances in a row give the velocity that moves covers between events.
        predictor.onMeasured(shiftX, shiftY, lastScrollAt)
        moveDirection = MoveDirection.of(shiftX, shiftY)
        for (p in patches) if (inside(p.box, container)) markMoved(p.trackId, MoveSource.DISTANCE)
        patches = patches.map { if (inside(it.box, container)) it.moved(shiftX, shiftY) else it }
        marks = marks.map { if (inside(it.box, container)) it.copy(box = OverlayLayout.shifted(it.box, shiftX, shiftY)) else it }
        motion = motion.then(FrameMotion(shiftX, shiftY, container))
        bands.add(container ?: contentBounds(), shiftX, shiftY)
        render()
    }

    private fun onUnknownScroll(container: BoundingBox?) {
        if (measuredScrollers.any { FrameMotion.sameRegion(it, container) }) return
        unmeasuredRegion = container ?: contentBounds()
        unmeasuredAt = uptime()
        if (!unknownScrollPending) unknownScrollWaits = 0
        unknownScrollRegion =
            when {
                !unknownScrollPending -> container
                unknownScrollRegion == null || container == null -> null
                else -> FrameMotion.union(unknownScrollRegion!!, container)
            }
        unknownScrollPending = true
        if (unknownScrollJob?.isActive != true) {
            unknownScrollJob =
                scope.launch {
                    delay(UNKNOWN_SCROLL_GRACE_MILLIS)
                    resolveUnknownScroll()
                }
        }
    }

    /**
     * The scroll's distance stayed unknown. Views that covers follow usually measure it first
     * (item 16); while they still may, this waits a little more. Else boxes in that view can no
     * longer be placed. They stay, and a veil hides what moved until a check (item 16 fallback):
     * the whole view when covers are in it, else a fixed band at both ends.
     */
    private fun resolveUnknownScroll() {
        if (!unknownScrollPending) return
        val region = unknownScrollRegion
        if (unknownScrollWaits < MAX_SCROLL_WAITS && canMeasure(region)) {
            unknownScrollWaits++
            unknownScrollJob?.cancel()
            unknownScrollJob =
                scope.launch {
                    delay(UNKNOWN_SCROLL_GRACE_MILLIS)
                    resolveUnknownScroll()
                }
            return
        }
        clearUnknownScroll()
        motion = motion.then(FrameMotion.unknown(region))
        heldValid = false
        val view = region ?: contentBounds()
        val covered = patches.any { inside(it.box, view) }
        when {
            // Item 22: veils only in Strict everywhere. Elsewhere the covers grow along the scroll.
            !veilsOn() -> if (covered) uncertainRegion = view
            covered -> scrollVeil = view
            else -> bands.addFixed(view, FIXED_BAND_SHARE)
        }
        render()
    }

    /** True when a view that a cover or the probe follows can still measure a scroll in [region]. */
    private fun canMeasure(region: BoundingBox?): Boolean =
        reading ||
            lookupPending ||
            (probe != null && FrameMotion.sameRegion(probeRegion, region)) ||
            anchors.values.any { inside(it.bounds, region) }

    private fun clearUnknownScroll() {
        unknownScrollPending = false
        unknownScrollRegion = null
        unknownScrollJob?.cancel()
        unknownScrollJob = null
    }

    /** Item 16: forgets every view covers follow, and every veil. Their views belong to the old screen. */
    private fun clearAnchors() {
        anchorJob?.cancel()
        anchorJob = null
        anchorsDirty = false
        lookupPending = false
        anchors.clear()
        unanchored.clear()
        mediaLooked.clear()
        mediaViews.clear()
        mediaViewports.clear()
        partViews.clear()
        moveDirection = null
        trimCounts.clear()
        probe = null
        probeRegion = null
        unmeasuredRegion = null
        bands.clear()
        scrollVeil = null
        predictor.reset()
        scrollRegions.clear()
        movedBy.clear()
        drawnAtCapture.clear()
        mediaAtCapture.clear()
        movedAtCapture.clear()
        uncertainRegion = null
        shiftBroken = true
        reading = false
    }

    /**
     * Items 16, 24: asks the frame loop to read the views covers follow. One loop serves a whole
     * burst of events: no work and no coroutine per event.
     */
    private fun requestAnchorRefresh() {
        if (anchors.isEmpty() && unmeasuredRegion == null && patches.isEmpty() && posts.isEmpty()) return
        anchorsDirty = true
        startAnchorLoop()
    }

    private fun startAnchorLoop() {
        if (anchorJob?.isActive == true) return
        anchorJob = scope.launch { runAnchors() }
    }

    /**
     * Item 24, layer 2: while a list scrolls (an event in the last [SCROLL_ACTIVE_MILLIS]), once per
     * display frame, up to 60 a second: reads the views covers follow and moves the covers, and
     * draws the covers the prediction moves (layer 3). Drops to 30 a second when reads are slow. It
     * stops when the scroll has stopped and nothing is left to read or move.
     */
    private suspend fun runAnchors() {
        val loopStart = uptime()
        try {
            while (anchorsDirty || lookupPending || scrolling() || predicting()) {
                frames.awaitFrame()
                val now = uptime()
                if (now - lastAnchorRefreshAt < roundInterval()) continue
                if (!running || systemUiInFront) return
                lastAnchorRefreshAt = now
                // The tree walk for new covers is rare and slow; it is not a frame update's cost.
                val walked = lookupPending
                if (lookupPending) {
                    lookupPending = false
                    findAnchors()
                }
                val start = System.nanoTime()
                // A scroll with no distance is measured each frame. With a known distance the events
                // move the covers; views then only say they are still there, at most every ANCHOR_INTERVAL_MILLIS.
                val measuring = measuring() != null
                if (measuring || (anchorsDirty && now - lastPresenceAt >= ANCHOR_INTERVAL_MILLIS)) {
                    if (!measuring) lastPresenceAt = now
                    anchorsDirty = false
                    refreshAnchors()
                }
                // Decision 0049: each round reads the views of the Sponsored posts too.
                if (posts.isNotEmpty()) refreshPosts()
                if (predicting() || uncertainRegion != null) render()
                if (!walked) {
                    val micros = (System.nanoTime() - start) / NANOS_PER_MICRO
                    roundMicros = if (roundMicros == 0L) micros else (roundMicros * 3 + micros) / 4
                    motionStats.onRound(micros)
                }
            }
            // 2026-12-21: the motion is over, so a clipped cover loses the margin it kept while moving.
            if (running && !systemUiInFront && patches.any { it.media != null }) render()
        } finally {
            motionStats.onLoop(uptime() - loopStart)
        }
    }

    /** Item 24: a scroll event came within [SCROLL_ACTIVE_MILLIS]. */
    private fun scrolling(): Boolean = uptime() - lastScrollAt <= SCROLL_ACTIVE_MILLIS

    /** Item 24: the prediction still moves covers, so each frame draws them again. */
    private fun predicting(): Boolean = predict() && patches.isNotEmpty() && predictor.moving(uptime())

    /** Item 24: one frame at 60 Hz, or two when view reads cost more than half a frame. */
    private fun roundInterval(): Long = if (roundMicros > SLOW_ROUND_MICROS) MIN_ROUND_MILLIS_SLOW else MIN_ROUND_MILLIS

    /** Item 16: the view whose scroll with no distance the views measure now, or null. */
    private fun measuring(): BoundingBox? = unmeasuredRegion?.takeIf { uptime() - unmeasuredAt <= MEASURE_WINDOW_MILLIS }

    /** Item 24: a scroll event in [container] at [atMillis]: it keeps the frame loop and the prediction going. */
    private fun noteScroll(
        container: BoundingBox?,
        atMillis: Long,
    ) {
        val region = container ?: contentBounds()
        if (atMillis - lastScrollAt > ScrollPredictor.QUIET_MILLIS) {
            scrollStartAt = atMillis
            moveDirection = null
        }
        lastScrollAt = maxOf(lastScrollAt, atMillis)
        if (scrollRegions.none { FrameMotion.sameRegion(it, region) && it.iou(region) >= SAME_SCROLLER_IOU }) {
            if (scrollRegions.size == MAX_SCROLLERS) scrollRegions.removeAt(0)
            scrollRegions.add(region)
        }
        predictor.onScrollEvent(region, atMillis)
    }

    /** Item 24: records what moved a cover since the last check. */
    private fun markMoved(
        trackId: Int,
        source: MoveSource,
    ) {
        movedBy[trackId] = (movedBy[trackId] ?: 0) or (1 shl source.ordinal)
    }

    /**
     * Items 16, 24: looks for the views of hidden people that follow none yet. One bounded walk for all.
     * Decision 0039, amended 2026-12-21: on a still screen the same walk finds the photo or video
     * view of each cover not looked up yet, and the views covers are clipped to are read again.
     */
    private suspend fun findAnchors() {
        val window = windowId ?: return
        val wanted = patches.filter { it.trackId !in anchors && it.trackId !in unanchored }.take(MAX_ANCHORS - anchors.size)
        val still = stillSinceCheck()
        val mediaWanted = if (still) patches.filter { it.trackId !in mediaLooked }.take(MAX_ANCHORS) else emptyList()
        val mediaReread = if (still) mediaViews.entries.map { it.key to it.value } else emptyList()
        // Rule 1: each picture of a split cover, with the list or window that cuts it.
        val partReread =
            if (still) {
                partViews.entries.flatMap { (id, views) ->
                    views.map { Triple(id, it.first, it.second) }
                }
            } else {
                emptyList()
            }
        val reread = mediaReread + partReread.map { it.first to it.second }
        val walk = (wanted + mediaWanted).distinctBy { it.trackId }
        if (walk.isEmpty() && reread.isEmpty()) return
        val startEpoch = epoch
        val scrollers = scrollRegions.toList()
        reading = true
        val (lookups, rereadBounds) =
            try {
                withContext(anchorDispatcher) {
                    val found =
                        if (walk.isEmpty()) {
                            emptyList()
                        } else {
                            platform.findAnchors(
                                window,
                                walk.map { it.box },
                                scrollers,
                                walk.map { it.face },
                            )
                        }
                    found to reread.map { platform.anchorBounds(it.second) }
                }
            } finally {
                reading = false
            }
        if (epoch != startEpoch || !running) return
        // The walk can start after a check and end in a scroll: then its bounds may not match the covers.
        if (still && stillSinceCheck()) {
            val hits = HashMap<Int, AnchorHit?>()
            val partHits = HashMap<Int, List<Pair<AnchorHit, BoundingBox>>>()
            for ((i, patch) in walk.withIndex()) {
                if (mediaWanted.none { it.trackId == patch.trackId }) continue
                val lookup = lookups.getOrNull(i)
                hits[patch.trackId] = lookup?.media?.takeIf { lookup.mediaViewport != null }
                lookup?.mediaViewport?.let { mediaViewports[patch.trackId] = it }
                if (lookup != null && lookup.parts.size >= 2 && lookup.parts.size == lookup.partViewports.size) {
                    partHits[patch.trackId] = lookup.parts.zip(lookup.partViewports)
                }
            }
            val now = HashMap<Int, BoundingBox?>()
            for ((i, entry) in mediaReread.withIndex()) {
                val viewport = mediaViewports[entry.first]
                now[entry.first] = viewport?.let { v -> rereadBounds.getOrNull(i)?.let { PersonClip.uncut(it, v) } }
            }
            val partsNow = HashMap<Int, ArrayList<BoundingBox?>>()
            for ((j, entry) in partReread.withIndex()) {
                val bounds = rereadBounds.getOrNull(mediaReread.size + j)
                partsNow.getOrPut(entry.first) { ArrayList() }.add(bounds?.let { PersonClip.uncut(it, entry.third) })
            }
            clipToMedia(hits, now)
            splitToParts(mediaWanted.mapTo(HashSet()) { it.trackId }, partHits, partsNow)
        }
        for ((i, patch) in wanted.withIndex()) {
            if (patches.none { it.trackId == patch.trackId }) continue
            val lookup = lookups.getOrNull(i)
            val hit = lookup?.hit
            if (hit != null) {
                anchors[patch.trackId] = Anchored(hit.anchor, hit.bounds)
                motionStats.onAnchorFound()
                continue
            }
            // Item 24: why no view was found, for the debug log. Not looked for again in this window.
            unanchored.add(patch.trackId)
            val miss = lookup?.miss ?: AnchorMiss.NO_TREE
            motionStats.onAnchorMiss(miss)
            val note = "#${patch.trackId} ${miss.name}${lookup?.detail?.takeIf { it.isNotEmpty() }?.let { " ($it)" }.orEmpty()}"
            if (missNotes.size < MAX_MISS_NOTES) missNotes.add(note)
            trace { "anchor miss $note" }
        }
    }

    /**
     * Decision 0039, amended 2026-12-21: each cover in [hits] gets the photo or video view found for
     * it, and each cover in [now] the bounds its view has now (null: gone). A view must still hold
     * the person's box and face ([PersonClip.holds]). A view that is gone or no longer holds them
     * leaves the cover as it is, and is looked for again after the next still check.
     */
    private fun clipToMedia(
        hits: Map<Int, AnchorHit?>,
        now: Map<Int, BoundingBox?>,
    ) {
        var changed = false
        patches =
            patches.map { patch ->
                val id = patch.trackId
                if (id in hits) mediaLooked.add(id)
                val hit = hits[id]
                if (id in hits && hit == null) trace { "media #$id none" }
                when {
                    hit != null && PersonClip.holds(hit.bounds, patch.box, patch.face) -> {
                        mediaViews[id] = hit.anchor
                        if (patch.media != hit.bounds) changed = true
                        trace { "media #$id ${hit.bounds}" }
                        patch.copy(media = hit.bounds)
                    }
                    id in now && id !in hits -> {
                        val bounds = now[id]
                        if (bounds != null && PersonClip.holds(bounds, patch.box, patch.face)) {
                            if (patch.media != bounds) changed = true
                            patch.copy(media = bounds)
                        } else {
                            mediaViews.remove(id)
                            mediaViewports.remove(id)
                            mediaLooked.remove(id)
                            if (patch.media != null) changed = true
                            patch.copy(media = null)
                        }
                    }
                    else -> patch
                }
            }
        if (changed) render()
    }

    /**
     * Rule 1 (2026-12-21 tuning): each cover [looked] up gets the pictures [found] for it to split
     * into, or none. Each split cover in [now] gets the bounds its pictures have now (null: gone).
     * A split stays only while every picture is there and [PersonClip.parts] still keeps them all.
     * Else the cover is whole again, and looked up again after the next still check.
     */
    private fun splitToParts(
        looked: Set<Int>,
        found: Map<Int, List<Pair<AnchorHit, BoundingBox>>>,
        now: Map<Int, List<BoundingBox?>>,
    ) {
        var changed = false
        patches =
            patches.map { patch ->
                val id = patch.trackId
                val hits = found[id]
                val bounds: List<BoundingBox>? =
                    when {
                        hits != null -> hits.map { it.first.bounds }
                        id in looked -> null
                        id in now -> now.getValue(id).takeIf { b -> b.all { it != null } }?.map { it!! }
                        else -> return@map patch
                    }
                val kept = bounds?.takeIf { PersonClip.parts(patch.box, it, patch.face).size == it.size }
                if (kept == null) {
                    if (partViews.remove(id) != null && id !in looked) mediaLooked.remove(id)
                    if (patch.parts.isNotEmpty()) changed = true
                    return@map patch.copy(parts = emptyList())
                }
                if (hits != null) {
                    partViews[id] = hits.map { it.first.anchor to it.second }
                    trace { "split #$id ${kept.size}" }
                }
                if (patch.parts != kept) changed = true
                patch.copy(parts = kept)
            }
        if (changed) render()
    }

    /**
     * 2026-12-21: the last check's screenshot and a tree read now show the same content. No scroll
     * event came since that capture, nor in the [CLIP_STILL_MILLIS] before it: a fling moves on for
     * a while after its last event, and some apps report bounds late.
     */
    private fun stillSinceCheck(): Boolean =
        scrolls == scrollsAtAnalysis && checkedCaptureAt - lastScrollAt >= CLIP_STILL_MILLIS && !predictor.moving(uptime())

    /**
     * Items 16, 24: reads the views' bounds again, at most [MAX_ANCHOR_READS] per frame, the rest in turn.
     * While a scroll with no distance is being measured, each cover moves with its own view. Else
     * the event distances move the covers, and a view only says whether it is still there. A cover
     * whose view is not read this round, and a cover with no view, moves with the other views of the
     * same scrolled list. A cover whose view is gone, scrolled off or reused stays and moves like a
     * cover with no view until a check, which is asked for (item 24: lean toward hiding). A scroll
     * with no distance becomes a measured one, so the tracker and the entering-strip veil get it
     * too. Returns true when it read views.
     */
    private suspend fun refreshAnchors(): Boolean {
        val measuring = measuring()
        val ids = anchors.keys.toIntArray()
        val count = minOf(ids.size, MAX_ANCHOR_READS)
        val picked = IntArray(count) { ids[(refreshCursor + it) % ids.size] }
        if (ids.isNotEmpty()) refreshCursor = (refreshCursor + count) % ids.size
        val readAnchors = picked.map { anchors.getValue(it).anchor }
        val needProbe = measuring != null && anchors.values.none { inside(it.bounds, measuring) }
        val probeNow = probe?.takeIf { needProbe && FrameMotion.sameRegion(probeRegion, measuring) }
        // Item 24: a list with no child to probe is not asked again each frame.
        val lookProbe = needProbe && probeNow == null && uptime() - probeMissAt >= PROBE_RETRY_MILLIS
        if (readAnchors.isEmpty() && probeNow == null && !lookProbe) return false
        val startEpoch = epoch
        var newProbe: AnchorHit? = null
        reading = true
        val read =
            try {
                withContext(anchorDispatcher) {
                    val bounds = readAnchors.map(platform::anchorBounds)
                    if (lookProbe) newProbe = platform.scrollProbe(measuring!!)
                    bounds to probeNow?.let { platform.anchorBounds(it.anchor) }
                }
            } finally {
                reading = false
            }
        if (epoch != startEpoch || !running) return true
        val (bounds, probeBounds) = read
        val maxJump = platform.screenBounds.height * MAX_JUMP_SHARE
        val xs = FloatArray(count + 1)
        val ys = FloatArray(count + 1)
        var measured = 0
        val moved = HashSet<Int>()
        val gone = HashSet<Int>()
        for (i in picked.indices) {
            val id = picked[i]
            val anchored = anchors[id] ?: continue
            val now = bounds[i]
            if (measuring == null && now != null && now.area > 0f) {
                // Known distances move the covers; the view only says whether it is still there.
                anchored.resync(now)
                continue
            }
            if (now == null || now.area <= 0f || !anchored.follow(now, maxJump)) {
                anchors.remove(id)
                gone.add(id)
                unanchored.add(id)
                continue
            }
            moved.add(id)
            if (measuring != null && inside(anchored.bounds, measuring)) {
                xs[measured] = anchored.dx
                ys[measured] = anchored.dy
                measured++
            }
        }
        if (probeNow != null) {
            if (probeBounds != null && probeBounds.area > 0f && probeNow.follow(probeBounds, maxJump)) {
                xs[measured] = probeNow.dx
                ys[measured] = probeNow.dy
                measured++
            } else {
                probe = null
            }
        }
        newProbe?.let {
            probe = Anchored(it.anchor, it.bounds)
            probeRegion = measuring
        }
        if (lookProbe && newProbe == null) probeMissAt = uptime()
        val listDx = if (measured > 0) AnchorRules.median(xs, measured) else 0f
        val listDy = if (measured > 0) AnchorRules.median(ys, measured) else 0f
        val following = measured > 0 && (listDx != 0f || listDy != 0f)
        var changed = false
        var movedCovers = 0
        val next =
            patches.mapNotNull { patch ->
                val anchored = anchors[patch.trackId]
                when {
                    patch.trackId in moved && anchored != null && (anchored.dx != 0f || anchored.dy != 0f) -> {
                        movedCovers++
                        markMoved(patch.trackId, MoveSource.ANCHOR)
                        patch.moved(anchored.dx, anchored.dy)
                    }
                    patch.trackId !in moved && following && inside(patch.box, measuring) -> {
                        anchored?.shift(listDx, listDy)
                        markMoved(patch.trackId, MoveSource.ANCHOR)
                        patch.moved(listDx, listDy)
                    }
                    else -> patch
                }
            }
        if (movedCovers > 0 || following) changed = true
        if (measured > 0 && measuring != null) {
            // The scroll is measured now: no unknown move, no fallback veil for it, no prediction on top.
            if (unknownScrollPending && FrameMotion.sameRegion(unknownScrollRegion, measuring)) clearUnknownScroll()
            predictor.onAnchored(uptime())
            if (following) {
                moveDirection = MoveDirection.of(listDx, listDy)
                motion = motion.then(FrameMotion(listDx, listDy, measuring))
                bands.add(measuring, listDx, listDy)
                anchorMovesSinceCapture = true
            }
        }
        motionStats.onAnchorRound(movedCovers, gone.size)
        if (gone.isNotEmpty()) requestCapture()
        if (changed) {
            patches = next
            render()
        }
        return true
    }

    /**
     * Decision 0049: reads the views of the Sponsored posts, at most [MAX_POST_READS], and moves
     * their covers with them. A post that left the list loses its cover in the same round, also when
     * its view left from the list's edge. A covered post whose view is lost inside the list keeps its
     * cover where it is until the tree read it asks for; a shown one is forgotten.
     */
    private suspend fun refreshPosts() {
        val picked = posts.filter { !it.lost }.take(MAX_POST_READS)
        if (picked.isEmpty()) return
        val startEpoch = epoch
        val bounds = withContext(anchorDispatcher) { picked.map { platform.anchorBounds(it.view.anchor) } }
        if (epoch != startEpoch || !running) return
        val maxJump = platform.screenBounds.height * MAX_JUMP_SHARE
        var changed = false
        var unsure = false
        for ((i, post) in picked.withIndex()) {
            if (post !in posts) continue
            val before = post.box
            when (post.follow(bounds[i], maxJump)) {
                PostMove.FOLLOWED -> if (post.box != before) changed = true
                PostMove.LOST -> {
                    unsure = true
                    // Decision 0059: with the switch off a shown post keeps its frame until the tree read.
                    if (!post.covered && peopleOn) posts.remove(post)
                    changed = true
                }
                PostMove.GONE -> {
                    // A tree read confirms it: a post still partly on screen is found again.
                    unsure = true
                    posts.remove(post)
                    changed = true
                }
            }
        }
        if (unsure) requestTree(uptime())
        if (changed) render()
    }

    /** Replaces the patches. The developer marks go with them unless [newMarks] are given. */
    private fun setPatches(
        new: List<Patch>,
        newMarks: List<DetectionMark> = emptyList(),
    ) {
        patches = new
        marks = newMarks
        patchesVersion++
    }

    /**
     * A DNS ad-domain lookup (decision 0009). A hint only (item 15c): no shroud. The shield checks
     * the screen now, and changes during the hint skip the debounce. An ad screen it names, or a
     * person a check finds, is covered as usual.
     */
    fun onAdHint(domain: String) {
        if (!running) return
        risk?.onEvent(RiskEvent.DnsAdDomain(clock.nowMillis(), domain))
        if (analyzer != null && !systemUiInFront && checksWanted()) {
            generation++
            scheduler.onScreenChanged(urgent = true)
        }
    }

    fun stop() {
        stopped = true
        report.frontApp = null
        seedJob?.cancel()
        scheduler.stop()
        treeScheduler.stop()
        redrawJob?.cancel()
        coverDeadlineJob?.cancel()
        glyphRecheckJob?.cancel()
        cancelPatchTimers()
        clearUnknownScroll()
        clearAnchors()
        forgetPosts()
        stopPeeks()
        adCover = null
        setPatches(emptyList())
        dropBackdrop()
        show(OverlayScene.EMPTY)
        publishState()
    }

    /** Decision 0061: no blurred picture of the screen stays in memory while the shield is off or paused. */
    private fun dropBackdrop() {
        backdrop = null
        backdropPosts = emptyMap()
    }

    private fun isAllowlisted(packageName: String?): Boolean =
        packageName != null && (packageName == ownPackage || packageName in settings?.shieldAllowlist.orEmpty())

    /**
     * Decisions 0047, 0059: why no screenshot is wanted now, or null when one is. With Hide people
     * while scrolling off, nothing is captured outside a special case.
     */
    private fun offReason(): SkipReason? = if (checksPeople()) null else SkipReason.PEOPLE_OFF

    private fun checksWanted(): Boolean = offReason() == null

    private fun requestCapture(urgent: Boolean = false) {
        if (running && analyzer != null && checksWanted()) {
            generation++
            scheduler.onScreenChanged(urgent = urgent)
        }
    }

    /** A change to check. [motion] marks a scroll. Returns true when it raised a cover-first shroud. */
    private fun onScreenChange(
        structural: Boolean,
        atMillis: Long,
        motion: Boolean = false,
    ): Boolean {
        // Decision 0060: a covered ad on Android 11 to 13 is captured only by its peeks.
        if (peekWaits()) {
            logSkip(foregroundPackage, SkipReason.AD_COVERED)
            if (peekDue()) requestCapture(urgent = true)
            return false
        }
        generation++
        if (uncheckedSince == null) uncheckedSince = atMillis
        scheduleStaleCheck()
        var raised = false
        // A shown ad is not covered first on each change: fast checks cover it again (item 15, option B).
        if (structural && adCover == null && !coverLapsed) {
            // Cover first, then check (decision 0009): the shroud goes up on the event, before any
            // capture. Also while models load or are missing: fail closed (decision 0036).
            if (!coverFirst && coverFirstDue()) {
                coverFirst = true
                coverFirstReason = risk?.assess(clock.nowMillis())?.reason
                coverFirstAfter = capturesStarted
                if (coverFirstReason == RiskReason.SPONSORED_POST) noteWindow("covered") { sponsoredKeys.filter { it !in checkedPosts } }
                raised = true
            }
            // Decision 0049: posts on screen that no check saw are covered first too, at their own frames.
            // A checked post is not covered again. Only with the switch off is it in the list (decision 0059).
            for (post in posts) {
                if (!post.covered && post.key?.let { it in checkedPosts } != true) {
                    post.cover(capturesStarted)
                    raised = true
                }
            }
            if (raised) coverRaised()
        }
        if (shroudUp()) changesUnderShroud = true
        val off = offReason()
        if (off != null) {
            logSkip(foregroundPackage, off)
        } else if (analyzer != null) {
            scheduler.onScreenChanged(settle = motion, urgent = risk?.adHintActive(clock.nowMillis()) == true)
        }
        return raised
    }

    /**
     * After a change, boxes are only right until something moves. If no capture starts within
     * [STALE_MILLIS] of the oldest unchecked change (captures fail or are refused), they go
     * (decision 0039). The cover-first shroud has its own, longer rule (decision 0036).
     */
    private fun scheduleStaleCheck() {
        if (staleJob?.isActive == true || patches.isEmpty()) return
        staleJob =
            scope.launch {
                while (true) {
                    val since = uncheckedSince ?: return@launch
                    val wait = since + STALE_MILLIS - uptime()
                    if (wait > 0) {
                        delay(wait)
                        continue
                    }
                    if (patches.isNotEmpty()) {
                        warn("boxes dropped: no check for ${uptime() - since} ms after a change", null)
                        setPatches(emptyList())
                        heldFrames = emptyMap()
                        clearAnchors()
                        render()
                    }
                    return@launch
                }
            }
    }

    /**
     * A person the detector missed keeps their cover for one frame, unconfirmed. Ask for a frame to
     * confirm it. If none comes in [UNCONFIRMED_MILLIS], the cover goes (decision 0039).
     */
    private fun scheduleUnconfirmedExpiry(analysis: FrameAnalysis) {
        unconfirmedJob?.cancel()
        val ids = analysis.hidden.filterNot { it.confirmed }.mapTo(HashSet()) { it.trackId }
        if (ids.isEmpty()) return
        requestCapture()
        val version = patchesVersion
        unconfirmedJob =
            scope.launch {
                delay(UNCONFIRMED_MILLIS)
                if (patchesVersion != version) return@launch
                setPatches(patches.filterNot { it.trackId in ids })
                render()
            }
    }

    private fun cancelPatchTimers() {
        unconfirmedJob?.cancel()
        staleJob?.cancel()
    }

    /** True while an ad cover hides the window. */
    private fun adCovering(): Boolean {
        val state = adCover?.state ?: return false
        return state != CoverState.Revealed && state != CoverState.Ended
    }

    /** True while a shroud hides the window; computed without asking Android for bounds. */
    private fun shroudUp(): Boolean = coverFirst || protectedScreen || adCovering()

    /** Decision 0049: a Sponsored post is covered until a check. */
    private fun postsCovering(): Boolean = posts.any { it.covered }

    /** Cover-first is up: on the window, or on a Sponsored post. */
    private fun coverFirstUp(): Boolean = coverFirst || postsCovering()

    /** Cover-first went up on the window or on a post: draw it, and start its unchecked timer (decision 0036). */
    private fun coverRaised() {
        coverFirstSince = clock.nowMillis()
        render()
        scheduleCoverDeadline()
    }

    /**
     * A cover-first shroud that no check confirms lasts at most the user's close-button delay
     * (decisions 0014, 0036). Then it drops, so a failing camera or model never traps the user.
     */
    private fun scheduleCoverDeadline() {
        coverDeadlineJob?.cancel()
        if (!coverFirstUp()) return
        val wait = coverFirstSince + failClosedMillis() - clock.nowMillis()
        coverDeadlineJob =
            scope.launch {
                delay(wait.coerceAtLeast(0))
                if (!coverFirstUp()) return@launch
                warn("cover-first shroud lifted unchecked after ${failClosedMillis()} ms", null)
                coverFirst = false
                // Not checked: once checks work, a structural change covers these posts again.
                for (post in posts) post.reveal()
                posts.removeAll { it.lost }
                coverLapsed = true
                render()
            }
    }

    /**
     * Decision 0049: the check of capture [captureNo] saw every Sponsored post that a tree read found
     * before that capture started. Those posts are checked: they are not covered again while they
     * stay on screen.
     */
    private fun markChecked(captureNo: Long) {
        val each = pendingPosts.entries.iterator()
        while (each.hasNext()) {
            val (key, foundAt) = each.next()
            if (foundAt < captureNo) {
                checkedPosts[key] = ON_SCREEN
                each.remove()
            }
        }
    }

    /**
     * Decision 0049: the check of capture [captureNo] reveals each post covered before that capture
     * started, also while the feed scrolls. A post with a key is checked, and goes from the list. One
     * with no key stays, to be covered again on a structural change. People in a post keep their covers.
     */
    private fun revealPosts(captureNo: Long) {
        val each = posts.iterator()
        while (each.hasNext()) {
            val post = each.next()
            val key = post.key
            val seen = if (key != null) key in checkedPosts else captureNo > post.coveredAfter
            if (!seen) continue
            if (post.covered) notePost(key, "revealed")
            post.reveal()
            // Decision 0059: with the switch off a shown post stays, so its frame says where people are checked.
            if (peopleOn && (key != null || post.lost)) each.remove()
        }
    }

    /**
     * Decision 0049: the window is covered for Sponsored labels only, and the check of a capture that
     * started after it rose saw every post on screen. It need not wait for the feed to stop.
     */
    private fun sponsoredCoverSeen(captureNo: Long): Boolean {
        if (!coverFirst || coverFirstReason != RiskReason.SPONSORED_POST || captureNo <= coverFirstAfter) return false
        val now = risk?.assess(clock.nowMillis()) ?: return false
        if (now.level == RiskLevel.HIGH && now.reason != RiskReason.SPONSORED_POST) return false
        return sponsoredKeys.all { it != null && it in checkedPosts }
    }

    /** Decision 0049: forgets every Sponsored post: the covers, and which posts a check saw. */
    private fun forgetPosts() {
        posts.clear()
        checkedPosts.clear()
        pendingPosts.clear()
        sponsoredKeys = emptyList()
    }

    private fun failClosedMillis(): Long = (settings?.closeButtonDelay ?: CloseButtonDelay.THIRTY).seconds * 1_000L

    private fun riskIsHigh(): Boolean = risk?.assess(clock.nowMillis())?.level == RiskLevel.HIGH

    /**
     * Risk is HIGH, so a structural change covers the window first. Decision 0049: Sponsored labels
     * alone do so only while a post on screen is unchecked, or has no key.
     */
    private fun coverFirstDue(): Boolean {
        val now = risk?.assess(clock.nowMillis()) ?: return false
        if (now.level != RiskLevel.HIGH) return false
        if (now.reason != RiskReason.SPONSORED_POST) return true
        return sponsoredKeys.isEmpty() || sponsoredKeys.any { it == null || it !in checkedPosts }
    }

    /** Why a full-screen ad is not covered: the user's switch, or a build that may not cover ads (0011). */
    private fun adCoverOffReason(): SkipReason = if (adCoverAllowed) SkipReason.AD_COVER_OFF else SkipReason.AD_COVER_NOT_ALLOWED

    private fun updateAdCover() {
        val screen = risk?.currentAdScreen
        // No analyzer: the ad stays covered until the close-button delay uncovers its edges (0014, 0036).
        // Strict everywhere is HIGH with the ad cover off too: it covers each change instead (decision 0047).
        if (screen != null && running && adsOn && riskIsHigh()) {
            if (adCover == null || screen != adScreen) {
                val s = settings!!
                val keep = s.adWithNobody == AdWithNobody.KEEP_COVERED
                val ad =
                    AdCoverController(
                        clock,
                        s.closeButtonDelay,
                        screen.rewarded,
                        keepCovered = keep,
                        // Decision 0060: one peek decides on Android 11 to 13.
                        settleChecks = if (adPeek) 1 else AdCoverController.SETTLE_CHECKS,
                    )
                adCover = ad
                // Decision 0049: the ad covers the app area; the posts are found again when it ends.
                posts.clear()
                peekNote = null
                adScreen = screen
                adWindow = windowId
                resetCloseButtons()
                coverFirst = false
                if (adPeek) startPeeks(ad, keep)
            }
        } else if (adCover != null) {
            adCover?.onAdEnded()
            adCover = null
            adScreen = null
            adWindow = null
            resetCloseButtons()
            stopPeeks()
        }
    }

    /**
     * Decision 0060: a full-screen ad was covered on Android 11 to 13. The old screen's covers go:
     * the peek checks the ad afresh. With [keepCovered] no peek comes.
     */
    private fun startPeeks(
        ad: AdCoverController,
        keepCovered: Boolean,
    ) {
        peekPlan = AdPeekPlan(ad.openedAtMillis, keepCovered)
        peekSawCover = false
        setPatches(emptyList())
        heldFrames = emptyMap()
        schedulePeek()
    }

    private fun stopPeeks() {
        peekPlan = null
        peekJob?.cancel()
        peekJob = null
        peeking = false
    }

    /** Decision 0060: asks for a capture when the next peek is due. The capture scheduler keeps Android's rate limit. */
    private fun schedulePeek() {
        peekJob?.cancel()
        val at = peekPlan?.nextPeekAtMillis ?: return
        val ad = adCover
        peekJob =
            scope.launch {
                delay((at - clock.nowMillis()).coerceAtLeast(0))
                if (adCover === ad) requestCapture(urgent = true)
            }
    }

    /**
     * Decision 0060: a capture that started before the ad's cover rose found someone to hide. Android
     * 14 would flag the ad on it too. The ad stays covered, and no peek comes.
     */
    private fun keepAdCovered(ad: AdCoverController) {
        if (ad.isFlagged) return
        ad.onChecked(CheckResult.FLAGGED)
        peekPlan?.keepCovered()
        peekJob?.cancel()
        val line = "ad peek skipped: a capture from before the cover found someone to hide, keep covered"
        info(line)
        note(line)
    }

    /** Decision 0060: a covered ad on Android 11 to 13. A display screenshot would show the cover, so only peeks capture. */
    private fun peekWaits(): Boolean = adPeek && adCovering()

    /** Decision 0060: a peek at the covered ad is due now. */
    private fun peekDue(): Boolean = peekWaits() && peekPlan?.due(clock.nowMillis()) == true

    /** Decision 0060: Ghadd's ad cover shows in [frame]: the peek failed. */
    private fun coverInFrame(frame: PixelFrame): Boolean {
        val shroud = currentShroud(platform.appArea) ?: return false
        return CoverInFrame.shows(frame, shroud.bounds, shroud.cutouts)
    }

    /**
     * Decision 0060: a peek ended with [finding]. The plan says what follows: keep the ad covered to
     * its end, uncover it, or peek once more. One `GhaddShield` line per peek; the debug report keeps it too.
     */
    private fun onPeekDone(
        finding: PeekFinding,
        shot: PeekShot,
        people: Int?,
        blank: Boolean = false,
    ) {
        val ad = adCover ?: return
        val plan = peekPlan ?: return
        if (shot.coverInFrame) peekSawCover = true
        val attempt = plan.peeks + 1
        val verdict = plan.onPeek(finding, clock.nowMillis())
        when (verdict) {
            PeekVerdict.KEEP_COVERED -> ad.onChecked(CheckResult.FLAGGED)
            PeekVerdict.UNCOVER -> ad.onChecked(CheckResult.SAFE)
            PeekVerdict.PEEK_AGAIN -> schedulePeek()
        }
        val log =
            PeekLog(
                attempt,
                shot.uncoveredMillis,
                shot.screenshotMillis,
                shot.coverInFrame,
                shot.result.name,
                people,
                blank,
                finding,
                verdict,
                shot.restoredEarly,
            )
        lastPeek = log
        report.peeks.add(log, uptime())
        val line = log.line()
        info(line)
        note(line)
        trace {
            "ad peek frames: hidden at ${shot.hiddenAtNanos} ns, restored at ${shot.restoredAtNanos} ns, " +
                "restored ${if (shot.restoredEarly) "at the request" else "at the answer"}"
        }
        render()
        // The ad shows now: check it as often as Android allows, as on Android 14 (items 15, 23).
        if (verdict == PeekVerdict.UNCOVER) requestCapture(urgent = true)
    }

    private fun resetCloseButtons() {
        treeCloseButton = null
        treeNote = "not read"
        glyphCloseButton = null
        glyphMisses = 0
        glyphRecheckJob?.cancel()
    }

    private suspend fun captureAndAnalyze(): CaptureOutcome {
        val analyzer = analyzer ?: return CaptureOutcome.DONE
        // Android 11 to 13 would capture system UI itself. The app is checked when it is back.
        if (!running || systemUiInFront) return CaptureOutcome.DONE
        val off = offReason()
        if (off != null) {
            logSkip(foregroundPackage, off)
            return CaptureOutcome.DONE
        }
        // Decision 0060: under a covered ad on Android 11 to 13 only a due peek captures.
        val peek = peekDue()
        if (!peek && peekWaits()) {
            logSkip(foregroundPackage, SkipReason.AD_COVERED)
            return CaptureOutcome.DONE
        }
        val special = if (peopleOn) null else specialCase()
        special?.let(::noteSpecial)
        stall.onCaptureStarted()
        val startGeneration = generation
        val startEpoch = epoch
        resolveUnknownScroll()
        // What entered the scrolled view so far is in this frame (item 16).
        bands.onCaptureStarted()
        scrollsAtCapture = scrolls
        val frameMotion = motion
        motion = FrameMotion.NONE
        val since = uncheckedSince
        val underShroud = changesUnderShroud
        uncheckedSince = null
        changesUnderShroud = false
        val captureStart = uptime()
        val captureNo = ++capturesStarted
        noteCapture()
        val window = if (apiLevel >= MIN_WINDOW_CAPTURE_API) windowId else null
        val shroudAtCapture = shroudReason()
        val region = peopleRegion(special)
        val risky = riskyMoments()
        // Decision 0061: what our overlay shows now, in case the frame shows it (Android 11 to 13).
        val drawnAtStart = drawnCovers()
        val postsAtStart = posts.associateWith { it.box }
        val shot = if (peek) AdPeekSequence.run(peekSteps, frame, restoreEarly = !peekSawCover, ::coverInFrame) else null
        val result = shot?.result ?: platform.capture(window, allowFullScreen = shroudAtCapture == null, frame)
        if (!running || epoch != startEpoch) return CaptureOutcome.DONE
        if (shot != null && !shot.usable) {
            // Decision 0060: no frame to check. The plan peeks once more, or keeps the ad covered.
            motion = frameMotion.then(motion)
            onPeekDone(PeekFinding.FAILED, shot, people = null)
            return CaptureOutcome.DONE
        }
        if (result != CaptureResult.CAPTURED) {
            // No frame: the next one is compared with the last analyzed frame.
            motion = frameMotion.then(motion)
        }
        if (since != null && (result == CaptureResult.RATE_LIMITED || result == CaptureResult.FAILED)) {
            // Not checked: those changes wait for the next capture, measured from the oldest.
            uncheckedSince = minOf(since, uncheckedSince ?: since)
            changesUnderShroud = underShroud
            scheduleStaleCheck()
        }
        when (result) {
            CaptureResult.RATE_LIMITED -> return CaptureOutcome.RETRY
            CaptureResult.PROTECTED -> {
                onProtectedScreen()
                return CaptureOutcome.DONE
            }
            CaptureResult.FAILED -> return onCaptureFailed()
            CaptureResult.CAPTURED -> Unit
        }
        if (protectedScreen) protectedScreen = false
        val settings = settings ?: return CaptureOutcome.DONE
        // Tracks from before a large or unknown move are not held as if still on screen.
        if (!frameMotion.placeable(contentBounds())) heldValid = false
        val recorder = debug?.takeIf { it.recording }
        val blurSpec = BlurSpec.of(settings.blurStrength, platform.density)
        val request =
            AnalysisRequest(
                target = settings.genderTarget,
                hideAllPeople = settings.hideAllPeople,
                style = HideStyle.of(settings.coverLookEffective),
                epoch = epoch,
                held = heldBoxes(),
                // Item 27: every capture under the ad cover is searched, also after the tree found a button (log).
                findCloseGlyph = adCovering(),
                motion = frameMotion,
                hideThreshold = settings.hideThreshold,
                marks = settings.showDetections,
                record = recorder != null,
                shiftRegion = shiftRegion(frameMotion),
                density = platform.density,
                region = region,
                safetyCheckFirst = settings.safetyCheckFirstEffective,
                risky = risky,
                light = settings.lightMode.isOn(genderModelMillis),
                coverRest = settings.coverRestEffective,
                blur = blurSpec,
                drawn = if (frame.includesOverlay) drawnAtStart + drawnCovers() else emptyList(),
                screen = platform.screenBounds,
            )
        // Decision 0061: a frame that shows our covers never feeds the blurred screen.
        val blurScreen = request.style == HideStyle.BLUR && !frame.includesOverlay
        var screenBlur: PlacedBlur? = null
        var screenBlurNanos = 0L
        var thumbnail: DebugThumbnail? = null
        try {
            val adSettling = adCover?.isSettling == true
            val analysis =
                try {
                    withContext(inference) {
                        analyzer.analyze(frame, request).also {
                            // Before the next capture reuses the frame.
                            if (recorder != null) thumbnail = recorder.thumbnail(frame)
                            frameBlank = adSettling && BlankFrame.isBlank(frame)
                            if (blurScreen) {
                                val blurStart = System.nanoTime()
                                screenBlur = CoverBlur.screen(frame, blurSpec)
                                screenBlurNanos = System.nanoTime() - blurStart
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: RuntimeException) {
                    // A model that throws counts as a failed check: the cover stays (decision 0036).
                    warn("detection failed", e)
                    if (since != null) uncheckedSince = minOf(since, uncheckedSince ?: since)
                    motion = frameMotion.then(motion)
                    if (shot != null) {
                        onPeekDone(PeekFinding.FAILED, shot, people = null)
                        return CaptureOutcome.DONE
                    }
                    scheduleStaleCheck()
                    return onCaptureFailed()
                }
            metrics.record(ShieldMetric.CAPTURE_TO_RESULT, uptime() - captureStart)
            recordStages(analysis.times)
            trace {
                "analysis: detected ${analysis.detected}, " +
                    analysis.hidden.filter { it.giantWeak }.let { g -> if (g.isEmpty()) "" else "giant weak ${g.map { it.trackId }}, " } +
                    "tracks ${analysis.people}, " +
                    "hidden ${analysis.hidden.map { "${it.trackId}${if (it.confirmed) "" else "?"}" }}, shown ${analysis.shown}, " +
                    "answers ${analysis.answers}, motion $frameMotion, " +
                    "oldest change ${since?.let { captureStart - it }} ms before the capture, " +
                    "result after ${uptime() - captureStart} ms, " +
                    "blur screen ${screenBlurNanos / NANOS_PER_MICRO} us people ${analysis.times.blurNanos / NANOS_PER_MICRO} us"
            }
            if (!running || epoch != startEpoch) return CaptureOutcome.DONE
            if (request.style != HideStyle.BLUR) {
                dropBackdrop()
            } else if (blurScreen) {
                backdrop = screenBlur
                backdropPosts = postsAtStart
            }
            onAnalyzed(analysis, captureStart)
            lookedAtFrontApp()
            apply(analysis, startGeneration, settings, measureFrom = since.takeUnless { underShroud }, captureNo, shot)
            if (analysis.times.finishedAtNanos > 0L) {
                metrics.record(ShieldMetric.STAGE_OVERLAY, nanosToMillis(System.nanoTime() - analysis.times.finishedAtNanos))
            }
            if (recorder != null) {
                val millis = uptime() - captureStart
                val entry =
                    captureEntry(
                        settings,
                        request,
                        analysis,
                        window != null,
                        frameMotion,
                        shroudAtCapture,
                        millis,
                        special,
                        lastPeek.takeIf {
                            shot !=
                                null
                        },
                    )
                val recorded = thumbnail
                thumbnail = null
                recorder.record(entry, recorded)
            }
            return CaptureOutcome.DONE
        } finally {
            // Decision 0046: a capture that records nothing gives its picture back. The pool holds 3 (2026-12-18 report).
            thumbnail?.let { recorder?.release(it) }
        }
    }

    /**
     * Decision 0059: where this capture checks people, in screen pixels. Null: the whole window. With
     * the switch off and Sponsored posts the only [special] case, inside their frames. A label with
     * no frame checks the window, as with the switch on.
     */
    private fun peopleRegion(special: SpecialCase?): List<BoundingBox>? {
        if (special != SpecialCase.SPONSORED || risk?.sponsoredFrames.isNullOrEmpty()) return null
        return posts.map { it.box }
    }

    /**
     * Decision 0053, amended 2026-12-22: where a person not decided yet stays covered in this capture:
     * everywhere in a full-screen ad, at the start of a Reel or Short, and for a Sponsored label with
     * no frame; else inside the Sponsored posts.
     */
    private fun riskyMoments(): List<BoundingBox> {
        val risk = risk ?: return emptyList()
        val everywhere =
            risk.specialCase == SpecialCase.AD ||
                risk.assess(clock.nowMillis()).reason.let { it == RiskReason.SHORT_VIDEO_START || it == RiskReason.SPONSORED_POST }
        return if (everywhere) listOf(platform.screenBounds) else posts.map { it.box }
    }

    /** Decision 0059, debug mode: `capture people_off <case> <package>`, rate-limited like the skip lines. */
    private fun noteSpecial(case: SpecialCase) {
        val sink = debug?.takeIf { it.recording } ?: return
        skips.special(case, foregroundPackage, uptime())?.let(sink::note)
    }

    /** The debug report line of one checked capture (decision 0046). */
    private fun captureEntry(
        settings: FilterSettings,
        request: AnalysisRequest,
        analysis: FrameAnalysis,
        windowCapture: Boolean,
        frameMotion: FrameMotion,
        shroudAtCapture: ShroudReason?,
        millis: Long,
        special: SpecialCase?,
        peek: PeekLog?,
    ): CaptureEntry =
        CaptureEntry(
            packageName = foregroundPackage,
            screen = platform.screenBounds,
            frameWidth = frame.width,
            frameHeight = frame.height,
            screenScale = frame.screenScale,
            includesOverlay = frame.includesOverlay,
            windowCapture = windowCapture,
            target = settings.genderTarget,
            hideAllPeople = settings.hideAllPeople,
            sensitivity = settings.hideThreshold,
            mode = settings.shieldMode,
            analysis = analysis,
            risk = risk?.assess(clock.nowMillis()),
            shroudAtCapture = shroudAtCapture,
            shroud = shroudReason(),
            heldBoxes = request.held.size,
            motion = frameMotion.toString(),
            captureToResultMillis = millis,
            anchoredCovers = anchors.size,
            veils = lastScene?.veils?.size ?: 0,
            follow = followNote(analysis.shift),
            safetyCheckFirst = settings.safetyCheckFirstEffective,
            lightMode = request.light,
            coverRest = request.coverRest,
            genderModelMillis = genderModelMillis,
            gpuGenderModel = gpuGenderModel,
            specialCase = special,
            peek = peek,
            clips = clipNotes(),
        )

    private fun recordStages(times: AnalysisTimes) {
        if (times.finishedAtNanos == 0L) return
        metrics.record(ShieldMetric.STAGE_PREPROCESS, nanosToMillis(times.preprocessNanos))
        metrics.record(ShieldMetric.STAGE_DETECTOR, nanosToMillis(times.detectorNanos))
        for (nanos in times.classifierNanos) metrics.record(ShieldMetric.STAGE_CLASSIFIER, nanosToMillis(nanos))
    }

    /** Boxes our own overlay hides in this frame. Only Android 11 to 13 captures show the overlay. */
    private fun heldBoxes(): List<BoundingBox> {
        if (!frame.includesOverlay || !heldValid) return emptyList()
        val visible = frame.screenBounds
        return patches
            .filter { (heldFrames[it.trackId] ?: 0) < MAX_HELD_FRAMES && it.box.intersection(visible) > it.box.area / 2 }
            .map { it.box }
    }

    /**
     * [measureFrom]: event time of the oldest change this check covers, if the user could see it.
     * [captureNo]: the number of this check's capture, from [capturesStarted]. [shot]: the ad peek
     * that took this frame (decision 0060), or null.
     */
    private fun apply(
        analysis: FrameAnalysis,
        startGeneration: Long,
        settings: FilterSettings,
        measureFrom: Long?,
        captureNo: Long,
        shot: PeekShot? = null,
    ) {
        val before = patches.associateBy { it.trackId }
        val shownBefore = before.keys
        heldValid = true
        // The content kept moving while the frame was checked: move the new boxes with it.
        val inFlight = inFlightMotion()
        setPatches(
            analysis.hidden.mapNotNull { person ->
                val box =
                    when {
                        inFlight.isNone || !inside(person.box, inFlight.region) -> person.box
                        inFlight.known -> OverlayLayout.shifted(person.box, inFlight.dx, inFlight.dy)
                        // Moved by an unknown distance: a blur would show old pixels; a cover stays until the next check.
                        // Item 24: with a velocity both move with the content from where the capture saw them.
                        mode == ShieldMode.BLUR && !(predict() && predictor.usable(uptime())) -> return@mapNotNull null
                        else -> person.box
                    }
                // 2026-12-21: the face moves with the box; the view the cover was clipped to must still hold both.
                val face = person.face?.let { OverlayLayout.shifted(it, box.left - person.box.left, box.top - person.box.top) }
                val media = before[person.trackId]?.media?.takeIf { PersonClip.holds(it, box, face) }
                // Rule 1: a split stays while the new box still lies on all its pictures.
                val parts = before[person.trackId]?.parts?.takeIf { it.isNotEmpty() && PersonClip.parts(box, it, face).size == it.size }
                val blur = PersonBlur.next(person, box, before[person.trackId], style == HideStyle.BLUR)
                Patch(person.trackId, box, blur, media, face, parts.orEmpty(), person.giantWeak)
            },
            analysis.marks,
        )
        followViews()
        // Held counts grow while a box stays under our patch. Once at the cap, the track is released
        // and keeps that mark until it expires, so the detector must find the person again.
        heldFrames =
            analysis.hidden.associate { person ->
                val previous = heldFrames[person.trackId] ?: 0
                person.trackId to
                    when {
                        person.held -> previous + 1
                        previous >= MAX_HELD_FRAMES -> previous
                        else -> 0
                    }
            }
        adCover?.let { checkAd(it, analysis, settings, shot) }
        coverLapsed = false
        // Decision 0049: this check saw the Sponsored posts on screen when its capture started.
        markChecked(captureNo)
        if (coverFirst && (startGeneration == generation || sponsoredCoverSeen(captureNo))) {
            if (coverFirstReason == RiskReason.SPONSORED_POST) noteWindow("revealed") { sponsoredKeys }
            coverFirst = false
        }
        revealPosts(captureNo)
        // Checks work. If newer changes still wait under the shroud, restart its unchecked timer.
        if (coverFirstUp()) coverFirstSince = clock.nowMillis()
        scheduleCoverDeadline()
        render()
        scheduleUnconfirmedExpiry(analysis)
        if (measureFrom != null && analysis.hidden.any { it.trackId !in shownBefore }) {
            metrics.record(ShieldMetric.COVER_AFTER_CHECK, uptime() - measureFrom)
        }
    }

    /**
     * Item 16, after a check: covers keep the views they follow while those views still hold them;
     * new hidden people get theirs looked up. The veils lift for what this capture saw: the bands
     * for content that entered before it started, the whole-view veil once no scroll came after it.
     */
    private fun followViews() {
        val ids = patches.mapTo(HashSet()) { it.trackId }
        anchors.keys.retainAll(ids)
        unanchored.retainAll(ids)
        mediaLooked.retainAll(ids)
        mediaViews.keys.retainAll(ids)
        mediaViewports.keys.retainAll(ids)
        partViews.keys.retainAll(ids)
        // 2026-12-21: a cover whose view no longer holds the person is looked up again.
        for (patch in patches) if (patch.media == null && mediaViews.remove(patch.trackId) != null) mediaLooked.remove(patch.trackId)
        for (patch in patches) if (patch.parts.isEmpty() && partViews.remove(patch.trackId) != null) mediaLooked.remove(patch.trackId)
        val window = contentBounds()
        for (patch in patches) {
            val anchored = anchors[patch.trackId] ?: continue
            if (!AnchorRules.canHold(anchored.bounds, patch.box, window)) anchors.remove(patch.trackId)
        }
        bands.onChecked()
        if (scrolls == scrollsAtCapture) {
            scrollVeil = null
            uncertainRegion = null
        }
        followAfterCheck()
        val anchorsWanted = patches.any { it.trackId !in anchors && it.trackId !in unanchored } && anchors.size < MAX_ANCHORS
        val mediaWanted =
            stillSinceCheck() && patches.any { it.trackId !in mediaLooked || it.trackId in mediaViews || it.trackId in partViews }
        if (anchorsWanted || mediaWanted) {
            lookupPending = true
            startAnchorLoop()
        }
    }

    /**
     * Item 15, option B (decisions 0011, 0014): a full-screen ad is covered when its screen opens,
     * then checked. It settles first (item 23): it is revealed only after its first 2 s and 3 checks
     * in a row with nobody to hide (no one, or only people shown by the hide policy) on frames
     * with content. A person who needs hiding (a target answer, or still unsure after two frames,
     * or anyone under All people) flags it: covered until the ad screen closes, also after a
     * reveal, where any hidden person flags it at once. With Safety check first off, people who are
     * only not decided yet do not flag it: the ad, or their own box once it shows, stays covered while
     * the checks go on (decision 0053, amended 2026-12-22). A check also looks for an unlabeled close button.
     * Decision 0060: on Android 11 to 13 a covered ad is decided by its peeks ([shot]). Once shown,
     * it follows the Android 14 rules.
     */
    private fun checkAd(
        ad: AdCoverController,
        analysis: FrameAnalysis,
        settings: FilterSettings,
        shot: PeekShot?,
    ) {
        val revealed = ad.state == CoverState.Revealed
        val hideAll = settings.hideAllPeople || settings.genderTarget == GenderTarget.BOTH
        val onlyNotSure = !settings.safetyCheckFirstEffective && analysis.hidden.all { it.rule == HideRule.NOT_SURE_YET }
        when {
            shot != null -> {
                val finding = PeekFinding.of(analysis.hidden.map { it.rule }, analysis.shownRules, frameBlank)
                onPeekDone(finding, shot, analysis.people, frameBlank)
            }
            // Decision 0060: a capture from before the cover went up can only keep the ad covered.
            adPeek && !revealed -> {
                val finding = PeekFinding.of(analysis.hidden.map { it.rule }, emptyList(), blank = false)
                if (finding == PeekFinding.TARGET) keepAdCovered(ad)
            }
            // Item 23: a blank or black frame is the ad loading; it proves nothing.
            analysis.hidden.isEmpty() -> ad.onChecked(if (frameBlank && !revealed) CheckResult.UNSURE else CheckResult.SAFE)
            onlyNotSure -> ad.onChecked(CheckResult.UNSURE)
            // Once shown, anyone who needs hiding covers the ad again, for good (item 15, option B).
            revealed || hideAll -> ad.onChecked(CheckResult.FLAGGED)
            analysis.hidden.any { it.rule == HideRule.TARGET_VOTE || it.settled } -> ad.onChecked(CheckResult.FLAGGED)
            // A person seen once may still be revealed: one more frame decides.
            else -> ad.onChecked(CheckResult.UNSURE)
        }
        // While the ad settles and while it shows, check it as often as Android allows (items 15, 23).
        // Decision 0060: a covered ad on Android 11 to 13 waits for its peeks instead.
        if (!ad.isFlagged && !peekWaits()) requestCapture(urgent = true)
        val glyphs = analysis.glyphs ?: return
        note("ad x ${glyphs.describe()} | tree $treeNote")
        val found = glyphs.best
        if (found != null) {
            glyphCloseButton = found
            glyphMisses = 0
        } else if (glyphCloseButton != null && ++glyphMisses >= GLYPH_MISSES) {
            // Gone, or a photo that looked like an X for a moment: the hole closes.
            glyphCloseButton = null
        }
        if (treeCloseButton == null) ad.onCloseButton(glyphCloseButton)
        // Item 27: the Close button often shows only after a countdown. Look again without screen events.
        // Decision 0060: not on Android 11 to 13, where a covered ad gets no more captures.
        if (!adPeek && ad.isFlagged && treeCloseButton == null && glyphCloseButton == null) scheduleGlyphRecheck()
        // Item 27: the tree is read again too, for Close buttons drawn in a web view.
        if (treeCloseButton == null) requestTree(uptime())
    }

    /**
     * Item 27: one more capture of a flagged ad with no close button, [GLYPH_RECHECK_MILLIS] after
     * this one, for the first [GLYPH_RECHECK_FOR_MILLIS] of the ad. Later, screen events still start checks.
     */
    private fun scheduleGlyphRecheck() {
        if (glyphRecheckJob?.isActive == true) return
        val ad = adCover ?: return
        if (clock.nowMillis() - ad.openedAtMillis >= GLYPH_RECHECK_FOR_MILLIS) return
        glyphRecheckJob =
            scope.launch {
                delay(GLYPH_RECHECK_MILLIS)
                if (adCover === ad && adCovering() && treeCloseButton == null && glyphCloseButton == null) requestCapture()
            }
    }

    private fun onProtectedScreen() {
        lookedAtFrontApp()
        protectedScreen = coverProtectedScreens
        if (!coverProtectedScreens) {
            // Leave protected screens alone (decision 0005): nothing to check, nothing to cover.
            setPatches(emptyList())
            posts.clear()
            coverFirst = false
        }
        render()
    }

    /**
     * Fail closed (decision 0036): the cover stays and the capture is retried until the deadline.
     * Boxes after an unchecked change are retried too, until they expire (decision 0039).
     */
    private fun onCaptureFailed(): CaptureOutcome =
        if (coverFirstUp() || (patches.isNotEmpty() && uncheckedSince != null)) CaptureOutcome.RETRY else CaptureOutcome.DONE

    private fun requestTree(atMillis: Long) {
        val pkg = foregroundPackage ?: return
        val rules = rules ?: return
        val coverFirstApi = apiLevel >= RiskEvaluator.MIN_COVER_FIRST_API
        // Decision 0059: also with Hide people while scrolling off. The tree tells when a special case starts.
        val smart = mode == ShieldMode.SMART_STRICT && coverFirstApi
        // Decision 0047: a trigger the user switched off needs no tree read.
        val sponsored = smart && rules.hasSponsoredRules(pkg)
        val shortVideo = smart && rules.hasShortVideoRules(pkg)
        val sponsoredOn = settings?.coverFirstSponsored != false
        val shortVideoOn = settings?.coverFirstShortVideoStart != false
        if (sponsored && !sponsoredOn) logSkip(pkg, SkipReason.SPONSORED_OFF)
        if (shortVideo && !shortVideoOn) logSkip(pkg, SkipReason.SHORT_VIDEO_OFF)
        val smartTriggers = (sponsored && sponsoredOn) || (shortVideo && shortVideoOn)
        if (adCover != null || smartTriggers) {
            if (treeEventsSince == null) treeEventsSince = atMillis
            treeScheduler.onScreenChanged()
        }
    }

    private suspend fun readTree(): CaptureOutcome {
        val since = treeEventsSince ?: uptime()
        treeEventsSince = null
        val scrollsBefore = scrolls
        val snapshot = withContext(treeDispatcher) { platform.snapshotTree() } ?: return CaptureOutcome.DONE
        if (!running || snapshot.packageName != foregroundPackage) return CaptureOutcome.DONE
        val wasDue = coverFirstDue()
        val hadAdSignal = risk?.adSignalHint == true
        // Decision 0049: the walk also finds each Sponsored post's frame, inside the draw area.
        val area = drawArea(platform.appArea)
        risk?.onEvent(RiskEvent.TreeSnapshot(clock.nowMillis(), snapshot.packageName, snapshot.root, area, scrollRegions.toList()))
        val newPosts = syncPosts(moving = scrolls != scrollsBefore || scrolling())
        syncChecking()
        if (!hadAdSignal && risk?.adSignalHint == true) {
            // Decision 0011 fallback: a Sponsored label only makes the shield check now.
            logSkip(snapshot.packageName, SkipReason.AD_COVER_NOT_ALLOWED)
            requestCapture(urgent = true)
        }
        val ad = adCover
        if (ad != null && closeFinder != null) {
            val screen = platform.screenBounds
            val found = closeFinder.best(snapshot.root, screen.width.toInt(), screen.height.toInt())
            val button = found?.bounds
            treeNote =
                if (found == null) {
                    "none"
                } else {
                    "found ${found.matchedBy} (${button!!.left.roundToInt()},${button.top.roundToInt()} " +
                        "${button.width.roundToInt()}x${button.height.roundToInt()})"
                }
            if (button != treeCloseButton) note("ad tree $treeNote")
            treeCloseButton = button
            if (button != null || glyphCloseButton == null) ad.onCloseButton(button ?: glyphCloseButton)
        }
        if (!wasDue && coverFirstDue() && adCover == null) {
            // A Sponsored label no check saw, or a Reel, just appeared: cover now, check, then reveal.
            if (onScreenChange(structural = true, since)) metrics.record(ShieldMetric.COVER_AFTER_CHECK, uptime() - since)
        } else if (newPosts) {
            // Decision 0049: a Sponsored post just appeared: its own cover now, then a check. Other posts stay as they are.
            onScreenChange(structural = false, since)
            coverRaised()
            metrics.record(ShieldMetric.COVER_AFTER_CHECK, uptime() - since)
        } else {
            render()
        }
        return CaptureOutcome.DONE
    }

    /**
     * Decision 0049: matches the frames of this tree read to the post covers. A post a check saw is
     * not covered again. An unchecked post seen before keeps its state; while the list scrolls
     * ([moving]) it keeps where its view moved it, since the tree read is older. A new post is covered
     * first. A post whose label is gone loses its cover. Frames whose views the shield cannot follow
     * cover the window instead. True when a new post was covered.
     */
    private fun syncPosts(moving: Boolean): Boolean {
        val risk = risk ?: return false
        val keys = syncKeys(risk.sponsoredLabels)
        val frames = risk.sponsoredFrames
        val views = frames.map { platform.anchorOf(it.view) }
        val blind = views.indexOfFirst { it == null }
        if (blind >= 0) risk.rejectSponsoredFrames(FrameMiss.NO_VIEW, frames[blind].label)
        noteFrames(risk.sponsoredFrames, risk.frameMiss)
        risk.frameMiss?.let { noteChain(it, risk.missLabel) }
        if (risk.sponsoredFrames.isEmpty()) {
            posts.clear()
            return false
        }
        val next = ArrayList<PostCover>(frames.size)
        var added = false
        for ((i, frame) in frames.withIndex()) {
            val key = keys[frame.label]
            val checked = key != null && key in checkedPosts
            // Decision 0059: with the switch off a checked post stays in the list, shown, for its frame.
            if (checked && peopleOn) continue
            val view = views[i]!!
            val old =
                posts.firstOrNull { p ->
                    p !in next &&
                        if (key !=
                            null
                        ) {
                            p.key == key
                        } else {
                            p.key == null && (p.view.anchor == view || p.box.iou(frame.bounds) >= SAME_POST_IOU)
                        }
                }
            val anchored = Anchored(view, frame.view.boundsInScreen)
            when {
                old == null -> {
                    val cover = !checked && !coverLapsed && adCover == null
                    next.add(PostCover(anchored, frame.bounds, frame.list, key, capturesStarted, covered = cover))
                    if (cover) {
                        added = true
                        notePost(key, "covered")
                    } else if (checked) {
                        // Decision 0059: a checked post back in the list: check the people inside it now.
                        requestCapture()
                    }
                }
                // Its view moved it since this tree was read: keep that.
                moving && !old.lost && old.view.anchor == view -> next.add(old)
                else -> {
                    old.resync(anchored, frame.bounds, frame.list)
                    next.add(old)
                }
            }
        }
        posts.clear()
        posts.addAll(next)
        return added
    }

    /**
     * Decision 0049: the key of each Sponsored label on screen. A checked post stays checked while
     * tree reads find it. Off screen for more than [FORGET_POST_MILLIS], it is forgotten: back on
     * screen, it is a new post. A new post waits for a check.
     */
    private fun syncKeys(labels: List<SponsoredLabel>): Map<SponsoredLabel, PostKey?> {
        val keys = labels.associateWith(::keyOf)
        sponsoredKeys = keys.values.toList()
        val now = uptime()
        val onScreen = keys.values.filterNotNullTo(HashSet())
        val each = checkedPosts.entries.iterator()
        while (each.hasNext()) {
            val entry = each.next()
            val goneSince = entry.value
            when {
                goneSince != ON_SCREEN && now - goneSince > FORGET_POST_MILLIS -> each.remove()
                entry.key in onScreen -> entry.setValue(ON_SCREEN)
                goneSince == ON_SCREEN -> entry.setValue(now)
            }
        }
        for (key in onScreen) if (key !in checkedPosts) pendingPosts.getOrPut(key) { capturesStarted }
        pendingPosts.keys.retainAll(onScreen)
        return keys
    }

    /**
     * Decision 0049: a post's key: its label's view and its sponsor's name. A reused list row keeps its
     * views but shows another sponsor. Null when neither is known.
     */
    private fun keyOf(label: SponsoredLabel): PostKey? {
        val view = platform.anchorOf(label.node)
        return if (view == null && label.sponsor == null) null else PostKey(view, label.sponsor)
    }

    /** Decision 0049, debug mode: a post's key when its cover first goes up, and when a check reveals it. */
    private fun notePost(
        key: PostKey?,
        what: String,
    ) {
        if (debug?.recording == true) note("sponsored post $what: ${key ?: "?"}")
    }

    /** Decision 0049, debug mode: the keys of the posts on screen when the window is covered for them, and when revealed. */
    private fun noteWindow(
        what: String,
        keys: () -> List<PostKey?>,
    ) {
        if (debug?.recording == true) note("sponsored window $what: ${keys().joinToString(", ") { it?.toString() ?: "?" }}")
    }

    /**
     * Decision 0049, debug mode: why a label has no frame, with its ancestors from the list down and
     * the list's rows. Ids, classes and bounds; no text but the label. At most every 2 s.
     */
    private fun noteChain(
        miss: FrameMiss,
        label: SponsoredLabel?,
    ) {
        val sink = debug?.takeIf { it.recording } ?: return
        if (label == null) return
        val now = uptime()
        if (now - chainNoteAt < SkipLog.EVERY_MILLIS) return
        chainNoteAt = now
        sink.note("sponsored chain ${miss.label} ${label.describe()}")
    }

    /**
     * Decision 0049, debug mode: `sponsored frame (l,t wxh)` for each post found, or `sponsored frame
     * none: <reason>` when the window is covered instead. The same kind of line at most every 2 s.
     */
    private fun noteFrames(
        frames: List<SponsoredFrame>,
        miss: FrameMiss?,
    ) {
        val sink = debug?.takeIf { it.recording } ?: return
        val key =
            when {
                miss != null -> "none ${miss.label}"
                frames.isNotEmpty() -> "found ${frames.size}"
                else -> return
            }
        val now = uptime()
        if (key == frameNoteKey && now - frameNoteAt < SkipLog.EVERY_MILLIS) return
        frameNoteKey = key
        frameNoteAt = now
        val line =
            if (miss != null) {
                "sponsored frame none: ${miss.label}"
            } else {
                "sponsored frame " +
                    frames.joinToString("; ") { f ->
                        val b = f.bounds
                        "(${b.left.roundToInt()},${b.top.roundToInt()} ${b.width.roundToInt()}x${b.height.roundToInt()})" +
                            if (f.rows > 1) " rows ${f.rows}" else ""
                    }
            }
        sink.note(line)
    }

    /** The front app window on the screen, or the screen when its bounds are unknown. */
    private fun contentBounds(): BoundingBox {
        val screen = platform.screenBounds
        val window = windowId?.let(platform::windowBounds) ?: return screen
        return OverlayLayout.intersect(window, screen) ?: screen
    }

    /** Why a shroud covers the window now, without asking Android for bounds. */
    private fun shroudReason(): ShroudReason? =
        when {
            protectedScreen -> ShroudReason.PROTECTED_SCREEN
            adCovering() -> ShroudReason.AD
            coverFirst -> ShroudReason.COVER_FIRST
            // Decision 0049: a capture must not fall back to the display, which would show our post covers.
            postsCovering() -> ShroudReason.POST
            else -> null
        }

    /**
     * Where covers may be drawn: the front window inside the app area, never over the status bar or
     * the navigation bar (decision 0039, item 14). The app area when the window's bounds are unknown.
     */
    private fun drawArea(area: BoundingBox): BoundingBox {
        val window = windowId?.let(platform::windowBounds) ?: return area
        return OverlayLayout.intersect(window, area) ?: area
    }

    /**
     * A shroud covers the whole app area [bounds], not the window's bounds: during an opening
     * animation Android can report a smaller window (decision 0039, bug E), and the shroud goes up
     * on the window event, in that animation (item 14).
     */
    private fun currentShroud(bounds: BoundingBox): Shroud? {
        if (protectedScreen) return Shroud(bounds, ShroudReason.PROTECTED_SCREEN, label = ShroudLabels.protectedScreen)
        val ad = adCover
        if (ad != null) {
            // Item 18: say why, and how to get out.
            val state = ad.state
            val label = ShroudLabels.ad(state, ad.isFlagged, ad.nextChangeAtMillis, clock.nowMillis())
            val peeks = cornerPeeks(ad, bounds)
            when (state) {
                CoverState.Covered, is CoverState.RewardedCountdown -> return Shroud(bounds, ShroudReason.AD, peeks, label)
                is CoverState.CloseButtonCutout ->
                    return Shroud(bounds, ShroudReason.AD, listOfNotNull(OverlayLayout.cutoutRect(state.bounds, bounds)) + peeks, label)
                CoverState.EdgesUncovered -> return Shroud(OverlayLayout.edgesUncovered(bounds), ShroudReason.AD, peeks, label)
                CoverState.Revealed, CoverState.Ended -> Unit
            }
        }
        return if (coverFirst) Shroud(bounds, ShroudReason.COVER_FIRST, label = ShroudLabels.coverFirst(mode)) else null
    }

    /**
     * Item 27: the open corners of a covered ad, 5 s after it opened: squares of [PEEK_DP] at the
     * corners of the ad window inside the app area (off the system bars, item 14). A corner a hidden
     * person's cover reaches into stays closed.
     */
    private fun cornerPeeks(
        ad: AdCoverController,
        area: BoundingBox,
    ): List<BoundingBox> {
        if (!ad.cornersOpen) return emptyList()
        val people = patches.mapNotNull { OverlayLayout.patchRect(it.box, area) }
        val peeks = OverlayLayout.cornerPeeks(drawArea(area), PEEK_DP * platform.density, people)
        val line = peeks.withIndex().joinToString(" ") { (i, p) -> if (p != null) Corner.entries[i].code else "-" }
        if (line != peekNote) {
            peekNote = line
            note("ad corners open $line")
        }
        return peeks.filterNotNull()
    }

    private fun refresh() {
        stall.reset()
        publishState()
        if (running) {
            render()
        } else {
            scheduler.stop()
            treeScheduler.stop()
            redrawJob?.cancel()
            coverDeadlineJob?.cancel()
            cancelPatchTimers()
            clearUnknownScroll()
            motion = FrameMotion.NONE
            coverFirst = false
            uncheckedSince = null
            changesUnderShroud = false
            treeEventsSince = null
            // The content moves on while nothing is checked: old boxes must not come back on resume,
            // nor be held as our own cover on Android 11 to 13 (review 2026-12-16). A new epoch also
            // drops the analyzer's tracks and any capture still in flight.
            epoch++
            setPatches(emptyList())
            clearAnchors()
            forgetPosts()
            heldFrames = emptyMap()
            heldValid = false
            dropBackdrop()
            show(OverlayScene.EMPTY)
        }
    }

    private fun render() {
        if (!running) return
        if (systemUiInFront) {
            // Never draw over system UI: our overlay would hide its buttons (bug A).
            show(OverlayScene.EMPTY)
            return
        }
        // Everything is clipped here, in one place: patches stay inside the captured window and off
        // the status and navigation bars (decision 0039, item 14); the shroud covers the app area.
        val area = platform.appArea
        val clip = drawArea(area)
        val ahead = ahead()
        if (ahead != null) for (p in patches) if (inside(p.box, predictor.region)) markMoved(p.trackId, MoveSource.SHIFT)
        val moving = movingNow()
        val covers =
            patches.mapNotNull { p ->
                // A cover is cut where the scroller cuts the view it follows (item 16).
                val cut = anchors[p.trackId]?.clip()
                val inside = if (cut == null) clip else OverlayLayout.intersect(cut, clip) ?: return@mapNotNull null
                val moved = followed(p.box, ahead)
                coverOf(p, moved, followClip(p.box, ahead, inside) ?: return@mapNotNull null, moving)?.let {
                    if (it.trimmed) trimCounts[p.trackId] = (trimCounts[p.trackId] ?: 0) + 1
                    val blur = if (style == HideStyle.BLUR) p.blur?.shifted(moved.left - p.box.left, moved.top - p.box.top) else null
                    Triple(p.trackId, it, blur)
                }
            }
        // Rule 2: a skipped giant box keeps its face cover only when no other cover holds that face.
        val held = covers.filter { it.second.source != ClipSource.SKIPPED }.flatMap { it.second.rects }
        val visible =
            covers.flatMap { (id, cover, blur) ->
                val rects =
                    if (cover.source ==
                        ClipSource.SKIPPED
                    ) {
                        cover.rects.filter { f -> held.none { it.intersection(f) >= f.area } }
                    } else {
                        cover.rects
                    }
                rects.map { r -> Patch(id, r, blur) }
            }
        val debug =
            if (settings?.showDetections == true) {
                marks.mapNotNull { m -> OverlayLayout.intersect(followed(m.box, ahead), clip)?.let { m.copy(box = it) } }
            } else {
                emptyList()
            }
        val veils = veilRects(clip)
        timeVeil(veils.isNotEmpty())
        val shroud = currentShroud(area)?.let { it.copy(backdrop = backdropFor(it)) }
        show(OverlayScene(style, visible, shroud, debug, veils, postShrouds(clip), peek = peeking))
        scheduleRedraw()
    }

    /**
     * One person's cover inside [clip], with its margin, drawn at [moved]: where the motion layers put
     * [patch]'s box now. Its photo or video view and its face move and stretch the same way, so they
     * limit it there (decision 0039, amended 2026-12-21).
     */
    private fun coverOf(
        patch: Patch,
        moved: BoundingBox,
        clip: BoundingBox,
        moving: Boolean,
    ): ClippedCover? =
        PersonClip.cover(
            moved,
            clip,
            PersonClip.followed(patch.media, patch.box, moved),
            PersonClip.followed(patch.face, patch.box, moved),
            moving,
            if (moving) direction() else null,
            patch.parts.mapNotNull { PersonClip.followed(it, patch.box, moved) },
            patch.giantWeak,
        )

    /**
     * 2026-12-21: covers may trail or lead their photos now: a scroll event came in the last
     * [SCROLL_ACTIVE_MILLIS], the prediction still moves them, or a scroll nothing measured grows them.
     */
    private fun movingNow(): Boolean = scrolling() || (predict() && predictor.moving(uptime())) || uncertainRegion != null

    /**
     * Rule 3 (trim the trailing edge while scrolling) is off: on the S26 it let a little of a woman
     * show while scrolling (Ahmed, 2026-12-21). Covers keep their full margin while the content moves.
     */
    private fun direction(): MoveDirection? = if (TRIM_TRAILING_EDGE) moveDirectionWhenSafe() else null

    /**
     * Rule 3: the way the content moves, when a distance, a view or the frames measured it. Null
     * after a scroll nothing measured. Null too while the prediction can move covers: a predicted
     * cover can lead its photo, and the photo's trailing part then shows (emulator, Chrome).
     */
    private fun moveDirectionWhenSafe(): MoveDirection? =
        moveDirection.takeIf { uncertainRegion == null && !(predict() && predictor.usable(uptime())) }

    /** Decision 0046: how each person's cover was limited after this check, as drawn without motion. */
    private fun clipNotes(): Map<Int, ClipNote> {
        val clip = drawArea(platform.appArea)
        val notes = HashMap<Int, ClipNote>(patches.size)
        for (p in patches) {
            val full = OverlayLayout.patchRect(p.box, clip) ?: continue
            val cover = coverOf(p, p.box, clip, moving = false) ?: continue
            val parts = if (cover.source == ClipSource.SKIPPED) p.parts.size else cover.rects.size
            notes[p.trackId] = ClipNote(cover.source, full.area, cover.area, parts, trimsAtCheck[p.trackId] ?: 0)
        }
        return notes
    }

    /** Decision 0049: the covers of Sponsored posts still to check, each at its own frame, with the cover-first label. */
    private fun postShrouds(clip: BoundingBox): List<Shroud> {
        if (posts.isEmpty()) return emptyList()
        val label = ShroudLabels.coverFirst(mode)
        return posts.mapNotNull { post ->
            if (!post.covered) {
                null
            } else {
                OverlayLayout.intersect(post.box, clip)?.let {
                    val shroud = Shroud(it, ShroudReason.POST, label = label)
                    // Its blur moves with the post since the capture that cut it.
                    val at = backdropPosts[post]
                    shroud.copy(
                        backdrop =
                            backdropFor(shroud)?.shifted(
                                at?.let { post.box.left - it.left } ?: 0f,
                                at?.let { post.box.top - it.top } ?: 0f,
                            ),
                    )
                }
            }
        }
    }

    /**
     * Decision 0061: the blurred screen under a large cover, or null for solid. A screen that cannot
     * be checked stays solid: nothing under it was seen. Android 11 to 13 keep a full-screen ad's
     * cover solid: the ad peek finds that cover by its slate colour (decision 0060).
     */
    private fun backdropFor(shroud: Shroud): PlacedBlur? {
        if (style != HideStyle.BLUR) return null
        if (shroud.reason == ShroudReason.PROTECTED_SCREEN) return null
        if (shroud.reason == ShroudReason.AD && apiLevel < RiskEvaluator.MIN_COVER_FIRST_API) return null
        return backdrop
    }

    /** Decision 0061: the covers our overlay shows now, in screen pixels. Empty during an ad peek. */
    private fun drawnCovers(): List<BoundingBox> {
        val scene = lastScene ?: return emptyList()
        if (scene.peek) return emptyList()
        return scene.patches.map { it.box } + listOfNotNull(scene.shroud?.bounds) + scene.posts.map { it.bounds } + scene.veils
    }

    /** Item 16: the entering bands and the whole-view fallback veil, inside [clip]. Item 22: Strict everywhere only. */
    private fun veilRects(clip: BoundingBox): List<BoundingBox> {
        if (!veilsOn()) return emptyList()
        val whole = scrollVeil
        if (whole == null && bands.isEmpty) return emptyList()
        val rects = if (whole != null) listOf(whole) else bands.rects()
        return rects.mapNotNull { OverlayLayout.intersect(it, clip) }
    }

    // Item 24: covers follow scrolling in every app. Layer 1 finds a view for each cover
    // (findAnchors), layer 2 reads the views each frame (runAnchors), layer 3 measures the scroll on
    // the frames and predicts where covers are between measurements (ScrollPredictor).

    /** Item 22: the entering-strip and whole-view veils show only in Strict everywhere. */
    private fun veilsOn(): Boolean = mode == ShieldMode.STRICT_EVERYWHERE

    /**
     * Item 24: the view whose scroll the next analysis measures on the frames: a scroll came since
     * the last analyzed frame and no distance measured it. Null: none.
     */
    private fun shiftRegion(frameMotion: FrameMotion): BoundingBox? {
        if (shiftBroken || scrollsAtCapture == scrollsAtAnalysis) return null
        if (frameMotion.known && !frameMotion.isNone) return null
        return frameMotion.region ?: predictor.region ?: contentBounds()
    }

    /**
     * Item 24, as the screenshot is taken: where each cover is drawn, and what moved it since the
     * last check. Its check then says where the photo was at that moment. The lag is how far the
     * photo stuck out of its cover then. Only while the list scrolled since the last check.
     */
    private fun noteCapture() {
        drawnAtCapture.clear()
        mediaAtCapture.clear()
        movedAtCapture.clear()
        anchorMovesSinceCapture = false
        if (scrolls == scrollsAtCheck) return
        val ahead = ahead()
        val clip = contentBounds()
        val moving = movingNow()
        for (p in patches) {
            val moved = followed(p.box, ahead)
            coverOf(p, moved, clip, moving)?.let { drawnAtCapture[p.trackId] = it.rect }
            PersonClip.followed(p.media, p.box, moved)?.let { mediaAtCapture[p.trackId] = it }
            movedAtCapture[p.trackId] = movedBy[p.trackId] ?: 0
        }
    }

    /**
     * Home's "last app" (2026-12-21): only an app the shield really looked at, by a checked screenshot
     * or a screenshot it refused. A quick pass in front on the way home, such as the Google app, is
     * never looked at, so it never counts.
     */
    private fun lookedAtFrontApp() {
        val app = foregroundPackage ?: return
        if (app == ownPackage || onHomeScreen || app == lastAppReported) return
        lastAppReported = app
        appInFront(app)
    }

    private var lastAppReported: String? = null

    /**
     * Item 24, before a check moves the covers: the frame shift gives the velocity, and each cover
     * drawn at the screenshot is compared with where the check found its photo.
     */
    private fun onAnalyzed(
        analysis: FrameAnalysis,
        captureStart: Long,
    ) {
        analysis.shift?.let { shift ->
            motionStats.onShift(shift.confident, shift.nanos / NANOS_PER_MICRO)
            if (shift.confident) {
                // A scroll's first event comes up to 100 ms after it began (Android's event interval).
                val from = maxOf(lastAnalyzedAt, scrollStartAt - ScrollPredictor.EVENT_INTERVAL_MILLIS)
                predictor.onImageShift(shift.dx, shift.dy, from, captureStart)
                if (scrolling()) MoveDirection.of(shift.dx, shift.dy)?.let { moveDirection = it }
            }
        }
        lastAnalyzedAt = captureStart
        checkedCaptureAt = captureStart
        trimsAtCheck = HashMap(trimCounts)
        trimCounts.clear()
        scrollsAtAnalysis = scrollsAtCapture
        shiftBroken = false
        lagNotes.clear()
        val clip = contentBounds()
        for (person in analysis.hidden) {
            if (!person.confirmed || person.held) continue
            val drawn = drawnAtCapture[person.trackId] ?: continue
            // How far the photo stuck out of its cover: 0 when the cover held all of it.
            val shown = mediaAtCapture[person.trackId]?.let { OverlayLayout.intersect(clip, it) } ?: clip
            val b = OverlayLayout.intersect(person.box, shown) ?: continue
            val lag = maxOf(0f, drawn.top - b.top, b.bottom - drawn.bottom, drawn.left - b.left, b.right - drawn.right)
            val source = sourceOf(movedAtCapture[person.trackId] ?: 0)
            motionStats.onChecked(source, lag.roundToLong())
            if (lagNotes.size < MAX_MISS_NOTES) lagNotes.add("#${person.trackId} ${lag.roundToInt()} px ${source.name.lowercase()}")
        }
        drawnAtCapture.clear()
        mediaAtCapture.clear()
    }

    /**
     * Item 24, after a check placed the covers where its capture saw them: the prediction starts
     * from there.
     */
    private fun followAfterCheck() {
        val inFlight = motion
        // Distances or views measured the move since the capture: the boxes are as of that measurement.
        predictor.onChecked(if (inFlight.known && !inFlight.isNone) maxOf(checkedCaptureAt, predictor.baseAt) else checkedCaptureAt)
        movedBy.clear()
        scrollsAtCheck = scrolls
    }

    /**
     * Item 24: the content's move since the screenshot. A distance reports the move since the event
     * before it, and arrives late: it counts from its event time, so the part the screenshot already
     * shows is not added twice. Views' moves count from when they were read.
     */
    private fun inFlightMotion(): FrameMotion {
        val m = motion
        if (!m.known || m.isNone || anchorMovesSinceCapture) return m
        val (dx, dy) = predictor.measuredSince(checkedCaptureAt) ?: return m
        return FrameMotion(dx, dy, m.region)
    }

    /** Item 24: the strongest of what moved a cover ([MoveSource] bits): its view, a distance, the prediction. */
    private fun sourceOf(bits: Int): MoveSource =
        MoveSource.entries.firstOrNull { it != MoveSource.NONE && bits and (1 shl it.ordinal) != 0 } ?: MoveSource.NONE

    /** Item 24, layer 3: the predicted move of covers in the scrolled view now, or null when there is none. */
    private fun ahead(): Pair<Float, Float>? {
        if (!predict()) return null
        val offset = predictor.offset(uptime(), contentBounds())
        return offset.takeIf { it.first != 0f || it.second != 0f }
    }

    /**
     * Item 24: where a cover over [box] is drawn. In the scrolled view it moves by the prediction
     * [ahead] and stretches back toward where it came from ([ScrollPredictor.cover]). After a scroll
     * nothing measured it grows along the list's long side instead (lean toward hiding).
     */
    private fun followed(
        box: BoundingBox,
        ahead: Pair<Float, Float>?,
    ): BoundingBox {
        if (ahead != null && inside(box, predictor.region)) return predictor.cover(box, ahead, uptime())
        val unsure = uncertainRegion
        if (unsure != null && inside(box, unsure)) {
            // The list may have moved this far since it began, either way: the cover reaches that far.
            val vertical = unsure.height >= unsure.width
            val moved = UNSURE_PX_PER_MS * (uptime() - scrollStartAt + ScrollPredictor.EVENT_INTERVAL_MILLIS).coerceAtLeast(0L)
            val gx = if (vertical) 0f else minOf(moved, box.width * MAX_UNSURE_SHARE)
            val gy = if (vertical) minOf(moved, box.height * MAX_UNSURE_SHARE) else 0f
            return BoundingBox(box.left - gx, box.top - gy, box.right + gx, box.bottom + gy)
        }
        return box
    }

    /** Item 24: a predicted cover stays inside its scrolled view, where its content can show. */
    private fun followClip(
        box: BoundingBox,
        ahead: Pair<Float, Float>?,
        clip: BoundingBox,
    ): BoundingBox? {
        val region = predictor.region
        if (ahead == null || region == null || !inside(box, region)) return clip
        return OverlayLayout.intersect(clip, region)
    }

    /** Item 24: one part of the debug line: the last frame shift, the velocity, and views not found. */
    private fun followNote(shift: ImageShift?): String {
        val parts = ArrayList<String>(3)
        if (shift != null) {
            parts.add(
                "shift (${shift.dx.roundToInt()}, ${shift.dy.roundToInt()})${if (shift.confident) "" else " unsure"} ${shift.nanos / NANOS_PER_MICRO} us",
            )
        }
        if (scrolling()) parts.add("v ${predictor.velocityText()}")
        if (lagNotes.isNotEmpty()) parts.add("lag ${lagNotes.joinToString(", ")}")
        if (missNotes.isNotEmpty()) {
            parts.add("no view ${missNotes.joinToString(", ")}")
            missNotes.clear()
        }
        return parts.joinToString("; ")
    }

    private fun timeVeil(shown: Boolean) {
        val since = veilSince
        if (shown && since == null) {
            veilSince = uptime()
        } else if (!shown && since != null) {
            motionStats.onVeil(uptime() - since)
            veilSince = null
        }
    }

    private fun show(scene: OverlayScene) {
        if (scene.veils.isEmpty()) timeVeil(false)
        if (scene == lastScene) return
        lastScene = scene
        platform.render(scene)
    }

    /** Ad covers change with time: edges uncover, countdowns tick, corners open. */
    private fun scheduleRedraw() {
        redrawJob?.cancel()
        val ad = adCover ?: return
        val now = clock.nowMillis()
        val state = ad.state
        val next = ad.nextChangeAtMillis
        var wait =
            when {
                state is CoverState.RewardedCountdown -> (state.remainingMillis - 1) % 1_000 + 1
                // Item 18: the label counts the seconds until the edges open.
                state == CoverState.Covered && next != null -> (next - now - 1) % 1_000 + 1
                else -> next?.let { it - now }
            }
        // Item 27: the corners open.
        for (at in listOfNotNull(ad.cornersOpenAtMillis)) wait = minOf(wait ?: Long.MAX_VALUE, at - now)
        val millis = wait ?: return
        redrawJob =
            scope.launch {
                delay(millis.coerceAtLeast(1))
                render()
            }
    }

    private fun publishState() {
        val state =
            when {
                stopped -> ShieldState.Disabled
                userPause != null -> ShieldState.PausedByUser(userPause?.untilMillis)
                modelsMissing -> ShieldState.ModelsMissing
                settings == null || !screenOn || onHomeScreen || isAllowlisted(foregroundPackage) -> ShieldState.Paused
                else -> ShieldState.Running(mode, analyzer != null)
            }
        if (state != lastState) {
            lastState = state
            publish(state)
        }
    }

    /**
     * Item 25: names the front app from Android's window list when the service connects and when
     * the screen comes on. A failed read is tried again after 0.2 s, doubling to 5 s, until it works
     * or an app window's event names the front app. An unknown front app would ignore every event.
     */
    fun seedFrontApp() {
        seedTries = 0
        trySeed()
    }

    private fun trySeed() {
        seedJob?.cancel()
        seedJob = null
        if (stopped || foregroundPackage != null || !screenOn) return
        val front = platform.frontApp()
        if (front != null) {
            onWindowChanged(front.packageName, "", front.windowId, isAppWindow = true)
            return
        }
        logSkip(null, SkipReason.FRONT_APP_UNKNOWN)
        val wait = SeedBackoff.delayMillis(seedTries++)
        seedJob =
            scope.launch {
                delay(wait)
                trySeed()
            }
    }

    /**
     * Item 25: true when an event of [packageName] is not checked: it is another app's, or the
     * shield rests. Debug logs say why. Events that start no capture for 3 s heal the front-window state.
     */
    private fun dropped(packageName: String): Boolean {
        if (expectsCapture(packageName) && stall.onEvent(uptime())) heal()
        logSkip(packageName)
        return packageName != foregroundPackage || !running || systemUiInFront
    }

    /** Item 25: an event of [packageName] should lead to a capture, or shows that the front app is wrong. */
    private fun expectsCapture(packageName: String): Boolean =
        userPause == null &&
            checksPeople() &&
            !peekWaits() &&
            screenOn &&
            settings != null &&
            analyzer != null &&
            !systemUiInFront &&
            packageName != ShieldWindows.SYSTEM_UI &&
            packageName != ownPackage &&
            (packageName != foregroundPackage || running)

    /**
     * Item 25: events kept coming and no capture started for [StallWatch.HEAL_AFTER_MILLIS]. Reads
     * the front app from Android again. Another app: it becomes the front app and is checked. The
     * same app: a capture that never returned is dropped and a new one starts; covers stay.
     */
    private fun heal() {
        val front = platform.frontApp()
        val known = foregroundPackage
        val quiet = StallWatch.HEAL_AFTER_MILLIS
        when {
            front == null -> if (known == null) seedFrontApp()
            front.packageName != known -> {
                warn("self-heal: no capture for $quiet ms; the front app is ${front.packageName}, not $known", null)
                note("heal front ${front.packageName} was ${known ?: "-"}")
                onWindowChanged(front.packageName, "", front.windowId, isAppWindow = true)
            }
            running && !systemUiInFront && analyzer != null -> {
                warn("self-heal: no capture for $quiet ms in $known; checking again", null)
                note("heal capture $known")
                windowId = front.windowId
                scheduler.stop()
                requestCapture()
            }
        }
    }

    /** Item 25: why an event of [packageName] starts no capture now, or null when one follows. */
    private fun skipReason(packageName: String?): SkipReason? =
        when {
            stopped -> null
            userPause != null -> SkipReason.PAUSED
            !screenOn -> SkipReason.SCREEN_OFF
            settings == null -> SkipReason.NO_SETTINGS
            foregroundPackage == null -> SkipReason.FRONT_APP_UNKNOWN
            systemUiInFront ->
                when (overApp) {
                    OverApp.KEYBOARD -> SkipReason.KEYBOARD
                    OverApp.CHOOSER -> SkipReason.CHOOSER
                    else -> SkipReason.SYSTEM_UI
                }
            packageName != foregroundPackage -> SkipReason.NOT_FRONT_APP
            onHomeScreen -> SkipReason.HOME_SCREEN
            isAllowlisted(foregroundPackage) -> SkipReason.APP_IGNORED
            offReason() != null -> offReason()
            peekWaits() -> SkipReason.AD_COVERED
            analyzer == null -> if (modelsMissing) SkipReason.MODELS_MISSING else SkipReason.MODELS_LOADING
            scheduler.capturing -> SkipReason.CAPTURE_IN_FLIGHT
            scheduler.rateLimited -> SkipReason.RATE_LIMIT
            else -> null
        }

    /** Item 25: counts why for reports; in debug mode also logs `skip <reason> <package>`, rate-limited ([SkipLog]). */
    private fun logSkip(
        packageName: String?,
        reason: SkipReason? = null,
    ) {
        val why = reason ?: skipReason(packageName) ?: return
        val now = uptime()
        report.skips.add(why, now)
        val sink = debug?.takeIf { it.recording } ?: return
        skips.line(why, packageName, foregroundPackage, now)?.let(sink::note)
    }

    private fun note(line: String) {
        debug?.takeIf { it.recording }?.note(line)
    }

    private fun inside(
        box: BoundingBox,
        container: BoundingBox?,
    ): Boolean {
        if (container == null) return true
        val cx = (box.left + box.right) / 2
        val cy = (box.top + box.bottom) / 2
        return cx >= container.left && cx <= container.right && cy >= container.top && cy <= container.bottom
    }

    companion object {
        /** Decision 0039 (2026-12-21, later), rule 3. Off: covers keep their margin while scrolling. */
        const val TRIM_TRAILING_EDGE = false

        fun nanosToMillis(nanos: Long): Long = (nanos + 500_000L) / 1_000_000L

        /** Android 14: `takeScreenshotOfWindow` leaves our overlay out (decision 0005). */
        const val MIN_WINDOW_CAPTURE_API = 34

        /** A box held under our own patch is re-checked after this many frames (Android 11 to 13). */
        const val MAX_HELD_FRAMES = 9

        /** A scroll of unknown distance waits this long for a known one that reports the same move. */
        const val UNKNOWN_SCROLL_GRACE_MILLIS = 100L

        /** At most this many views remembered as reporting scroll distances, per app. */
        const val MAX_SCROLLERS = 8

        /** A cover the detector did not confirm goes after this long without a new frame. */
        const val UNCONFIRMED_MILLIS = 1_000L

        /** Boxes go when no capture starts for this long after a change. */
        const val STALE_MILLIS = 1_500L

        /**
         * Item 16: with a known scroll distance, views covers follow are read at most this often
         * (20 times a second), only to see they are still there. A scroll with no distance reads
         * them each frame (item 24).
         */
        const val ANCHOR_INTERVAL_MILLIS = 50L

        /** Items 16, 24: views read per frame; the others move with the measured scroll until their turn. */
        const val MAX_ANCHOR_READS = 2

        /** Item 24: the frame loop runs while a scroll event came within this long. */
        const val SCROLL_ACTIVE_MILLIS = 300L

        /** Item 24: frame rounds at least this far apart: 60 a second, or 30 when view reads are slow. */
        const val MIN_ROUND_MILLIS = 12L
        const val MIN_ROUND_MILLIS_SLOW = 28L

        /** Item 24: view reads over half a frame on average are slow. */
        const val SLOW_ROUND_MICROS = 8_000L

        /** Item 24: after a list had no child to probe, it is asked again after this long. */
        const val PROBE_RETRY_MILLIS = 500L

        /** Item 24: scroll events from views this alike name one scrolling view. */
        const val SAME_SCROLLER_IOU = 0.8f

        /** Item 24: views not found, kept for one debug line. */
        const val MAX_MISS_NOTES = 4

        /**
         * Item 24: after a scroll nothing measured, covers there grow along it, both ways, as fast as
         * a calm scroll moves (pixels per millisecond), up to [MAX_UNSURE_SHARE] of their size.
         */
        const val UNSURE_PX_PER_MS = 0.6f
        const val MAX_UNSURE_SHARE = 0.6f

        private const val NANOS_PER_MICRO = 1_000L

        /** Item 16: covers that follow a view, at most. Each costs one read per round. */
        const val MAX_ANCHORS = 8

        /**
         * 2026-12-21: a photo or video view clips a cover only when its check's capture started at
         * least this long after the last scroll event: the settle capture's wait (decision 0039).
         */
        const val CLIP_STILL_MILLIS = 300L

        /** Decision 0049: Sponsored post views read per round: every post (at most 4, `SponsoredFrames.MAX_POSTS`). */
        const val MAX_POST_READS = 4

        /** Decision 0049: a checked Sponsored post off screen for longer than this is forgotten. */
        const val FORGET_POST_MILLIS = 3_000L

        /** Decision 0049: a checked post that the last tree read found on screen. */
        private const val ON_SCREEN = Long.MAX_VALUE

        /** Decision 0049: a frame this alike a post cover's is the same post, also when its view changed. */
        const val SAME_POST_IOU = 0.5f

        /** Item 16: views measure a scroll with no distance for this long after its last event. */
        const val MEASURE_WINDOW_MILLIS = 500L

        /** Item 16: an unknown scroll waits for a measurement at most this many more grace periods. */
        const val MAX_SCROLL_WAITS = 3

        /** Item 16: a move of more than this share of the screen in one round is a reused view, not a scroll. */
        const val MAX_JUMP_SHARE = 0.5f

        /** Item 16: an unmeasured scroll with no cover in its view veils this share at both ends. */
        const val FIXED_BAND_SHARE = 0.25f

        /** Item 27: the side of each open corner of a covered ad, in dp. About a close button with its margin. */
        const val PEEK_DP = 56f

        /** Item 27: a found X glyph stays cut out until this many checks in a row miss it. */
        const val GLYPH_MISSES = 3

        /** Item 27: a flagged ad with no close button is checked again this often, without screen events... */
        const val GLYPH_RECHECK_MILLIS = 1_000L

        /** ...for this long after it opened. Most ads show their Close button well within a minute. */
        const val GLYPH_RECHECK_FOR_MILLIS = 60_000L

        /** Element-tree reads cost many IPC calls; at most two a second. */
        const val TREE_INTERVAL_MILLIS = 500L
        const val TREE_DEBOUNCE_MILLIS = 150L
    }
}
