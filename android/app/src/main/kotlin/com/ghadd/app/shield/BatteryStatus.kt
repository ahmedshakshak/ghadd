package com.ghadd.app.shield

import android.content.Context
import android.os.PowerManager

/** Whether Android may stop the app to save battery (decision 0036). */
fun interface BatteryStatus {
    /** True when the user exempted Ghadd from battery optimization. */
    fun ignoringOptimizations(): Boolean
}

class AndroidBatteryStatus(
    private val context: Context,
) : BatteryStatus {
    override fun ignoringOptimizations(): Boolean =
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true
}
