package com.ghadd.app.ui.common

import androidx.annotation.StringRes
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
        HideChoice.BOTH -> R.string.choice_both
        HideChoice.ALL -> R.string.choice_all
    }

@StringRes
fun ShieldMode.label(): Int =
    when (this) {
        ShieldMode.BLUR -> R.string.mode_blur
        ShieldMode.SMART_STRICT -> R.string.mode_smart_strict
        ShieldMode.STRICT_EVERYWHERE -> R.string.mode_strict_everywhere
    }

@StringRes
fun ShieldMode.description(): Int =
    when (this) {
        ShieldMode.BLUR -> R.string.mode_blur_desc
        ShieldMode.SMART_STRICT -> R.string.mode_smart_strict_desc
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
