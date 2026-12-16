package com.ghadd.app.ui.common

import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget

/**
 * The three ways to say whom to hide (decision 0045, amends 0012). "All people" saves
 * `GenderTarget.BOTH` with `hideAllPeople = true`.
 */
enum class HideChoice(
    val target: GenderTarget,
    val hideAllPeople: Boolean,
) {
    WOMEN(GenderTarget.WOMEN, false),
    MEN(GenderTarget.MEN, false),
    ALL(GenderTarget.BOTH, true),
    ;

    companion object {
        /**
         * The choice the stored settings mean. The old "Women and men" (`BOTH` without
         * `hideAllPeople`) already hid everyone without a gender check, so it reads as [ALL].
         */
        fun of(settings: FilterSettings): HideChoice =
            when {
                settings.hideAllPeople || settings.genderTarget == GenderTarget.BOTH -> ALL
                settings.genderTarget == GenderTarget.WOMEN -> WOMEN
                else -> MEN
            }
    }
}

fun FilterSettings.withChoice(choice: HideChoice): FilterSettings = copy(genderTarget = choice.target, hideAllPeople = choice.hideAllPeople)
