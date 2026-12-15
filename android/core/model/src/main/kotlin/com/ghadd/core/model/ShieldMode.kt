package com.ghadd.core.model

/** Shield modes (decision 0009). */
enum class ShieldMode { BLUR, SMART_STRICT, STRICT_EVERYWHERE }

/** How risky the current screen is. HIGH makes Smart Strict cover first. */
enum class RiskLevel { NORMAL, HIGH }
