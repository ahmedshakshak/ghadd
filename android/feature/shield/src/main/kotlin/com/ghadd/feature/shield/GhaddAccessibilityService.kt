package com.ghadd.feature.shield

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.util.Log
import android.view.accessibility.AccessibilityEvent

/**
 * The screen shield's entry point (decision 0005). The system creates it once the user turns it on
 * in Accessibility settings. It reads screens and takes screenshots. It never acts on its own: its
 * only actions are Back and Home, when the user taps its "Close ad" buttons on a covered ad
 * (decision 0014, item 27). Dependencies come from the app's [ShieldHost].
 */
class GhaddAccessibilityService : AccessibilityService() {
    private var runtime: ShieldRuntime? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        val host = application as? ShieldHost
        if (host == null) {
            Log.e(TAG, "The Application class does not implement ShieldHost; the shield stays off")
            ShieldStatus.set(ShieldState.Disabled)
            return
        }
        runtime?.stop()
        runtime = ShieldRuntime(this, host).also { it.start() }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        runtime?.onEvent(event)
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        release()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }

    private fun release() {
        runtime?.stop()
        runtime = null
        ShieldStatus.set(ShieldState.Disabled)
    }

    private companion object {
        const val TAG = "GhaddShield"
    }
}
