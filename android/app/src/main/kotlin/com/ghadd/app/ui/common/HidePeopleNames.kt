package com.ghadd.app.ui.common

import androidx.annotation.StringRes
import com.ghadd.app.R

/** Decision 0059: "On, hiding women at risky moments only." on Home, with Hide people while scrolling off. */
@StringRes
fun HideChoice.riskyOnLabel(): Int =
    when (this) {
        HideChoice.WOMEN -> R.string.home_shield_on_risky_women
        HideChoice.MEN -> R.string.home_shield_on_risky_men
        HideChoice.ALL -> R.string.home_shield_on_risky_all
    }
