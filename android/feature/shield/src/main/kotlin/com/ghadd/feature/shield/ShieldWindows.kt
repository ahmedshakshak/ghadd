package com.ghadd.feature.shield

import android.view.accessibility.AccessibilityWindowInfo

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

    /** The package of `Settings.Secure.DEFAULT_INPUT_METHOD` ("package/class"), or null. */
    fun imePackage(defaultInputMethod: String?): String? = defaultInputMethod?.substringBefore('/')?.takeIf { it.isNotEmpty() }
}

/** Opening the detection models. */
internal object ShieldModels {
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
