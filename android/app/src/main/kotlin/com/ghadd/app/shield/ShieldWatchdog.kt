package com.ghadd.app.shield

import android.content.Context
import android.provider.Settings
import com.ghadd.feature.shield.GhaddAccessibilityService
import com.ghadd.feature.shield.ShieldState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Shows and hides the "shield stopped" notification. */
interface ShieldStoppedNotifier {
    fun show()

    fun cancel()
}

/**
 * Notices when the shield stopped without the user (decision 0036): Android still lists the
 * service as on, but it has not been connected for [graceMillis]. Covers OEM battery killers,
 * crashes and process death; runs whenever the app's process runs. A user who switched the
 * service off in settings gets no notification.
 */
class ShieldWatchdog(
    private val state: Flow<ShieldState>,
    private val enabledInSettings: () -> Boolean,
    private val notifier: ShieldStoppedNotifier,
    private val graceMillis: Long = GRACE_MILLIS,
) {
    fun start(scope: CoroutineScope): Job =
        scope.launch {
            state.map { it !is ShieldState.Disabled }.distinctUntilChanged().collectLatest { connected ->
                if (connected) {
                    notifier.cancel()
                } else {
                    delay(graceMillis)
                    if (enabledInSettings()) notifier.show()
                }
            }
        }

    companion object {
        /** Android binds an enabled service within seconds of the process starting. */
        const val GRACE_MILLIS = 30_000L
    }
}

/** Reads Android's list of enabled accessibility services. */
object AccessibilityServiceSettings {
    fun isShieldEnabled(context: Context): Boolean =
        isEnabled(
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
            context.packageName,
            GhaddAccessibilityService::class.java.name,
        )

    /** [setting] is `pkg/cls:pkg/.cls`; a class starting with a dot is relative to its package. */
    fun isEnabled(
        setting: String?,
        packageName: String,
        className: String,
    ): Boolean =
        setting.orEmpty().split(':').any { entry ->
            val slash = entry.indexOf('/')
            if (slash <= 0) return@any false
            val pkg = entry.substring(0, slash).trim()
            val cls = entry.substring(slash + 1).trim().let { if (it.startsWith(".")) pkg + it else it }
            pkg == packageName && cls == className
        }
}
