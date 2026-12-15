package com.ghadd.core.policy

import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.Gender
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.policy.HideDecision.HIDE
import com.ghadd.core.policy.HideDecision.SHOW
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.EnumSource

class HidePolicyTest {
    @ParameterizedTest(name = "{0} {1} conf={2} seen={3} -> {4}")
    @CsvSource(
        // Confident, settled person outside the target is shown.
        "WOMEN, MALE, 0.95, 3, SHOW",
        "MEN, FEMALE, 0.95, 3, SHOW",
        // Person in the target is hidden at any confidence.
        "WOMEN, FEMALE, 0.99, 5, HIDE",
        "WOMEN, FEMALE, 0.51, 5, HIDE",
        "MEN, MALE, 0.99, 5, HIDE",
        // Uncertain band hides.
        "WOMEN, MALE, 0.84, 5, HIDE",
        "WOMEN, MALE, 0.60, 5, HIDE",
        "MEN, FEMALE, 0.70, 5, HIDE",
        // Threshold is inclusive.
        "WOMEN, MALE, 0.85, 2, SHOW",
        // Unknown gender hides.
        "WOMEN, UNKNOWN, 1.0, 5, HIDE",
        "MEN, UNKNOWN, 0.0, 5, HIDE",
        // New tracks hide, even when confident.
        "WOMEN, MALE, 0.99, 0, HIDE",
        "WOMEN, MALE, 0.99, 1, HIDE",
        "MEN, FEMALE, 0.99, 1, HIDE",
    )
    fun `decision per target and confidence band`(
        target: GenderTarget,
        gender: Gender,
        confidence: Float,
        framesSeen: Int,
        expected: HideDecision,
    ) {
        assertEquals(expected, HidePolicy.decide(gender, confidence, framesSeen, target, hideAllPeople = false))
    }

    @ParameterizedTest
    @EnumSource(Gender::class)
    fun `both hides every person`(gender: Gender) {
        assertEquals(HIDE, HidePolicy.decide(gender, 1f, 10, GenderTarget.BOTH, hideAllPeople = false))
    }

    @ParameterizedTest
    @EnumSource(GenderTarget::class)
    fun `hide all people hides a confident non-target`(target: GenderTarget) {
        assertEquals(HIDE, HidePolicy.decide(Gender.MALE, 1f, 10, target, hideAllPeople = true))
        assertEquals(HIDE, HidePolicy.decide(Gender.FEMALE, 1f, 10, target, hideAllPeople = true))
    }

    @Test
    fun `settings overload reads target and hide all`() {
        val women = FilterSettings(genderTarget = GenderTarget.WOMEN)
        assertEquals(SHOW, HidePolicy.decide(Gender.MALE, 0.9f, 3, women))
        assertEquals(HIDE, HidePolicy.decide(Gender.MALE, 0.9f, 3, women.copy(hideAllPeople = true)))
    }

    @Test
    fun `out of range input is rejected`() {
        assertThrows<IllegalArgumentException> {
            HidePolicy.decide(Gender.MALE, 1.2f, 3, GenderTarget.WOMEN, false)
        }
        assertThrows<IllegalArgumentException> {
            HidePolicy.decide(Gender.MALE, -0.1f, 3, GenderTarget.WOMEN, false)
        }
        assertThrows<IllegalArgumentException> {
            HidePolicy.decide(Gender.MALE, 0.9f, -1, GenderTarget.WOMEN, false)
        }
    }
}
