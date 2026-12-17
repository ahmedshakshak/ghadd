package com.ghadd.app.ui.common

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import com.ghadd.app.R
import com.ghadd.core.model.ShieldMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

@StringRes
fun HideChoice.label(): Int =
    when (this) {
        HideChoice.WOMEN -> R.string.choice_women
        HideChoice.MEN -> R.string.choice_men
        HideChoice.ALL -> R.string.choice_all
    }

/** The line under a choice, or null. */
@StringRes
fun HideChoice.description(): Int? = if (this == HideChoice.ALL) R.string.choice_all_desc else null

/** "On, hiding women." on Home. */
@StringRes
fun HideChoice.onLabel(): Int =
    when (this) {
        HideChoice.WOMEN -> R.string.home_shield_on_women
        HideChoice.MEN -> R.string.home_shield_on_men
        HideChoice.ALL -> R.string.home_shield_on_all
    }

/** The mode's short name, as the Settings row shows it. */
@StringRes
fun ShieldMode.label(): Int =
    when (this) {
        ShieldMode.BLUR -> R.string.mode_blur
        ShieldMode.SMART_STRICT -> R.string.mode_smart_strict
        ShieldMode.STRICT_EVERYWHERE -> R.string.mode_strict_everywhere
    }

/** The mode's name in the list of choices, with "(recommended)" on the default. */
@StringRes
fun ShieldMode.choiceLabel(): Int = if (this == ShieldMode.SMART_STRICT) R.string.mode_smart_strict_choice else label()

/** [adCover] false: a build that may not cover ads (decision 0011 fallback) names no ad. */
@StringRes
fun ShieldMode.description(adCover: Boolean = true): Int =
    when (this) {
        ShieldMode.BLUR -> R.string.mode_blur_desc
        ShieldMode.SMART_STRICT -> if (adCover) R.string.mode_smart_strict_desc else R.string.mode_smart_strict_desc_no_ads
        ShieldMode.STRICT_EVERYWHERE -> R.string.mode_strict_everywhere_desc
    }

/** Name of a list, or null if the id is new and has no translation yet (the UI then shows the id). */
@StringRes
fun listNameRes(id: String): Int? =
    when (id) {
        "hagezi-nsfw" -> R.string.list_hagezi_nsfw
        "ut1-immodest" -> R.string.list_ut1_immodest
        "hagezi-gambling-mini" -> R.string.list_hagezi_gambling_mini
        "hagezi-gambling-full" -> R.string.list_hagezi_gambling_full
        "ut1-dating" -> R.string.list_ut1_dating
        "hagezi-tif-mini" -> R.string.list_hagezi_tif_mini
        "hagezi-doh" -> R.string.list_hagezi_doh
        "hagezi-bypass-full" -> R.string.list_hagezi_bypass_full
        "hagezi-nosafesearch" -> R.string.list_hagezi_nosafesearch
        "hagezi-anti-piracy" -> R.string.list_hagezi_anti_piracy
        "hagezi-multi-normal" -> R.string.list_hagezi_multi_normal
        "hagezi-multi-light" -> R.string.list_hagezi_multi_light
        "hagezi-pro" -> R.string.list_hagezi_pro
        "app-tiktok" -> R.string.app_tiktok
        "app-instagram" -> R.string.app_instagram
        "app-snapchat" -> R.string.app_snapchat
        "app-facebook" -> R.string.app_facebook
        "app-x" -> R.string.app_x
        "app-reddit" -> R.string.app_reddit
        "app-music" -> R.string.app_music
        "ad-sdk-hints" -> R.string.list_ad_sdk_hints
        else -> null
    }

@StringRes
fun categoryNameRes(category: String): Int? =
    when (category) {
        "adult" -> R.string.category_adult
        "immodest" -> R.string.category_immodest
        "gambling" -> R.string.category_gambling
        "dating" -> R.string.category_dating
        "malware" -> R.string.category_malware
        "bypass" -> R.string.category_bypass
        "unsafe-search" -> R.string.category_unsafe_search
        "ads" -> R.string.category_ads
        "piracy" -> R.string.category_piracy
        else -> null
    }

/** One plain line on what a category blocks (item 10), or null for a new category. */
@StringRes
fun categoryDescriptionRes(category: String): Int? =
    when (category) {
        "adult" -> R.string.category_adult_desc
        "immodest" -> R.string.category_immodest_desc
        "gambling" -> R.string.category_gambling_desc
        "dating" -> R.string.category_dating_desc
        "malware" -> R.string.category_malware_desc
        "bypass" -> R.string.category_bypass_desc
        "unsafe-search" -> R.string.category_unsafe_search_desc
        "ads" -> R.string.category_ads_desc
        "piracy" -> R.string.category_piracy_desc
        else -> null
    }

/** The category's name inside a sentence, for the Settings summary. */
@StringRes
fun categoryShortNameRes(category: String): Int? =
    when (category) {
        "adult" -> R.string.category_short_adult
        "immodest" -> R.string.category_short_immodest
        "gambling" -> R.string.category_short_gambling
        "dating" -> R.string.category_short_dating
        "malware" -> R.string.category_short_malware
        "bypass" -> R.string.category_short_bypass
        "unsafe-search" -> R.string.category_short_unsafe_search
        "ads" -> R.string.category_short_ads
        "piracy" -> R.string.category_short_piracy
        else -> null
    }

/** A list as one option of its category, with no source name: name and line, or null. */
fun listOptionRes(id: String): Pair<Int, Int?>? =
    when (id) {
        "hagezi-gambling-mini" -> R.string.option_short to R.string.option_short_desc
        "hagezi-gambling-full" -> R.string.option_full to R.string.option_gambling_full_desc
        "hagezi-doh" -> R.string.option_doh to R.string.option_doh_desc
        "hagezi-bypass-full" -> R.string.option_full to R.string.option_bypass_full_desc
        "hagezi-multi-light" -> R.string.option_ads_light to null
        "hagezi-multi-normal" -> R.string.option_ads_normal to null
        "hagezi-pro" -> R.string.option_ads_pro to R.string.option_ads_pro_desc
        else -> null
    }

/**
 * The app's language for dates and times. Arabic keeps Latin digits, as the rest of the app does,
 * so "4:10" reads the same in the wheels, the sheet and the rows.
 */
@Composable
@ReadOnlyComposable
fun uiLocale(): Locale {
    val locale = LocalConfiguration.current.locales[0]
    if (locale.language != "ar") return locale
    return Locale
        .Builder()
        .setLocale(locale)
        .setUnicodeLocaleKeyword("nu", "latn")
        .build()
}

/** Formats the manifest's ISO timestamp for the user's locale. Falls back to the raw text. */
fun formatListDate(
    iso: String,
    locale: Locale = Locale.getDefault(),
): String =
    runCatching {
        DateTimeFormatter
            .ofLocalizedDate(FormatStyle.MEDIUM)
            .withLocale(locale)
            .withZone(ZoneId.systemDefault())
            .format(Instant.parse(iso))
    }.getOrDefault(iso)

/** Formats a wall-clock time (epoch milliseconds) as a short local time, for example "14:30". */
fun formatClockTime(
    epochMillis: Long,
    locale: Locale = Locale.getDefault(),
    zone: ZoneId = ZoneId.systemDefault(),
): String =
    DateTimeFormatter
        .ofLocalizedTime(FormatStyle.SHORT)
        .withLocale(locale)
        .withZone(zone)
        .format(Instant.ofEpochMilli(epochMillis))
