package com.ghadd.app

/** Decision 0057, amended: release builds always use the measured time. Debug builds have a test switch. */
internal object SlowPhoneOverride {
    fun isOn(): Boolean = false
}
