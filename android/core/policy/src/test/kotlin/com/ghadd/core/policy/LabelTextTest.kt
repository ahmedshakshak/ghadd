package com.ghadd.core.policy

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class LabelTextTest {
    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(
        "Sponsored, sponsored",
        "'  Skip   Ad ', skip ad",
        "'Sponsored ·', sponsored",
        "SPONSORISÉ, sponsorisé",
        "Reklamı atla, reklami atla",
        "REKLAMI ATLA, reklami atla",
        "İptal, iptal",
        "×, ×",
    )
    fun `normalizes case, spaces and edge separators`(
        input: String,
        expected: String,
    ) {
        assertEquals(expected, LabelText.normalize(input))
    }

    @Test
    fun `arabic diacritics and tatweel are ignored`() {
        assertEquals(LabelText.normalize("ممول"), LabelText.normalize("مُموَّل"))
        assertEquals(LabelText.normalize("إغلاق"), LabelText.normalize("إغـــلاق"))
    }

    @Test
    fun `arabic alef variants fold to bare alef`() {
        assertEquals(LabelText.normalize("تخطي الاعلان"), LabelText.normalize("تخطي الإعلان"))
        assertEquals(LabelText.normalize("اغلاق"), LabelText.normalize("أغلاق"))
    }

    @Test
    fun `bidi and zero width marks are ignored`() {
        assertEquals("sponsored", LabelText.normalize("\u200FSpon\u200Bsored\u202C"))
    }

    @Test
    fun `curly apostrophe is a straight one`() {
        assertEquals("ignorer l'annonce", LabelText.normalize("Ignorer l’annonce"))
    }

    @Test
    fun `no-break space is a space`() {
        assertEquals("skip ad", LabelText.normalize("Skip\u00A0ad"))
    }

    @Test
    fun `arabic presentation forms fold to base letters`() {
        // U+FEE3 U+FEE4: initial and medial forms of meem.
        assertEquals(LabelText.normalize("مم"), LabelText.normalize("\uFEE3\uFEE4"))
    }
}
