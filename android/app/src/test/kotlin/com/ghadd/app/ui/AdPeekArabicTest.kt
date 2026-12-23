package com.ghadd.app.ui

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import androidx.test.core.app.ApplicationProvider
import com.ghadd.app.R
import com.ghadd.core.data.LatinDigits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Decision 0060: the ad peek on Android 11 to 13, in Arabic (decision 0050). */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "ar-rSA")
class AdPeekArabicTest {
    private val app: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `the peek note, the old-phone note and the dialog read in Arabic`() {
        assertEquals(
            "في أندرويد 13 وما قبله يرفع ستر الشاشة الغطاء لحظةً قصيرة ليفحص الإعلان، فقد يظهر الإعلان خلالها.",
            app.getString(R.string.advanced_ads_peek_note),
        )
        assertEquals(
            "على هذا الهاتف يغطّي غضّ إعلانات ملء الشاشة فقط قبل فحصها. ثم يرفع الغطاء لحظةً قصيرة ليفحص الإعلان، فقد " +
                "يظهر الإعلان خلالها. أما بقية المحتوى فيعمل معه مثل «تمويه بعد الظهور»، فقد يظهر لحظةً قبل إخفائه.",
            app.getString(R.string.warn_old_android_body),
        )
        assertEquals(
            "هذا آخر جزء يعمل من ستر الشاشة. ويمكنك بدلًا من ذلك إيقاف ستر الشاشة مؤقتًا، حتى الضغط على «استئناف».",
            app.getString(R.string.advanced_both_off_body_old),
        )
    }

    /** Decision 0050: numbers typed into the Arabic strings are Latin digits, also on a phone set to Egyptian Arabic. */
    @Test
    fun `the texts keep Latin digits on Egyptian Arabic`() {
        val egypt = app.createConfigurationContext(Configuration().apply { setLocales(LocaleList.forLanguageTags("ar-EG")) })
        val res = LatinDigits.wrap(egypt).resources
        val texts =
            listOf(R.string.advanced_ads_peek_note, R.string.warn_old_android_body, R.string.advanced_both_off_body_old).map(res::getString)
        for (text in texts) assertFalse(text, text.any { it in '\u0660'..'\u0669' || it in '\u06F0'..'\u06F9' })
        assertEquals(true, texts[0].contains("13"))
    }
}
