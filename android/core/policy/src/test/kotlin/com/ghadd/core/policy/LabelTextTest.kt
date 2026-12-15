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
    fun `bidi and zero width marks are ignored`() {
        assertEquals("sponsored", LabelText.normalize("‏Spon​sored‬"))
    }

    @Test
    fun `no-break space is a space`() {
        assertEquals("skip ad", LabelText.normalize("Skip ad"))
    }

    @Test
    fun `arabic presentation forms fold to base letters`() {
        // U+FEE3 U+FEE4: initial and medial forms of meem.
        assertEquals(LabelText.normalize("مم"), LabelText.normalize("ﻣﻤ"))
    }
}
