package com.ghadd.app.integration

import android.content.ComponentName
import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** Seam between the app and `feature:shield`. */
interface ShieldStatus {
    /** True while the user has the accessibility service switched on. */
    val accessibilityEnabled: Flow<Boolean>
}

/** Reads `ENABLED_ACCESSIBILITY_SERVICES`. Needs nothing from `feature:shield` but its component name. */
class SettingsShieldStatus(
    private val context: Context,
    private val component: ComponentName = SHIELD_SERVICE,
) : ShieldStatus {
    override val accessibilityEnabled: Flow<Boolean> =
        callbackFlow {
            val resolver = context.contentResolver
            val uri = Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)

            fun read() = isServiceEnabled(Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), component)
            val observer =
                object : ContentObserver(Handler(Looper.getMainLooper())) {
                    override fun onChange(selfChange: Boolean) {
                        trySend(read())
                    }
                }
            resolver.registerContentObserver(uri, false, observer)
            trySend(read())
            awaitClose { resolver.unregisterContentObserver(observer) }
        }.distinctUntilChanged()

    companion object {
        /** `com.ghadd.feature.shield/.GhaddAccessibilityService` */
        val SHIELD_SERVICE = ComponentName("com.ghadd.feature.shield", "com.ghadd.feature.shield.GhaddAccessibilityService")

        /**
         * [raw] is the colon-separated setting value. Entries may use the short form (`pkg/.Class`).
         */
        fun isServiceEnabled(
            raw: String?,
            component: ComponentName,
        ): Boolean =
            raw
                .orEmpty()
                .split(':')
                .mapNotNull { ComponentName.unflattenFromString(it.trim()) }
                .any { it == component }
    }
}
