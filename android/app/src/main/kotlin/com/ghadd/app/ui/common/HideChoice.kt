package com.ghadd.app.ui.common

import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget

/** The four ways to say whom to hide (decision 0012). */
enum class HideChoice(
    val target: GenderTarget,
    val hideAllPeople: Boolean,
) {
    WOMEN(GenderTarget.WOMEN, false),
    MEN(GenderTarget.MEN, false),
    BOTH(GenderTarget.BOTH, false),
    ALL(GenderTarget.BOTH, true),
    ;

    companion object {
        fun of(settings: FilterSettings): HideChoice =
            when {
                settings.hideAllPeople -> ALL
                settings.genderTarget == GenderTarget.WOMEN -> WOMEN
                settings.genderTarget == GenderTarget.MEN -> MEN
                else -> BOTH
            }
    }
}

fun FilterSettings.withChoice(choice: HideChoice): FilterSettings = copy(genderTarget = choice.target, hideAllPeople = choice.hideAllPeople)
