package com.ghadd.feature.shield

import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.CloseButtonDelay
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.RiskLevel
import com.ghadd.core.model.ShieldMode
import com.ghadd.core.policy.AdCoverController
import com.ghadd.core.policy.AdRules
import com.ghadd.core.policy.AdScreenMatch
import com.ghadd.core.policy.Clock
import com.ghadd.core.policy.CloseButtonFinder
import com.ghadd.core.policy.CoverState
import com.ghadd.core.policy.RiskEvaluator
import com.ghadd.core.policy.RiskEvent
import com.ghadd.core.policy.UiNode
import com.ghadd.feature.shield.report.CaptureEntry
import com.ghadd.feature.shield.report.DebugSink
import com.ghadd.feature.shield.report.DebugThumbnail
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
}

/**
 * The shield pipeline (decisions 0005, 0006, 0009, 0011, 0014, 0021, 0029):
 * accessibility events, then [CaptureScheduler], capture, [FrameAnalyzer] on the inference
 * thread, then the overlay. Smart Strict cover-first and the ad cover run here too.
 *
 * Main thread only, except the work it sends to [inference] and [treeDispatcher].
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

    /** System UI or the keyboard covers the front app ([ShieldWindows.systemUiInFront]). Nothing is drawn. */
    private var systemUiInFront = false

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
        screenOn = on
        refresh()
        requestCapture()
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
     * In front: our overlay would sit on top of it, so it draws nothing at once, and nothing is
     * checked. Boxes and tracks stay. Gone: the app's covers come back at once, and a capture
     * confirms them like after any change (decisions 0006, 0039).
     */
    fun setSystemUiInFront(
        inFront: Boolean,
        atMillis: Long = uptime(),
    ) {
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
        if (stopped || !isAppWindow) return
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
        this.windowId = windowId
        heldValid = false
        protectedScreen = false
        coverLapsed = false
        risk?.onEvent(RiskEvent.WindowChanged(clock.nowMillis(), packageName, className))
        val adBefore = adCover
        updateAdCover()
        refresh()
        if (!running) return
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
        if (packageName != foregroundPackage || !running || systemUiInFront) return
        this.windowId = windowId
        if (onScreenChange(structural, atMillis)) metrics.record(ShieldMetric.COVER_FIRST, uptime() - atMillis)
        requestTree(atMillis)
    }

    /**
     * `TYPE_VIEW_SCROLLED`. [dx] and [dy] are the content's scroll in pixels, or null when Android
     * did not report them. [container] is the scrolled view's bounds, if known.
     */
    fun onScrolled(
        packageName: String,
        dx: Int?,
        dy: Int?,
        container: BoundingBox?,
        atMillis: Long = uptime(),
    ) {
        if (packageName != foregroundPackage || !running || systemUiInFront) return
        risk?.onEvent(RiskEvent.Scrolled(clock.nowMillis(), packageName))
        if (dx != null && dy != null) onKnownScroll(dx, dy, container) else onUnknownScroll(container)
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
        render()
    }

    private fun onUnknownScroll(container: BoundingBox?) {
        if (measuredScrollers.any { FrameMotion.sameRegion(it, container) }) return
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
     * The scroll's distance stayed unknown. Boxes in that view can no longer be placed: blur
     * patches show old pixels in the wrong place, so they go; covers stay until the next check.
     */
    private fun resolveUnknownScroll() {
        if (!unknownScrollPending) return
        val region = unknownScrollRegion
        clearUnknownScroll()
        motion = motion.then(FrameMotion.unknown(region))
        heldValid = false
        if (mode == ShieldMode.BLUR) {
            val kept = patches.filterNot { inside(it.box, region) }
            if (kept.size != patches.size) {
                setPatches(kept)
                render()
            }
        }
    }

    private fun clearUnknownScroll() {
        unknownScrollPending = false
        unknownScrollRegion = null
        unknownScrollJob?.cancel()
        unknownScrollJob = null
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
        scheduler.stop()
        treeScheduler.stop()
        redrawJob?.cancel()
        coverDeadlineJob?.cancel()
        cancelPatchTimers()
        clearUnknownScroll()
        adCover = null
        setPatches(emptyList())
        show(OverlayScene.EMPTY)
        publishState()
    }

    private fun isAllowlisted(packageName: String?): Boolean =
        packageName != null && (packageName == ownPackage || packageName in settings?.shieldAllowlist.orEmpty())

    private fun requestCapture() {
        if (running && analyzer != null) {
            generation++
            scheduler.onScreenChanged()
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
        if (structural && !adCovering() && !coverFirst && !coverLapsed && riskIsHigh()) {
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
        return state != CoverState.Ended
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
        val startGeneration = generation
        val startEpoch = epoch
        resolveUnknownScroll()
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
        val analysis =
            try {
                withContext(inference) {
                    analyzer.analyze(frame, request).also {
                        // Before the next capture reuses the frame.
                        if (recorder != null) thumbnail = recorder.thumbnail(frame)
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
        adCover?.let { checkAd(it, analysis) }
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
     * A covered ad stays covered until its screen closes, whatever a capture shows (item 15b): its
     * first frames are often blank. A check only looks for an unlabeled close button (decision 0014).
     */
    private fun checkAd(
        ad: AdCoverController,
        analysis: FrameAnalysis,
    ) {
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
        if (protectedScreen) return Shroud(bounds, ShroudReason.PROTECTED_SCREEN)
        val ad = adCover
        if (ad != null) {
            when (val state = ad.state) {
                CoverState.Covered -> return Shroud(bounds, ShroudReason.AD)
                is CoverState.CloseButtonCutout ->
                    return Shroud(bounds, ShroudReason.AD, listOfNotNull(OverlayLayout.cutoutRect(state.bounds, bounds)))
                CoverState.EdgesUncovered -> return Shroud(OverlayLayout.edgesUncovered(bounds), ShroudReason.AD)
                is CoverState.RewardedCountdown ->
                    return Shroud(bounds, ShroudReason.AD, countdownSeconds = OverlayLayout.countdownSeconds(state.remainingMillis))
                CoverState.Ended -> Unit
            }
        }
        return if (coverFirst) Shroud(bounds, ShroudReason.COVER_FIRST) else null
    }

    private fun refresh() {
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
        val visible = patches.mapNotNull { p -> OverlayLayout.patchRect(p.box, clip)?.let { p.copy(box = it) } }
        val debug =
            if (settings?.showDetections == true) {
                marks.mapNotNull { m -> OverlayLayout.intersect(m.box, clip)?.let { m.copy(box = it) } }
            } else {
                emptyList()
            }
        show(OverlayScene(HideStyle.forMode(mode), visible, currentShroud(area), debug))
        scheduleRedraw()
    }

    private fun show(scene: OverlayScene) {
        if (scene == lastScene) return
        lastScene = scene
        platform.render(scene)
    }

    /** Ad covers change with time: edges uncover, countdowns tick. */
    private fun scheduleRedraw() {
        redrawJob?.cancel()
        val ad = adCover ?: return
        val state = ad.state
        val wait =
            if (state is CoverState.RewardedCountdown) {
                (state.remainingMillis - 1) % 1_000 + 1
            } else {
                ad.nextChangeAtMillis?.let { it - clock.nowMillis() } ?: return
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

        /** Element-tree reads cost many IPC calls; at most two a second. */
        const val TREE_INTERVAL_MILLIS = 500L
        const val TREE_DEBOUNCE_MILLIS = 150L
    }
}
