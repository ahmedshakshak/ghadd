package com.ghadd.feature.shield

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.provider.Settings.Secure.DEFAULT_INPUT_METHOD
import android.util.Log
import android.view.Display
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.ghadd.core.detection.GpuCrashGuard
import com.ghadd.core.detection.ModelAvailability
import com.ghadd.core.detection.ModelSpec
import com.ghadd.core.detection.ModelStore
import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.detection.litert.DetectionModels
import com.ghadd.core.detection.litert.GpuGenderModel
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.GenderModelStatus
import com.ghadd.core.model.GpuGenderChoice
import com.ghadd.core.model.GpuGenderSkip
import com.ghadd.core.policy.AdRules
import com.ghadd.core.policy.Clock
import com.ghadd.core.policy.UiNode
import com.ghadd.feature.shield.pause.FrameMask
import com.ghadd.feature.shield.pause.PauseButton
import com.ghadd.feature.shield.report.AccessibilityTextReader
import com.ghadd.feature.shield.report.ChipIdentity
import com.ghadd.feature.shield.report.DebugRecorder
import com.ghadd.feature.shield.report.ModelState
import com.ghadd.feature.shield.report.ScreenText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/**
 * Wires [ShieldController] to Android: accessibility events, screenshots, the element tree, the
 * overlay, settings, DNS hints and screen on/off. One per connected service.
 *
 * Threads: main for events and drawing; one "ghadd-shield" thread for screenshot conversion and
 * inference (LiteRT and GPU contexts stay on the thread that made them); one for tree reads. On a
 * slow phone, one "ghadd-gpu-model" thread compiles and runs the gender model for the graphics chip
 * (decision 0057).
 */
internal class ShieldRuntime(
    private val service: AccessibilityService,
    private val host: ShieldHost,
) : ShieldPlatform {
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "ghadd-shield").apply { isDaemon = true } }
    private val inference = executor.asCoroutineDispatcher()
    private val screenshotExecutor = DropWhenClosedExecutor(executor)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val treeDispatcher = Dispatchers.Default.limitedParallelism(1)

    /** Item 16: finds and reads the views covers follow, apart from the slow full-tree reads. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val anchorDispatcher = Dispatchers.Default.limitedParallelism(1)

    /** Item 16: the view that scrolled last, for [scrollProbe]. Set on the main thread, read on the anchor thread. */
    @Volatile
    private var lastScrollSource: AccessibilityNodeInfo? = null
    private val scope =
        CoroutineScope(
            SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, e -> Log.e(TAG, "shield error", e) },
        )

    private val renderer = OverlayRenderer(service) { pauseButton.raise() }

    /** Decision 0060: brings an ad peek's covers back the moment Android answers. */
    private val mainHandler = Handler(Looper.getMainLooper())

    /** Decision 0058: the floating pause button. Its own window; the controller never hears of it. */
    private val pauseButton = PauseButton(service, host.settingsRepository, host.darkAppearance)
    private val metrics = ShieldDiagnostics.metrics
    private val report = ShieldDiagnostics.report

    /** `adb shell setprop log.tag.GhaddShield DEBUG` turns on capture and scroll logs. */
    private val debug: Boolean get() = Log.isLoggable(TAG, Log.DEBUG)
    private val windowManager = service.getSystemService(WindowManager::class.java)

    /** Inference thread only. */
    private val frameReader = FrameReader()

    /** Inference thread only. */
    private var models: DetectionModels? = null

    /** Where each model runs, for logs and reports: "detector cpu, classifier cpu, ...". */
    @Volatile
    private var backend: String = "none"

    /** Decision 0055: one run of the gender model in use, in ms. Null before the models open. */
    @Volatile
    private var genderModelMillis: Long? = null

    private val modelStore: ModelStore by lazy { ModelStore.create(service) }

    /** Decision 0057: the phone's chip, from public build fields. Reports and the log name it. */
    private val chip =
        ChipIdentity(
            socManufacturer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MANUFACTURER else null,
            socModel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else null,
            hardware = Build.HARDWARE,
        )

    private var cachedWindow: Pair<Int, BoundingBox>? = null

    /** The last [ShieldWindows.overApp] answer sent to the controller, and when it was read. */
    private var systemUiInFront = false
    private var windowsReadAt = 0L

    /** Item 21: ids of share-sheet and picker windows named by their window events. Main thread. */
    private val pickerWindows = LinkedHashSet<Int>()

    /** Item 21: each app window's package by id, read once per window (ids are not reused). Main thread. */
    private val windowPackages =
        object : LinkedHashMap<Int, String>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, String>): Boolean = size > MAX_KNOWN_WINDOWS
        }
    private var screenshots = 0
    private var cachedScreen: BoundingBox? = null
    private var cachedGeometry: ScreenGeometry? = null
    private var geometryReadAt = 0L

    /** Debug reports (decision 0046): null when the app offers none. */
    private val recorder: DebugRecorder? =
        host.debugReports?.let { store -> DebugRecorder(store, backend = { backend }, screenText = ::readScreenText) }

    private val controller =
        ShieldController(
            scope = scope,
            inference = inference,
            treeDispatcher = treeDispatcher,
            clock = Clock { SystemClock.elapsedRealtime() },
            uptime = { SystemClock.uptimeMillis() },
            // Decision 0060: a debug build may act as Android 13. Real API checks below still read SDK_INT.
            apiLevel = host.shieldApiLevel,
            rules = loadAdRules(service, host),
            platform = this,
            ownPackage = service.packageName,
            publish = ShieldStatus::set,
            appInFront = ShieldStatus::setLastApp,
            metrics = metrics,
            warn = { message, e -> Log.w(TAG, message, e) },
            trace = { message -> if (debug) Log.d(TAG, message()) },
            info = { Log.i(TAG, it) },
            // Read on each change of front app: the user can pick another launcher at any time.
            homeScreen = { ShieldWindows.isNoAppInFront(it, homePackages(service)) },
            debug = recorder,
            anchorDispatcher = anchorDispatcher,
            motionStats = ShieldDiagnostics.motion,
            frames = MotionSwitches.pacer,
            predict = { !MotionSwitches.baseline() },
            adCoverAllowed = host.adCoverAllowed,
            report = report,
        )

    private val screenReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                val on = intent.action == Intent.ACTION_SCREEN_ON
                // The pause timer is a plain delay and stops in deep sleep; check the clock on wake.
                if (on) ShieldStatus.expirePause(System.currentTimeMillis())
                controller.onScreenOn(on)
            }
        }

    fun start() {
        report.models = ModelState.Loading
        controller.onScreenOn(service.getSystemService(PowerManager::class.java).isInteractive)
        // After a rebind the user is already in some app; no window change will name it (review 2026-12-16).
        // Item 25: until the window list can name it, the controller tries again.
        controller.seedFrontApp()
        updateSystemUiInFront()
        val filter =
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
        ContextCompat.registerReceiver(service, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        host.settingsRepository.settings
            .onEach(controller::updateSettings)
            .catch { Log.e(TAG, "settings stream failed", it) }
            .launchIn(scope)
        host.coverProtectedScreens
            .onEach(controller::setCoverProtectedScreens)
            .catch { Log.e(TAG, "protected-screen setting failed", it) }
            .launchIn(scope)
        host.adHintSource.events
            .filter { it.isAd }
            .onEach { controller.onAdHint(it.queryName) }
            .catch { Log.w(TAG, "ad hints stopped", it) }
            .launchIn(scope)
        scope.launch {
            ShieldStatus.pause.collectLatest { pause ->
                controller.setUserPause(pause)
                val until = pause?.untilMillis ?: return@collectLatest
                delay(until - System.currentTimeMillis())
                ShieldStatus.expirePause(System.currentTimeMillis())
            }
        }
        scope.launch { loadModels() }
        pauseButton.start()
    }

    fun stop() {
        controller.stop()
        scope.cancel()
        report.models = ModelState.Off
        ShieldStatus.setGenderModelMillis(null)
        pauseButton.stop()
        ShieldStatus.setGenderModel(null)
        renderer.detach()
        recorder?.close()
        try {
            service.unregisterReceiver(screenReceiver)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "screen receiver was not registered", e)
        }
        // Release models on the thread that created them, then end it.
        executor.execute {
            models?.close()
            models = null
            frameReader.close()
        }
        executor.shutdown()
    }

    fun onEvent(event: AccessibilityEvent) {
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            // The shade, quick settings or the lock screen came or went (bug A). Such events carry no package.
            // A rotation or a new navigation mode also comes as a windows change.
            cachedWindow = null
            cachedGeometry = null
            updateSystemUiInFront()
            endClosedAd()
            return
        }
        val pkg = event.packageName?.toString() ?: return
        // While system UI is said to be in front, other events check again, so a missed windows
        // event cannot keep the covers off.
        if (systemUiInFront &&
            pkg != ShieldWindows.SYSTEM_UI &&
            !ShieldWindows.isSystemPicker(pkg) &&
            SystemClock.uptimeMillis() - windowsReadAt >= RECHECK_MILLIS
        ) {
            updateSystemUiInFront()
        }
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                cachedWindow = null
                cachedGeometry = null
                val className = event.className?.toString().orEmpty()
                val windowId = resolveWindowId(event.windowId)
                // Item 21: a share sheet or picker is system UI. Only an event's own window id names it.
                if (event.windowId >= 0 && ShieldWindows.isSystemPicker(pkg, className)) rememberPicker(event.windowId)
                controller.onWindowChanged(pkg, className, windowId, isAppWindow(pkg, windowId, className), event.eventTime)
                updateSystemUiInFront()
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                val types = event.contentChangeTypes
                val structural =
                    types == AccessibilityEvent.CONTENT_CHANGE_TYPE_UNDEFINED ||
                        types and AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE != 0
                val windowId = resolveWindowId(event.windowId)
                controller.onContentChanged(pkg, windowId, structural, event.eventTime) { isAppWindow(pkg, windowId) }
            }
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                val dx = event.scrollDeltaX
                val dy = event.scrollDeltaY
                val known = dx != UNDEFINED_DELTA && dy != UNDEFINED_DELTA && !MotionSwitches.framesOnly()
                val source = sourceBounds(event)
                if (debug) {
                    val age = SystemClock.uptimeMillis() - event.eventTime
                    Log.d(TAG, "scrolled $pkg ${event.className} delta ($dx, $dy) y=${event.scrollY} age $age ms source $source")
                }
                controller.onScrolled(pkg, dx.takeIf { known }, dy.takeIf { known }, source, event.eventTime)
            }
            else -> Unit
        }
    }

    private suspend fun loadModels() {
        var analyzer: FrameAnalyzer? = null
        var spec: ModelSpec? = null
        var missing = "models do not load"
        try {
            analyzer =
                withContext(inference) {
                    when (val availability = modelStore.load()) {
                        is ModelAvailability.Missing -> {
                            Log.w(TAG, "models missing: ${availability.reason}")
                            missing = availability.reason
                            null
                        }
                        is ModelAvailability.Ready ->
                            ShieldModels.openOrNull({
                                Log.e(TAG, "models do not load", it)
                                missing = "models do not load: $it"
                            }) {
                                val faceError: (Exception) -> Unit = { Log.w(TAG, "face path off: the face models do not load", it) }
                                val opened = DetectionModels.open(availability, onFaceError = faceError)
                                models = opened
                                backend =
                                    ShieldModels.backend(
                                        opened.detector.accelerator,
                                        opened.classifier.accelerator,
                                        opened.faceDetector?.accelerator,
                                        opened.faceGender?.accelerator,
                                        sharedEncoder = availability.spec.faceSharesEncoder,
                                    )
                                genderModelMillis = opened.genderModelMillis
                                spec = availability.spec
                                Log.i(TAG, "models ready (${availability.origin}): $backend")
                                // With the face path, the face and body heads share one encoder (decision 0043).
                                FrameAnalyzer(opened.detector, opened.personGender)
                            }
                    }
                }
        } finally {
            // Even a fatal error must not leave the shield "loading models" for good (decision 0036).
            val ready = analyzer
            // A stopped runtime leaves the state to the next one.
            if (scope.isActive) {
                report.models = if (ready != null) ModelState.Ready(backend, genderModelMillis) else ModelState.Missing(missing)
                ShieldStatus.setGenderModelMillis(if (ready != null) genderModelMillis else null)
            }
            if (ready != null) {
                controller.onModelsReady(ready, genderModelMillis)
                Log.i(TAG, controller.lightModeLine())
                // The shield runs on the default models from here. The graphics chip comes after, if at all.
                spec?.let { tryGpuGender(it, ready) }
            } else {
                controller.onModelsMissing()
            }
            // Decision 0058: with no models, a tap on the pause button opens Ghadd.
            pauseButton.setModelsMissing(ready == null)
        }
    }

    /**
     * Decision 0057: on a slow phone, prepares the gender model for the graphics chip in the
     * background, then switches the analyzer to it if it is faster. A fast phone never loads the file.
     * A missing file downloads on Wi-Fi first; the attempt runs when it lands, with no restart.
     * [redownloads]: how often a file that fails its hash may download again in this start.
     */
    private fun tryGpuGender(
        spec: ModelSpec,
        analyzer: FrameAnalyzer,
        redownloads: Int = 1,
    ) {
        scope.launch { tryGpuGenderNow(spec, analyzer, redownloads) }
    }

    private suspend fun tryGpuGenderNow(
        spec: ModelSpec,
        analyzer: FrameAnalyzer,
        redownloads: Int,
    ) {
        val measured = genderModelMillis
        val forced = host.forceSlowGenderModel
        if (forced) Log.i(TAG, "gender gpu variant: acting as a slow phone (debug switch)")
        val defaultMillis = if (forced) maxOf(measured ?: 0L, FORCED_SLOW_MILLIS) else measured
        val downloads = host.gpuModelDownloads
        // Keeps the verdict for the download job and cleans up old files: disk work.
        val wait = downloads?.let { withContext(Dispatchers.IO) { it.onShieldStart(defaultMillis) } }
        if (!GpuGenderChoice.shouldTry(defaultMillis)) {
            return gpuGenderDone(GenderModelStatus(skip = GpuGenderSkip.FAST_PHONE, defaultMillis = defaultMillis))
        }
        if (spec.gpu == null) {
            val detail = GenderModelStatus.trimDetail(spec.gpuProblem ?: ModelStore.NO_GPU_SECTION)
            return gpuGenderDone(GenderModelStatus(skip = GpuGenderSkip.NO_FILE, detail = detail, defaultMillis = defaultMillis))
        }
        if (downloads != null && wait != null) {
            gpuGenderDone(GenderModelStatus(skip = GpuGenderSkip.WAITING_FOR_DOWNLOAD, defaultMillis = defaultMillis))
            // The default model keeps running. The attempt starts when the file is in place.
            downloads.awaitFile(wait)
            return tryGpuGenderNow(spec, analyzer, redownloads)
        }
        publishGenderModel(GenderModelStatus(preparing = true, defaultMillis = defaultMillis))
        if (attemptGpuGender(spec, analyzer, defaultMillis, retryOnNoFile = downloads != null && redownloads > 0)) {
            // The store deleted a downloaded file that failed its hash. Download it again.
            tryGpuGenderNow(spec, analyzer, redownloads - 1)
        }
    }

    /** The attempt itself. True when it found no usable file and [retryOnNoFile] allows a new download. */
    private suspend fun attemptGpuGender(
        spec: ModelSpec,
        analyzer: FrameAnalyzer,
        defaultMillis: Long?,
        retryOnNoFile: Boolean,
    ): Boolean {
        // GPU contexts stay on the thread that made them: this thread compiles the model and runs it.
        val thread = Executors.newSingleThreadExecutor { Thread(it, "ghadd-gpu-model").apply { isDaemon = true } }
        var prepared: GpuGenderModel? = null
        var adopted = false
        var error: Throwable? = null
        try {
            // Not cancellable: a compile in native code cannot stop, and the model it makes must be closed.
            val attempt =
                withContext(NonCancellable + thread.asCoroutineDispatcher()) {
                    ShieldModels.openOrNull({ error = it }) {
                        GpuGenderModel.prepare(
                            store = modelStore,
                            spec = spec,
                            defaultMillis = defaultMillis,
                            guard = GpuCrashGuard(File(service.noBackupFilesDir, GpuModelDownloads.ATTEMPT_MARKER)),
                            versionCode = versionCode(service).toLong(),
                            thread = thread,
                        )
                    }
                }
            prepared = attempt?.model
            var status =
                attempt?.status
                    ?: GenderModelStatus(
                        skip = GpuGenderSkip.COMPILE_FAILED,
                        detail = GenderModelStatus.trimDetail(error?.toString()),
                        defaultMillis = defaultMillis,
                        backend = GpuGenderModel.BACKEND,
                    )
            val model = prepared
            if (model != null) {
                val failure =
                    try {
                        // On the inference thread no capture is in the middle of the default model.
                        withContext(inference) {
                            val opened = models ?: return@withContext
                            opened.useGpuGender(model) {
                                analyzer.useClassifier(it)
                                adopted = true
                            }
                            backend =
                                ShieldModels.backend(
                                    opened.detector.accelerator,
                                    opened.classifier.accelerator,
                                    opened.faceDetector?.accelerator,
                                    opened.faceGender?.accelerator,
                                    sharedEncoder = true,
                                )
                            genderModelMillis = opened.genderModelMillis
                        }
                        null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: RuntimeException) {
                        Log.w(TAG, "gender gpu variant: the switch failed", e)
                        e
                    }
                if (!adopted) {
                    // No failure: the runtime stopped and closed its models.
                    if (failure == null) return false
                    val detail = GenderModelStatus.trimDetail("the switch failed: $failure")
                    status = status.copy(gpu = false, skip = GpuGenderSkip.COMPILE_FAILED, detail = detail)
                }
            }
            // The store deleted a downloaded file that failed its hash. Download it again.
            if (status.skip == GpuGenderSkip.NO_FILE && retryOnNoFile) {
                Log.i(TAG, ShieldModels.gpuGenderLine(status, chip))
                return true
            }
            gpuGenderDone(status)
            if (adopted) {
                val millis = genderModelMillis ?: return false
                ShieldStatus.setGenderModelMillis(millis)
                controller.onGpuGenderModel(millis)
                Log.i(TAG, controller.lightModeLine())
            }
        } finally {
            if (!adopted) {
                prepared?.close()
                thread.shutdown()
            }
        }
        return false
    }

    /** Decision 0057: one log line per attempt, and the state for reports and Diagnostics. */
    private fun gpuGenderDone(status: GenderModelStatus) {
        Log.i(TAG, ShieldModels.gpuGenderLine(status, chip))
        publishGenderModel(status)
    }

    private fun publishGenderModel(status: GenderModelStatus) {
        // A stopped runtime leaves the state to the next one.
        if (!scope.isActive) return
        report.models = ModelState.Ready(backend, genderModelMillis, status, chip)
        ShieldStatus.setGenderModel(status)
    }

    override val screenBounds: BoundingBox get() = geometry().screen

    override val appArea: BoundingBox get() = geometry().appArea

    override val density: Float get() = service.resources.displayMetrics.density

    /**
     * The display and its app area, from one call to Android. Kept while windows do not change, at
     * most [GEOMETRY_MAX_AGE_MILLIS]: covers follow scrolls up to 20 times a second (item 16).
     */
    private fun geometry(): ScreenGeometry {
        val now = SystemClock.uptimeMillis()
        cachedGeometry?.let { if (now - geometryReadAt < GEOMETRY_MAX_AGE_MILLIS) return it }
        val metrics = windowManager.maximumWindowMetrics
        val bounds = metrics.bounds
        val screen = BoundingBox(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat())
        // Item 14: covers stop at the status bar and the navigation bar, shown or hidden.
        val bars = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars())
        val area = OverlayLayout.appArea(screen, bars.left.toFloat(), bars.top.toFloat(), bars.right.toFloat(), bars.bottom.toFloat())
        if (screen != cachedScreen) {
            cachedScreen = screen
            cachedWindow = null
        }
        val geometry = ScreenGeometry(screen, area)
        if (debug && geometry != cachedGeometry) Log.d(TAG, "screen $screen app area $area")
        cachedGeometry = geometry
        geometryReadAt = now
        return geometry
    }

    private data class ScreenGeometry(
        val screen: BoundingBox,
        val appArea: BoundingBox,
    )

    override fun windowBounds(windowId: Int): BoundingBox? {
        cachedWindow?.let { (id, box) -> if (id == windowId) return box }
        val box =
            withWindows { windows ->
                windows.firstOrNull { it.id == windowId }?.let { window ->
                    val rect = Rect()
                    window.getBoundsInScreen(rect)
                    AccessibilityNodeReader.boxOf(rect)
                }
            } ?: return null
        cachedWindow = windowId to box
        return box
    }

    override suspend fun capture(
        windowId: Int?,
        allowFullScreen: Boolean,
        frame: PixelFrame,
    ): CaptureResult {
        if (debug && ++screenshots % SUMMARY_EVERY == 0) {
            Log.d(TAG, metrics.summary().joinToString("; ") { "${it.metric} n=${it.count} p50=${it.p50Millis} p95=${it.p95Millis}" })
            Log.d(TAG, ShieldDiagnostics.motion.summary())
        }
        if (windowId != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // Fresh bounds for every capture: bounds read during an opening animation are wrong
            // for the rest of the window's life (bug E, decision 0039).
            cachedWindow = null
            cachedGeometry = null
            val bounds = windowBounds(windowId)
            if (debug) Log.d(TAG, "capture window $windowId bounds $bounds screen $screenBounds")
            if (bounds != null) {
                val result = captureWindow(windowId, bounds, frame)
                if (result != CaptureResult.FAILED || !allowFullScreen) return result
            } else if (!allowFullScreen) {
                return CaptureResult.FAILED
            }
        }
        return captureDisplay(frame)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private suspend fun captureWindow(
        windowId: Int,
        bounds: BoundingBox,
        frame: PixelFrame,
    ): CaptureResult =
        suspendCancellableCoroutine { continuation ->
            val callback = ScreenshotCallback(bounds, screenBounds, includesOverlay = false, frame) { continuation.resume(it) }
            service.takeScreenshotOfWindow(windowId, screenshotExecutor, callback)
        }

    private suspend fun captureDisplay(frame: PixelFrame): CaptureResult =
        suspendCancellableCoroutine { continuation ->
            // The whole display includes our own overlay (Android 11 to 13).
            val callback = ScreenshotCallback(null, screenBounds, includesOverlay = true, frame) { continuation.resume(it) }
            service.takeScreenshot(Display.DEFAULT_DISPLAY, screenshotExecutor, callback)
        }

    /**
     * Decision 0060: the display screenshot of an ad peek. The peek lifted every cover, so the
     * frame does not count as showing the overlay. The pause button is still painted out.
     * [onRequested] runs here, on the main thread, once the request went out. [onAnswered] goes
     * to the front of the main thread's queue when Android answers.
     */
    override suspend fun capturePeek(
        frame: PixelFrame,
        onRequested: () -> Unit,
        onAnswered: () -> Unit,
    ): CaptureResult =
        suspendCancellableCoroutine { continuation ->
            val answered: () -> Unit = { mainHandler.postAtFrontOfQueue(onAnswered) }
            val callback =
                ScreenshotCallback(null, screenBounds, includesOverlay = false, frame, answered) { continuation.resume(it) }
            service.takeScreenshot(Display.DEFAULT_DISPLAY, screenshotExecutor, callback)
            onRequested()
        }

    override fun watchOverlayFrame(): OverlayFrame? = renderer.watchFrame()

    /** Converts the screenshot on the inference thread, where the callback runs. */
    private inner class ScreenshotCallback(
        /** The window's visible bounds, or null for a display screenshot. */
        private val window: BoundingBox?,
        private val screen: BoundingBox,
        private val includesOverlay: Boolean,
        private val frame: PixelFrame,
        /** Decision 0060: called first when Android answers, before the frame is read. */
        private val answered: () -> Unit = {},
        private val done: (CaptureResult) -> Unit,
    ) : AccessibilityService.TakeScreenshotCallback {
        private val requestedAtNanos = System.nanoTime()

        override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
            answered()
            val arrivedAtNanos = System.nanoTime()
            metrics.record(ShieldMetric.STAGE_SCREENSHOT, ShieldController.nanosToMillis(arrivedAtNanos - requestedAtNanos))
            val buffer = result.hardwareBuffer
            val (left, top) =
                if (window == null) screen.left to screen.top else CaptureGeometry.windowOrigin(buffer.width, buffer.height, window, screen)
            if (debug) Log.d(TAG, "screenshot ${buffer.width}x${buffer.height} at ($left, $top), overlay $includesOverlay")
            val outcome =
                try {
                    frameReader.read(buffer, result.colorSpace, left, top, includesOverlay, frame)
                    // Decision 0058: a display screenshot also shows the pause button. No check may see it.
                    if (window == null) FrameMask.paintOut(frame, pauseButton.boxes)
                    metrics.record(ShieldMetric.STAGE_FRAME, ShieldController.nanosToMillis(System.nanoTime() - arrivedAtNanos))
                    CaptureResult.CAPTURED
                } catch (e: RuntimeException) {
                    Log.w(TAG, "cannot read the screenshot", e)
                    CaptureResult.FAILED
                } finally {
                    buffer.close()
                }
            done(outcome)
        }

        // The platform's @IntDef for errorCode predates the secure-window error that Android 14 sends.
        @SuppressLint("SwitchIntDef")
        override fun onFailure(errorCode: Int) {
            answered()
            done(
                when (errorCode) {
                    AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> CaptureResult.RATE_LIMITED
                    AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW -> CaptureResult.PROTECTED
                    else -> CaptureResult.FAILED
                },
            )
        }
    }

    /** The text of the window in front for a debug report, password fields masked (decision 0046). */
    private fun readScreenText(): String? {
        val root = service.rootInActiveWindow ?: return null
        return try {
            ScreenText.read(root, AccessibilityTextReader)
        } finally {
            AccessibilityTextReader.release(root)
        }
    }

    override fun snapshotTree(): TreeSnapshot? {
        val root = service.rootInActiveWindow ?: return null
        try {
            val pkg = root.packageName?.toString() ?: return null
            return TreeSnapshot(pkg, UiSnapshot.capture(root, AccessibilityNodeReader))
        } finally {
            AccessibilityNodeReader.release(root)
        }
    }

    override fun render(scene: OverlayScene) {
        if (debug) {
            Log.d(
                TAG,
                "render ${scene.style} patches ${scene.patches.map {
                    it.box
                }} shroud ${scene.shroud?.reason} posts ${scene.posts.map { it.bounds }}",
            )
        }
        renderer.render(scene)
    }

    /** Events from some apps carry no window id; the active window is the best guess. */
    private fun resolveWindowId(windowId: Int): Int {
        if (windowId >= 0) return windowId
        return withWindows { windows -> windows.firstOrNull { it.isActive }?.id } ?: windowId
    }

    /** True for app windows ([ShieldWindows.isAppWindow]); never a share sheet or picker (item 21). */
    private fun isAppWindow(
        pkg: String,
        windowId: Int,
        className: String? = null,
    ): Boolean {
        val type = withWindows { windows -> windows.firstOrNull { it.id == windowId }?.type }
        // Only an unlisted window needs the keyboard's package, so the setting is read only then.
        val keyboard = if (type == null) keyboardPackage() else null
        return ShieldWindows.isAppWindow(pkg, type, service.packageName, keyboard, className, windowId in pickerWindows)
    }

    private fun rememberPicker(windowId: Int) {
        pickerWindows.add(windowId)
        if (pickerWindows.size > MAX_KNOWN_WINDOWS) pickerWindows.remove(pickerWindows.first())
    }

    /** Item 21: true for a share sheet or picker window, by the id its event named or by its package. */
    private fun isPicker(window: AccessibilityWindowInfo): Boolean =
        window.id in pickerWindows || ShieldWindows.isSystemPicker(windowPackage(window))

    /** The package of an app window's content, read once per window; null while it cannot be read. */
    private fun windowPackage(window: AccessibilityWindowInfo): String? =
        windowPackages[window.id] ?: rootPackage(window)?.also { windowPackages[window.id] = it }

    private fun keyboardPackage(): String? =
        ShieldWindows.imePackage(Settings.Secure.getString(service.contentResolver, DEFAULT_INPUT_METHOD))

    /** Tells the controller whether system UI, the keyboard or a picker covers the app ([ShieldWindows.overApp]). */
    private fun updateSystemUiInFront() {
        val screen = screenBounds
        val over =
            withWindows { windows ->
                val layers =
                    windows.map { window ->
                        val rect = Rect()
                        window.getBoundsInScreen(rect)
                        WindowLayer(window.type, window.layer, AccessibilityNodeReader.boxOf(rect), { isPicker(window) }) {
                            rootPackage(window)
                        }
                    }
                ShieldWindows.overApp(layers, screen)
            }
        val inFront = over != null
        if (inFront != systemUiInFront && debug) Log.d(TAG, "system window in front: $over")
        systemUiInFront = inFront
        windowsReadAt = SystemClock.uptimeMillis()
        if (over != null) controller.setSystemUiInFront(true, kind = over) else controller.setSystemUiInFront(false)
    }

    /**
     * Item 15b: an ad cover lasts until the ad screen closes. Closing it does not always send a window
     * event for the screen below, so a covered ad whose window left the list ends here.
     */
    private fun endClosedAd() {
        val ad = controller.coveredAdWindow ?: return
        if (withWindows { windows -> windows.any { it.id == ad } }) return
        if (debug) Log.d(TAG, "ad window $ad closed")
        val front = frontApp() ?: return
        controller.onWindowChanged(front.packageName, "", front.windowId, isAppWindow = true)
    }

    private fun rootPackage(window: AccessibilityWindowInfo): String? {
        val root = window.root ?: return null
        return try {
            root.packageName?.toString()
        } finally {
            AccessibilityNodeReader.release(root)
        }
    }

    /** The app window the user is in ([ShieldWindows.frontApp]); null when none can be read yet. */
    override fun frontApp(): FrontApp? =
        withWindows { windows ->
            val apps =
                windows
                    .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                    .map { window -> AppWindow(window.id, window.isActive, window.id in pickerWindows) { windowPackage(window) } }
            ShieldWindows.frontApp(apps, ::rememberPicker)
        }

    private inline fun <T> withWindows(block: (List<AccessibilityWindowInfo>) -> T): T {
        val windows = service.windows
        try {
            return block(windows)
        } finally {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                windows.forEach { it.recycle() }
            }
        }
    }

    /** The scrolled view's bounds. The view is kept for [scrollProbe] (item 16), never recycled. */
    private fun sourceBounds(event: AccessibilityEvent): BoundingBox? {
        val source: AccessibilityNodeInfo = event.source ?: return null
        val rect = Rect()
        source.getBoundsInScreen(rect)
        lastScrollSource = source
        return AccessibilityNodeReader.boxOf(rect)
    }

    // Item 16: the views covers follow. All three run on the anchor thread only.

    override fun findAnchors(
        windowId: Int,
        boxes: List<BoundingBox>,
        scrollers: List<BoundingBox>,
        faces: List<BoundingBox?>,
    ): List<AnchorLookup> {
        if (MotionSwitches.framesOnly()) return boxes.map { AnchorLookup.NO_TREE }
        val (root, window) =
            withWindows { windows ->
                val info = windows.firstOrNull { it.id == windowId } ?: return@withWindows null
                val rect = Rect()
                info.getBoundsInScreen(rect)
                info.root?.let { it to AccessibilityNodeReader.boxOf(rect) }
            } ?: return boxes.map { AnchorLookup.NO_TREE }
        return AnchorFinder.find(root, AccessibilityAnchorTree, boxes, window, scrollers, faces = faces).map { found ->
            val node = found.node
            val media = found.media?.let { AnchorHit(NodeAnchor(it), found.mediaBounds!!) }
            val parts = found.parts.map { AnchorHit(NodeAnchor(it.node), it.bounds) }
            val partViewports = found.parts.map { it.viewport }
            if (node != null) {
                AnchorLookup(
                    AnchorHit(NodeAnchor(node), found.bounds!!),
                    media = media,
                    mediaViewport = found.mediaViewport,
                    parts = parts,
                    partViewports = partViewports,
                )
            } else {
                AnchorLookup(null, found.miss, found.detail, media, found.mediaViewport, parts, partViewports)
            }
        }
    }

    override fun scrollProbe(region: BoundingBox): AnchorHit? {
        if (MotionSwitches.framesOnly()) return null
        val source = lastScrollSource ?: return null
        if (!source.refresh()) return null
        val list = AccessibilityAnchorTree.bounds(source)
        if (!FrameMotion.sameRegion(list, region)) return null
        // A child wholly inside the list moves with both sides, so it measures the scroll best.
        var partly: AccessibilityNodeInfo? = null
        for (i in 0 until minOf(source.childCount, MAX_PROBE_CHILDREN)) {
            val child = source.getChild(i) ?: continue
            if (!child.isVisibleToUser) continue
            val b = AccessibilityAnchorTree.bounds(child)
            if (b.area <= 0f) continue
            if (b.top > list.top && b.bottom < list.bottom) return AnchorHit(NodeAnchor(child), b)
            if (partly == null) partly = child
        }
        return partly?.let { AnchorHit(NodeAnchor(it), AccessibilityAnchorTree.bounds(it)) }
    }

    override fun anchorOf(node: UiNode): ViewAnchor? = ((node as? SnapshotNode)?.handle as? AccessibilityNodeInfo)?.let(::NodeAnchor)

    override fun anchorBounds(anchor: ViewAnchor): BoundingBox? {
        val a = anchor as? NodeAnchor ?: return null
        val node = a.node
        // A view reused for other content of another kind is not the one the cover follows.
        if (!node.refresh() || !node.isVisibleToUser || node.className?.toString() != a.className) return null
        return AccessibilityAnchorTree.bounds(node)
    }

    private companion object {
        const val TAG = "GhaddShield"

        /** The display and app area are read again after this long, even with no window change. */
        const val GEOMETRY_MAX_AGE_MILLIS = 1_000L

        /** While system UI is in front, other events read the window list at most this often. */
        const val RECHECK_MILLIS = 250L

        /** Debug logs print the metric summary every this many captures. */
        const val SUMMARY_EVERY = 20

        /** Item 16: children of the scrolled list looked at for a probe, at most. */
        const val MAX_PROBE_CHILDREN = 16

        /** Item 21: picker windows and window packages remembered, at most. */
        const val MAX_KNOWN_WINDOWS = 32

        /** Decision 0057, amended: the default model's time while a debug build acts as a slow phone. */
        const val FORCED_SLOW_MILLIS = 1_000L

        /** `AccessibilityEvent` reports -1 when a scroll delta is unknown. */
        const val UNDEFINED_DELTA = -1

        /** The default launcher, or every home app when none is chosen ([ShieldWindows.homePackages]). */
        fun homePackages(context: Context): Set<String> {
            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val default =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
                } else {
                    @Suppress("DEPRECATION")
                    pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
                }?.activityInfo?.packageName
            if (default != null && default != ShieldWindows.ANDROID) return setOf(default)
            val found =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.queryIntentActivities(intent, 0)
                }
            return ShieldWindows.homePackages(default, found.map { it.activityInfo.packageName })
        }

        private fun versionCode(context: Context): Int {
            val info =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    context.packageManager.getPackageInfo(context.packageName, 0)
                }
            return info.longVersionCode.toInt()
        }

        /** Downloaded rules first, then the asset; the highest readable version wins (decision 0036). */
        fun loadAdRules(
            context: Context,
            host: ShieldHost,
        ): AdRules? =
            AdRulesLoader.load(host.adRulesProviders + AssetAdRulesProvider(context), versionCode(context)) { message, e ->
                Log.w(TAG, message, e)
            }
    }
}

/**
 * Item 24: switches to measure each way covers follow a scroll on a test phone, with adb.
 * `adb shell setprop log.tag.GhaddMotionBaseline DEBUG` brings back item 16 alone: views read 20
 * times a second, no prediction. `adb shell setprop log.tag.GhaddMotionFramesOnly DEBUG` ignores
 * scroll distances and views, so only the frames measure scrolls. Both off by default. Read at most
 * once a second.
 */
private object MotionSwitches {
    private const val BASELINE = "GhaddMotionBaseline"
    private const val FRAMES_ONLY = "GhaddMotionFramesOnly"
    private const val READ_EVERY_MILLIS = 1_000L

    @Volatile
    private var readAt = Long.MIN_VALUE / 2

    @Volatile
    private var baseline = false

    @Volatile
    private var framesOnly = false

    fun baseline(): Boolean {
        read()
        return baseline
    }

    fun framesOnly(): Boolean {
        read()
        return framesOnly
    }

    /** Layer 2: the next display frame, or a 50 ms wait for the baseline. */
    val pacer =
        FramePacer {
            if (baseline()) delay(ShieldController.ANCHOR_INTERVAL_MILLIS) else awaitFrame()
        }

    private fun read() {
        val now = SystemClock.uptimeMillis()
        if (now - readAt < READ_EVERY_MILLIS) return
        readAt = now
        baseline = Log.isLoggable(BASELINE, Log.DEBUG)
        framesOnly = Log.isLoggable(FRAMES_ONLY, Log.DEBUG)
    }
}

/** Item 16: a view a cover follows. Holds the node to refresh it; read on the anchor thread only. */
private class NodeAnchor(
    val node: AccessibilityNodeInfo,
) : ViewAnchor {
    val className: String? = node.className?.toString()

    /** Decision 0049: two anchors of one view are equal; Android compares the node's view and window. */
    override fun equals(other: Any?): Boolean = other is NodeAnchor && other.node == node

    override fun hashCode(): Int = node.hashCode()
}

/** Item 16: reads `AccessibilityNodeInfo` for [AnchorFinder]. Anchor thread only. */
private object AccessibilityAnchorTree : AnchorTree<AccessibilityNodeInfo> {
    private val rect = Rect()

    override fun childCount(node: AccessibilityNodeInfo): Int = node.childCount

    override fun child(
        node: AccessibilityNodeInfo,
        index: Int,
    ): AccessibilityNodeInfo? = node.getChild(index)

    override fun bounds(node: AccessibilityNodeInfo): BoundingBox {
        node.getBoundsInScreen(rect)
        return AccessibilityNodeReader.boxOf(rect)
    }

    override fun isVisible(node: AccessibilityNodeInfo): Boolean = node.isVisibleToUser

    override fun isScrollable(node: AccessibilityNodeInfo): Boolean = node.isScrollable

    override fun className(node: AccessibilityNodeInfo): String? = node.className?.toString()

    override fun description(node: AccessibilityNodeInfo): CharSequence? = node.contentDescription
}
