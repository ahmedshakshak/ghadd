package com.ghadd.app.ui.theme

import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import com.ghadd.app.R

/** The app's look (decision 0045, amended). [SYSTEM] follows the phone's dark or light setting. */
enum class ThemeChoice(
    /** The AppCompat night mode that gives this look. */
    val nightMode: Int,
) {
    SYSTEM(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM),
    LIGHT(AppCompatDelegate.MODE_NIGHT_NO),
    DARK(AppCompatDelegate.MODE_NIGHT_YES),
    ;

    @get:StringRes
    val label: Int
        get() =
            when (this) {
                SYSTEM -> R.string.appearance_system
                LIGHT -> R.string.appearance_light
                DARK -> R.string.appearance_dark
            }

    /**
     * True for a dark look, false for a light one, null to follow the phone. For Ghadd's views that
     * sit outside its screens: the floating pause button (decision 0058).
     */
    val dark: Boolean?
        get() =
            when (this) {
                SYSTEM -> null
                LIGHT -> false
                DARK -> true
            }

    companion object {
        /** The stored name. A missing or unknown name reads as [SYSTEM]. */
        fun fromStored(name: String?): ThemeChoice = entries.firstOrNull { it.name == name } ?: SYSTEM
    }
}
