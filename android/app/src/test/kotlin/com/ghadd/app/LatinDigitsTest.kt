package com.ghadd.app

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import androidx.test.core.app.ApplicationProvider
import com.ghadd.core.data.LatinDigits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.ghadd.feature.shield.R as ShieldR

/** Decision 0050: Arabic shows Latin digits, in `%d` arguments and in numbers typed into strings. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class LatinDigitsTest {
    private val app: Context = ApplicationProvider.getApplicationContext()

    /** What a phone set to Egyptian Arabic gives the app. */
    private fun egypt(context: Context = app): Context = context.createConfigurationContext(locales("ar-EG"))

    private fun locales(tags: String) = Configuration().apply { setLocales(LocaleList.forLanguageTags(tags)) }

    @Test
    fun `without the wrapper regional Arabic formats %d with Arabic-Indic digits`() {
        assertEquals("٥ ثوانٍ", egypt().resources.getQuantityString(R.plurals.settings_delay_seconds, 5, 5))
    }

    @Test
    fun `a %d string under Arabic gets Latin digits`() {
        val res = LatinDigits.wrap(egypt()).resources
        assertEquals("5 ثوانٍ", res.getQuantityString(R.plurals.settings_delay_seconds, 5, 5))
        assertEquals("30 ثانية", res.getQuantityString(R.plurals.settings_delay_seconds, 30, 30))
        assertEquals("ينتهي الإعلان بعد 24 ثانية", res.getQuantityString(ShieldR.plurals.shield_label_ad_ends_in, 24, 24))
        assertEquals("قائمة المواقع و4 فئات أخرى", res.getQuantityString(R.plurals.settings_lists_summary, 4, "قائمة المواقع", 4))
        // Decision 0055: the light mode line and the measured time.
        assertEquals(
            "في «تلقائي» يعمل إذا تجاوز تمييز الجنس مرة واحدة 150 ملّي ثانية.",
            res.getQuantityString(R.plurals.light_mode_automatic_desc, 150, 150),
        )
        assertEquals(
            "الوضع الخفيف مفعّل الآن. يستغرق تمييز الجنس مرة واحدة 1614 ملّي ثانية على هذا الهاتف.",
            res.getQuantityString(R.plurals.light_mode_now_on, 1614, 1614),
        )
        assertEquals(
            "الوضع الخفيف متوقف الآن. يستغرق تمييز الجنس مرة واحدة 39 ملّي ثانية على هذا الهاتف.",
            res.getQuantityString(R.plurals.light_mode_now_off, 39, 39),
        )
    }

    @Test
    fun `a number typed into a string renders like a %d one`() {
        val res = LatinDigits.wrap(egypt()).resources
        val typed = res.getString(R.string.advanced_peek)
        val formatted = res.getQuantityString(R.plurals.settings_delay_seconds, 5, 5)
        assertEquals("كشف الزوايا بعد $formatted", typed)
    }

    @Test
    fun `a configuration made from the wrapper keeps Latin digits`() {
        // AppCompat sets the in-app language this way on Android 11 and 12.
        val res = egypt(LatinDigits.wrap(app)).resources
        assertEquals("5 ثوانٍ", res.getQuantityString(R.plurals.settings_delay_seconds, 5, 5))
    }

    @Test
    fun `only Arabic locales change`() {
        assertEquals(
            LocaleList.forLanguageTags("ar-EG-u-nu-latn,en-US"),
            LatinDigits.locales(LocaleList.forLanguageTags("ar-EG,en-US")),
        )
        assertNull(LatinDigits.locales(LocaleList.forLanguageTags("en-US,fr-FR")))
        assertNull(LatinDigits.locales(LocaleList.forLanguageTags("ar-u-nu-latn")))
        assertEquals("Corner peek after 5 s", LatinDigits.wrap(app).getString(R.string.advanced_peek))
    }
}
