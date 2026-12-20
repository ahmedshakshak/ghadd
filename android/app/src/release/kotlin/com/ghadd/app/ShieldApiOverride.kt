package com.ghadd.app

/** Decision 0060: release builds always act for the phone's own Android version. Debug builds have a test switch. */
internal object ShieldApiOverride {
    fun apiLevel(sdkInt: Int): Int = sdkInt
}
