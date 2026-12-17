package com.ghadd.core.data

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import java.util.Locale

/**
 * Arabic shows Latin digits everywhere (decision 0050). Regional Arabic such as ar-EG formats `%d`
 * with Arabic-Indic digits, but the strings also type numbers, IP addresses and versions in Latin
 * digits. The Unicode extension `-u-nu-latn` on every Arabic locale gives one kind of digit.
 */
object LatinDigits {
    /** [locale] with Latin digits if it is Arabic. Any other locale as it is. */
    fun locale(locale: Locale): Locale =
        if (locale.language != "ar" || locale.getUnicodeLocaleType("nu") == "latn") {
            locale
        } else {
            Locale
                .Builder()
                .setLocale(locale)
                .setUnicodeLocaleKeyword("nu", "latn")
                .build()
        }

    /** [locales] with Latin digits for each Arabic locale, or null when nothing changes. */
    fun locales(locales: LocaleList): LocaleList? {
        val given = List(locales.size()) { locales[it] }
        val latin = given.map(::locale)
        return if (latin == given) null else LocaleList(*latin.toTypedArray())
    }

    /**
     * [base], with resources that format Arabic with Latin digits. Use it in `attachBaseContext` of
     * the Activity and the services, and for notifications. It follows later language changes.
     */
    fun wrap(base: Context): Context = base as? LatinDigitsContext ?: LatinDigitsContext(base)
}

private class LatinDigitsContext(
    base: Context,
) : ContextWrapper(base) {
    @Volatile
    private var cached: Pair<LocaleList, Resources>? = null

    override fun getResources(): Resources {
        val own = super.getResources()
        val asked = own.configuration.locales
        val latin = LatinDigits.locales(asked) ?: return own
        cached?.let { (key, resources) -> if (key == asked) return resources }
        val resources = super.createConfigurationContext(Configuration().apply { setLocales(latin) }).resources
        cached = asked to resources
        return resources
    }

    // AppCompat builds the Activity's resources here, with the in-app language on Android 11 and 12.
    override fun createConfigurationContext(overrideConfiguration: Configuration): Context {
        val asked = overrideConfiguration.locales.takeUnless { it.isEmpty } ?: super.getResources().configuration.locales
        val latin = LatinDigits.locales(asked) ?: return super.createConfigurationContext(overrideConfiguration)
        return super.createConfigurationContext(Configuration(overrideConfiguration).apply { setLocales(latin) })
    }
}
