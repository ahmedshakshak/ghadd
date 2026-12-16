package com.ghadd.feature.shield

import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.CloseButtonDelay
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.RiskLevel
import com.ghadd.core.model.ShieldMode
import com.ghadd.core.policy.AdCoverController
import com.ghadd.core.policy.AdRules
import com.ghadd.core.policy.AdScreenMatch
import com.ghadd.core.policy.CheckResult
import com.ghadd.core.policy.Clock
import com.ghadd.core.policy.CloseButtonFinder
import com.ghadd.core.policy.CoverState
import com.ghadd.core.policy.HideRule
import com.ghadd.core.policy.RiskEvaluator
import com.ghadd.core.policy.RiskEvent
import com.ghadd.core.policy.UiNode
import com.ghadd.feature.shield.report.CaptureEntry
import com.ghadd.feature.shield.report.DebugSink
import com.ghadd.feature.shield.report.DebugThumbnail
import com.ghadd.feature.shield.report.SkipLog
import com.ghadd.feature.shield.report.SkipReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
     * Item 16: for each box, the smallest visible photo, video or list item in [windowId] that holds
     * it, or null ([AnchorFinder]). Off the main thread.
     */
    fun findAnchors(
        windowId: Int,
        boxes: List<BoundingBox>,
    ): List<AnchorHit?> = boxes.map { null }

    /** Item 16: a visible child of the view that scrolled last, if that view is at [region]. Off the main thread. */
    fun scrollProbe(region: BoundingBox): AnchorHit? = null

    /** Item 16: [anchor]'s visible bounds now; null when it is gone or off screen. Off the main thread. */
    fun anchorBounds(anchor: ViewAnchor): BoundingBox? = null

    /** Item 25: the app the user is in, from Android's window list ([ShieldWindows.frontApp]); null when unknown. */
    fun frontApp(): FrontApp? = null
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
    /** True for the launcher, recents and system UI ([ShieldWindows.isNoAppInFront]). Asked when the front app changes. */
    private val homeScreen: (String) -> Boolean = { false },
    /** Debug reports (decision 0046): gets every checked capture while the user keeps them. */
    private val debug: DebugSink? = null,
    /** Item 16: finds and refreshes the views covers follow. One thread, so reads never overlap. */
    private val anchorDispatcher: CoroutineDispatcher = treeDispatcher,
    /** Item 16: covers moved by their views, covers dropped, veil time. In memory only. */
    private val motionStats: MotionStats = MotionStats(),
) {
    private val risk: RiskEvaluator? = rules?.let { RiskEvaluator(it, ShieldMode.SMART_STRICT, apiLevel) }
    private val closeFinder: CloseButtonFinder? = rules?.let(::CloseButtonFinder)
    private val frame = PixelFrame()
    private val scheduler = CaptureScheduler(scope, uptime) { captureAndAnalyze() }
    private val treeScheduler =
        CaptureScheduler(scope, uptime, TREE_INTERVAL_MILLIS, TREE_DEBOUNCE_MILLIS, TREE_INTERVAL_MILLIS) { readTree() }

    private var settings: FilterSettings? = null
    private var analyzer: FrameAnalyzer? = null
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
    private var adScreen: AdScreenMatch? = null
    private var adWindow: Int? = null

    /** Item 23: the last checked frame was blank (an ad loading). Read only while an ad settles. */
    private var frameBlank = false
    private var treeCloseButton: BoundingBox? = null
    private var glyphCloseButton: BoundingBox? = null
    private var generation = 0L

    /** When the cover-first shroud rose, or its last successful check, on [clock]. */
    private var coverFirstSince = 0L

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

    init {
        publishState()
    }

    fun updateSettings(new: FilterSettings?) {
        settings = new
        risk?.mode = mode
        updateAdCover()
        refresh()
        requestCapture()
    }

    fun onModelsReady(analyzer: FrameAnalyzer) {
        this.analyzer = analyzer
        modelsMissing = false
        refresh()
        requestCapture()
    }

    fun onModelsMissing() {
        analyzer = null
        modelsMissing = true
        refresh()
    }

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
        if (packageName != foregroundPackage) {
            foregroundPackage = packageName
            onHomeScreen = homeScreen(packageName)
            if (packageName != ownPackage && !onHomeScreen) appInFront(packageName)
            epoch++
            setPatches(emptyList())
            heldFrames = emptyMap()
            treeCloseButton = null
            glyphCloseButton = null
            coverFirst = false
            uncheckedSince = null
            changesUnderShroud = false
            measuredScrollers.clear()
            clearUnknownScroll()
            motion = FrameMotion.NONE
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
        val adBefore = adCover
        updateAdCover()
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
        if (anchors.isNotEmpty()) requestAnchorRefresh()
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
        if (dx != null && dy != null && (dx != 0 || dy != 0)) onKnownScroll(dx, dy, container) else onUnknownScroll(container)
        requestAnchorRefresh()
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
        patches = patches.map { if (inside(it.box, container)) it.copy(box = OverlayLayout.shifted(it.box, shiftX, shiftY)) else it }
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
        if (patches.any { inside(it.box, view) }) scrollVeil = view else bands.addFixed(view, FIXED_BAND_SHARE)
        render()
    }

    /** True when a view that a cover or the probe follows can still measure a scroll in [region]. */
    private fun canMeasure(region: BoundingBox?): Boolean =
        anchorJob?.isActive == true ||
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
        probe = null
        probeRegion = null
        unmeasuredRegion = null
        bands.clear()
        scrollVeil = null
    }

    /**
     * Item 16: refreshes the views covers follow, at most every [ANCHOR_INTERVAL_MILLIS]. One loop
     * serves a whole burst of events: no work and no coroutine per event.
     */
    private fun requestAnchorRefresh() {
        if (anchors.isEmpty() && unmeasuredRegion == null) return
        anchorsDirty = true
        startAnchorLoop()
    }

    private fun startAnchorLoop() {
        if (anchorJob?.isActive == true) return
        anchorJob = scope.launch { runAnchors() }
    }

    private suspend fun runAnchors() {
        while (anchorsDirty || lookupPending) {
            val wait = lastAnchorRefreshAt + ANCHOR_INTERVAL_MILLIS - uptime()
            if (wait > 0) delay(wait)
            lastAnchorRefreshAt = uptime()
            if (!running || systemUiInFront) return
            if (lookupPending) {
                lookupPending = false
                findAnchors()
            }
            if (anchorsDirty) {
                anchorsDirty = false
                refreshAnchors()
            }
        }
    }

    /** Item 16: looks for the views of hidden people that follow none yet. One bounded walk for all. */
    private suspend fun findAnchors() {
        val window = windowId ?: return
        val wanted = patches.filter { it.trackId !in anchors && it.trackId !in unanchored }.take(MAX_ANCHORS - anchors.size)
        if (wanted.isEmpty()) return
        val startEpoch = epoch
        val hits = withContext(anchorDispatcher) { platform.findAnchors(window, wanted.map { it.box }) }
        if (epoch != startEpoch || !running) return
        for ((i, patch) in wanted.withIndex()) {
            if (patches.none { it.trackId == patch.trackId }) continue
            val hit = hits.getOrNull(i)
            if (hit == null) unanchored.add(patch.trackId) else anchors[patch.trackId] = Anchored(hit.anchor, hit.bounds)
        }
    }

    /**
     * Item 16: reads the views' bounds again, at most [MAX_ANCHOR_READS] per round, the rest in turn.
     * While a scroll with no distance is being measured, each cover moves with its own view. Else
     * the event distances move the covers, and a view only says whether it is still there. A cover whose view is not read this round, and a cover with
     * no view, moves with the other views of the same scrolled list. A cover whose view is gone or
     * scrolled off goes. A scroll with no distance becomes a measured one, so the tracker and the
     * entering-strip veil get it too.
     */
    private suspend fun refreshAnchors() {
        val measuring = unmeasuredRegion?.takeIf { uptime() - unmeasuredAt <= MEASURE_WINDOW_MILLIS }
        val ids = anchors.keys.toIntArray()
        val count = minOf(ids.size, MAX_ANCHOR_READS)
        val picked = IntArray(count) { ids[(refreshCursor + it) % ids.size] }
        if (ids.isNotEmpty()) refreshCursor = (refreshCursor + count) % ids.size
        val readAnchors = picked.map { anchors.getValue(it).anchor }
        val needProbe = measuring != null && anchors.values.none { inside(it.bounds, measuring) }
        val probeNow = probe?.takeIf { needProbe && FrameMotion.sameRegion(probeRegion, measuring) }
        if (readAnchors.isEmpty() && !needProbe) return
        val startEpoch = epoch
        var newProbe: AnchorHit? = null
        val read =
            withContext(anchorDispatcher) {
                val bounds = readAnchors.map(platform::anchorBounds)
                if (needProbe && probeNow == null) newProbe = platform.scrollProbe(measuring!!)
                bounds to probeNow?.let { platform.anchorBounds(it.anchor) }
            }
        if (epoch != startEpoch || !running) return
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
        val listDx = if (measured > 0) AnchorRules.median(xs, measured) else 0f
        val listDy = if (measured > 0) AnchorRules.median(ys, measured) else 0f
        val following = measured > 0 && (listDx != 0f || listDy != 0f)
        var changed = gone.isNotEmpty()
        var movedCovers = 0
        val next =
            patches.mapNotNull { patch ->
                val anchored = anchors[patch.trackId]
                when {
                    patch.trackId in gone -> null
                    patch.trackId in moved && anchored != null && (anchored.dx != 0f || anchored.dy != 0f) -> {
                        movedCovers++
                        patch.copy(box = OverlayLayout.shifted(patch.box, anchored.dx, anchored.dy))
                    }
                    patch.trackId !in moved && following && inside(patch.box, measuring) -> {
                        anchored?.shift(listDx, listDy)
                        patch.copy(box = OverlayLayout.shifted(patch.box, listDx, listDy))
                    }
                    else -> patch
                }
            }
        if (movedCovers > 0 || following) changed = true
        if (measured > 0 && measuring != null) {
            // The scroll is measured now: no unknown move, no fallback veil for it.
            if (unknownScrollPending && FrameMotion.sameRegion(unknownScrollRegion, measuring)) clearUnknownScroll()
            if (following) {
                motion = motion.then(FrameMotion(listDx, listDy, measuring))
                bands.add(measuring, listDx, listDy)
            }
        }
        motionStats.onAnchorRound(movedCovers, gone.size)
        if (gone.isNotEmpty()) requestCapture()
        if (changed) {
            patches = next
            if (gone.isNotEmpty()) patchesVersion++
            render()
        }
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
        if (analyzer != null && !systemUiInFront) {
            generation++
            scheduler.onScreenChanged(urgent = true)
        }
    }

    fun stop() {
        stopped = true
        seedJob?.cancel()
        scheduler.stop()
        treeScheduler.stop()
        redrawJob?.cancel()
        coverDeadlineJob?.cancel()
        cancelPatchTimers()
        clearUnknownScroll()
        clearAnchors()
        adCover = null
        setPatches(emptyList())
        show(OverlayScene.EMPTY)
        publishState()
    }

    private fun isAllowlisted(packageName: String?): Boolean =
        packageName != null && (packageName == ownPackage || packageName in settings?.shieldAllowlist.orEmpty())

    private fun requestCapture(urgent: Boolean = false) {
        if (running && analyzer != null) {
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
        generation++
        if (uncheckedSince == null) uncheckedSince = atMillis
        scheduleStaleCheck()
        var raised = false
        // A shown ad is not covered first on each change: fast checks cover it again (item 15, option B).
        if (structural && adCover == null && !coverFirst && !coverLapsed && riskIsHigh()) {
            // Cover first, then check (decision 0009): the shroud goes up on the event, before any
            // capture. Also while models load or are missing: fail closed (decision 0036).
            coverFirst = true
            coverFirstSince = clock.nowMillis()
            raised = true
            render()
            scheduleCoverDeadline()
        }
        if (shroudUp()) changesUnderShroud = true
        if (analyzer != null) scheduler.onScreenChanged(settle = motion, urgent = risk?.adHintActive(clock.nowMillis()) == true)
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

    /**
     * A cover-first shroud that no check confirms lasts at most the user's close-button delay
     * (decisions 0014, 0036). Then it drops, so a failing camera or model never traps the user.
     */
    private fun scheduleCoverDeadline() {
        coverDeadlineJob?.cancel()
        if (!coverFirst) return
        val wait = coverFirstSince + failClosedMillis() - clock.nowMillis()
        coverDeadlineJob =
            scope.launch {
                delay(wait.coerceAtLeast(0))
                if (!coverFirst) return@launch
                warn("cover-first shroud lifted unchecked after ${failClosedMillis()} ms", null)
                coverFirst = false
                coverLapsed = true
                render()
            }
    }

    private fun failClosedMillis(): Long = (settings?.closeButtonDelay ?: CloseButtonDelay.THIRTY).seconds * 1_000L

    private fun riskIsHigh(): Boolean = risk?.assess(clock.nowMillis())?.level == RiskLevel.HIGH

    private fun updateAdCover() {
        val screen = risk?.currentAdScreen
        // No analyzer: the ad stays covered until the close-button delay uncovers its edges (0014, 0036).
        if (screen != null && running && riskIsHigh()) {
            if (adCover == null || screen != adScreen) {
                adCover = AdCoverController(clock, settings!!.closeButtonDelay, screen.rewarded)
                adScreen = screen
                adWindow = windowId
                treeCloseButton = null
                glyphCloseButton = null
                coverFirst = false
            }
        } else if (adCover != null) {
            adCover?.onAdEnded()
            adCover = null
            adScreen = null
            adWindow = null
        }
    }

    private suspend fun captureAndAnalyze(): CaptureOutcome {
        val analyzer = analyzer ?: return CaptureOutcome.DONE
        // Android 11 to 13 would capture system UI itself. The app is checked when it is back.
        if (!running || systemUiInFront) return CaptureOutcome.DONE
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
        val window = if (apiLevel >= MIN_WINDOW_CAPTURE_API) windowId else null
        val shroudAtCapture = shroudReason()
        val result = platform.capture(window, allowFullScreen = shroudAtCapture == null, frame)
        if (!running || epoch != startEpoch) return CaptureOutcome.DONE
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
        val request =
            AnalysisRequest(
                target = settings.genderTarget,
                hideAllPeople = settings.hideAllPeople,
                style = HideStyle.forMode(settings.shieldMode),
                epoch = epoch,
                held = heldBoxes(),
                findCloseGlyph = adCover != null && treeCloseButton == null,
                motion = frameMotion,
                hideThreshold = settings.hideThreshold,
                marks = settings.showDetections,
                record = recorder != null,
            )
        var thumbnail: DebugThumbnail? = null
        val adSettling = adCover?.isSettling == true
        val analysis =
            try {
                withContext(inference) {
                    analyzer.analyze(frame, request).also {
                        // Before the next capture reuses the frame.
                        if (recorder != null) thumbnail = recorder.thumbnail(frame)
                        frameBlank = adSettling && BlankFrame.isBlank(frame)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: RuntimeException) {
                // A model that throws counts as a failed check: the cover stays (decision 0036).
                warn("detection failed", e)
                if (since != null) uncheckedSince = minOf(since, uncheckedSince ?: since)
                motion = frameMotion.then(motion)
                scheduleStaleCheck()
                return onCaptureFailed()
            }
        metrics.record(ShieldMetric.CAPTURE_TO_RESULT, uptime() - captureStart)
        recordStages(analysis.times)
        trace {
            "analysis: detected ${analysis.detected}, tracks ${analysis.people}, " +
                "hidden ${analysis.hidden.map { "${it.trackId}${if (it.confirmed) "" else "?"}" }}, shown ${analysis.shown}, " +
                "answers ${analysis.answers}, motion $frameMotion, " +
                "oldest change ${since?.let { captureStart - it }} ms before the capture, result after ${uptime() - captureStart} ms"
        }
        if (!running || epoch != startEpoch) return CaptureOutcome.DONE
        apply(analysis, startGeneration, settings, measureFrom = since.takeUnless { underShroud })
        if (analysis.times.finishedAtNanos > 0L) {
            metrics.record(ShieldMetric.STAGE_OVERLAY, nanosToMillis(System.nanoTime() - analysis.times.finishedAtNanos))
        }
        if (recorder != null) {
            val millis = uptime() - captureStart
            recorder.record(captureEntry(settings, request, analysis, window != null, frameMotion, shroudAtCapture, millis), thumbnail)
        }
        return CaptureOutcome.DONE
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

    /** [measureFrom]: event time of the oldest change this check covers, if the user could see it. */
    private fun apply(
        analysis: FrameAnalysis,
        startGeneration: Long,
        settings: FilterSettings,
        measureFrom: Long?,
    ) {
        val shownBefore = patches.mapTo(HashSet()) { it.trackId }
        heldValid = true
        // The content kept moving while the frame was checked: move the new boxes with it.
        val inFlight = motion
        setPatches(
            analysis.hidden.mapNotNull { person ->
                val box =
                    when {
                        inFlight.isNone || !inside(person.box, inFlight.region) -> person.box
                        inFlight.known -> OverlayLayout.shifted(person.box, inFlight.dx, inFlight.dy)
                        // Moved by an unknown distance: a blur would show old pixels; a cover stays until the next check.
                        mode == ShieldMode.BLUR -> return@mapNotNull null
                        else -> person.box
                    }
                Patch(person.trackId, box, person.blur)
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
        adCover?.let { checkAd(it, analysis, settings) }
        coverLapsed = false
        if (coverFirst && startGeneration == generation) coverFirst = false
        // Checks work. If newer changes still wait under the shroud, restart its unchecked timer.
        if (coverFirst) coverFirstSince = clock.nowMillis()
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
        val window = contentBounds()
        for (patch in patches) {
            val anchored = anchors[patch.trackId] ?: continue
            if (!AnchorRules.canHold(anchored.bounds, patch.box, window)) anchors.remove(patch.trackId)
        }
        bands.onChecked()
        if (scrolls == scrollsAtCapture) scrollVeil = null
        if (patches.any { it.trackId !in anchors && it.trackId !in unanchored } && anchors.size < MAX_ANCHORS) {
            lookupPending = true
            startAnchorLoop()
        }
    }

    /**
     * Item 15, option B (decisions 0011, 0014): a full-screen ad is covered when its screen opens,
     * then checked. It settles first (item 23): it is revealed only after its first 2 s and 3 checks
     * in a row with nobody to hide (no one, or only people shown after two sure answers) on frames
     * with content. A person who needs hiding (a target answer, or still unsure after two frames,
     * or anyone under All people) flags it: covered until the ad screen closes, also after a
     * reveal, where any hidden person flags it at once. A check also looks for an unlabeled close button.
     */
    private fun checkAd(
        ad: AdCoverController,
        analysis: FrameAnalysis,
        settings: FilterSettings,
    ) {
        val revealed = ad.state == CoverState.Revealed
        val hideAll = settings.hideAllPeople || settings.genderTarget == GenderTarget.BOTH
        when {
            // Item 23: a blank or black frame is the ad loading; it proves nothing.
            analysis.hidden.isEmpty() -> ad.onChecked(if (frameBlank && !revealed) CheckResult.UNSURE else CheckResult.SAFE)
            // Once shown, anyone who needs hiding covers the ad again, for good (item 15, option B).
            revealed || hideAll -> ad.onChecked(CheckResult.FLAGGED)
            analysis.hidden.any { it.rule == HideRule.TARGET_VOTE || it.settled } -> ad.onChecked(CheckResult.FLAGGED)
            // A person seen once may still be revealed: one more frame decides.
            else -> ad.onChecked(CheckResult.UNSURE)
        }
        // While the ad settles and while it shows, check it as often as Android allows (items 15, 23).
        if (!ad.isFlagged) requestCapture(urgent = true)
        if (treeCloseButton != null) return
        analysis.closeGlyph?.let {
            glyphCloseButton = it
            ad.onCloseButton(it)
        }
    }

    private fun onProtectedScreen() {
        protectedScreen = coverProtectedScreens
        if (!coverProtectedScreens) {
            // Leave protected screens alone (decision 0005): nothing to check, nothing to cover.
            setPatches(emptyList())
            coverFirst = false
        }
        render()
    }

    /**
     * Fail closed (decision 0036): the cover stays and the capture is retried until the deadline.
     * Boxes after an unchecked change are retried too, until they expire (decision 0039).
     */
    private fun onCaptureFailed(): CaptureOutcome =
        if (coverFirst || (patches.isNotEmpty() && uncheckedSince != null)) CaptureOutcome.RETRY else CaptureOutcome.DONE

    private fun requestTree(atMillis: Long) {
        val pkg = foregroundPackage ?: return
        val rules = rules ?: return
        val smartTriggers =
            mode == ShieldMode.SMART_STRICT &&
                apiLevel >= RiskEvaluator.MIN_COVER_FIRST_API &&
                (rules.hasSponsoredRules(pkg) || rules.hasShortVideoRules(pkg))
        if (adCover != null || smartTriggers) {
            if (treeEventsSince == null) treeEventsSince = atMillis
            treeScheduler.onScreenChanged()
        }
    }

    private suspend fun readTree(): CaptureOutcome {
        val since = treeEventsSince ?: uptime()
        treeEventsSince = null
        val snapshot = withContext(treeDispatcher) { platform.snapshotTree() } ?: return CaptureOutcome.DONE
        if (!running || snapshot.packageName != foregroundPackage) return CaptureOutcome.DONE
        val wasHigh = riskIsHigh()
        risk?.onEvent(RiskEvent.TreeSnapshot(clock.nowMillis(), snapshot.packageName, snapshot.root))
        val ad = adCover
        if (ad != null && closeFinder != null) {
            val screen = platform.screenBounds
            val button = closeFinder.best(snapshot.root, screen.width.toInt(), screen.height.toInt())?.bounds
            treeCloseButton = button
            if (button != null || glyphCloseButton == null) ad.onCloseButton(button ?: glyphCloseButton)
        }
        if (!wasHigh && riskIsHigh() && adCover == null) {
            // A Sponsored label or a Reel just appeared: cover now, check, then reveal.
            if (onScreenChange(structural = true, since)) metrics.record(ShieldMetric.COVER_AFTER_CHECK, uptime() - since)
        } else {
            render()
        }
        return CaptureOutcome.DONE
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
            when (state) {
                CoverState.Covered, is CoverState.RewardedCountdown -> return Shroud(bounds, ShroudReason.AD, label = label)
                is CoverState.CloseButtonCutout ->
                    return Shroud(bounds, ShroudReason.AD, listOfNotNull(OverlayLayout.cutoutRect(state.bounds, bounds)), label)
                CoverState.EdgesUncovered -> return Shroud(OverlayLayout.edgesUncovered(bounds), ShroudReason.AD, label = label)
                CoverState.Revealed, CoverState.Ended -> Unit
            }
        }
        return if (coverFirst) Shroud(bounds, ShroudReason.COVER_FIRST, label = ShroudLabels.coverFirst(mode)) else null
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
            heldFrames = emptyMap()
            heldValid = false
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
        val visible =
            patches.mapNotNull { p ->
                // A cover is cut where the scroller cuts the view it follows (item 16).
                val cut = anchors[p.trackId]?.clip()
                val inside = if (cut == null) clip else OverlayLayout.intersect(cut, clip) ?: return@mapNotNull null
                OverlayLayout.patchRect(p.box, inside)?.let { p.copy(box = it) }
            }
        val debug =
            if (settings?.showDetections == true) {
                marks.mapNotNull { m -> OverlayLayout.intersect(m.box, clip)?.let { m.copy(box = it) } }
            } else {
                emptyList()
            }
        val veils = veilRects(clip)
        timeVeil(veils.isNotEmpty())
        show(OverlayScene(HideStyle.forMode(mode), visible, currentShroud(area), debug, veils))
        scheduleRedraw()
    }

    /** Item 16: the entering bands and the whole-view fallback veil, inside [clip]. */
    private fun veilRects(clip: BoundingBox): List<BoundingBox> {
        val whole = scrollVeil
        if (whole == null && bands.isEmpty) return emptyList()
        val rects = if (whole != null) listOf(whole) else bands.rects()
        return rects.mapNotNull { OverlayLayout.intersect(it, clip) }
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

    /** Ad covers change with time: edges uncover, countdowns tick. */
    private fun scheduleRedraw() {
        redrawJob?.cancel()
        val ad = adCover ?: return
        val state = ad.state
        val next = ad.nextChangeAtMillis
        val wait =
            when {
                state is CoverState.RewardedCountdown -> (state.remainingMillis - 1) % 1_000 + 1
                // Item 18: the label counts the seconds until the edges open.
                state == CoverState.Covered && next != null -> (next - clock.nowMillis() - 1) % 1_000 + 1
                else -> next?.let { it - clock.nowMillis() } ?: return
            }
        redrawJob =
            scope.launch {
                delay(wait.coerceAtLeast(1))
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
            analyzer == null -> if (modelsMissing) SkipReason.MODELS_MISSING else SkipReason.MODELS_LOADING
            scheduler.capturing -> SkipReason.CAPTURE_IN_FLIGHT
            scheduler.rateLimited -> SkipReason.RATE_LIMIT
            else -> null
        }

    /** Item 25 (debug mode): `skip <reason> <package>`, rate-limited ([SkipLog]). */
    private fun logSkip(
        packageName: String?,
        reason: SkipReason? = null,
    ) {
        val sink = debug?.takeIf { it.recording } ?: return
        val why = reason ?: skipReason(packageName) ?: return
        skips.line(why, packageName, foregroundPackage, uptime())?.let(sink::note)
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

        /** Item 16: views covers follow are read at most this often: about 20 times a second. */
        const val ANCHOR_INTERVAL_MILLIS = 50L

        /** Item 16: views read per round; the others move with the measured scroll until their turn. */
        const val MAX_ANCHOR_READS = 4

        /** Item 16: covers that follow a view, at most. Each costs one read per round. */
        const val MAX_ANCHORS = 8

        /** Item 16: views measure a scroll with no distance for this long after its last event. */
        const val MEASURE_WINDOW_MILLIS = 500L

        /** Item 16: an unknown scroll waits for a measurement at most this many more grace periods. */
        const val MAX_SCROLL_WAITS = 3

        /** Item 16: a move of more than this share of the screen in one round is a reused view, not a scroll. */
        const val MAX_JUMP_SHARE = 0.5f

        /** Item 16: an unmeasured scroll with no cover in its view veils this share at both ends. */
        const val FIXED_BAND_SHARE = 0.25f

        /** Element-tree reads cost many IPC calls; at most two a second. */
        const val TREE_INTERVAL_MILLIS = 500L
        const val TREE_DEBOUNCE_MILLIS = 150L
    }
}
