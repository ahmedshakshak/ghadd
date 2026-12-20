package com.ghadd.app

import android.util.Log

/**
 * Decision 0060, debug builds only: `adb shell setprop log.tag.GhaddActAsAndroid13 DEBUG` makes the
 * shield and its screens act as Android 13, so the ad peek runs on a newer emulator. It is read
 * once per process: restart the app and the accessibility service after a change. The release
 * source set has a copy without the switch.
 */
internal object ShieldApiOverride {
    private const val TAG = "GhaddActAsAndroid13"
    private const val ANDROID_13 = 33

    fun apiLevel(sdkInt: Int): Int = if (sdkInt > ANDROID_13 && Log.isLoggable(TAG, Log.DEBUG)) ANDROID_13 else sdkInt
}
