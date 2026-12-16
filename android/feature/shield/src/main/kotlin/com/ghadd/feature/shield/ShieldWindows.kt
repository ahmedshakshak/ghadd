package com.ghadd.feature.shield

import android.view.accessibility.AccessibilityWindowInfo
import com.ghadd.core.model.BoundingBox

/** Which windows may become the shield's front app. Pure rules; [ShieldRuntime] reads Android. */
internal object ShieldWindows {
    /** Status bar, notification shade and other system UI. Never an app the user is in. */
    const val SYSTEM_UI = "com.android.systemui"

    /**
     * True for an app window. [windowType] is its `AccessibilityWindowInfo` type, or null when the
     * window is not in Android's list yet, as during an app launch. An unlisted window counts as an
     * app window, except ours (our overlay must never pause the shield), the keyboard [imePackage]
     * and system UI: either would hide the real app's events (review 2026-12-16).
     */
    fun isAppWindow(
        packageName: String,
        windowType: Int?,
        ownPackage: String,
        imePackage: String?,
    ): Boolean {
        if (windowType != null) return windowType == AccessibilityWindowInfo.TYPE_APPLICATION
        return packageName != ownPackage && packageName != imePackage && packageName != SYSTEM_UI
    }

    /** Android's own package. HOME resolves to its chooser when no default launcher is set. */
    const val ANDROID = "android"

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

    /**
     * True when system UI or the keyboard covers the app the user is in: the notification shade,
     * quick settings, the lock screen, the power menu, or a keyboard over most of the screen. Our
     * overlay is drawn above them, so it must then draw nothing (emulator 2026-12-16, bug A).
     *
     * Walks [windows] from the top layer down. The first app window means no. Small system windows
     * (status bar, navigation bar, a normal keyboard) and accessibility overlays are passed over.
     * So is a large overlay of another app: it must not switch the shield off.
     */
    fun systemUiInFront(
        windows: List<WindowLayer>,
        screen: BoundingBox,
    ): Boolean {
        val large = screen.area * COVERING_SHARE
        for (window in windows.sortedByDescending { it.layer }) {
            when (window.type) {
                AccessibilityWindowInfo.TYPE_APPLICATION -> return false
                AccessibilityWindowInfo.TYPE_INPUT_METHOD -> if (window.bounds.intersection(screen) >= large) return true
                AccessibilityWindowInfo.TYPE_SYSTEM ->
                    if (window.bounds.intersection(screen) >= large && window.packageName() == SYSTEM_UI) return true
            }
        }
        return false
    }
}

/** One window in Android's list, for [ShieldWindows.systemUiInFront]. Screen pixels. */
internal class WindowLayer(
    /** An `AccessibilityWindowInfo` type. */
    val type: Int,
    /** Windows on higher layers are drawn on top. */
    val layer: Int,
    val bounds: BoundingBox,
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
