package com.ghadd.feature.shield

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import com.ghadd.core.data.LatinDigits

/**
 * The screen shield's entry point (decision 0005). The system creates it once the user turns it on
 * in Accessibility settings. It reads screens and takes screenshots. It never acts: it performs no
 * accessibility actions (decision 0014). Dependencies come from the app's [ShieldHost].
 */
class GhaddAccessibilityService : AccessibilityService() {
    private var runtime: ShieldRuntime? = null

    /** Arabic keeps Latin digits in the cover labels (decision 0050). */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(LatinDigits.wrap(base))
    }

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
