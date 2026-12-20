package com.ghadd.app

import android.util.Log

/**
 * Decision 0057, amended, debug builds only: `adb shell setprop log.tag.GhaddActAsSlowPhone DEBUG`
 * makes the shield treat the default gender model as slow. Then it downloads and tries the graphics
 * chip model, as on a slow phone. Light mode still reads the real time. Read at each shield start:
 * turn the accessibility service off and on after a change. The release source set has a copy
 * without the switch.
 */
internal object SlowPhoneOverride {
    private const val TAG = "GhaddActAsSlowPhone"

    fun isOn(): Boolean = Log.isLoggable(TAG, Log.DEBUG)
}
