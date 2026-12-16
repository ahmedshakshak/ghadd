package com.ghadd.app.ui.language

import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The app's language (item 9, decision 0045). [SYSTEM] follows the phone: Arabic if it is Arabic, else English. */
enum class AppLanguage(
    /** BCP 47 tag for Android's per-app language. Empty means the phone's language. */
    val tag: String,
) {
    SYSTEM(""),
    ENGLISH("en"),
    ARABIC("ar"),
    ;

    companion object {
        /** The choice behind Android's per-app language tags. A language the app does not have reads as [SYSTEM]. */
        fun fromTags(tags: String): AppLanguage =
            when (tags.substringBefore(',').substringBefore('-').lowercase()) {
                "en" -> ENGLISH
                "ar" -> ARABIC
                else -> SYSTEM
            }

        /** The language the app shows for a phone or app [language] code: Arabic or English. */
        fun shownFor(language: String): AppLanguage = if (language.lowercase() == "ar") ARABIC else ENGLISH
    }
}

/** Reads and sets the app's language. */
interface LanguageSetting {
    val current: StateFlow<AppLanguage>

    fun set(language: AppLanguage)
}

/**
 * Android's per-app language through AppCompat: `LocaleManager` on Android 13 and later, so the
 * choice also shows in Android's app settings; AppCompat's own storage before. Android recreates
 * the screen at once, and the layout flips to right to left.
 */
class AppCompatLanguageSetting : LanguageSetting {
    private val flow = MutableStateFlow(read())
    override val current: StateFlow<AppLanguage> = flow.asStateFlow()

    override fun set(language: AppLanguage) {
        flow.value = language
        AppCompatDelegate.setApplicationLocales(
            if (language == AppLanguage.SYSTEM) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(language.tag),
        )
    }

    private fun read(): AppLanguage = AppLanguage.fromTags(AppCompatDelegate.getApplicationLocales().toLanguageTags())
}

/** For previews and tests. */
class InMemoryLanguageSetting(
    initial: AppLanguage = AppLanguage.SYSTEM,
) : LanguageSetting {
    private val flow = MutableStateFlow(initial)
    override val current: StateFlow<AppLanguage> = flow.asStateFlow()

    override fun set(language: AppLanguage) {
        flow.value = language
    }
}
