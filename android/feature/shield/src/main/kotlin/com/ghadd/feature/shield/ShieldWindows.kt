package com.ghadd.feature.shield

import android.view.accessibility.AccessibilityWindowInfo
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.GenderModelStatus
import com.ghadd.core.model.GpuGenderSkip
import com.ghadd.core.model.LightMode
import com.ghadd.feature.shield.report.ChipIdentity

/** Which windows may become the shield's front app. Pure rules; [ShieldRuntime] reads Android. */
internal object ShieldWindows {
    /** Status bar, notification shade and other system UI. Never an app the user is in. */
    const val SYSTEM_UI = "com.android.systemui"

    /**
     * True for an app window. [windowType] is its `AccessibilityWindowInfo` type, or null when the
     * window is not in Android's list yet, as during an app launch. An unlisted window counts as an
     * app window, except ours (our overlay must never pause the shield), the keyboard [imePackage]
     * and system UI: either would hide the real app's events (review 2026-12-16). A system picker
     * ([isSystemPicker], or [knownPicker] by its window id) is never an app window (item 21).
     */
    fun isAppWindow(
        packageName: String,
        windowType: Int?,
        ownPackage: String,
        imePackage: String?,
        className: String? = null,
        knownPicker: Boolean = false,
    ): Boolean {
        if (knownPicker || isSystemPicker(packageName, className)) return false
        if (windowType != null) return windowType == AccessibilityWindowInfo.TYPE_APPLICATION
        return packageName != ownPackage && packageName != imePackage && packageName != SYSTEM_UI
    }

    /** Android's own package. HOME resolves to its chooser when no default launcher is set. */
    const val ANDROID = "android"

    /** Android's share sheet and "Open with" picker, from Android 13 on (AOSP IntentResolver). */
    const val INTENT_RESOLVER = "com.android.intentresolver"

    /** The framework's own pickers (`ChooserActivity`, `ResolverActivity`) before IntentResolver. */
    private const val FRAMEWORK_PICKERS = "com.android.internal.app."

    /**
     * True for Android's share sheet (chooser) and its "Open with" picker (phone review item 21).
     * They sit over the app for a moment and show no content to check, so they count as system UI:
     * nothing is captured or drawn while one is in front, and the app's covers come back when it
     * closes. Android 13+ runs them in [INTENT_RESOLVER]; a maker's copy keeps the name's end
     * (`….intentresolver`). Older Android, and makers that kept the framework picker, run them in
     * [ANDROID] with a class in `com.android.internal.app`. Every [ANDROID] window counts: the
     * framework shows pickers and dialogs only, never app content.
     */
    fun isSystemPicker(
        packageName: String?,
        className: String? = null,
    ): Boolean {
        if (packageName == null) return false
        if (packageName == ANDROID || packageName == INTENT_RESOLVER || packageName.endsWith(".intentresolver")) return true
        return className != null && (className.startsWith(FRAMEWORK_PICKERS) || className.startsWith("$INTENT_RESOLVER."))
    }

    /**
     * Packages that draw the home screen: the default launcher [defaultHome] (resolved for
     * `CATEGORY_HOME`). With none chosen, every app in [homeApps] that handles `CATEGORY_HOME`.
     */
    fun homePackages(
        defaultHome: String?,
        homeApps: Collection<String>,
    ): Set<String> =
        if (defaultHome != null && defaultHome != ANDROID) setOf(defaultHome) else homeApps.filterTo(HashSet()) { it != ANDROID }

    /**
     * True when [packageName] in front means no app is in front: the launcher, recents (drawn by
     * the launcher on most phones, by system UI on some) or system UI. The shield then captures
     * nothing and draws nothing (phone review 2026-12-16, item 3; decision 0044).
     */
    fun isNoAppInFront(
        packageName: String,
        homePackages: Set<String>,
    ): Boolean = packageName == SYSTEM_UI || packageName in homePackages

    /** The package of `Settings.Secure.DEFAULT_INPUT_METHOD` ("package/class"), or null. */
    fun imePackage(defaultInputMethod: String?): String? = defaultInputMethod?.substringBefore('/')?.takeIf { it.isNotEmpty() }

    /** A system window covers the app below it when it takes at least this share of the screen. */
    const val COVERING_SHARE = 0.5f

    /** True when [overApp] finds a system window over the app. */
    fun systemUiInFront(
        windows: List<WindowLayer>,
        screen: BoundingBox,
    ): Boolean = overApp(windows, screen) != null

    /**
     * The system window that covers the app the user is in, or null: the notification shade,
     * quick settings, the lock screen or the power menu ([OverApp.SYSTEM_UI]), a keyboard over most
     * of the screen ([OverApp.KEYBOARD]), or a share sheet or "Open with" picker ([OverApp.CHOOSER],
     * item 21). Our overlay is drawn above them, so it must then draw nothing (emulator 2026-12-16, bug A).
     *
     * Walks [windows] from the top layer down. The first app window means no, unless it is a known
     * picker. Small system windows (status bar, navigation bar, a normal keyboard) and accessibility
     * overlays are passed over. So is a large overlay of another app: it must not switch the shield off.
     */
    fun overApp(
        windows: List<WindowLayer>,
        screen: BoundingBox,
    ): OverApp? {
        val large = screen.area * COVERING_SHARE
        for (window in windows.sortedByDescending { it.layer }) {
            when (window.type) {
                AccessibilityWindowInfo.TYPE_APPLICATION -> return if (window.picker()) OverApp.CHOOSER else null
                AccessibilityWindowInfo.TYPE_INPUT_METHOD -> if (window.bounds.intersection(screen) >= large) return OverApp.KEYBOARD
                AccessibilityWindowInfo.TYPE_SYSTEM ->
                    if (window.bounds.intersection(screen) >= large && window.packageName() == SYSTEM_UI) return OverApp.SYSTEM_UI
            }
        }
        return null
    }

    /**
     * The app window the user is in (item 25), from [windows] in Android's order, top first: the
     * active app window, else the top one. A system picker is passed over: the app below it is the
     * one the user is in (item 21); [onPicker] gets its window id. Null while the window's content
     * cannot be read yet, or when system UI is the app window in front: the caller tries again.
     */
    fun frontApp(
        windows: List<AppWindow>,
        onPicker: (Int) -> Unit = {},
    ): FrontApp? {
        val ordered = windows.filter { it.active } + windows.filterNot { it.active }
        for (window in ordered) {
            if (window.knownPicker) continue
            val pkg = window.packageName() ?: return null
            if (isSystemPicker(pkg)) {
                onPicker(window.id)
                continue
            }
            return if (pkg == SYSTEM_UI) null else FrontApp(pkg, window.id)
        }
        return null
    }
}

/** A system window over the app the user is in ([ShieldWindows.overApp]). */
internal enum class OverApp { SYSTEM_UI, KEYBOARD, CHOOSER }

/** The app the user is in and its window ([ShieldWindows.frontApp]). */
internal data class FrontApp(
    val packageName: String,
    val windowId: Int,
)

/** One app window in Android's list, for [ShieldWindows.frontApp]. */
internal class AppWindow(
    val id: Int,
    /** The window has input focus. */
    val active: Boolean,
    /** Already known as a system picker by its id. */
    val knownPicker: Boolean = false,
    /** The package of the window's content; null while it cannot be read. Costs a call to Android. */
    val packageName: () -> String?,
)

/** One window in Android's list, for [ShieldWindows.overApp]. Screen pixels. */
internal class WindowLayer(
    /** An `AccessibilityWindowInfo` type. */
    val type: Int,
    /** Windows on higher layers are drawn on top. */
    val layer: Int,
    val bounds: BoundingBox,
    /** A share sheet or "Open with" picker (item 21). Asked only for the top app window. */
    val picker: () -> Boolean = { false },
    /** Read only when the rule needs it: it costs a call to Android. */
    val packageName: () -> String?,
)

/** Opening the detection models. */
internal object ShieldModels {
    /**
     * Where each model runs, for logs and reports. [faceDetector] and [faceHead] are null when the
     * face path is off: `models.json` has no face sections, or they do not load (decision 0043).
     */
    fun backend(
        detector: String,
        classifier: String,
        faceDetector: String?,
        faceHead: String?,
        sharedEncoder: Boolean,
    ): String {
        val face =
            if (faceDetector == null || faceHead == null) {
                "face path off"
            } else {
                "face detector $faceDetector, face head ${if (sharedEncoder) "on the shared encoder" else faceHead}"
            }
        return "detector $detector, classifier $classifier, $face"
    }

    /**
     * Decision 0055: the logcat line after the models open, such as
     * "light mode on: gender model 1614 ms (line 150 ms, setting AUTOMATIC)".
     */
    fun lightModeLine(
        setting: LightMode,
        genderModelMillis: Long?,
    ): String {
        val on = if (setting.isOn(genderModelMillis)) "on" else "off"
        val millis = genderModelMillis?.let { "$it ms" } ?: "not measured"
        return "light mode $on: gender model $millis (line ${LightMode.SLOW_GENDER_MODEL_MILLIS} ms, setting $setting)"
    }

    /**
     * Decision 0057: the logcat line of one attempt to run the gender model on the graphics chip, such as
     * "gender gpu variant: compile 13900 ms (cache miss), run 233 ms, default 1217 ms, using gpu".
     * A failed compile adds the runtime's error text and [chip], to fix that chip later. A tripped
     * crash guard names the chip too.
     */
    fun gpuGenderLine(
        status: GenderModelStatus,
        chip: ChipIdentity?,
    ): String {
        val cache =
            status.cacheHit?.let { hit ->
                " (cache ${if (hit) "hit" else "miss"}${if (status.cacheSaved == false) ", not saved" else ""})"
            }
        val times =
            listOfNotNull(
                status.compileMillis?.let { "compile $it ms${cache.orEmpty()}" },
                status.runMillis?.let { "run $it ms" },
                status.defaultMillis?.let { "default $it ms" },
            )
        val skip = status.skip
        val using =
            when {
                status.gpu -> "using gpu"
                skip == null -> "using default"
                else -> "using default (${skip.label})"
            }
        val why = status.detail?.let { ": $it" }.orEmpty()
        val tried =
            when (skip) {
                GpuGenderSkip.COMPILE_FAILED -> "; chip ${chip ?: "unknown"}, backend ${status.backend ?: "none"}"
                GpuGenderSkip.CRASH_GUARD -> "; chip ${chip ?: "unknown"}"
                else -> ""
            }
        return "gender gpu variant: " + (times + using).joinToString(", ") + why + tried
    }

    /**
     * Runs [open]. Any failure means no models, so the shield fails closed (decision 0036): an
     * `UnsatisfiedLinkError` or a static init error too, not only a `RuntimeException`. A fatal VM
     * error such as a stack overflow is not swallowed; the caller still marks the models missing.
     */
    inline fun <T : Any> openOrNull(
        warn: (Throwable) -> Unit,
        open: () -> T,
    ): T? =
        try {
            open()
        } catch (e: VirtualMachineError) {
            throw e
        } catch (e: Throwable) {
            warn(e)
            null
        }
}
